"""School holidays of a municipality from the Canton of Zürich's "Schulferien" XLSX files.

A port of HolidayImport.kt and HolidayDownload.kt in the tablet app. The layout of the files
can change from year to year, so this looks for rows that name the municipality and takes every
date range in them: text like "06.10.2026 – 16.10.2026", or pairs of date cells.
"""

import io
import re
import xml.etree.ElementTree as ET
import zipfile
import zlib
from dataclasses import dataclass
from datetime import date, timedelta
from urllib.parse import urljoin

import httpx

from morningserver.routine import DateRange

PAGE = "https://www.zh.ch/de/bildung/bildungssystem/schulferien.html"
FILES = (
    "https://www.zh.ch/content/dam/zhweb/bilder-dokumente/themen/bildung/bildungssystem/"
    "schulferien/volksschulen/"
)
MAX_BYTES = 20 * 1024 * 1024
MAX_CELLS = 2_000_000

Grid = list[list[str]]


class HolidayError(Exception):
    """The file or the site can't be used; the message is for the log."""


@dataclass(frozen=True)
class Found:
    ranges: list[DateRange]
    files: int


GENERIC_HEADERS = frozenset(
    {"von", "bis", "ab", "beginn", "ende", "anfang", "start", "datum", "from", "to", "end"}
    | {"date", "gemeinde", "schulgemeinde", "municipality", "-", "–"}
)
_TO = r"(?:-|–|—|bis)"
_DMY_RANGE = re.compile(
    rf"(\d{{1,2}})\.\s?(\d{{1,2}})\.\s?(\d{{2,4}})?\s*{_TO}\s*(\d{{1,2}})\.\s?(\d{{1,2}})\.\s?(\d{{2,4}})"
)
_ISO_RANGE = re.compile(rf"(\d{{4}})-(\d\d)-(\d\d)\s*(?:{_TO}|\s)\s*(\d{{4}})-(\d\d)-(\d\d)")
_DMY = re.compile(r"\s*(\d{1,2})\.(\d{1,2})\.(\d{4})\s*")


def unique(ranges: list[DateRange]) -> list[DateRange]:
    """Sorted, and without a second range for the same days (the first one wins)."""
    seen = {(r.from_, r.to): r for r in reversed(ranges)}
    return sorted(seen.values(), key=lambda r: (r.from_, r.to))


def _date(y: int, m: int, d: int) -> date | None:
    try:
        return date(y, m, d)
    except ValueError:
        return None


def _range(a: date | None, b: date | None) -> list[DateRange]:
    return [DateRange(from_=a, to=b)] if a and b and a <= b else []


def parse_ranges(text: str) -> list[DateRange]:
    out: list[DateRange] = []
    for m in _DMY_RANGE.finditer(text):
        d1, m1, y1, d2, m2, y2 = m.groups()
        end = int(y2) + (2000 if int(y2) < 100 else 0)
        if y1:
            begin = int(y1) + (2000 if int(y1) < 100 else 0)
        else:
            begin = end - 1 if int(m1) > int(m2) else end
        out += _range(_date(begin, int(m1), int(d1)), _date(end, int(m2), int(d2)))
    for m in _ISO_RANGE.finditer(text):
        a = [int(g) for g in m.groups()]
        out += _range(_date(*a[:3]), _date(*a[3:]))
    return out


def _single(cell: str) -> date | None:
    if m := _DMY.fullmatch(cell):
        return _date(int(m[3]), int(m[2]), int(m[1]))
    try:
        serial = float(cell)
    except ValueError:
        return None
    # Excel counts days since 1899-12-30. Only plausible school years.
    return date(1899, 12, 30) + timedelta(days=int(serial)) if 43000 <= serial <= 60000 else None


def _row_ranges(row: list[str]) -> list[tuple[int, DateRange]]:
    out: list[tuple[int, DateRange]] = []
    pending: tuple[int, date] | None = None
    for col, cell in enumerate(row):
        if ranges := parse_ranges(cell):
            out += [(col, r) for r in ranges]
            pending = None
        elif day := _single(cell):
            if pending and pending[1] <= day < pending[1] + timedelta(days=120):
                out.append((pending[0], DateRange(from_=pending[1], to=day)))
                pending = None
            else:
                pending = (col, day)
    return out


def _normalize(text: str) -> str:
    for a, b in ("ä", "a"), ("ö", "o"), ("ü", "u"), ("ae", "a"), ("oe", "o"), ("ue", "u"):
        text = text.lower().replace(a, b)
    return text.strip()


def _header(headers: Grid, col: int) -> str:
    """The nearest header text of a column: the column itself, then a merged cell to its left."""
    for h in headers:
        for c in (col, col - 1):
            text = h[c].strip() if 0 <= c < len(h) else ""
            if text and text.lower().strip(":.") not in GENERIC_HEADERS and not parse_ranges(text):
                return text[:200]
    return ""


def from_grid(grid: Grid, municipality: str) -> list[DateRange]:
    needle = _normalize(municipality)
    if not needle:
        return []
    headers: Grid = []
    out: list[DateRange] = []
    for row in grid:
        ranges = _row_ranges(row)
        if not ranges:
            if sum(bool(c.strip()) for c in row) >= 2:
                headers = [row, *headers][:3]
        elif any(needle in _normalize(c) for c in row):
            out += [r.model_copy(update={"name": _header(headers, col)}) for col, r in ranges]
    return unique(out)


def from_xlsx(data: bytes, municipality: str) -> list[DateRange]:
    return from_grid(read_xlsx(data), municipality)


def read_xlsx(data: bytes) -> Grid:
    try:
        with zipfile.ZipFile(io.BytesIO(data)) as z:
            files: dict[str, ET.Element] = {}
            left = MAX_BYTES
            for info in z.infolist():
                name = info.filename
                if name != "xl/sharedStrings.xml" and not name.startswith("xl/worksheets/sheet"):
                    continue
                with z.open(info) as f:
                    raw = f.read(left + 1)
                left -= len(raw)
                if left < 0:
                    raise HolidayError("XLSX too large")
                # Spreadsheets never need a DOCTYPE; without one there are no entity tricks.
                # UTF-8 only, so that the check can't be passed by in another encoding.
                if b"<!doctype" in raw.lower() or b"\0" in raw:
                    raise HolidayError("XLSX with a DOCTYPE or an unusual encoding")
                raw.decode("utf-8")
                files[name] = ET.fromstring(raw)  # noqa: S314 - no DOCTYPE, see above
    except (zipfile.BadZipFile, ET.ParseError, UnicodeDecodeError, zlib.error, OSError) as e:
        raise HolidayError(f"not a readable XLSX: {e}") from e
    except (NotImplementedError, RuntimeError, EOFError) as e:
        raise HolidayError(f"XLSX packed in an unknown way: {e}") from e
    sheets = sorted(n for n in files if n.startswith("xl/worksheets/"))
    if not sheets:
        raise HolidayError("not an Excel file")
    strings: list[str] = []
    if "xl/sharedStrings.xml" in files:
        for si in _all(files["xl/sharedStrings.xml"], "si"):
            strings.append("".join(t.text or "" for t in _all(si, "t")))
    grid = [_cells(row, strings) for name in sheets for row in _all(files[name], "row")]
    if sum(map(len, grid)) > MAX_CELLS:
        raise HolidayError("XLSX too large")
    return grid


def _all(root: ET.Element, tag: str) -> list[ET.Element]:
    return [e for e in root.iter() if e.tag.rpartition("}")[2] == tag]


def _cells(row: ET.Element, strings: list[str]) -> list[str]:
    out: list[str] = []
    for c in _all(row, "c"):
        col = _column(c.get("r", "")) if c.get("r") else len(out)
        if col >= 16384:
            raise HolidayError("cell outside the sheet")
        kind = "t" if c.get("t") == "inlineStr" else "v"
        text = next((e.text or "" for e in _all(c, kind)), "")
        if c.get("t") == "s":
            text = strings[int(text)] if text.isdecimal() and int(text) < len(strings) else ""
        out += [""] * (col + 1 - len(out))
        out[col] = text
    return out


def _column(ref: str) -> int:
    n = 0
    for ch in re.match(r"[A-Za-z]*", ref[:8])[0]:  # type: ignore[index]
        n = n * 26 + ord(ch.upper()) - 64
    return max(0, n - 1)


# ---- Download --------------------------------------------------------------------------------


def xlsx_links(html: str) -> list[str]:
    links = re.findall(r"""href\s*=\s*["']([^"']+?\.xlsx)(?:[?#][^"']*)?["']""", html, re.I)
    full = [urljoin(PAGE, x.replace("&amp;", "&")) for x in links if "schulferien" in x.lower()]
    # Only the canton's own site: the server must not fetch whatever a page points to.
    return list(dict.fromkeys(u for u in full if u.startswith("https://www.zh.ch/")))


def guessed_links(today: date) -> list[str]:
    """The names used so far, for the current and the next school year (August to July)."""
    start = today.year if today.month >= 8 else today.year - 1
    years = (start, start + 1)
    return [f"{FILES}schulferien_ganzer_kanton_{y}_{y + 1}.xlsx" for y in years]


def _get(http: httpx.Client, url: str) -> bytes | None:
    with http.stream("GET", url) as r:
        if r.status_code == 404:
            return None
        r.raise_for_status()
        data = bytearray()
        for chunk in r.iter_bytes():
            data += chunk
            if len(data) > MAX_BYTES:
                raise HolidayError("file from zh.ch is too large")
    return bytes(data)


def download(municipality: str, today: date, transport: httpx.BaseTransport | None = None) -> Found:
    headers = {"User-Agent": "MorningRoutine (school holiday import)"}
    error: Exception | None = None
    ranges: list[DateRange] = []
    files = 0
    with httpx.Client(transport=transport, timeout=30, headers=headers) as http:
        try:
            page = (_get(http, PAGE) or b"").decode("utf-8", "replace")
        except (httpx.HTTPError, HolidayError):
            page = ""  # the usual file names may still work
        for url in dict.fromkeys(xlsx_links(page) + guessed_links(today)):
            try:
                data = _get(http, url)
                if data is None:
                    continue
                ranges += from_xlsx(data, municipality)
                files += 1
            except (httpx.HTTPError, HolidayError) as e:
                error = e
    if not files:
        raise HolidayError(f"no holiday file from zh.ch: {error}")
    return Found(unique(ranges), files)
