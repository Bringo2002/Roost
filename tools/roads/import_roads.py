#!/usr/bin/env python3
"""Builds the files that load one country's major roads into the database.

It reads an OpenStreetMap extract (a ``.osm.pbf`` file, for example Geofabrik's
``kenya-latest.osm.pbf``), keeps the road classes you choose, cuts each road
into short straight segments, and writes two files:

* ``<CC>-roads.csv``  one row per segment, in the column order of the
  ``major_road_segment`` table (migration V11);
* ``<CC>-load.sql``   a psql script that replaces that country's rows in one
  transaction and refuses to commit if the row count does not match the file.

Nothing here touches a database. Loading is a separate, deliberate step
(see ``docs/runbooks/roads-import.md``).

Needs the ``osmium`` command (osmium-tool) and Python 3.8 or later, and
nothing else: only the standard library is used.

Map data is © OpenStreetMap contributors (ODbL).
"""

from __future__ import annotations

import argparse
import csv
import json
import re
import shutil
import subprocess
import sys
import tempfile
from collections import Counter
from dataclasses import dataclass, field
from pathlib import Path
from typing import Iterable, List, Optional, Sequence, Tuple

# What the database accepts (the CHECK constraint in V11), and what we load by default.
ALLOWED_CLASSES = ("motorway", "trunk", "primary", "secondary")
DEFAULT_CLASSES = ("motorway", "trunk", "primary")

NAME_MAX = 255
REF_MAX = 64

CSV_COLUMNS = [
    "country_code", "osm_way_id", "name", "ref", "road_class",
    "start_lat", "start_lng", "end_lat", "end_lng",
    "min_lat", "max_lat", "min_lng", "max_lng",
]

_COUNTRY = re.compile(r"^[A-Z]{2}$")
_SOURCE = re.compile(r"^[A-Za-z0-9._-]{1,200}$")
_TIMESTAMP = re.compile(r"^\d{4}-\d{2}-\d{2}T\d{2}:\d{2}:\d{2}Z$")
# Google Plus Codes, which some data uses as a stand-in for a missing name.
_PLUS_CODE = re.compile(r"^[23456789CFGHJMPQRVWX]{4,8}\+[23456789CFGHJMPQRVWX]*", re.IGNORECASE)


@dataclass(frozen=True)
class Segment:
    """One straight stretch of a road."""

    country_code: str
    osm_way_id: int
    name: Optional[str]
    ref: Optional[str]
    road_class: str
    start_lat: float
    start_lng: float
    end_lat: float
    end_lng: float

    @property
    def min_lat(self) -> float:
        return min(self.start_lat, self.end_lat)

    @property
    def max_lat(self) -> float:
        return max(self.start_lat, self.end_lat)

    @property
    def min_lng(self) -> float:
        return min(self.start_lng, self.end_lng)

    @property
    def max_lng(self) -> float:
        return max(self.start_lng, self.end_lng)

    def as_row(self) -> List[object]:
        return [
            self.country_code, self.osm_way_id, self.name, self.ref, self.road_class,
            self.start_lat, self.start_lng, self.end_lat, self.end_lng,
            self.min_lat, self.max_lat, self.min_lng, self.max_lng,
        ]


# ── Reading osmium's GeoJSON sequence ────────────────────────────────────────

def parse_line(line: str) -> Optional[dict]:
    """One line of ``osmium export -f geojsonseq`` as a dict, or None.

    The format puts an ASCII record separator before each record; blank,
    unreadable and non-object lines are skipped.
    """
    text = line.strip().lstrip("\x1e").strip()
    if not text:
        return None
    try:
        obj = json.loads(text)
    except json.JSONDecodeError:
        return None
    return obj if isinstance(obj, dict) else None


def clean(value: object, limit: int) -> Optional[str]:
    """A label with its whitespace tidied and cut to ``limit``; None when empty or not a real name."""
    if value is None:
        return None
    text = " ".join(str(value).split())
    if not text or _PLUS_CODE.match(text):
        return None
    return text[:limit]


def way_id(feature: dict) -> Optional[int]:
    """The OpenStreetMap way number from a feature's ``id`` ("w123" or 123), if it has one."""
    raw = feature.get("id")
    if isinstance(raw, bool):
        return None
    if isinstance(raw, int):
        return raw
    if isinstance(raw, str):
        digits = raw[1:] if raw[:1] in ("w", "W") else raw
        if digits.isdigit():
            return int(digits)
    return None


def valid_point(coordinate: object) -> Optional[Tuple[float, float]]:
    """A GeoJSON ``[lng, lat]`` as ``(lat, lng)`` rounded to OpenStreetMap's precision, or None."""
    if not isinstance(coordinate, (list, tuple)) or len(coordinate) < 2:
        return None
    lng, lat = coordinate[0], coordinate[1]
    for value in (lng, lat):
        if isinstance(value, bool) or not isinstance(value, (int, float)):
            return None
    if not (-90.0 <= lat <= 90.0 and -180.0 <= lng <= 180.0):
        return None
    return round(float(lat), 7), round(float(lng), 7)


def convert(
    feature: dict, country_code: str, classes: Sequence[str], fallback_way_id: int
) -> Tuple[List[Segment], Optional[str]]:
    """The segments of one road feature, or no segments and the reason it was skipped.

    Reasons: ``class`` (not a class we keep), ``not_line:<type>`` (not a plain
    line; the geometry type is named so the report shows what was left out),
    ``unlabelled`` (no name and no reference), ``bad_geometry``.
    """
    props = feature.get("properties") or {}
    road_class = props.get("highway")
    if road_class not in classes:
        return [], "class"

    geometry = feature.get("geometry") or {}
    if geometry.get("type") != "LineString":
        return [], "not_line:%s" % geometry.get("type")

    name = clean(props.get("name"), NAME_MAX)
    ref = clean(props.get("ref"), REF_MAX)
    if name is None and ref is None:
        return [], "unlabelled"

    points: List[Tuple[float, float]] = []
    for coordinate in geometry.get("coordinates") or []:
        point = valid_point(coordinate)
        if point is None:
            return [], "bad_geometry"
        if points and point == points[-1]:
            continue  # a repeated point makes a zero-length segment
        points.append(point)
    if len(points) < 2:
        return [], "bad_geometry"

    way = way_id(feature)
    if way is None:
        way = fallback_way_id
    segments = [
        Segment(country_code, way, name, ref, road_class, a[0], a[1], b[0], b[1])
        for a, b in zip(points, points[1:])
    ]
    return segments, None


# ── Conversion run ───────────────────────────────────────────────────────────

@dataclass
class Report:
    segments: int = 0
    ways: int = 0
    skipped: Counter = field(default_factory=Counter)
    by_class: Counter = field(default_factory=Counter)
    names: Counter = field(default_factory=Counter)
    ways_without_id: int = 0
    sample: str = ""
    min_lat: float = 90.0
    max_lat: float = -90.0
    min_lng: float = 180.0
    max_lng: float = -180.0


def write_segments(
    lines: Iterable[str], csv_path: Path, country_code: str, classes: Sequence[str]
) -> Report:
    """Reads GeoJSON-sequence lines and writes the CSV; returns what it found."""
    report = Report()
    counter = 0
    with open(csv_path, "w", newline="", encoding="utf-8") as handle:
        writer = csv.writer(handle)
        writer.writerow(CSV_COLUMNS)
        for line in lines:
            feature = parse_line(line)
            if feature is None:
                continue
            counter += 1
            if not report.sample:
                report.sample = line.strip().lstrip("\x1e").strip()[:400]
            had_id = way_id(feature) is not None
            segments, reason = convert(feature, country_code, classes, counter)
            if reason is not None:
                report.skipped[reason] += 1
                continue
            report.ways += 1
            if not had_id:
                report.ways_without_id += 1
            for segment in segments:
                writer.writerow(segment.as_row())
                report.segments += 1
                report.by_class[segment.road_class] += 1
                report.min_lat = min(report.min_lat, segment.min_lat)
                report.max_lat = max(report.max_lat, segment.max_lat)
                report.min_lng = min(report.min_lng, segment.min_lng)
                report.max_lng = max(report.max_lng, segment.max_lng)
            report.names[segments[0].name or segments[0].ref or "?"] += len(segments)
    return report


# ── The load script ──────────────────────────────────────────────────────────

def validate_country(code: str) -> str:
    if not _COUNTRY.match(code or ""):
        raise ValueError("country must be a two-letter upper-case code, for example KE")
    return code


def validate_classes(classes: Sequence[str]) -> Tuple[str, ...]:
    if not classes:
        raise ValueError("at least one road class is required")
    unknown = [c for c in classes if c not in ALLOWED_CLASSES]
    if unknown:
        raise ValueError(
            "the database accepts only %s; got %s" % (", ".join(ALLOWED_CLASSES), ", ".join(unknown))
        )
    return tuple(classes)


def load_sql(
    country_code: str,
    csv_name: str,
    source: str,
    source_timestamp: Optional[str],
    classes: Sequence[str],
    segment_count: int,
) -> str:
    """The psql script that replaces a country's roads in one transaction."""
    validate_country(country_code)
    validate_classes(classes)
    if not _SOURCE.match(source):
        raise ValueError("source may contain only letters, digits, '.', '_' and '-'")
    if not _SOURCE.match(csv_name):
        raise ValueError("csv name may contain only letters, digits, '.', '_' and '-'")
    if segment_count < 0:
        raise ValueError("segment count cannot be negative")
    if source_timestamp is not None and not _TIMESTAMP.match(source_timestamp):
        raise ValueError("source timestamp must look like 2026-11-30T00:00:00Z")

    timestamp_sql = "NULL" if source_timestamp is None else "'%s'" % source_timestamp.rstrip("Z")
    columns = ", ".join(CSV_COLUMNS)
    return "\n".join([
        "-- Replaces the major roads of %s from %s." % (country_code, csv_name),
        "-- Data is (c) OpenStreetMap contributors (ODbL). Run it from the folder holding the CSV.",
        "\\set ON_ERROR_STOP on",
        "BEGIN;",
        "DELETE FROM major_road_segment WHERE country_code = '%s';" % country_code,
        "\\copy major_road_segment (%s) FROM '%s' WITH (FORMAT csv, HEADER true)" % (columns, csv_name),
        "INSERT INTO major_road_import (country_code, source, source_timestamp, road_classes, segment_count)",
        "VALUES ('%s', '%s', %s, '%s', %d)" % (country_code, source, timestamp_sql, ",".join(classes), segment_count),
        "ON CONFLICT (country_code) DO UPDATE SET imported_at = now(), source = EXCLUDED.source,",
        "    source_timestamp = EXCLUDED.source_timestamp, road_classes = EXCLUDED.road_classes,",
        "    segment_count = EXCLUDED.segment_count;",
        "-- Refuse to commit if the table does not hold exactly what the file held.",
        "DO $$ BEGIN",
        "    IF (SELECT count(*) FROM major_road_segment WHERE country_code = '%s') <> %d THEN" % (country_code, segment_count),
        "        RAISE EXCEPTION '%s: loaded row count does not match the file';" % country_code,
        "    END IF;",
        "END $$;",
        "COMMIT;",
        "SELECT country_code, segment_count, imported_at FROM major_road_import WHERE country_code = '%s';" % country_code,
        "",
    ])


# ── Running osmium ───────────────────────────────────────────────────────────

def run(command: Sequence[str]) -> subprocess.CompletedProcess:
    """Runs a command; on failure shows exactly what was run and what it said."""
    try:
        return subprocess.run(command, check=True, capture_output=True, text=True)
    except subprocess.CalledProcessError as error:
        sys.stderr.write("Command failed: %s\n%s\n" % (" ".join(command), error.stderr or error.stdout))
        raise SystemExit(1)


def source_timestamp_of(osmium: str, pbf: Path) -> Optional[str]:
    """The extract's data date when the file records one; None otherwise (best effort)."""
    try:
        result = subprocess.run(
            [osmium, "fileinfo", "-g", "header.option.osmosis_replication_timestamp", str(pbf)],
            capture_output=True, text=True, check=True,
        )
    except (subprocess.CalledProcessError, OSError):
        return None
    value = result.stdout.strip()
    return value if _TIMESTAMP.match(value) else None


def print_report(report: Report, country: str, classes: Sequence[str]) -> None:
    print("Country %s, classes %s" % (country, ",".join(classes)))
    print("  roads kept:     %d" % report.ways)
    print("  segments:       %d" % report.segments)
    for road_class in classes:
        print("    %-10s %d" % (road_class, report.by_class.get(road_class, 0)))
    print("  skipped:        %s" % (dict(report.skipped) or "none"))
    if report.ways_without_id:
        print("  WARNING: %d roads had no OpenStreetMap id in the export; stand-in numbers were used."
              % report.ways_without_id)
    if report.segments:
        print("  covers lat %.4f to %.4f, lng %.4f to %.4f"
              % (report.min_lat, report.max_lat, report.min_lng, report.max_lng))
        print("  busiest labels: %s" % ", ".join("%s (%d)" % item for item in report.names.most_common(10)))


def main(argv: Optional[Sequence[str]] = None) -> int:
    parser = argparse.ArgumentParser(description="Build the load files for one country's major roads.")
    parser.add_argument("--country", required=True, help="two-letter ISO code, for example KE")
    parser.add_argument("--pbf", required=True, type=Path, help="the country's .osm.pbf extract")
    parser.add_argument("--classes", default=",".join(DEFAULT_CLASSES),
                        help="comma-separated road classes (default: %(default)s)")
    parser.add_argument("--out", type=Path, default=Path("roads-out"), help="folder for the output files")
    parser.add_argument("--osmium", default="osmium", help="the osmium command (default: %(default)s)")
    parser.add_argument("--allow-missing-ids", action="store_true",
                        help="write the load files even if some roads have no OpenStreetMap id "
                             "(their osm_way_id will then be a stand-in number)")
    args = parser.parse_args(argv)

    try:
        country = validate_country(args.country)
        classes = validate_classes([c.strip() for c in args.classes.split(",") if c.strip()])
    except ValueError as error:
        parser.error(str(error))

    if shutil.which(args.osmium) is None:
        sys.stderr.write("osmium was not found. Install osmium-tool (for example: sudo dnf install osmium-tool).\n")
        return 1
    if not args.pbf.is_file():
        sys.stderr.write("The extract %s does not exist.\n" % args.pbf)
        return 1

    args.out.mkdir(parents=True, exist_ok=True)
    csv_path = args.out / ("%s-roads.csv" % country)
    sql_path = args.out / ("%s-load.sql" % country)

    with tempfile.TemporaryDirectory() as temp:
        filtered = Path(temp) / "roads.osm.pbf"
        exported = Path(temp) / "roads.geojsonseq"
        run([args.osmium, "tags-filter", str(args.pbf), "w/highway=%s" % ",".join(classes),
             "-o", str(filtered), "--overwrite"])
        run([args.osmium, "export", str(filtered), "-f", "geojsonseq", "--add-unique-id=type_id",
             "-o", str(exported), "--overwrite"])
        with open(exported, encoding="utf-8") as lines:
            report = write_segments(lines, csv_path, country, classes)

    if report.segments == 0:
        sys.stderr.write("No road segments were found; nothing was written to load.\n")
        return 1

    if report.ways_without_id and not args.allow_missing_ids:
        csv_path.unlink()
        sys.stderr.write(
            "%d of %d roads came out of osmium without an OpenStreetMap id, so osm_way_id would hold "
            "made-up numbers. Nothing was written to load.\n"
            "The first record, to see where the id is:\n%s\n"
            % (report.ways_without_id, report.ways, report.sample))
        return 1

    sql_path.write_text(
        load_sql(country, csv_path.name, args.pbf.name, source_timestamp_of(args.osmium, args.pbf),
                 classes, report.segments),
        encoding="utf-8",
    )
    print_report(report, country, classes)
    print("\nWrote %s and %s" % (csv_path, sql_path))
    return 0


if __name__ == "__main__":
    sys.exit(main())
