#!/usr/bin/env python3
"""Asks the public vulnerability database osv.dev about every JVM library Pətək ships.

    python3 scripts/check-dependencies.py            exit 1 when a shipped library has a known vulnerability,
                                                     exit 2 when it could not be found out
    python3 scripts/check-dependencies.py --selftest checks this script against a library known to have one

Run when gradle/libs.versions.toml changed and before each release (docs/CODE_REVIEW.md). Only names and versions of
public libraries are sent. The bundled Java runtime and the browser driver's own Node are not looked at. A finding that does not apply goes into ACCEPTED with its reason.
"""
from __future__ import annotations

import http.client
import json
import re
import subprocess
import sys
import urllib.request
from pathlib import Path

ACCEPTED: dict[str, str] = {}
ROOT = Path(__file__).resolve().parent.parent
MODULE = r"([\w.-]+):([\w.-]+)"
# `group:name:1`, `group:name -> 1`, `group:name:{strictly 1} -> 2`, `group:name:1 -> other:name:2`
LINE = re.compile(rf"--- {MODULE}(?::(\{{[^}}]*\}}|[^\s:]+))?(?: -> (?:{MODULE}:)?([^\s:]+))?(?: \([*c]\))?$")


class Unknown(Exception):
    """The question could not be answered, which is not the same as no vulnerability."""


def read(listing: str) -> set[tuple[str, str]]:
    found = set()
    for line in listing.splitlines():
        if "--- " not in line or "--- project " in line:
            continue
        match = LINE.search(line.rstrip())
        version = match and (match[6] or match[3])
        if not version or version.startswith("{"):
            raise Unknown(f"Gradle's line is not understood: {line}")
        found.add((f"{match[4] or match[1]}:{match[5] or match[2]}", version))
    return found


def shipped() -> set[tuple[str, str]]:
    command = [str(ROOT / "gradlew"), "-q", ":app:dependencies", "--configuration", "runtimeClasspath", "--console=plain"]
    done = subprocess.run(command, cwd=ROOT, capture_output=True, text=True)
    if done.returncode:
        raise Unknown(f"Gradle could not list the libraries:\n{done.stderr}")
    return read(done.stdout)


def ask(url: str, body: dict | None = None) -> dict:
    data = json.dumps(body).encode() if body is not None else None
    request = urllib.request.Request(url, data, {"Content-Type": "application/json"})
    with urllib.request.urlopen(request, timeout=30) as answer:
        return json.load(answer)


def vulnerable(libraries: list[tuple[str, str]]) -> list[tuple[str, str, str]]:
    queries = [{"package": {"ecosystem": "Maven", "name": name}, "version": version} for name, version in libraries]
    results = ask("https://api.osv.dev/v1/querybatch", {"queries": queries})["results"]
    if len(results) != len(libraries):
        raise Unknown("osv.dev did not answer for every library")
    if any("next_page_token" in result for result in results):
        raise Unknown("osv.dev answered only in part")
    return [(*library, hit["id"]) for library, result in zip(libraries, results) for hit in result.get("vulns", [])]


def main() -> int:
    if "--selftest" in sys.argv:
        lines = "+--- a:b:1.0\n|    \\--- c:d -> 2.0 (*)\n+--- e:f:{strictly 1} -> 3.0 (c)\n+--- g:h:1 -> i:j:4.0\n+--- project :app"
        if read(lines) != {("a:b", "1.0"), ("c:d", "2.0"), ("e:f", "3.0"), ("i:j", "4.0")}:
            print("selftest: FAILED, Gradle's list is read wrongly:", read(lines))
            return 1
        hits = vulnerable([("org.postgresql:postgresql", "42.7.1")])
        print("selftest:", "ok" if hits else "FAILED, a known vulnerability was not reported")
        return 0 if hits else 1
    libraries = sorted(shipped())
    if len(libraries) < 20:
        raise Unknown(f"only {len(libraries)} libraries were read from Gradle, the list cannot be right")
    hits = [hit for hit in vulnerable(libraries) if hit[2] not in ACCEPTED]
    for name, version, identifier in hits:
        summary = ask(f"https://api.osv.dev/v1/vulns/{identifier}").get("summary", "")
        print(f"{name}:{version}  {identifier}  {summary}")
    print(f"{len(libraries)} libraries checked, {len(hits)} known vulnerabilities")
    return 1 if hits else 0


if __name__ == "__main__":
    try:
        sys.exit(main())
    except (Unknown, OSError, ValueError, KeyError, http.client.HTTPException) as problem:
        print(f"could not check: {problem}", file=sys.stderr)
        sys.exit(2)
