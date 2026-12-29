package app.morningroutine.data

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URI
import java.net.URLEncoder

class ServerException(val reason: Reason) : Exception(reason.name) {
    enum class Reason {
        BAD_ADDRESS,

        /** No network, or nothing answers there. */
        OFFLINE,

        /** Something answers, but not the MorningRoutine server. */
        NOT_THE_SERVER,
        WRONG_CODE,
        TOO_MANY_TRIES,

        /** The access was removed on the admin page. */
        REMOVED,

        /** More steps or questions on a day than the watch can show, so the server refuses it. */
        TOO_MANY_STEPS,
        TOO_MANY_QUESTIONS,
        FAILED,
    }
}

@Serializable
private data class PairRequest(val code: String, val name: String, @SerialName("app_version") val appVersion: String)

@Serializable
data class Paired(
    val token: String,
    val child: String,
    /** Nothing was set up on the server yet: this tablet can hand over its routine. */
    val untouched: Boolean,
)

@Serializable
data class ServerStars(val stars: Int, val streak: Int, val best: Int)

/** Everything the server knows for this tablet. [routine] has some of the fields of [Settings]. */
@Serializable
data class ServerState(
    val child: String,
    val routine: JsonObject,
    val stars: ServerStars,
    /** The child is out of the door, here or on the watch. */
    @SerialName("finished_today") val finishedToday: Boolean = false,
    /** Steps and questions tapped this morning, here or on the watch, named as in the RoutineEngine. */
    @SerialName("done_today") val doneToday: Set<String> = emptySet(),
    /** Steps and questions that the watch asks about, so the tablet doesn't. */
    @SerialName("watch_asks") val watchAsks: Set<String> = emptySet(),
    /** For [ServerClient.wait]. */
    val revision: String,
    /** For [ServerClient.wait]: stands for the three above. */
    val taps: String,
) {
    val known get() = Known(revision, taps)
}

/** What the tablet knows, for [ServerClient.wait]. */
@Serializable
data class Known(val revision: String, val taps: String)

/** A morning that is over: the child tapped the way out of the door. */
@Serializable
data class FinishedMorning(
    /** yyyy-MM-dd */
    val date: String,
    val star: Boolean,
    /** Minutes after midnight. */
    @SerialName("finished_at") val finishedAt: Int,
)

@Serializable
private data class Rewards(val stars: Int, val streak: Int, val best: Int, val history: List<String>)

@Serializable
private data class Handover(val routine: JsonObject, val rewards: Rewards)

@Serializable
private data class Taps(val date: String, val done: Set<String>)

/**
 * The MorningRoutine server (server/src/morningserver/routes/device.py), as the tablet uses it. The calls block.
 * @param address as from [normalized]
 */
class ServerClient(private val address: String, private val token: String = "") {

    fun pair(code: String, deviceName: String, appVersion: String): Paired =
        call("POST", "/pair", json.encodeToString(PairRequest(code, deviceName.take(60), appVersion.take(20))))

    /** Gives the access back. */
    fun unpair() {
        request("DELETE", "/pair", null, SHORT)
    }

    fun state(): ServerState = call("GET", "/state", null)

    /** Finished mornings. Sending one twice is fine. */
    fun report(mornings: List<FinishedMorning>) {
        request("POST", "/mornings", json.encodeToString(mornings), SHORT)
    }

    /** What was tapped here on [date], in any order and as often as you like. */
    fun taps(date: String, done: Set<String>): ServerState =
        call("POST", "/taps", json.encodeToString(Taps(date, done)))

    /** The routine and stars this tablet had so far. Only for a child that is new on the server. */
    fun handOver(settings: Settings, rewards: RewardState) {
        val r = Rewards(rewards.stars, rewards.streak, rewards.bestStreak, rewards.history)
        request("POST", "/handover", json.encodeToString(Handover(settings.routineJson(), r)), SHORT)
    }

    /** Returns when something changed since [known], or after about 50 seconds. */
    fun wait(known: Known): Known =
        call("GET", "/wait?revision=${encoded(known.revision)}&taps=${encoded(known.taps)}", null, LONG)

    private fun encoded(text: String) = URLEncoder.encode(text, "UTF-8")

    private inline fun <reified T> call(method: String, path: String, body: String?, timeout: Int = SHORT): T {
        val answer = request(method, path, body, timeout)
        return try {
            json.decodeFromString<T>(answer)
        } catch (e: IllegalArgumentException) { // also what the JSON library throws
            throw ServerException(ServerException.Reason.NOT_THE_SERVER)
        }
    }

    private fun request(method: String, path: String, body: String?, timeout: Int): String {
        val http = URI("$address/api/device$path").toURL().openConnection() as HttpURLConnection
        try {
            http.requestMethod = method
            http.connectTimeout = SHORT
            http.readTimeout = timeout
            http.instanceFollowRedirects = false // the token goes to this address only
            http.useCaches = false
            http.setRequestProperty("Accept", "application/json")
            if (token.isNotEmpty()) http.setRequestProperty("Authorization", "Bearer $token")
            if (body != null) {
                http.doOutput = true
                http.setRequestProperty("Content-Type", "application/json")
                http.outputStream.use { it.write(body.encodeToByteArray()) }
            }
            val status = http.responseCode
            val answer = (if (status < 400) http.inputStream else http.errorStream)?.use { it.limited() }.orEmpty()
            if (status in 200..299) return answer
            throw ServerException(reason(status, answer))
        } catch (e: IOException) {
            throw ServerException(ServerException.Reason.OFFLINE)
        } finally {
            http.disconnect()
        }
    }

    private fun reason(status: Int, answer: String) = when {
        "\"wrong_code\"" in answer -> ServerException.Reason.WRONG_CODE
        "\"device_unknown\"" in answer -> ServerException.Reason.REMOVED
        "\"too_many_steps\"" in answer -> ServerException.Reason.TOO_MANY_STEPS
        "\"too_many_questions\"" in answer -> ServerException.Reason.TOO_MANY_QUESTIONS
        status == 429 -> ServerException.Reason.TOO_MANY_TRIES
        status in 502..504 -> ServerException.Reason.OFFLINE // the proxy is there, the server isn't
        "\"reason\"" in answer -> ServerException.Reason.FAILED
        else -> ServerException.Reason.NOT_THE_SERVER
    }

    private fun InputStream.limited(): String {
        val bytes = readNBytes(MAX_ANSWER + 1)
        if (bytes.size > MAX_ANSWER) throw ServerException(ServerException.Reason.NOT_THE_SERVER)
        return bytes.decodeToString()
    }

    companion object {
        private const val SHORT = 15_000
        private const val LONG = 70_000
        private const val MAX_ANSWER = 1_000_000
        private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

        /** What a parent types, as "https://host[:port]", without a path. Only https. */
        fun normalized(typed: String): String {
            val text = typed.trim()
            val uri = runCatching { URI(if ("://" in text) text else "https://$text") }.getOrNull()
            val host = uri?.host
            if (host.isNullOrEmpty() || uri.scheme.lowercase() != "https" || uri.userInfo != null) {
                throw ServerException(ServerException.Reason.BAD_ADDRESS)
            }
            return "https://${host.lowercase()}" + if (uri.port > 0) ":${uri.port}" else ""
        }
    }
}
