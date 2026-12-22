#!/usr/bin/env python3
"""Check that the live Radio Browser API still matches what Freqcast reads.

Unit tests freeze the JSON in MockWebServer, so a renamed field stays green there.
This script talks to the same round-robin host the app uses.
"""

from __future__ import annotations

import json
import sys
import time
import urllib.error
import urllib.request

BASE = "https://all.api.radio-browser.info"
USER_AGENT = "Freqcast/2.0 (github.com/z0rats/freqcast)"
TIMEOUT_S = 20
ATTEMPTS = 4

STATION_FIELDS = {
    "name": str,
    "url": str,
    "url_resolved": str,
    "stationuuid": str,
    "country": str,
    "tags": str,
    "bitrate": int,
    "hls": int,
    "countrycode": str,
    "codec": str,
    "votes": int,
    "homepage": str,
    "favicon": str,
    "ssl_error": int,
}


def fetch(path: str) -> object:
    last_error: Exception | None = None
    for attempt in range(ATTEMPTS):
        request = urllib.request.Request(
            BASE + path,
            headers={"User-Agent": USER_AGENT},
        )
        try:
            with urllib.request.urlopen(request, timeout=TIMEOUT_S) as response:
                if response.status != 200:
                    raise RuntimeError(f"{path}: HTTP {response.status}")
                return json.load(response)
        except (urllib.error.URLError, TimeoutError, json.JSONDecodeError, RuntimeError) as error:
            last_error = error
            if attempt + 1 < ATTEMPTS:
                time.sleep(2 * (attempt + 1))
    raise RuntimeError(f"{path}: {last_error}")


def require(condition: bool, message: str) -> None:
    if not condition:
        raise RuntimeError(message)


def check_stats() -> None:
    stats = fetch("/json/stats")
    require(isinstance(stats, dict), "/json/stats: expected an object")
    require(stats.get("supported_version") == 1, f"/json/stats: supported_version is {stats.get('supported_version')!r}, expected 1")
    require(stats.get("status") == "OK", f"/json/stats: status is {stats.get('status')!r}")
    require(isinstance(stats.get("software_version"), str) and stats["software_version"], "/json/stats: missing software_version")
    print(f"stats ok: software_version={stats['software_version']}")


def check_station(station: object, *, nearby: bool) -> dict:
    require(isinstance(station, dict), "station row is not an object")
    for field, expected in STATION_FIELDS.items():
        require(field in station, f"station is missing {field}")
        require(isinstance(station[field], expected), f"station.{field} is {type(station[field]).__name__}, expected {expected.__name__}")
    require(station["name"].strip(), "station.name is blank")
    require((station["url_resolved"] or station["url"]).strip(), "station has neither url_resolved nor url")
    if nearby:
        distance = station.get("geo_distance")
        require(isinstance(distance, (int, float)), f"nearby station is missing numeric geo_distance: {distance!r}")
    return station


def check_search() -> str:
    rows = fetch("/json/stations/search?name=jazz&limit=5&hidebroken=true&order=votes&reverse=true")
    require(isinstance(rows, list) and rows, "name search returned no stations")
    stations = [check_station(row, nearby=False) for row in rows]
    votes = [station["votes"] for station in stations]
    require(votes == sorted(votes, reverse=True), f"order=votes&reverse=true is not descending: {votes}")
    print(f"name search ok: {len(stations)} stations")

    tagged = fetch("/json/stations/search?tag=jazz&limit=2&hidebroken=true&order=votes&reverse=true")
    require(isinstance(tagged, list) and tagged, "tag search returned no stations")
    check_station(tagged[0], nearby=False)
    print("tag search ok")

    country = fetch("/json/stations/search?country=Germany&limit=2&hidebroken=true&order=votes&reverse=true")
    require(isinstance(country, list) and country, "country search returned no stations")
    check_station(country[0], nearby=False)
    print("country search ok")
    return stations[0]["stationuuid"]


def check_nearby() -> None:
    radius = 50_000
    rows = fetch(
        "/json/stations/search?geo_lat=52.52&geo_long=13.40"
        f"&geo_distance={radius}&limit=10000&hidebroken=true"
    )
    require(isinstance(rows, list) and rows, "nearby search returned no stations")
    distances = [check_station(row, nearby=True)["geo_distance"] for row in rows]
    require(max(distances) <= radius, f"nearby search returned a station outside {radius} m: {max(distances)}")
    print(f"nearby search ok: {len(rows)} stations, geo_distance present")


def check_tags() -> None:
    rows = fetch("/json/tags?limit=50000")
    require(isinstance(rows, list), "/json/tags: expected an array")
    require(len(rows) >= 2000, f"/json/tags?limit=50000 returned {len(rows)} rows, expected the full catalog")
    sample = rows[0]
    require(isinstance(sample, dict), "tag row is not an object")
    require(isinstance(sample.get("name"), str) and sample["name"], "tag.name is missing")
    require(isinstance(sample.get("stationcount"), int), "tag.stationcount is missing")
    print(f"tags ok: {len(rows)} rows")


def check_click(uuid: str) -> None:
    result = fetch("/json/url/" + uuid)
    require(isinstance(result, dict), "/json/url: expected an object")
    require(result.get("ok") is True, f"/json/url: ok is {result.get('ok')!r}")
    require(result.get("stationuuid") == uuid, "/json/url: stationuuid mismatch")
    print("click ok")


def main() -> int:
    try:
        check_stats()
        uuid = check_search()
        check_nearby()
        check_tags()
        check_click(uuid)
    except Exception as error:
        print(f"Radio Browser contract check failed: {error}", file=sys.stderr)
        return 1
    print("Radio Browser contract check passed")
    return 0


if __name__ == "__main__":
    sys.exit(main())
