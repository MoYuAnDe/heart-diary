#!/usr/bin/env python3
"""Compile the production inline repositories against synthetic host ports, without Gradle."""
import argparse
import hashlib
import json
import os
from pathlib import Path
import subprocess
import tempfile


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--gradle-lib", type=Path, required=True, help="Gradle 8.12 lib directory (compiler/runtime jars only)")
    parser.add_argument("--java", default="java")
    parser.add_argument("--out", type=Path)
    args = parser.parse_args()
    repo = Path(__file__).resolve().parents[2]
    out = args.out or Path(tempfile.mkdtemp(prefix="heartdiary-inline-comments-"))
    out.mkdir(parents=True, exist_ok=True)
    source = repo / "android/app/src/main/java/cn/heartdiary/m1/lab/data"
    sources = [source / name for name in (
        "CommentsRepository.kt", "PrivateReads.kt", "HomeReadContext.kt", "ReadingEntryAccess.kt",
        "EntryFavoritesRepository.kt", "StoryReading.kt", "DraftLocalDeletion.kt",
    )]
    sources += [repo / "android/host-tests/read-visibility/Json.kt"]
    sources += sorted((repo / "android/host-tests/inline-comments").glob("*.kt"))
    libraries = [args.gradle_lib / name for name in (
        "kotlin-stdlib-2.0.21.jar", "groovy-3.0.22.jar", "groovy-json-3.0.22.jar",
        "kotlinx-coroutines-core-jvm-1.6.4.jar",
    )]
    for path in sources + libraries:
        if not path.is_file():
            raise SystemExit(f"Required host input is missing: {path}")
    classpath = os.pathsep.join(map(str, libraries))
    manifest = {
        "sources": {str(path.relative_to(repo)): hashlib.sha256(path.read_bytes()).hexdigest() for path in sources},
        "ports": "Synthetic in-memory API and draft storage; no network, Room, credentials, or real diary data.",
        "steps": [],
    }
    commands = [
        ("compile", [args.java, "-Xmx768m", "-cp", str(args.gradle_lib / "*"),
                     "org.jetbrains.kotlin.cli.jvm.K2JVMCompiler", "-no-stdlib", "-no-reflect",
                     "-classpath", classpath, "-d", str(out / "classes"), *map(str, sources)]),
        ("tests", [args.java, "-cp", str(out / "classes") + os.pathsep + classpath,
                   "cn.heartdiary.m1.lab.data.InlineCommentsTestKt"]),
    ]
    for name, command in commands:
        result = subprocess.run(command, cwd=repo, capture_output=True, text=True)
        log = out / f"{name}.log"
        log.write_text(result.stdout + result.stderr, encoding="utf-8")
        manifest["steps"].append({"step": name, "code": result.returncode, "log": str(log)})
        (out / "manifest.json").write_text(json.dumps(manifest, indent=2) + "\n", encoding="utf-8")
        print(f"{name}: exit {result.returncode}; {log}")
        if name == "tests" or result.returncode:
            print(log.read_text(encoding="utf-8"))
        if result.returncode:
            raise SystemExit(result.returncode)
    changed = [name for name, sha in manifest["sources"].items()
               if hashlib.sha256((repo / name).read_bytes()).hexdigest() != sha]
    if changed:
        raise SystemExit("Sources changed during the host run: " + ", ".join(changed))


if __name__ == "__main__":
    main()
