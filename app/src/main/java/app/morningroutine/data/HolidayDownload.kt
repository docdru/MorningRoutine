package app.morningroutine.data

import java.net.HttpURLConnection
import java.net.URL
import java.time.LocalDate

/**
 * Downloads the canton of Zürich's "Schulferien" XLSX files straight from zh.ch and imports
 * the rows for one municipality. This needs no file picker on the tablet.
 */
object HolidayDownload {
    const val PAGE = "https://www.zh.ch/de/bildung/bildungssystem/schulferien.html"
    private const val DAM =
        "https://www.zh.ch/content/dam/zhweb/bilder-dokumente/themen/bildung/bildungssystem/schulferien/volksschulen/"

    data class Outcome(val ranges: List<DateRange>, val files: Int, val matchedRows: Int)

    /** The file names zh.ch has used so far, for the current and the next school year (Aug–Jul). */
    fun guessedLinks(today: LocalDate): List<String> {
        val start = if (today.monthValue >= 8) today.year else today.year - 1
        return listOf(start, start + 1).map { "${DAM}schulferien_ganzer_kanton_${it}_${it + 1}.xlsx" }
    }

    fun fetch(municipality: String, today: LocalDate = LocalDate.now()): Outcome {
        val page = runCatching { get(PAGE, 2L * 1024 * 1024)?.toString(Charsets.UTF_8) }.getOrNull()
        val links = (page?.let { HolidayImport.xlsxLinks(it, PAGE) }.orEmpty() + guessedLinks(today)).distinct()
        val ranges = mutableListOf<DateRange>()
        var files = 0
        var matched = 0
        var lastError: Throwable? = null
        for (url in links) {
            val bytes = try {
                get(url, HolidayImport.MAX_XLSX_BYTES)
            } catch (e: Exception) {
                lastError = e
                null
            } ?: continue
            val r = runCatching { HolidayImport.fromXlsx(bytes.inputStream(), municipality) }
                .onFailure { lastError = it }.getOrNull() ?: continue
            files++
            matched += r.matchedRows
            ranges += r.ranges
        }
        if (files == 0) throw (lastError ?: IllegalStateException("No holiday file found on zh.ch"))
        return Outcome(ranges.distinctBy { it.from to it.to }.sortedBy { it.from }, files, matched)
    }

    /** The body, or null for 404. Only https, at most [max] bytes. */
    private fun get(url: String, max: Long): ByteArray? {
        val c = (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 15_000
            readTimeout = 30_000
            instanceFollowRedirects = true
            setRequestProperty("User-Agent", "MorningRoutine (school holiday import)")
        }
        try {
            if (c.responseCode == 404) return null
            if (c.responseCode != 200) error("zh.ch answered ${c.responseCode}")
            if (!c.url.protocol.equals("https", true)) error("zh.ch download was not over https")
            val out = java.io.ByteArrayOutputStream()
            c.inputStream.use { input ->
                val buf = ByteArray(64 * 1024)
                var total = 0L
                while (true) {
                    val n = input.read(buf)
                    if (n < 0) break
                    total += n
                    require(total <= max) { "File from zh.ch is too large" }
                    out.write(buf, 0, n)
                }
            }
            return out.toByteArray()
        } finally {
            c.disconnect()
        }
    }
}
