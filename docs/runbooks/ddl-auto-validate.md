# Switching the server from `ddl-auto=update` to `validate`

Today the `aws` profile runs Hibernate with `ddl-auto=update`, which quietly
changes the production schema at startup. `validate` only checks that the
schema matches the entities and refuses to start if it does not. After the
switch, **every schema change needs a Flyway migration**.

Commands marked *(not run)* were written but never executed. Run them one at a
time and read the output before moving on.

## What is already guaranteed, and what is not

- `SchemaValidationTest` (run by CI) builds an empty database from the Flyway
  migrations alone and starts Hibernate in `validate` mode against it. If an
  entity and the migrations disagree, the build fails before a deploy.
- That proves the **migrations** produce a schema that validates. It does
  **not** prove the **production database** matches, because production was
  built partly by Hibernate's `update`, which adds missing tables and columns
  but never changes a column's type or length.

## 1. Check the production schema (read-only)

Nothing here changes data. Use a read-only database user if you have one.

1. Confirm every migration ran successfully *(not run)*:
   ```
   SELECT version, success FROM flyway_schema_history ORDER BY installed_rank;
   ```
   Every row must show `success = t`. A failed row blocks the next deploy
   whatever `ddl-auto` says.
2. List the production columns *(not run)*:
   ```
   SELECT table_name, column_name, data_type, character_maximum_length
   FROM information_schema.columns
   WHERE table_schema = 'public'
   ORDER BY table_name, column_name;
   ```
   Save the output to `prod-columns.txt`.
3. Build a reference database from the migrations only, on your machine
   *(not run)*. Start an empty PostgreSQL, then start the app once against it
   with Hibernate switched off, so only Flyway builds the schema:
   ```
   docker run --rm -d --name roost-ref -e POSTGRES_PASSWORD=<password> -p 5433:5432 postgres:16-alpine
   ./mvnw spring-boot:run -Dspring-boot.run.arguments="--spring.datasource.url=jdbc:postgresql://localhost:5433/postgres --spring.datasource.username=postgres --spring.datasource.password=<password> --spring.jpa.hibernate.ddl-auto=none"
   ```
   Stop the app once it has started. Run the same `SELECT` from step 2 against
   it and save the output to `reference-columns.txt`. This reference database
   is local and holds no real data.
4. Compare:
   ```
   diff prod-columns.txt reference-columns.txt
   ```
   - **A column or table only in the reference:** production lacks it, so
     `validate` would refuse to start. Fix it first with a migration.
   - **The same column with a different type or length:** `validate` can refuse
     to start. Decide which side is right and write a migration.
   - **A column only in production:** harmless to `validate`.

Do not go on until the only differences are columns that exist only in
production.

## 2. Do not run the real app against a copy of production

The app has scheduled jobs that act on the outside world: push notifications
every minute, file purging, account deletion and availability reminders. The
real `/etc/roost/env` carries live storage and push credentials, so starting
the app with it against a copy of the database can purge real files or send
real notifications. Step 1 needs no app run for that reason.

## 3. Switch, with a way back

1. Merge the one-line change to `application-aws.properties` and deploy it.
2. Watch the first start: `sudo journalctl -u roost -n 100` and
   `/var/log/roost/app.log`. A schema mismatch shows as
   `Schema-validation: ...` and the service will not stay up.
3. **Rollback without a new build.** Spring Boot reads the setting from the
   environment too, and either spelling below is accepted. Add one line to
   `/etc/roost/env` (see the *EC2 access and env changes* runbook) and restart:
   ```
   SPRING_JPA_HIBERNATE_DDL_AUTO=update
   ```
   The environment overrides the properties file, so the previous behaviour
   returns after `sudo systemctl restart roost`. Remove the line again once the
   mismatch is fixed.

## 4. After the switch

- A new entity field now needs a migration in the same pull request. CI
  catches a missing one through `SchemaValidationTest`; it does not catch a
  migration that was never run on production, so deploy and check the first
  start as in step 3.
- Do not edit a migration that has already run in production. Add a new one.

## What was verified

- The environment variable spellings were checked against the Spring Boot
  4.1.1 source: it accepts both `SPRING_JPA_HIBERNATE_DDLAUTO` and
  `SPRING_JPA_HIBERNATE_DDL_AUTO`.
- The scheduled jobs and the `aws` profile settings were read from the code.
- No command in this runbook has been run.
