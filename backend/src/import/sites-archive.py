"""Validate Sites schema 14 volumes; only materialize recognized payloads."""
import hashlib
from datetime import datetime
import json
import re
import sys
import zipfile
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parents[1] / "backup"))
from archive import LIMIT, COUNT_LIMIT, checked_members, budget, write_member

MAX_JSON = 64 * 1024**2
FILENAME = re.compile(r"heart-diary-(?:data|files-[0-9]{4})\.zip")
KEY = re.compile(r"[A-Za-z0-9_-][A-Za-z0-9_.-]{0,199}")
CATEGORIES = {"album/images","album/thumbnails","diary/images","diary/thumbnails","avatars",
              "stickers/images","stickers/thumbnails","other"}
SHA = re.compile(r"[a-f0-9]{64}")
RESERVED = re.compile(r"(?i)(?:CON|PRN|AUX|NUL|COM[1-9]|LPT[1-9])(?:\..*)?$")


def require(ok, code="SITES_ARCHIVE_INVALID"):
    if not ok:
        raise ValueError(code)


def unique_object(pairs):
    obj = {}
    for name, value in pairs:
        require(name not in obj)
        obj[name] = value
    return obj


def metadata(archive, item, cap=MAX_JSON):
    require(item.file_size <= cap)
    return json.loads(archive.read(item), object_pairs_hook=unique_object)


def digest(archive, item):
    h = hashlib.sha256()
    with archive.open(item) as f:
        while chunk := f.read(1024**2):
            h.update(chunk)
    return h.hexdigest()


def load(source, output):
    manifest_file = source / "manifest.json"
    require(manifest_file.is_file() and not manifest_file.is_symlink(), "SITES_MANIFEST_REQUIRED")
    require(manifest_file.stat().st_size <= MAX_JSON)
    manifest_bytes = manifest_file.read_bytes()
    m = json.loads(manifest_bytes, object_pairs_hook=unique_object)
    require(m.get("format") == "heart-diary-backup" and m.get("formatVersion") == 1 and
            m.get("schemaVersion") == 14 and m.get("complete") is True, "SITES_FORMAT_UNSUPPORTED")
    require(isinstance(m.get("backupId"), str) and KEY.fullmatch(m["backupId"]))
    require(m.get("timezone") == "Asia/Shanghai" and isinstance(m.get("databaseSnapshotAt"), str) and
            SHA.fullmatch(m.get("dataSha256", "")))
    try:
        snapshot = datetime.fromisoformat(m["databaseSnapshotAt"].replace("Z", "+00:00"))
        require(snapshot.tzinfo is not None, "SITES_SNAPSHOT_INVALID")
    except ValueError:
        raise ValueError("SITES_SNAPSHOT_INVALID")
    require(isinstance(m.get("files"), list) and len(m["files"]) <= COUNT_LIMIT)
    files, paths = {}, set()
    for f in m["files"]:
        key, path, size = f["fileKey"], f["backupPath"], f["size"]
        category = f["category"]
        require(len(key)<=350 and 1<=len(key.split("/"))<=3 and all(
                KEY.fullmatch(p) and not p.endswith(".") and not RESERVED.fullmatch(p) for p in key.split("/")) and
                category in CATEGORIES and path == f"files/{category}/{key}" and
                key not in files and path.casefold() not in paths and
                type(size) is int and 0 < size <= 128 * 1024**2 and SHA.fullmatch(f["sha256"]))
        files[key] = f
        paths.add(path.casefold())
    bytes_total = sum(f["size"] for f in files.values())
    require(bytes_total == m.get("totalBytes") and bytes_total <= LIMIT)
    parts = m["parts"]
    require(isinstance(parts, list) and 1 <= len(parts) <= 200)
    claimed, missing = [], []
    for index, part in enumerate(parts):
        name = part["name"]
        expected = "heart-diary-data.zip" if index == 0 else f"heart-diary-files-{index:04}.zip"
        require(part["index"] == index and name == expected and FILENAME.fullmatch(name) and
                isinstance(part["files"], list) and all(key in files for key in part["files"]))
        require(part["bytes"] == sum(files[key]["size"] for key in part["files"]) and
                (index != 0 or not part["files"]))
        claimed += part["files"]
        p = source / name
        if not p.is_file() or p.is_symlink():
            missing.append(name)
    require(len(claimed) == len(files) and set(claimed) == set(files))
    if missing:
        return {"missingParts": missing, "missingMedia":[key for part in parts if part["name"] in missing for key in part["files"]]}
    if output:
        budget(output.parent, bytes_total + MAX_JSON)
        output.mkdir(mode=0o700)
    for index, part in enumerate(parts):
        p = source / part["name"]
        require(p.stat().st_size <= LIMIT)
        expected = {"data.json": {"sha256": m["dataSha256"]}} if index == 0 else {
            files[key]["backupPath"]:files[key] for key in part["files"]}
        with zipfile.ZipFile(p) as z:
            items = {item.filename:item for item in checked_members(z)}
            require(set(items) == {"checksums.json", "volume.json"} | set(expected))
            v = metadata(z,items["volume.json"],8192)
            require(all(v.get(key) == value for key,value in {
                "format":m["format"],"formatVersion":1,"backupId":m["backupId"],"index":index,"name":part["name"]}.items()))
            checksums = metadata(z,items["checksums.json"])
            require(set(checksums) == set(expected))
            for name, meta in expected.items():
                item = items[name]
                require(not item.is_dir() and item.file_size == checksums[name]["size"] and
                        item.file_size == meta.get("size",item.file_size) and
                        checksums[name]["sha256"] == meta["sha256"] == digest(z,item), "SITES_FILE_INTEGRITY_FAILURE")
                if name == "data.json":
                    data = metadata(z,item)
                if output:
                    write_member(z,item,output/name)
    entries = data["diary"]["payload"]["entries"]
    require(isinstance(entries,list) and len(entries) <= COUNT_LIMIT and len(entries) == m["counts"]["entries"])
    if output:
        (output/"manifest.json").write_bytes(manifest_bytes)
    return {"files":len(files),"bytes":bytes_total,"volumes":len(parts),"entries":len(entries),
            "counts":m["counts"],"format":1,"schema":14,"snapshotAt":m["databaseSnapshotAt"],"backupId":m["backupId"],
            "fingerprint":hashlib.sha256(manifest_bytes).hexdigest()}


if __name__ == "__main__":
    try:
        print(json.dumps({"ok":True,"inventory":load(Path(sys.argv[1]),Path(sys.argv[2]) if len(sys.argv)>2 else None)}))
    except (OSError, RuntimeError, TypeError, KeyError, ValueError, zipfile.BadZipFile, NotImplementedError) as error:
        code = str(error)
        if not re.fullmatch(r"SITES_[A-Z_]+",code):
            code = "BACKUP_SPACE_REQUIRED" if code=="SPACE" or getattr(error,"errno",None)==28 else "SITES_ARCHIVE_INVALID"
        print(json.dumps({"ok":False,"code":code}))
        sys.exit(2)
