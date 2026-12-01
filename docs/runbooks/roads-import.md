# Loading a country's major roads

Use this to load, or refresh, the major roads of one country into the
`major_road_segment` table (migration V11). The roads come from OpenStreetMap
and are used to work out how far a listing is from the main road.

Nothing reads the table until the road lookup ships, so loading it changes
nothing for users on its own.

## What you need

- A laptop with Python 3.8 or later and `osmium` (osmium-tool). On Fedora:
  `sudo dnf install osmium-tool` (not verified; if the package is not found,
  note the exact error and pick another install route).
- The country's OpenStreetMap extract. Geofabrik publishes one per country, for
  example `https://download.geofabrik.de/africa/kenya-latest.osm.pbf`. Other
  countries are listed in Geofabrik's index.
- SSH access to the server (see [EC2 access and env changes](ec2-access-and-env-changes.md)).

## Steps

1. **Download the extract** to your laptop.

2. **Build the load files.** From the repository root:

   ```
   python3 tools/roads/import_roads.py --country KE --pbf kenya-latest.osm.pbf
   ```

   The default classes are `motorway,trunk,primary`; add
   `--classes motorway,trunk,primary,secondary` to include more. The script
   writes `roads-out/KE-roads.csv` and `roads-out/KE-load.sql` and prints a
   report.

3. **Read the report before loading anything.**
   - The segment count is plausible for the country (not zero, not absurd).
   - "covers lat ... lng ..." lies inside the country.
   - The "busiest labels" are roads you recognise.
   - "skipped" is mostly `class`; a large `unlabelled` or `bad_geometry` count
     deserves a look.
   - There is no warning about roads without an OpenStreetMap id.

4. **Spot-check a few roads** against a map: pick three or four labels from the
   report and confirm the class (trunk, primary) looks right.

5. **Copy the files to the server:**

   ```
   scp -i <key>.pem roads-out/KE-roads.csv roads-out/KE-load.sql tools/roads/load_roads.sh \
       ec2-user@<instance-public-dns>:/tmp/
   ```

6. **Load them, on the server.** This writes to the production database in one
   transaction. If the loaded row count does not match the file, it aborts and
   changes nothing.

   ```
   sudo bash /tmp/load_roads.sh /tmp/KE-load.sql
   ```

   It ends by printing the country's import record.

7. **Check the result** (read-only):

   ```
   SELECT road_class, count(*) FROM major_road_segment WHERE country_code = 'KE' GROUP BY 1 ORDER BY 2 DESC;
   ```

8. **Clean up** the copied files in `/tmp` on the server.

## Undoing a load

```
BEGIN;
DELETE FROM major_road_segment WHERE country_code = 'KE';
DELETE FROM major_road_import WHERE country_code = 'KE';
COMMIT;
```

## Refreshing

Run the steps again. The load replaces that country's rows atomically. Road
data changes slowly; every few months is enough. `major_road_import` records
when each country was last loaded.

## Credit

The data is © OpenStreetMap contributors, licensed under the ODbL. The app must
credit OpenStreetMap wherever it shows this data.

## What was verified and what was not

Verified:
- The script's logic, including the SQL it writes, by 45 automated tests
  (`python3 -m unittest discover -s tools/roads -v`).
- The script's flow end to end against a stand-in `osmium`.
- That the allowed classes and CSV columns match migration V11 (a test reads
  the migration).
- The table's own rules, by the V11 migration test on a real Postgres.

Not verified:
- That real `osmium` accepts the arguments the script gives it (the
  `tags-filter` expression and the `geojsonseq` export). The first run on a real
  extract shows this; osmium's own error is printed if it refuses.
- `load_roads.sh` and the generated SQL against a real database.
- How many rows a whole country produces, and so how large the table gets.
