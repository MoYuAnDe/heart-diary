"""Bounded ZIP transport. Files always go into a fresh private job directory."""
import os
import re
import shutil
import stat
import sys
import zipfile
from pathlib import Path

LIMIT = 8 * 1024**3
FILE_LIMIT = 1024**3
COUNT_LIMIT = 25000
BUSINESS = re.compile(
    r"(?:manifest\.json|COMPLETE|business\.sqlite|"
    r"media/originals/[A-Za-z0-9_-]{1,80}/[a-f0-9]{64}|"
    r"media/variants/[A-Za-z0-9_-]{1,80}/(?:preview|thumb)\.(?:png|webp))"
)


def budget(directory, needed):
    if needed + 32 * 1024**2 > shutil.disk_usage(directory).free:
        raise ValueError("SPACE")


def checked_members(archive):
    items = archive.infolist()
    if len(items) > COUNT_LIMIT:
        raise ValueError("COUNT")
    seen = set()
    for item in items:
        name = item.orig_filename
        mode = stat.S_IFMT(item.external_attr >> 16)
        if (name != item.filename or name.casefold() in seen or mode not in
                (0, stat.S_IFREG, stat.S_IFDIR) or
                (mode == stat.S_IFDIR and not item.is_dir()) or
                (mode == stat.S_IFREG and item.is_dir()) or item.flag_bits & 1 or
                item.compress_type not in (zipfile.ZIP_STORED, zipfile.ZIP_DEFLATED) or
                item.file_size > FILE_LIMIT or
                item.file_size > max(1, item.compress_size) * 250):
            raise ValueError("MEMBER")
        seen.add(name.casefold())
    if sum(item.file_size for item in items) > LIMIT:
        raise ValueError("SIZE")
    return items


def write_member(archive, item, destination):
    destination.parent.mkdir(parents=True, exist_ok=True, mode=0o700)
    with archive.open(item) as source, destination.open("xb") as target:
        left = item.file_size
        while chunk := source.read(1024**2):
            left -= len(chunk)
            if left < 0:
                raise ValueError("SIZE")
            target.write(chunk)
        if left:
            raise ValueError("SIZE")


def extract_business(source, output):
    with zipfile.ZipFile(source) as archive:
        items = checked_members(archive)
        if not all(BUSINESS.fullmatch(i.filename) and not i.is_dir() for i in items):
            raise ValueError("PATH")
        if not {"manifest.json", "business.sqlite", "COMPLETE"} <= {i.filename for i in items}:
            raise ValueError("MISSING")
        budget(output.parent, sum(i.file_size for i in items))
        output.mkdir(mode=0o700)
        for item in items:
            write_member(archive, item, output / item.filename)


def pack_business(source, output):
    files = []
    for file in source.rglob("*"):
        if file.is_symlink() or (not file.is_dir() and not file.is_file()):
            raise ValueError("TYPE")
        if file.is_file():
            relative = file.relative_to(source).as_posix()
            if not BUSINESS.fullmatch(relative) or file.stat().st_nlink != 1:
                raise ValueError("PATH")
            files.append((file, relative, file.stat().st_size))
    size = sum(n for _, _, n in files)
    if len(files) > COUNT_LIMIT or size > LIMIT or any(n > FILE_LIMIT for _, _, n in files):
        raise ValueError("SIZE")
    budget(output.parent, size * 2)
    with zipfile.ZipFile(output, "x", compression=zipfile.ZIP_STORED) as archive:
        for file, relative, _ in sorted(files):
            archive.write(file, relative)


if __name__ == "__main__":
    try:
        action, source, output = sys.argv[1:]
        {"pack": pack_business, "extract": extract_business}[action](Path(source), Path(output))
    except (OSError, RuntimeError, ValueError, zipfile.BadZipFile, NotImplementedError) as error:
        sys.exit(3 if str(error) == "SPACE" or getattr(error, "errno", None) == 28 else 2)
