"""The same cases as HolidayImportTest.kt in the tablet app."""

import io
import zipfile
from datetime import date

import httpx
import pytest

from morningserver.holidays import (
    PAGE,
    HolidayError,
    download,
    from_grid,
    from_xlsx,
    parse_ranges,
    xlsx_links,
)
from morningserver.routine import DateRange

SHEET = "xl/worksheets/sheet1.xml"


def _zip(**files: str) -> bytes:
    out = io.BytesIO()
    with zipfile.ZipFile(out, "w", zipfile.ZIP_DEFLATED) as z:
        for name, text in files.items():
            z.writestr(name.replace("__", "/") + ".xml", text)
    return out.getvalue()


def _sheet(*rows: list[str]) -> bytes:
    def cell(text: str) -> str:
        return f'<c t="inlineStr"><is><t>{text}</t></is></c>'

    body = "".join(f"<row>{''.join(map(cell, r))}</row>" for r in rows)
    ns = 'xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main"'
    return _zip(xl__worksheets__sheet1=f"<worksheet {ns}><sheetData>{body}</sheetData></worksheet>")


def _plain(ranges: list[DateRange]) -> list[tuple[str, str, str]]:
    return [(str(r.from_), str(r.to), r.name) for r in ranges]


@pytest.mark.parametrize(
    ("text", "begin", "end"),
    [
        ("Herbstferien 06.10.2026 – 16.10.2026", "2026-10-06", "2026-10-16"),
        ("8.2.–19.2.2027", "2027-02-08", "2027-02-19"),
        ("2027-04-19 2027-04-30", "2027-04-19", "2027-04-30"),
        ("21.12. - 1.1.2027", "2026-12-21", "2027-01-01"),
    ],
)
def test_text(text: str, begin: str, end: str) -> None:
    assert _plain(parse_ranges(text)) == [(begin, end, "")]


def test_backwards_or_impossible_is_ignored() -> None:
    assert parse_ranges("16.10.2026 - 06.10.2026") == []
    assert parse_ranges("31.02.2026 - 06.10.2026") == []


def test_grid_with_names_above_von_bis() -> None:
    grid = [
        ["Gemeinde", "Herbstferien", "", "Weihnachtsferien", ""],
        ["", "von", "bis", "von", "bis"],
        ["Küsnacht", "05.10.2026", "16.10.2026", "21.12.2026", "01.01.2027"],
        ["Maennedorf", "46301", "46312", "22.12.2026", "02.01.2027"],
    ]
    assert _plain(from_grid(grid, "Männedorf")) == [
        ("2026-10-06", "2026-10-17", "Herbstferien"),
        ("2026-12-22", "2027-01-02", "Weihnachtsferien"),
    ]
    assert from_grid(grid, "") == []


def test_xlsx_with_shared_strings_and_namespace() -> None:
    ns = 'xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main"'
    data = _zip(
        xl__sharedStrings=f"<sst {ns}><si><t>Männedorf</t></si><si><r><t>Herbst</t></r>"
        "<r><t>ferien</t></r></si></sst>",
        xl__worksheets__sheet1=f"""<worksheet {ns}><sheetData>
<row><c r="A1" t="inlineStr"><is><t>Gemeinde</t></is></c><c r="C1" t="s"><v>1</v></c></row>
<row><c r="A2" t="s"><v>0</v></c><c r="C2"><v>46301</v></c><c r="D2"><v>46312</v></c></row>
          </sheetData></worksheet>""",
    )
    assert _plain(from_xlsx(data, "Männedorf")) == [("2026-10-06", "2026-10-17", "Herbstferien")]


@pytest.mark.parametrize(
    "data",
    [
        b"not a zip",
        _zip(other="<x/>"),
        _zip(xl__worksheets__sheet1='<!DOCTYPE x [<!ENTITY e "a">]><worksheet>&e;</worksheet>'),
        _zip(xl__worksheets__sheet1="<worksheet>"),
        _zip(xl__worksheets__sheet1='<worksheet><row><c r="ZZZZZZ1"/></row></worksheet>'),
    ],
)
def test_bad_files(data: bytes) -> None:
    with pytest.raises(HolidayError):
        from_xlsx(data, "Männedorf")


def test_links_only_to_the_canton() -> None:
    html = """<a href="/content/dam/x/schulferien_2026_2027.xlsx">a</a>
      <a href='https://www.zh.ch/x/Schulferien_2027_2028.xlsx?download=1'>b</a>
      <a href="/content/budget.xlsx">c</a><a href="https://example.org/schulferien.xlsx">d</a>
      <a href="http://www.zh.ch/schulferien.xlsx">e</a>"""
    assert xlsx_links(html) == [
        "https://www.zh.ch/content/dam/x/schulferien_2026_2027.xlsx",
        "https://www.zh.ch/x/Schulferien_2027_2028.xlsx",
    ]


def test_download() -> None:
    sheet = _sheet(["Gemeinde", "Sportferien"], ["Männedorf", "08.02.2027 - 19.02.2027"])

    def answer(request: httpx.Request) -> httpx.Response:
        if str(request.url) == PAGE:
            return httpx.Response(200, text='<a href="/x/schulferien_a.xlsx">x</a>')
        if request.url.path == "/x/schulferien_a.xlsx":
            return httpx.Response(200, content=sheet)
        return httpx.Response(404)

    found = download("Männedorf", date(2027, 1, 10), httpx.MockTransport(answer))
    assert found.files == 1
    assert _plain(found.ranges) == [("2027-02-08", "2027-02-19", "Sportferien")]
    with pytest.raises(HolidayError):
        download("X", date(2027, 1, 10), httpx.MockTransport(lambda _: httpx.Response(503)))
