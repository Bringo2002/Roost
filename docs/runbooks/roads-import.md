# Loading a country's major roads

Use this to load, or refresh, the major roads of one country into the
`major_road_segment` table (migration V11). The roads come from OpenStreetMap
and are used to work out how far a listing is from the main road.

Nothing reads the table until the road lookup ships, so loading it changes
nothing for users on its own.

## What you need

- A laptop with Python 3.8 or later and `osmium` (osmium-tool). On Fedora 44:
  `sudo dnf install osmium-tool` (installs osmium 1.19.1).
- The country's OpenStreetMap extract. Geofabrik publishes one per country, for
  example `https://download.geofabrik.de/africa/kenya-latest.osm.pbf`. Other
  countries are listed in Geofabrik's index.
- SSH access to the server (see [EC2 access and env changes](ec2-access-and-env-changes.md)).

## Steps

1. **Download the extract** to your laptop, outside the repository (for
   example your home folder). The repository does not ignore `.pbf` files or the
   output folder, so keeping them outside stops `git add -A` from picking them up.

2. **Build the load files.** From the repository root:

   ```
   python3 tools/roads/import_roads.py --country KE --pbf ~/kenya-latest.osm.pbf --out ~/roads-out
   ```

   The default classes are `motorway,trunk,primary`; add
   `--classes motorway,trunk,primary,secondary` to include more. The script
   writes `KE-roads.csv` and `KE-load.sql` into the `--out` folder and prints a
   report. It asks osmium for each road's OpenStreetMap id and refuses to write
   the load files if any road comes out without one (`--allow-missing-ids`
   overrides that and stores stand-in numbers; do not use it for a real load).

3. **Read the report before loading anything.**
   - The segment count is plausible for the country (not zero, not absurd).
   - "covers lat ... lng ..." lies inside the country.
   - The "busiest labels" are roads you recognise.
   - "skipped" shows why features were left out: `class` (features osmium
     exports that are not a kept road class), `unlabelled` (no name and no
     reference), `not_line:<type>` (not a plain line; the type is named) and
     `bad_geometry`. A large `unlabelled` or `bad_geometry` count deserves a look.

4. **Spot-check a few roads** against a map: pick three or four labels from the
   report and confirm the class (trunk, primary) looks right.

5. **Copy the files to the server:**

   ```
   scp -i <key>.pem ~/roads-out/KE-roads.csv ~/roads-out/KE-load.sql tools/roads/load_roads.sh \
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
- The script's logic, including the SQL it writes, by 49 automated tests
  (`python3 -m unittest discover -s tools/roads -v`).
- A real run on Geofabrik's Kenya extract with osmium 1.19.1: osmium accepted
  the `tags-filter` and `export` commands, the script produced its files and
  report, and the data date was read from the extract.
- The script's flow end to end against a stand-in `osmium`.
- That the allowed classes and CSV columns match migration V11 (a test reads
  the migration).
- The table's own rules, by the V11 migration test on a real Postgres.

Not verified:
- That the export carries the OpenStreetMap ids once `--add-unique-id=type_id`
  is passed. The first Kenya run, before that option was added, produced none.
  The script now refuses to write load files without ids, so a repeat run
  shows whether the option works.
- `load_roads.sh` and the generated SQL against a real database.
- How many rows a whole country produces, and so how large the table gets.
