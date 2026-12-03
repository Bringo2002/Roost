"""Tests for import_roads.py. Run from the repository root:

    python3 -m unittest discover -s tools/roads -v

The roads and coordinates below are illustrative: the shapes match what
``osmium export -f geojsonseq`` writes, but the geometry is made up.
"""

import csv
import json
import os
import tempfile
import unittest
from pathlib import Path

import import_roads as roads

CLASSES = ("motorway", "trunk", "primary")
MIGRATION = Path(__file__).resolve().parents[2] / "src/main/resources/db/migration/V11__add_major_roads.sql"


def feature(props, coordinates, way="w101", geometry_type="LineString"):
    return {
        "type": "Feature",
        "id": way,
        "properties": props,
        "geometry": {"type": geometry_type, "coordinates": coordinates},
    }


THIKA = feature(
    {"highway": "trunk", "name": "Thika Road", "ref": "A2"},
    [[36.8600, -1.2300], [36.8605, -1.2295], [36.8610, -1.2290]],
)


def as_line(obj):
    """A feature as osmium writes it: a record separator, then JSON."""
    return "\x1e" + json.dumps(obj) + "\n"


class ParseLineTest(unittest.TestCase):
    def test_reads_a_record_with_the_separator(self):
        self.assertEqual(roads.parse_line(as_line({"a": 1})), {"a": 1})

    def test_reads_a_record_without_the_separator(self):
        self.assertEqual(roads.parse_line('{"a": 1}\n'), {"a": 1})

    def test_skips_blank_unreadable_and_non_object_lines(self):
        for line in ["", "\n", "\x1e\n", "not json", "[1, 2]", "42"]:
            self.assertIsNone(roads.parse_line(line), repr(line))


class CleanTest(unittest.TestCase):
    def test_collapses_whitespace(self):
        self.assertEqual(roads.clean("  Thika   Road ", 255), "Thika Road")

    def test_blank_is_none(self):
        self.assertIsNone(roads.clean("   ", 255))
        self.assertIsNone(roads.clean(None, 255))

    def test_truncates_to_the_limit(self):
        self.assertEqual(roads.clean("x" * 300, 255), "x" * 255)
        self.assertEqual(roads.clean("A" * 100, 64), "A" * 64)

    def test_a_plus_code_is_not_a_name(self):
        self.assertIsNone(roads.clean("8FVC9G8F+6W", 255))


class WayIdTest(unittest.TestCase):
    def test_reads_the_common_shapes(self):
        self.assertEqual(roads.way_id({"id": "w24951177"}), 24951177)
        self.assertEqual(roads.way_id({"id": 24951177}), 24951177)
        self.assertEqual(roads.way_id({"id": "24951177"}), 24951177)

    def test_missing_or_odd_ids_are_none(self):
        for value in (None, "", "n12", "wabc", True, 1.5):
            self.assertIsNone(roads.way_id({"id": value}), repr(value))
        self.assertIsNone(roads.way_id({}))


class ValidPointTest(unittest.TestCase):
    def test_swaps_to_lat_lng_and_rounds(self):
        self.assertEqual(roads.valid_point([36.86000004, -1.23000004]), (-1.23, 36.86))

    def test_rejects_bad_points(self):
        for value in (None, [1], "ab", [200, 0], [0, 100], ["a", 1], [True, 1]):
            self.assertIsNone(roads.valid_point(value), repr(value))


class ConvertTest(unittest.TestCase):
    def test_cuts_a_road_into_segments(self):
        segments, reason = roads.convert(THIKA, "KE", CLASSES, 1)

        self.assertIsNone(reason)
        self.assertEqual(len(segments), 2)
        first = segments[0]
        self.assertEqual((first.country_code, first.osm_way_id), ("KE", 101))
        self.assertEqual((first.name, first.ref, first.road_class), ("Thika Road", "A2", "trunk"))
        self.assertEqual((first.start_lat, first.start_lng, first.end_lat, first.end_lng),
                         (-1.23, 36.86, -1.2295, 36.8605))
        # the second segment starts where the first ends
        self.assertEqual((segments[1].start_lat, segments[1].start_lng), (-1.2295, 36.8605))

    def test_bounding_box_is_ordered(self):
        segment = roads.convert(THIKA, "KE", CLASSES, 1)[0][0]

        self.assertLessEqual(segment.min_lat, segment.max_lat)
        self.assertLessEqual(segment.min_lng, segment.max_lng)
        self.assertEqual((segment.min_lat, segment.max_lat), (-1.23, -1.2295))
        self.assertEqual((segment.min_lng, segment.max_lng), (36.86, 36.8605))

    def test_a_reference_alone_is_enough(self):
        road = feature({"highway": "primary", "ref": "A104"}, [[36.7, -1.3], [36.71, -1.29]])

        segments, reason = roads.convert(road, "KE", CLASSES, 1)

        self.assertIsNone(reason)
        self.assertIsNone(segments[0].name)
        self.assertEqual(segments[0].ref, "A104")

    def test_an_unlabelled_road_is_skipped(self):
        road = feature({"highway": "primary"}, [[36.7, -1.3], [36.71, -1.29]])

        self.assertEqual(roads.convert(road, "KE", CLASSES, 1), ([], "unlabelled"))

    def test_classes_we_do_not_keep_are_skipped(self):
        for highway in ("secondary", "residential", "motorway_link", "trunk_link"):
            road = feature({"highway": highway, "name": "X"}, [[36.7, -1.3], [36.71, -1.29]])
            self.assertEqual(roads.convert(road, "KE", CLASSES, 1), ([], "class"), highway)

    def test_a_chosen_extra_class_is_kept(self):
        road = feature({"highway": "secondary", "name": "X"}, [[36.7, -1.3], [36.71, -1.29]])

        segments, reason = roads.convert(road, "KE", CLASSES + ("secondary",), 1)

        self.assertIsNone(reason)
        self.assertEqual(segments[0].road_class, "secondary")

    def test_only_plain_lines_are_kept(self):
        road = feature({"highway": "trunk", "name": "X"}, [[[36.7, -1.3], [36.71, -1.29]]],
                       geometry_type="MultiLineString")

        self.assertEqual(roads.convert(road, "KE", CLASSES, 1), ([], "not_line:MultiLineString"))

    def test_a_closed_way_exported_as_a_polygon_is_named_in_the_skip_reason(self):
        ring = [[36.7, -1.3], [36.71, -1.3], [36.71, -1.29], [36.7, -1.3]]
        road = feature({"highway": "primary", "name": "Roundabout"}, [ring], geometry_type="Polygon")

        self.assertEqual(roads.convert(road, "KE", CLASSES, 1), ([], "not_line:Polygon"))

    def test_bad_coordinates_skip_the_whole_road(self):
        road = feature({"highway": "trunk", "name": "X"}, [[36.7, -1.3], [999, 0], [36.71, -1.29]])

        self.assertEqual(roads.convert(road, "KE", CLASSES, 1), ([], "bad_geometry"))

    def test_repeated_points_are_dropped(self):
        road = feature({"highway": "trunk", "name": "X"},
                       [[36.7, -1.3], [36.7, -1.3], [36.71, -1.29]])

        segments, _ = roads.convert(road, "KE", CLASSES, 1)

        self.assertEqual(len(segments), 1)

    def test_a_road_that_collapses_to_one_point_is_bad(self):
        road = feature({"highway": "trunk", "name": "X"}, [[36.7, -1.3], [36.7, -1.3]])

        self.assertEqual(roads.convert(road, "KE", CLASSES, 1), ([], "bad_geometry"))

    def test_a_stand_in_number_is_used_when_there_is_no_id(self):
        road = dict(THIKA)
        del road["id"]

        segments, _ = roads.convert(road, "KE", CLASSES, 77)

        self.assertEqual(segments[0].osm_way_id, 77)


class WriteSegmentsTest(unittest.TestCase):
    def run_lines(self, lines):
        with tempfile.TemporaryDirectory() as folder:
            path = Path(folder) / "KE-roads.csv"
            report = roads.write_segments(lines, path, "KE", CLASSES)
            with open(path, newline="", encoding="utf-8") as handle:
                rows = list(csv.reader(handle))
        return report, rows

    def test_writes_the_header_and_one_row_per_segment(self):
        report, rows = self.run_lines([as_line(THIKA)])

        self.assertEqual(rows[0], roads.CSV_COLUMNS)
        self.assertEqual(len(rows), 3)
        self.assertEqual(report.segments, 2)
        self.assertEqual(report.ways, 1)
        self.assertEqual(report.by_class["trunk"], 2)

    def test_a_missing_name_is_an_empty_field_so_the_database_reads_null(self):
        road = feature({"highway": "primary", "ref": "A104"}, [[36.7, -1.3], [36.71, -1.29]], way="w5")

        _, rows = self.run_lines([as_line(road)])

        data = dict(zip(rows[0], rows[1]))
        self.assertEqual(data["name"], "")
        self.assertEqual(data["ref"], "A104")

    def test_names_with_commas_and_quotes_survive(self):
        road = feature({"highway": "primary", "name": 'Ngong "Old" Road, North'},
                       [[36.7, -1.3], [36.71, -1.29]], way="w6")

        _, rows = self.run_lines([as_line(road)])

        self.assertEqual(dict(zip(rows[0], rows[1]))["name"], 'Ngong "Old" Road, North')

    def test_counts_what_it_skips_and_ignores_junk_lines(self):
        junk = feature({"highway": "primary"}, [[36.7, -1.3], [36.71, -1.29]])
        service = feature({"highway": "service", "name": "Lane"}, [[36.7, -1.3], [36.71, -1.29]])

        report, _ = self.run_lines([as_line(THIKA), as_line(junk), as_line(service), "garbage\n", "\n"])

        self.assertEqual(report.ways, 1)
        self.assertEqual(report.skipped["unlabelled"], 1)
        self.assertEqual(report.skipped["class"], 1)

    def test_reports_the_area_covered_and_ids_that_were_missing(self):
        no_id = dict(THIKA)
        del no_id["id"]

        report, _ = self.run_lines([as_line(no_id)])

        self.assertEqual(report.ways_without_id, 1)
        self.assertEqual((report.min_lat, report.max_lat), (-1.23, -1.229))
        self.assertEqual((report.min_lng, report.max_lng), (36.86, 36.861))

    def test_rows_match_the_table_columns(self):
        _, rows = self.run_lines([as_line(THIKA)])

        self.assertEqual(len(rows[0]), 13)
        self.assertTrue(all(len(row) == 13 for row in rows))


class LoadSqlTest(unittest.TestCase):
    def build(self, **changes):
        arguments = dict(country_code="KE", csv_name="KE-roads.csv", source="kenya-latest.osm.pbf",
                         source_timestamp=None, classes=CLASSES, segment_count=1234)
        arguments.update(changes)
        return roads.load_sql(**arguments)

    def test_replaces_the_country_inside_one_transaction(self):
        sql = self.build()

        self.assertIn("\\set ON_ERROR_STOP on", sql)
        self.assertLess(sql.index("BEGIN;"), sql.index("DELETE FROM major_road_segment WHERE country_code = 'KE';"))
        self.assertLess(sql.index("DELETE FROM"), sql.index("\\copy"))
        self.assertLess(sql.index("\\copy"), sql.index("COMMIT;"))

    def test_the_copy_command_is_a_single_line_in_table_column_order(self):
        copy = [line for line in self.build().splitlines() if line.startswith("\\copy")]

        self.assertEqual(len(copy), 1)
        self.assertIn("(%s)" % ", ".join(roads.CSV_COLUMNS), copy[0])
        self.assertIn("FROM 'KE-roads.csv'", copy[0])
        self.assertIn("HEADER true", copy[0])

    def test_refuses_to_commit_when_the_row_count_is_wrong(self):
        sql = self.build(segment_count=1234)

        self.assertIn("<> 1234", sql)
        self.assertIn("RAISE EXCEPTION", sql)

    def test_records_the_import(self):
        sql = self.build(source_timestamp="2026-11-29T21:21:15Z")

        self.assertIn("'KE', 'kenya-latest.osm.pbf', '2026-11-29T21:21:15', 'motorway,trunk,primary', 1234", sql)
        self.assertIn("ON CONFLICT (country_code) DO UPDATE", sql)

    def test_an_unknown_data_date_is_null(self):
        self.assertIn("'kenya-latest.osm.pbf', NULL,", self.build(source_timestamp=None))

    def test_rejects_unsafe_or_wrong_values(self):
        for changes in (
            dict(country_code="ke"), dict(country_code="KEN"), dict(country_code="K'"),
            dict(classes=("residential",)), dict(classes=()),
            dict(source="x'; DROP TABLE users; --"), dict(csv_name="../etc/passwd"),
            dict(segment_count=-1), dict(source_timestamp="yesterday"),
        ):
            with self.assertRaises(ValueError, msg=str(changes)):
                self.build(**changes)


class ValidationTest(unittest.TestCase):
    def test_country(self):
        self.assertEqual(roads.validate_country("KE"), "KE")
        for bad in ("", "k", "ke", "KEN", "K1", None):
            with self.assertRaises(ValueError, msg=repr(bad)):
                roads.validate_country(bad)

    def test_classes_must_be_ones_the_database_accepts(self):
        self.assertEqual(roads.validate_classes(["motorway", "secondary"]), ("motorway", "secondary"))
        with self.assertRaises(ValueError):
            roads.validate_classes(["tertiary"])

    def test_the_defaults_are_accepted_by_the_database(self):
        self.assertTrue(set(roads.DEFAULT_CLASSES) <= set(roads.ALLOWED_CLASSES))

    def test_allowed_classes_match_the_migration(self):
        text = MIGRATION.read_text(encoding="utf-8")
        for road_class in roads.ALLOWED_CLASSES:
            self.assertIn("'%s'" % road_class, text)

    def test_csv_columns_match_the_migration(self):
        text = MIGRATION.read_text(encoding="utf-8")
        for column in roads.CSV_COLUMNS:
            self.assertIn(column, text)


class MainTest(unittest.TestCase):
    """Runs the whole script against a stand-in ``osmium`` that writes a fixed export.

    This checks how the script drives osmium and what it writes. It cannot
    check that real osmium accepts those arguments; that is shown by running
    the script on a real extract.
    """

    FAKE_OSMIUM = """#!/bin/sh
echo "$@" >> "$FAKE_LOG"
cmd="$1"; shift
out=""
while [ $# -gt 0 ]; do
  if [ "$1" = "-o" ]; then out="$2"; fi
  shift
done
case "$cmd" in
  tags-filter) : > "$out" ;;
  export) cat "$FAKE_GEOJSON" > "$out" ;;
  fileinfo) echo "2026-11-29T21:21:15Z" ;;
esac
"""

    def setUp(self):
        self.folder = tempfile.TemporaryDirectory()
        base = Path(self.folder.name)
        self.pbf = base / "kenya-latest.osm.pbf"
        self.pbf.write_bytes(b"x")
        self.out = base / "out"
        self.fake = base / "osmium"
        self.fake.write_text(self.FAKE_OSMIUM, encoding="utf-8")
        self.fake.chmod(0o755)
        self.log = base / "calls.log"
        self.geojson = base / "export.geojsonseq"
        self.geojson.write_text(as_line(THIKA), encoding="utf-8")
        self.saved = {key: os.environ.get(key) for key in ("FAKE_LOG", "FAKE_GEOJSON")}
        os.environ["FAKE_LOG"] = str(self.log)
        os.environ["FAKE_GEOJSON"] = str(self.geojson)

    def tearDown(self):
        for key, value in self.saved.items():
            if value is None:
                os.environ.pop(key, None)
            else:
                os.environ[key] = value
        self.folder.cleanup()

    def run_main(self, *extra):
        return roads.main(["--country", "KE", "--pbf", str(self.pbf), "--out", str(self.out),
                           "--osmium", str(self.fake), *extra])

    def test_writes_the_csv_and_the_load_script(self):
        self.assertEqual(self.run_main(), 0)

        with open(self.out / "KE-roads.csv", newline="", encoding="utf-8") as handle:
            rows = list(csv.reader(handle))
        self.assertEqual(len(rows), 3)
        sql = (self.out / "KE-load.sql").read_text(encoding="utf-8")
        self.assertIn("<> 2", sql)
        self.assertIn("'kenya-latest.osm.pbf', '2026-11-29T21:21:15', 'motorway,trunk,primary', 2", sql)

    def test_asks_osmium_for_the_chosen_classes_as_ways(self):
        self.run_main("--classes", "motorway,trunk")

        calls = self.log.read_text(encoding="utf-8")
        self.assertIn("tags-filter", calls)
        self.assertIn("w/highway=motorway,trunk", calls)
        self.assertNotIn("w/highway=motorway,trunk,primary", calls)
        self.assertIn("export", calls)
        self.assertIn("geojsonseq", calls)

    def test_asks_osmium_to_include_the_openstreetmap_ids(self):
        self.run_main()

        self.assertIn("--add-unique-id=type_id", self.log.read_text(encoding="utf-8"))

    def test_refuses_to_write_made_up_ids(self):
        import contextlib
        import io
        no_id = dict(THIKA)
        del no_id["id"]
        self.geojson.write_text(as_line(no_id), encoding="utf-8")
        errors = io.StringIO()

        with contextlib.redirect_stderr(errors):
            result = self.run_main()

        self.assertEqual(result, 1)
        self.assertFalse((self.out / "KE-load.sql").exists())
        self.assertFalse((self.out / "KE-roads.csv").exists())
        self.assertIn("without an OpenStreetMap id", errors.getvalue())
        self.assertIn("Thika Road", errors.getvalue(), "the first record is shown to help find the id")

    def test_the_override_writes_stand_in_ids_when_asked(self):
        no_id = dict(THIKA)
        del no_id["id"]
        self.geojson.write_text(as_line(no_id), encoding="utf-8")

        self.assertEqual(self.run_main("--allow-missing-ids"), 0)
        self.assertTrue((self.out / "KE-load.sql").exists())

    def test_fails_when_osmium_is_missing(self):
        self.assertEqual(roads.main(["--country", "KE", "--pbf", str(self.pbf), "--out", str(self.out),
                                     "--osmium", "/no/such/osmium"]), 1)
        self.assertFalse((self.out / "KE-load.sql").exists())

    def test_fails_when_the_extract_is_missing(self):
        self.pbf.unlink()

        self.assertEqual(self.run_main(), 1)

    def test_writes_nothing_to_load_when_no_roads_are_found(self):
        self.geojson.write_text("", encoding="utf-8")

        self.assertEqual(self.run_main(), 1)
        self.assertFalse((self.out / "KE-load.sql").exists())

    def test_rejects_a_class_the_database_would_refuse(self):
        with self.assertRaises(SystemExit):
            self.run_main("--classes", "tertiary")


if __name__ == "__main__":
    unittest.main()
