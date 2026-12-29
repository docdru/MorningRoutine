package app.morningroutine.data

import app.morningroutine.questionKey
import com.sun.net.httpserver.HttpServer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.InetSocketAddress

class ServerTest {
    private val mine = Settings(setupDone = true, pin = "1234", volumePercent = 40, uiLanguage = "el", webServerEnabled = true)

    private fun parse(text: String) = Json.parseToJsonElement(text).jsonObject

    // ---- The routine -------------------------------------------------------------------------

    @Test fun theServersRoutineLeavesTheTabletsOwnSettingsAlone() {
        val theirs = Settings(
            pin = "9999", volumePercent = 100, steps = listOf(Step("teeth", "🪥", minutes = 5)), starGoal = 7,
            oneOffs = listOf(OneOff("2027-01-11", "skip")),
        )
        val got = mine.withRoutine(theirs.routineJson())
        assertEquals(theirs.copy(setupDone = true, pin = "1234", volumePercent = 40, uiLanguage = "el", webServerEnabled = true), got)
        // Not even when an odd server sends them
        assertEquals("1234", mine.withRoutine(parse("""{"pin":"0000","volumePercent":0,"unknown":1}""")).pin)
    }

    @Test fun nothingPrivateToTheTabletIsHandedOver() {
        val sent = mine.routineJson()
        assertEquals(SERVER_FIELDS, sent.keys)
        assertTrue("1234" !in sent.toString())
    }

    @Test fun anUnusableRoutineIsRefused() {
        for (bad in listOf(
            """{"week":{}}""",
            """{"steps":"none"}""",
            """{"oneOffs":[{"date":"2027-01-11","kind":"on","wake":1500}]}""",
            """{"week":{"1":{"wake":-1},"2":{},"3":{},"4":{},"5":{},"6":{},"7":{}}}""",
        )) assertThrows(bad, IllegalArgumentException::class.java) { mine.withRoutine(parse(bad)) }
    }

    @Test fun theServersStars() {
        val r = RewardState(stars = 1, streak = 1, bestStreak = 1, lastStarDate = "2027-01-11", history = listOf("2027-01-11"))
        assertEquals(r.copy(stars = 9, streak = 2, bestStreak = 4), r.withStars(ServerStars(9, 2, 4)))
    }

    // ---- Requests ----------------------------------------------------------------------------

    private var http: HttpServer? = null
    private val seen = mutableListOf<String>()

    @After fun stop() {
        http?.stop(0)
    }

    private fun answering(status: Int, body: String): ServerClient {
        http?.stop(0)
        http = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
            createContext("/") { x ->
                seen += "${x.requestMethod} ${x.requestURI} ${x.requestHeaders.getFirst("Authorization")} " +
                    x.requestBody.readBytes().decodeToString()
                val bytes = body.encodeToByteArray()
                x.sendResponseHeaders(status, if (bytes.isEmpty()) -1 else bytes.size.toLong())
                x.responseBody.use { it.write(bytes) }
            }
            start()
        }
        return ServerClient("http://127.0.0.1:${http!!.address.port}", "secret")
    }

    /** The server builds the same names, see routine.py and test_a_tap_counts_on_both there. */
    @Test fun namesOfQuestions() {
        assertEquals("q:dressed:underwear", questionKey("dressed", Question("underwear", "🩲")))
    }

    @Test fun requests() {
        val state = """{"child":"Alice","version":3,"routine":{"starGoal":7},"stars":{"stars":9,"streak":2,"best":4},"finished_today":true,"done_today":["teeth"],"watch_asks":["dressed"],"revision":"r","taps":"t"}"""
        assertEquals(
            ServerState("Alice", JsonObject(mapOf("starGoal" to JsonPrimitive(7))), ServerStars(9, 2, 4), true, setOf("teeth"), setOf("dressed"), "r", "t"),
            answering(200, state).state(),
        )
        answering(200, "{}").report(listOf(FinishedMorning("2027-01-11", true, 465)))
        assertEquals(Known("r", "t"), answering(200, state).taps("2027-01-11", setOf("q:teeth:brushed")).known)
        answering(200, """{"revision":"a b","taps":"t"}""").wait(Known("a b", "t"))
        assertEquals("""POST /api/device/taps Bearer secret {"date":"2027-01-11","done":["q:teeth:brushed"]}""", seen[2])
        assertEquals("GET /api/device/wait?revision=a+b&taps=t Bearer secret ", seen[3])
        assertEquals("GET /api/device/state Bearer secret ", seen[0])
        assertEquals("""POST /api/device/mornings Bearer secret [{"date":"2027-01-11","star":true,"finished_at":465}]""", seen[1])
    }

    @Test fun failures() {
        fun reason(status: Int, body: String) =
            assertThrows(ServerException::class.java) { answering(status, body).state() }.reason
        assertEquals(ServerException.Reason.REMOVED, reason(401, """{"reason":"device_unknown","params":{}}"""))
        assertEquals(ServerException.Reason.WRONG_CODE, reason(401, """{"reason":"wrong_code","params":{}}"""))
        assertEquals(ServerException.Reason.TOO_MANY_TRIES, reason(429, "{}"))
        assertEquals(ServerException.Reason.TOO_MANY_STEPS, reason(422, """{"reason":"too_many_steps","params":{}}"""))
        assertEquals(ServerException.Reason.TOO_MANY_QUESTIONS, reason(422, """{"reason":"too_many_questions","params":{}}"""))
        assertEquals(ServerException.Reason.FAILED, reason(422, """{"reason":"invalid","params":{}}"""))
        assertEquals(ServerException.Reason.OFFLINE, reason(502, "<html>"))
        assertEquals(ServerException.Reason.NOT_THE_SERVER, reason(200, "<html>"))
        assertEquals(ServerException.Reason.NOT_THE_SERVER, reason(302, ""))
    }

    @Test fun addresses() {
        assertEquals("https://morning.example.org:8443", ServerClient.normalized(" Morning.example.org:8443/x "))
        for (bad in listOf("", "http://morning.example.org", "https://a:b@example.org", "two words")) {
            assertThrows(ServerException::class.java) { ServerClient.normalized(bad) }
        }
    }

    /** Against a real server, only when asked for: TEST_SERVER=http://127.0.0.1:8099 TEST_CODE=123456 (of a new child) */
    @Test fun realServer() {
        val address = System.getenv("TEST_SERVER") ?: return
        val paired = ServerClient(address).pair(System.getenv("TEST_CODE"), "Test tablet", "1")
        val server = ServerClient(address, paired.token)
        assertTrue(paired.untouched)
        val before = mine.copy(starGoal = 8, questions = listOf(Question("custom-1", "🙋", text = "Hat?", minutesBefore = 15)))
        val today = java.time.LocalDate.now()
        server.handOver(before, RewardState(stars = 12, streak = 1, bestStreak = 3, history = listOf(today.minusDays(1).toString())))
        val state = server.state()
        assertEquals(before, Settings(pin = "1234", setupDone = true, volumePercent = 40, uiLanguage = "el", webServerEnabled = true)
            .withRoutine(state.routine))
        assertEquals(ServerStars(12, 1, 3), state.stars)
        server.report(listOf(FinishedMorning(today.toString(), true, 465)))
        val after = server.state()
        assertEquals(ServerStars(13, 2, 3), after.stars)
        assertTrue(after.finishedToday)
        assertEquals(after.known, server.wait(state.known))
        val tapped = server.taps(today.toString(), setOf("teeth"))
        assertEquals(setOf("teeth"), tapped.doneToday)
        assertEquals(tapped.known, server.wait(after.known))
        server.unpair()
    }
}
