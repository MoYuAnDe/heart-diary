import csv
import io
import json
import posixpath
import re
import sys
import xml.etree.ElementTree as ET
import zipfile

MAX_ROWS = 301
MAX_XML_BYTES = 4 * 1024 * 1024
SHEET = "http://schemas.openxmlformats.org/spreadsheetml/2006/main"
REL = "http://schemas.openxmlformats.org/officeDocument/2006/relationships"


def limited(rows):
    result = []
    for row in rows:
        if len(result) == MAX_ROWS:
            raise ValueError("row limit")
        result.append([value[:220] if isinstance(value, str) else None for value in row[:3]])
    return result


def xlsx(data):
    with zipfile.ZipFile(io.BytesIO(data)) as book:
        entries = book.infolist()
        names = set(book.namelist())
        if len(entries) > 128 or len(names) != len(entries) or sum(x.file_size for x in entries) > MAX_XML_BYTES:
            raise ValueError("archive limit")

        def xml(name):
            text = book.read(name).decode("utf-8-sig")
            if re.search(r"<!\s*(DOCTYPE|ENTITY)", text, re.IGNORECASE):
                raise ValueError("invalid xml")
            return ET.fromstring(text)

        sheet = xml("xl/workbook.xml").find(f".//{{{SHEET}}}sheet")
        reference = sheet.get(f"{{{REL}}}id")
        rels = xml("xl/_rels/workbook.xml.rels")
        rel = next(node for node in rels if node.get("Id") == reference)
        target = rel.get("Target")
        name = posixpath.normpath(target.lstrip("/") if target.startswith("/") else f"xl/{target}")
        if rel.get("TargetMode") == "External" or not re.fullmatch(r"xl/worksheets/[A-Za-z0-9_.-]+\.xml", name):
            raise ValueError("invalid worksheet")
        shared = []
        if "xl/sharedStrings.xml" in names:
            shared = [
                "".join(node.text or "" for node in item.iter(f"{{{SHEET}}}t"))[:220]
                for item in xml("xl/sharedStrings.xml")
            ]

        def value(cell):
            if cell.find(f"{{{SHEET}}}f") is not None:
                return None
            kind = cell.get("t")
            if kind == "inlineStr":
                return "".join(node.text or "" for node in cell.iter(f"{{{SHEET}}}t"))
            text = cell.findtext(f"{{{SHEET}}}v", "")
            if kind == "s":
                index = int(text)
                if index < 0 or index >= len(shared):
                    raise ValueError("invalid shared string")
                return shared[index]
            return text if kind in (None, "n", "b", "str") else None

        def rows():
            for row in xml(name).iter(f"{{{SHEET}}}row"):
                values = []
                for cell in row.findall(f"{{{SHEET}}}c"):
                    address = re.fullmatch(r"([A-Z]+)[1-9][0-9]*", cell.get("r", ""))
                    if not address:
                        raise ValueError("invalid cell address")
                    letter = address[1]
                    index = {"A": 0, "B": 1}.get(letter, 2)
                    while len(values) <= index:
                        values.append("")
                    values[index] = value(cell)
                yield values
        return limited(rows())


def main():
    data = sys.stdin.buffer.read(1024 * 1024 + 1)
    if not data or len(data) > 1024 * 1024:
        raise ValueError("file limit")
    if sys.argv[1] == "csv":
        rows = limited(csv.reader(io.StringIO(data.decode("utf-8-sig"), newline=""), strict=True))
    elif sys.argv[1] == "xlsx":
        rows = xlsx(data)
    else:
        raise ValueError("invalid format")
    print(json.dumps(rows, ensure_ascii=True))


try:
    main()
except (AttributeError, IndexError, KeyError, OSError, StopIteration, ValueError, csv.Error, ET.ParseError, zipfile.BadZipFile):
    sys.exit(2)
