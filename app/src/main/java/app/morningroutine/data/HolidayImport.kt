package app.morningroutine.data

import org.w3c.dom.Element
import java.io.InputStream
import java.time.LocalDate
import java.util.zip.ZipInputStream
import javax.xml.parsers.DocumentBuilderFactory

/**
 * Reads school holiday ranges for one municipality from the Canton of Zürich
 * "Schulferien" XLSX (one file per school year), or from pasted text.
 *
 * The exact column layout of the canton's file can change from year to year, so the
 * importer is deliberately forgiving: it looks for rows that mention the municipality and
 * collects every date range it finds in those rows (text like "06.10.2026 – 16.10.2026",
 * "6.10.–16.10.2026", or pairs of Excel date cells). Column headers are used as names.
 */
object HolidayImport {

    data class Result(val ranges: List<DateRange>, val matchedRows: Int, val municipalitiesSeen: Int)

    fun fromXlsx(input: InputStream, municipality: String): Result {
        val grid = readXlsx(input)
        return fromGrid(grid, municipality)
    }

    fun fromGrid(grid: List<List<String>>, municipality: String): Result {
        val needle = normalize(municipality)
        // Text rows above the data. The last one is often "von | bis", with the holiday names one row higher.
        val headers = ArrayDeque<List<String>>()
        val out = mutableListOf<DateRange>()
        var matched = 0
        var rowsWithDates = 0
        for (row in grid) {
            val rowRanges = rangesInRow(row)
            if (rowRanges.isEmpty()) {
                if (row.count { it.isNotBlank() } >= 2) {
                    headers.addFirst(row)
                    if (headers.size > 3) headers.removeLast()
                }
                continue
            }
            rowsWithDates++
            if (row.none { normalize(it).contains(needle) }) continue
            matched++
            for ((col, r) in rowRanges) {
                out += r.copy(name = headerName(headers, col) ?: r.name)
            }
        }
        return Result(out.distinctBy { it.from to it.to }.sortedBy { it.from }, matched, rowsWithDates)
    }

    private val GENERIC_HEADERS = setOf(
        "von", "bis", "ab", "beginn", "ende", "anfang", "start", "datum", "from", "to", "end", "date", "gemeinde",
        "schulgemeinde", "municipality", "-", "–",
    )

    /** The nearest meaningful header text for a column: same column first, then a merged cell to its left. */
    private fun headerName(headers: Collection<List<String>>, col: Int): String? {
        for (h in headers) {
            for (c in col downTo maxOf(0, col - 1)) {
                val t = h.getOrNull(c)?.trim().orEmpty()
                if (t.isNotEmpty() && t.lowercase().trim(':', '.') !in GENERIC_HEADERS && parseTextRanges(t).isEmpty()) return t
            }
        }
        return null
    }

    /**
     * Finds links to the canton's holiday XLSX files in the zh.ch "Schulferien" page.
     * Relative links are resolved against [base]; only https links are returned.
     */
    fun xlsxLinks(html: String, base: String): List<String> {
        val baseUri = java.net.URI(base)
        return Regex("""href\s*=\s*["']([^"']+?\.xlsx)(?:[?#][^"']*)?["']""", RegexOption.IGNORE_CASE)
            .findAll(html)
            .map { it.groupValues[1].replace("&amp;", "&") }
            .filter { it.contains("schulferien", ignoreCase = true) }
            .mapNotNull { runCatching { baseUri.resolve(it.replace(" ", "%20")).toString() }.getOrNull() }
            .filter { it.startsWith("https://") }
            .distinct()
            .toList()
    }

    /** Parses free text: one or more ranges, e.g. "Herbstferien 06.10.2026 - 16.10.2026" or "2026-10-06 2026-10-16". */
    fun fromText(text: String): List<DateRange> = text.lines().flatMap { line ->
        val found = parseTextRanges(line)
        val name = line.replace(DMY_RANGE, "").replace(ISO_RANGE, "").trim(' ', ':', '-', ',', ';', '\t')
        found.map { it.copy(name = name) }
    }

    private fun rangesInRow(row: List<String>): List<Pair<Int, DateRange>> {
        val res = mutableListOf<Pair<Int, DateRange>>()
        var pendingSerial: Pair<Int, LocalDate>? = null
        row.forEachIndexed { col, cell ->
            val text = parseTextRanges(cell)
            if (text.isNotEmpty()) {
                text.forEach { res += col to it }
                pendingSerial = null
                return@forEachIndexed
            }
            val serial = excelSerial(cell) ?: singleDate(cell)
            if (serial != null) {
                val p = pendingSerial
                if (p != null && !serial.isBefore(p.second) && serial.isBefore(p.second.plusDays(120))) {
                    res += p.first to DateRange(p.second.toString(), serial.toString())
                    pendingSerial = null
                } else pendingSerial = col to serial
            }
        }
        return res
    }

    private val DMY_RANGE =
        Regex("""(\d{1,2})\.\s?(\d{1,2})\.\s?(\d{2,4})?\s*(?:-|–|—|bis)\s*(\d{1,2})\.\s?(\d{1,2})\.\s?(\d{2,4})""")
    private val ISO_RANGE = Regex("""(\d{4})-(\d{2})-(\d{2})\s*(?:-|–|—|bis|\s)\s*(\d{4})-(\d{2})-(\d{2})""")
    private val DMY_SINGLE = Regex("""^\s*(\d{1,2})\.(\d{1,2})\.(\d{4})\s*$""")

    fun parseTextRanges(s: String): List<DateRange> {
        val out = mutableListOf<DateRange>()
        for (m in DMY_RANGE.findAll(s)) {
            val g = m.groupValues
            val y2 = year(g[6])
            val m2 = g[5].toInt()
            val m1 = g[2].toInt()
            val y1 = if (g[3].isNotEmpty()) year(g[3]) else if (m1 > m2) y2 - 1 else y2
            val from = runCatching { LocalDate.of(y1, m1, g[1].toInt()) }.getOrNull()
            val to = runCatching { LocalDate.of(y2, m2, g[4].toInt()) }.getOrNull()
            if (from != null && to != null && !to.isBefore(from)) out += DateRange(from.toString(), to.toString())
        }
        for (m in ISO_RANGE.findAll(s)) {
            val g = m.groupValues
            val from = runCatching { LocalDate.of(g[1].toInt(), g[2].toInt(), g[3].toInt()) }.getOrNull()
            val to = runCatching { LocalDate.of(g[4].toInt(), g[5].toInt(), g[6].toInt()) }.getOrNull()
            if (from != null && to != null && !to.isBefore(from)) out += DateRange(from.toString(), to.toString())
        }
        return out
    }

    private fun year(s: String): Int = s.toInt().let { if (it < 100) 2000 + it else it }

    private fun singleDate(s: String): LocalDate? = DMY_SINGLE.find(s)?.groupValues?.let {
        runCatching { LocalDate.of(it[3].toInt(), it[2].toInt(), it[1].toInt()) }.getOrNull()
    }

    /** Excel stores dates as days since 1899-12-30. Accept only plausible school-year dates. */
    private fun excelSerial(s: String): LocalDate? {
        val v = s.trim().toDoubleOrNull() ?: return null
        if (v < 43000 || v > 60000) return null
        return LocalDate.of(1899, 12, 30).plusDays(v.toLong())
    }

    private fun normalize(s: String) = s.lowercase()
        .replace("ä", "a").replace("ö", "o").replace("ü", "u").replace("ae", "a").replace("oe", "o")
        .replace("ue", "u").trim()

    internal fun containsDoctype(bytes: ByteArray): Boolean {
        val needle = "<!doctype".toByteArray()
        outer@ for (i in 0..bytes.size - needle.size) {
            for (j in needle.indices) {
                val b = bytes[i + j].toInt().let { if (it in 'A'.code..'Z'.code) it + 32 else it }
                if (b != needle[j].toInt()) continue@outer
            }
            return true
        }
        return false
    }

    // ---- minimal XLSX reader ----------------------------------------------------------

    /** Upper bound for the unpacked size of all sheets together; the canton file is far smaller. */
    const val MAX_XLSX_BYTES = 20L * 1024 * 1024

    fun readXlsx(input: InputStream): List<List<String>> {
        // Read the whole file first (it's small): some Excel exports store entries in a way
        // ZipInputStream can't stream ("only DEFLATED entries can have EXT descriptor"), and
        // then ZipFile, which reads the central directory, still works.
        val raw = readCapped(input, MAX_XLSX_BYTES)
        val files = try {
            unzipStream(raw)
        } catch (e: java.util.zip.ZipException) {
            unzipFile(raw)
        }
        require(files.isNotEmpty()) { "Not an Excel (.xlsx) file" }
        return parseSheets(files)
    }

    private fun wanted(name: String) = name == "xl/sharedStrings.xml" || name.startsWith("xl/worksheets/sheet")

    private fun readCapped(input: InputStream, cap: Long): ByteArray {
        val buf = java.io.ByteArrayOutputStream()
        val chunk = ByteArray(64 * 1024)
        var total = 0L
        while (true) {
            val n = input.read(chunk)
            if (n < 0) break
            total += n
            require(total <= cap) { "XLSX too large" }
            buf.write(chunk, 0, n)
        }
        return buf.toByteArray()
    }

    private fun checked(bytes: ByteArray): ByteArray {
        // Spreadsheet XML never needs a DOCTYPE. Refusing it here blocks entity tricks
        // (XXE, entity expansion) on every XML parser, not only on ones that honour the feature below.
        require(!containsDoctype(bytes)) { "XLSX contains a DOCTYPE" }
        return bytes
    }

    private fun unzipStream(raw: ByteArray): Map<String, ByteArray> {
        val files = mutableMapOf<String, ByteArray>()
        var total = 0L
        ZipInputStream(raw.inputStream()).use { zip ->
            while (true) {
                val e = zip.nextEntry ?: break
                if (!wanted(e.name)) continue
                val bytes = readCapped(zip, MAX_XLSX_BYTES - total)
                total += bytes.size
                files[e.name] = checked(bytes)
            }
        }
        return files
    }

    private fun unzipFile(raw: ByteArray): Map<String, ByteArray> {
        val tmp = java.io.File.createTempFile("holidays", ".xlsx")
        try {
            tmp.writeBytes(raw)
            val files = mutableMapOf<String, ByteArray>()
            var total = 0L
            java.util.zip.ZipFile(tmp).use { zip ->
                for (e in zip.entries()) {
                    if (!wanted(e.name)) continue
                    val bytes = zip.getInputStream(e).use { readCapped(it, MAX_XLSX_BYTES - total) }
                    total += bytes.size
                    files[e.name] = checked(bytes)
                }
            }
            return files
        } finally {
            tmp.delete()
        }
    }

    private fun parseSheets(files: Map<String, ByteArray>): List<List<String>> {
        val dbf = DocumentBuilderFactory.newInstance().apply {
            isNamespaceAware = false
            isExpandEntityReferences = false
            runCatching { setFeature("http://apache.org/xml/features/disallow-doctype-decl", true) }
        }
        val shared = mutableListOf<String>()
        files["xl/sharedStrings.xml"]?.let { bytes ->
            val doc = dbf.newDocumentBuilder().parse(bytes.inputStream())
            val sis = doc.getElementsByTagName("si")
            for (i in 0 until sis.length) {
                val si = sis.item(i) as Element
                val ts = si.getElementsByTagName("t")
                val sb = StringBuilder()
                for (j in 0 until ts.length) sb.append(ts.item(j).textContent)
                shared += sb.toString()
            }
        }
        val rows = mutableListOf<List<String>>()
        files.keys.filter { it.startsWith("xl/worksheets/sheet") }.sorted().forEach { name ->
            val doc = dbf.newDocumentBuilder().parse(files.getValue(name).inputStream())
            val rs = doc.getElementsByTagName("row")
            for (i in 0 until rs.length) {
                val row = rs.item(i) as Element
                val cells = row.getElementsByTagName("c")
                val values = mutableListOf<String>()
                for (j in 0 until cells.length) {
                    val c = cells.item(j) as Element
                    val ref = c.getAttribute("r")
                    val col = if (ref.isBlank()) values.size else colIndex(ref)
                    while (values.size < col) values += ""
                    val type = c.getAttribute("t")
                    val v = c.getElementsByTagName("v").item(0)?.textContent.orEmpty()
                    val text = when (type) {
                        "s" -> shared.getOrNull(v.toIntOrNull() ?: -1).orEmpty()
                        "inlineStr" -> c.getElementsByTagName("t").item(0)?.textContent.orEmpty()
                        else -> v
                    }
                    if (values.size == col) values += text else values[col] = text
                }
                rows += values
            }
        }
        return rows
    }

    private fun colIndex(ref: String): Int {
        var n = 0
        for (ch in ref) {
            if (!ch.isLetter()) break
            n = n * 26 + (ch.uppercaseChar() - 'A' + 1)
        }
        return (n - 1).coerceAtLeast(0)
    }
}
