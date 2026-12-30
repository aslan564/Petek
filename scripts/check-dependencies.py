#!/usr/bin/env python3
"""Asks the public vulnerability database osv.dev about every library Pətək ships.

    python3 scripts/check-dependencies.py            exit 1 when a shipped library has a known vulnerability
    python3 scripts/check-dependencies.py --selftest checks this script against a library known to have one

Run when gradle/libs.versions.toml changed and before each release (docs/CODE_REVIEW.md). Only names and versions of
public libraries are sent. A finding that does not apply goes into ACCEPTED with its reason.
"""
import json
import re
import subprocess
import sys
import urllib.request
from pathlib import Path

ACCEPTED: dict[str, str] = {}
ROOT = Path(__file__).resolve().parent.parent
LINE = re.compile(r"--- ([\w.-]+):([\w.-]+)(?::([^\s:]+))?(?: -> ([^\s]+))?")


def shipped() -> set[tuple[str, str]]:
    command = [str(ROOT / "gradlew"), "-q", ":app:dependencies", "--configuration", "runtimeClasspath", "--console=plain"]
    listing = subprocess.run(command, cwd=ROOT, check=True, capture_output=True, text=True).stdout
    found = set()
    for group, name, asked, chosen in LINE.findall(listing):
        version = (chosen or asked).split(":")[-1]
        if version and version[0].isdigit():
            found.add((f"{group}:{name}", version))
    return found


def ask(url: str, body: dict | None = None) -> dict:
    data = json.dumps(body).encode() if body is not None else None
    request = urllib.request.Request(url, data, {"Content-Type": "application/json"})
    with urllib.request.urlopen(request, timeout=30) as answer:
        return json.load(answer)


def vulnerable(libraries: list[tuple[str, str]]) -> list[tuple[str, str, str]]:
    queries = [{"package": {"ecosystem": "Maven", "name": name}, "version": version} for name, version in libraries]
    results = ask("https://api.osv.dev/v1/querybatch", {"queries": queries})["results"]
    if len(results) != len(libraries):
        raise SystemExit("osv.dev did not answer for every library")
    return [(*library, hit["id"]) for library, result in zip(libraries, results) for hit in result.get("vulns", [])]


def main() -> int:
    if "--selftest" in sys.argv:
        hits = vulnerable([("org.postgresql:postgresql", "42.7.1")])
        print("selftest:", "ok" if hits else "FAILED, a known vulnerability was not reported")
        return 0 if hits else 1
    libraries = sorted(shipped())
    if len(libraries) < 20:
        raise SystemExit(f"only {len(libraries)} libraries were read from Gradle, the list cannot be right")
    hits = [hit for hit in vulnerable(libraries) if hit[2] not in ACCEPTED]
    for name, version, identifier in hits:
        summary = ask(f"https://api.osv.dev/v1/vulns/{identifier}").get("summary", "")
        print(f"{name}:{version}  {identifier}  {summary}")
    print(f"{len(libraries)} libraries checked, {len(hits)} known vulnerabilities")
    return 1 if hits else 0


if __name__ == "__main__":
    sys.exit(main())
