#!/usr/bin/env python3
"""Moves the DDK version that the documentation tells users to install, or checks it.

The version stands in the commands and the BOM snippet of both READMEs and the archetype READMEs, and on some
pages of the documentation site. It must be the last release, which `api.baseline.version` in the root pom names.

Usage: scripts/docs-version.py --check              fails when a place names another version than the baseline
       scripts/docs-version.py X.Y.Z                writes the version into this repository's files
       scripts/docs-version.py X.Y.Z --site DIR     writes it into the pages of a codesphere checkout as well

Prose that names a release, such as "1.3.2 is out", is not touched: it says something about that release.
"""

import re
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
FILES = [
    "README.md",
    "README.zh-CN.md",
    "ddk-archetypes/ddk-layer3-archetype/README.md",
    "ddk-archetypes/ddk-layer4-archetype/README.md",
]
SITE_FILES = [
    "docs/ddk/quickstart.md",
    "docs/ddk/architecture/3-layer.md",
    "docs/ddk/architecture/4-layer.md",
]
VERSION = r"\d+\.\d+\.\d+(?!-SNAPSHOT)\b"
# 每个模式的第一组是版本号之前的固定文字；快照示例（-SNAPSHOT）不算
PLACES = [
    re.compile(rf"(-DarchetypeVersion=)({VERSION})"),
    re.compile(rf"(<artifactId>ddk-dependencies</artifactId>\s*<version>)({VERSION})"),
    re.compile(rf"(/com/domaindrivenkit/ddk-core/)({VERSION})"),
    re.compile(rf"(\bddk-core-)({VERSION})(?=\.jar)"),
]


def baseline():
    pom = (ROOT / "pom.xml").read_text(encoding="utf-8")
    return re.search(r"<api\.baseline\.version>([^<]+)</api\.baseline\.version>", pom).group(1)


def check():
    expected = baseline()
    failed = False
    for name in FILES:
        text = (ROOT / name).read_text(encoding="utf-8")
        found = [(text.count("\n", 0, match.start(2)) + 1, match.group(2)) for place in PLACES for match in place.finditer(text)]
        if not found:
            print(f"FAIL {name}: no version found; the file or the patterns in this script changed")
            failed = True
        for line, version in sorted(found):
            if version != expected:
                print(f"FAIL {name}:{line}: names {version}, the last release is {expected}")
                failed = True
    if failed:
        print(f"Run scripts/docs-version.py {expected}", file=sys.stderr)
        return 1
    print(f"The documentation names {expected}, the last release")
    return 0


def write(version, root, names):
    for name in names:
        path = root / name
        text = path.read_text(encoding="utf-8")
        changed = 0
        for place in PLACES:
            text, count = place.subn(lambda match: match.group(1) + version, text)
            changed += count
        if not changed:
            raise SystemExit(f"{path}: no version found; the file or the patterns in this script changed")
        path.write_text(text, encoding="utf-8")
        print(f"{name}: {changed} places")


def main(arguments):
    if arguments == ["--check"]:
        return check()
    if len(arguments) not in (1, 3) or not re.fullmatch(VERSION, arguments[0]) or (len(arguments) == 3 and arguments[1] != "--site"):
        print(__doc__, file=sys.stderr)
        return 2
    write(arguments[0], ROOT, FILES)
    if len(arguments) == 3:
        write(arguments[0], Path(arguments[2]), SITE_FILES)
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
