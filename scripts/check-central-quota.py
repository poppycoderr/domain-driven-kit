#!/usr/bin/env python3
"""Checks, before a release is tagged, that Maven Central will still accept it this month.

Maven Central limits how many files and releases an organization publishes per calendar month, and refuses
to publish a release that goes over. By then the tag and the GitHub Release are already public. This counts
what the namespace published this month from the listings of the public repository, adds the next release,
and fails when the sum is over a limit.

The next release is estimated from the newest one: every jar and POM, each with a signature and the two
checksums that the central profile generates.

Usage: scripts/check-central-quota.py [--month YYYY-MM] [--file-limit N] [--release-limit N]

Sonatype may change the limits; the Usage Center (https://central.sonatype.com/publishing/usage) shows the
ones in force. MAVEN_REPOSITORY overrides the repository.
"""

import argparse
import datetime
import os
import re
import sys
import urllib.request
from concurrent.futures import ThreadPoolExecutor

MAVEN_REPOSITORY = os.environ.get("MAVEN_REPOSITORY", "https://repo.maven.apache.org/maven2")
GROUP_PATH = "com/domaindrivenkit"
ENTRY = re.compile(r'<a href="([^"/]+/?)"[^>]*>[^<]*</a>\s+(\d{4}-\d{2}-\d{2} \d{2}:\d{2}|-)')
DERIVED = (".asc", ".md5", ".sha1", ".sha256", ".sha512")
# 每个 jar 和 pom 之外还有 .asc、.md5、.sha1，与 central profile 的 checksums=required 一致
FILES_PER_ARTIFACT = 4


def listing(path):
    request = urllib.request.Request(f"{MAVEN_REPOSITORY}/{path}/", headers={"User-Agent": "ddk-release-check"})
    with urllib.request.urlopen(request, timeout=60) as response:
        entries = ENTRY.findall(response.read().decode())
    if not entries:
        raise ValueError(f"no entries in the listing of {path}; its format may have changed")
    return entries


def main():
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    parser.add_argument("--month", default=datetime.datetime.now(datetime.timezone.utc).strftime("%Y-%m"))
    parser.add_argument("--file-limit", type=int, default=1167)
    parser.add_argument("--release-limit", type=int, default=7)
    options = parser.parse_args()

    modules = [name.rstrip("/") for name, _ in listing(GROUP_PATH) if name.endswith("/")]
    with ThreadPoolExecutor(max_workers=8) as pool:
        versions = [
            (module, name.rstrip("/"), date)
            for module, entries in zip(modules, pool.map(lambda module: listing(f"{GROUP_PATH}/{module}"), modules))
            for name, date in entries
            if name.endswith("/")
        ]
        newest = max(versions, key=lambda version: version[2])[1]
        wanted = [(module, version, date) for module, version, date in versions
                  if date.startswith(options.month) or version == newest]
        files = list(pool.map(lambda entry: [name for name, _ in listing(f"{GROUP_PATH}/{entry[0]}/{entry[1]}")], wanted))

    published = {}
    artifacts = 0
    for (_, version, date), names in zip(wanted, files):
        if date.startswith(options.month):
            published[version] = published.get(version, 0) + len(names)
        if version == newest:
            artifacts += sum(1 for name in names if not name.endswith(DERIVED))

    for version, count in published.items():
        print(f"{version}: {count} files")
    failed = False
    for what, used, added, limit in (
        ("files", sum(published.values()), artifacts * FILES_PER_ARTIFACT, options.file_limit),
        ("releases", len(published), 1, options.release_limit),
    ):
        over = used + added > limit
        failed = failed or over
        print(f"{'FAIL' if over else 'ok  '} {what} in {options.month}: {used} published + {added} for the next release"
              f" = {used + added}, limit {limit}")
    if failed:
        print("Do not tag the release: wait for the next month, or ask central-support@sonatype.com for a higher limit"
              " first", file=sys.stderr)
    return 1 if failed else 0


if __name__ == "__main__":
    sys.exit(main())
