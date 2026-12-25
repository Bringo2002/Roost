# Recomputing stored nearby places

A listing's nearby places (mall, hospital, supermarket, pharmacy, school and the
nearest major road) are worked out once, after the listing is GPS-verified, and
stored. When the logic changes (a new category, the road lookup, a data fix),
lists stored earlier keep their old shape until they are recomputed.

A background job already recomputes any GPS-verified listing whose stored list is
empty: every 15 minutes, up to 20 listings per run, oldest first. So recomputing
means clearing the stored lists and letting that job refill them.

Only GPS-verified listings are refilled. Clearing a list never loses anything
that the job cannot rebuild, because listings that are not GPS-verified have no
stored list to begin with.

## Steps

1. **Count what will be cleared** (read-only), on the server:

   ```
   SELECT count(*) FROM properties WHERE gps_verified AND nearby_facilities IS NOT NULL;
   ```

2. **Clear them** in one transaction, on the server. This writes to the
   production database, so compare the `UPDATE` count with step 1 before the
   `COMMIT`:

   ```
   BEGIN;
   UPDATE properties SET nearby_facilities = NULL WHERE gps_verified AND nearby_facilities IS NOT NULL;
   -- the count printed above must equal step 1; otherwise run ROLLBACK;
   COMMIT;
   ```

   Run it with `psql` using the connection details from the server's env file,
   the way the other runbooks do, without printing them.

3. **Wait for the job.** With N listings cleared it needs about N / 20 runs, 15
   minutes apart. Watch it:

   ```
   sudo grep "Nearby-facilities backfill" /var/log/roost/app.log | tail -n 5
   ```

   Each run reports `stored X of Y attempted`. If it reports lookups failing in a
   row, the log also names the reason; see
   [Nearby places are empty](#if-lists-do-not-come-back).

4. **Check a listing** in the app, or read a few stored lists (read-only):

   ```
   SELECT id, left(nearby_facilities::text, 300) FROM properties WHERE nearby_facilities IS NOT NULL ORDER BY id DESC LIMIT 5;
   ```

## During the gap

Until a listing's list is refilled, the app shows its own fallback for it, which
asks Google Places from the phone. That is the same behaviour as for any listing
without a stored list.

## If lists do not come back

- Check the log line from step 3. A lookup failing because the places service
  could not be reached is retried on the next run.
- The job stops a run after three failures in a row, so one bad run can leave
  some listings for the next.
- A listing that is not GPS-verified is never picked up. That is by design.
