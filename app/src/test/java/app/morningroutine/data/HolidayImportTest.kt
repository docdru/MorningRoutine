package app.morningroutine.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class HolidayImportTest {

    @Test fun textRangesInDifferentFormats() {
        val r = HolidayImport.fromText(
            """
            Herbstferien 06.10.2026 – 16.10.2026
            Sportferien: 8.2.–19.2.2027
            2027-04-19 2027-04-30
            Weihnachten 21.12. - 1.1.2027
            """.trimIndent()
        )
        assertEquals(
            listOf(
                DateRange("2026-10-06", "2026-10-16", "Herbstferien"),
                DateRange("2027-02-08", "2027-02-19", "Sportferien"),
                DateRange("2027-04-19", "2027-04-30", ""),
                DateRange("2026-12-21", "2027-01-01", "Weihnachten"),
            ),
            r,
        )
    }

    @Test fun backwardsRangeIsIgnored() {
        assertTrue(HolidayImport.parseTextRanges("16.10.2026 - 06.10.2026").isEmpty())
    }

    @Test fun gridMatchesMunicipalityAndUsesHeaders() {
        val grid = listOf(
            listOf("Gemeinde", "Herbstferien", "Weihnachtsferien"),
            listOf("Küsnacht", "05.10.2026 - 16.10.2026", "21.12.2026 - 01.01.2027"),
            listOf("Maennedorf", "06.10.2026 - 17.10.2026", "22.12.2026 - 02.01.2027"),
        )
        val res = HolidayImport.fromGrid(grid, "Männedorf")
        assertEquals(1, res.matchedRows)
        assertEquals(2, res.municipalitiesSeen)
        assertEquals(
            listOf(
                DateRange("2026-10-06", "2026-10-17", "Herbstferien"),
                DateRange("2026-12-22", "2027-01-02", "Weihnachtsferien"),
            ),
            res.ranges,
        )
    }

    @Test fun excelDateCellsArePaired() {
        // 46301 = 2026-10-06, 46312 = 2026-10-17
        val grid = listOf(
            listOf("Gemeinde", "Herbstferien", ""),
            listOf("Männedorf", "46301", "46312"),
        )
        assertEquals(listOf(DateRange("2026-10-06", "2026-10-17", "Herbstferien")), HolidayImport.fromGrid(grid, "Männedorf").ranges)
    }

    @Test fun readsSharedStringsFromXlsx() {
        val xlsx = zip(
            "xl/sharedStrings.xml" to """<?xml version="1.0"?><sst><si><t>Männedorf</t></si><si><t>Herbstferien</t></si></sst>""",
            "xl/worksheets/sheet1.xml" to """<?xml version="1.0"?><worksheet><sheetData>
                <row><c r="A1" t="inlineStr"><is><t>Gemeinde</t></is></c><c r="B1" t="s"><v>1</v></c></row>
                <row><c r="A2" t="s"><v>0</v></c><c r="B2" t="inlineStr"><is><t>06.10.2026 - 17.10.2026</t></is></c></row>
                </sheetData></worksheet>""",
        )
        val res = HolidayImport.fromXlsx(ByteArrayInputStream(xlsx), "Männedorf")
        assertEquals(listOf(DateRange("2026-10-06", "2026-10-17", "Herbstferien")), res.ranges)
    }

    @Test fun xlsxWithDoctypeIsRefused() {
        val xlsx = zip(
            "xl/worksheets/sheet1.xml" to """<?xml version="1.0"?><!DOCTYPE x [<!ENTITY e SYSTEM "file:///etc/passwd">]><worksheet>&e;</worksheet>""",
        )
        val r = runCatching { HolidayImport.fromXlsx(ByteArrayInputStream(xlsx), "Männedorf") }
        assertTrue(r.isFailure)
        assertTrue(HolidayImport.containsDoctype("<!DocType".toByteArray()))
        assertFalse(HolidayImport.containsDoctype("<worksheet/>".toByteArray()))
    }

    @Test fun readsStoredEntriesWithDataDescriptor() {
        // ZipInputStream can't stream STORED entries that use a data descriptor; some exporters write those.
        val xlsx = java.util.Base64.getDecoder().decode(
            "UEsDBBQACAAAAAAAIQAAAAAAAAAAAAAAAAAYAAAAeGwvd29ya3NoZWV0cy9zaGVldDEueG1sPD94bWwgdmVyc2lvbj0iMS4wIj8+PHdvcmtzaGVldD48c2hlZXREYXRhPjxyb3c+PGMgcj0iQTEiIHQ9ImlubGluZVN0ciI+PGlzPjx0PkdlbWVpbmRlPC90PjwvaXM+PC9jPjxjIHI9IkIxIiB0PSJpbmxpbmVTdHIiPjxpcz48dD5TcG9ydGZlcmllbjwvdD48L2lzPjwvYz48L3Jvdz48cm93PjxjIHI9IkEyIiB0PSJpbmxpbmVTdHIiPjxpcz48dD5Nw6RubmVkb3JmPC90PjwvaXM+PC9jPjxjIHI9IkIyIiB0PSJpbmxpbmVTdHIiPjxpcz48dD4wOC4wMi4yMDI3IC0gMTkuMDIuMjAyNzwvdD48L2lzPjwvYz48L3Jvdz48L3NoZWV0RGF0YT48L3dvcmtzaGVldD5QSwcIjkbdjD0BAAA9AQAAUEsBAhQDFAAIAAAAAAAhAI5G3Yw9AQAAPQEAABgAAAAAAAAAAAAAAIABAAAAAHhsL3dvcmtzaGVldHMvc2hlZXQxLnhtbFBLBQYAAAAAAQABAEYAAACDAQAAAAA=",
        )
        val res = HolidayImport.fromXlsx(ByteArrayInputStream(xlsx), "Männedorf")
        assertEquals(listOf(DateRange("2027-02-08", "2027-02-19", "Sportferien")), res.ranges)
    }

    @Test fun nonXlsxFileFailsCleanly() {
        val r = runCatching { HolidayImport.fromXlsx(ByteArrayInputStream("not a zip".toByteArray()), "Männedorf") }
        assertTrue(r.isFailure)
    }

    @Test fun namesComeFromTheRowAboveVonBis() {
        val grid = listOf(
            listOf("Gemeinde", "Herbstferien", "", "Weihnachtsferien", ""),
            listOf("", "von", "bis", "von", "bis"),
            listOf("Männedorf", "05.10.2026", "16.10.2026", "21.12.2026", "01.01.2027"),
        )
        assertEquals(
            listOf(
                DateRange("2026-10-05", "2026-10-16", "Herbstferien"),
                DateRange("2026-12-21", "2027-01-01", "Weihnachtsferien"),
            ),
            HolidayImport.fromGrid(grid, "Männedorf").ranges,
        )
    }

    @Test fun findsXlsxLinksInTheCantonPage() {
        val html = """<a href="/content/dam/zhweb/x/schulferien_ganzer_kanton_2026_2027.xlsx">XLSX</a>
            <a href='https://www.zh.ch/content/dam/zhweb/x/Schulferien_2027_2028.xlsx?download=1'>b</a>
            <a href="/content/dam/other/budget.xlsx">no</a><a href="http://evil.example/schulferien.xlsx">no</a>"""
        assertEquals(
            listOf(
                "https://www.zh.ch/content/dam/zhweb/x/schulferien_ganzer_kanton_2026_2027.xlsx",
                "https://www.zh.ch/content/dam/zhweb/x/Schulferien_2027_2028.xlsx",
            ),
            HolidayImport.xlsxLinks(html, "https://www.zh.ch/de/bildung/bildungssystem/schulferien.html"),
        )
    }

    private fun zip(vararg files: Pair<String, String>): ByteArray {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { z ->
            for ((name, text) in files) {
                z.putNextEntry(ZipEntry(name))
                z.write(text.toByteArray())
                z.closeEntry()
            }
        }
        return out.toByteArray()
    }
}
