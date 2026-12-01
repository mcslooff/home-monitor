# Measurement store capability (#27)

This change adds the storage foundation for the
[accepted measurement contract](measurement-storage-contract.md), not ingestion
wiring. `Bme680Service` still logs/drains its original in-memory queue until
#28/#29 replace that path. The owner's clock-policy follow-up adds timestamp
rejection to that existing path, but does not connect it to durable storage.
No new history API is exposed and no deployed container is upgraded by changing
these source files.

## Schema and ownership

Flyway **V5** adds the InnoDB `measurement` table without changing V1–V4 or
modifying existing users, identities, roles, grants, or credential generations.
Hibernate remains `ddl-auto: validate`; it must not create or recreate tables.

The table has a generated internal `BIGINT` primary key, case-sensitive ASCII
device ID, station-name snapshot, original measured time, server receipt time,
and five non-null `DECIMAL(20,6)` readings. Units are fixed: temperature in C,
humidity in %, pressure in hPa, gas resistance in kOhm, and battery voltage in V.
There are no credential foreign keys, cascades, or retention jobs.

`uq_measurement_device_time` is the sole secondary index. Its `(device_id,
measured_at)` ordering supports both duplicate enforcement and future device/time
lookups; no redundant device/time index is added. Case-distinct IDs remain
distinct. Required fields, source-name format, representable timestamp ranges,
and numeric sanity bounds have database constraints. Configurable admission-time
rules are application policy, not hard-coded future-date SQL constraints.

`DATETIME(0)` stores measured UTC seconds and `DATETIME(3)` stores received UTC
milliseconds, including dates beyond 2038. The adapter converts `Instant` to/from
`LocalDateTime` explicitly at `ZoneOffset.UTC` and uses JDBC 4.2 local-date-time
binding. This avoids dependence on JVM, Hibernate JDBC, or SQL session timezone
conversion. The application stores UTC wall-clock values in these timezone-free
columns; SQL viewers must interpret them as UTC.

The domain model validates precision **before SQL**, rejecting numbers that
require rounding. A typed SQL DECIMAL/DATETIME column alone cannot detect input
precision already rounded/coerced by a client or deserializer. Wire units,
fractional JSON timestamps, and HTTP/MQTT source binding remain ingress work in
#28; this repository accepts only a normalized full-profile model.

## Repository contract and transactions

The framework-free `measurement.domain` contains `Measurement` and the
`MeasurementRepository` port. The JPA entity, mapping, Spring Data repository,
and transaction management live in `measurement.infrastructure.persistence`.
Lombok supplies constructor injection and named-field builders. The immutable
record's explicit constructor still validates every construction, including
`builder()` and `toBuilder()` results. Architecture checks allow only Lombok's
generated-code marker in addition to Java/domain dependencies, not runtime
framework dependencies.
The existing mutable `model.Bme680Measurement` remains unchanged for current
ingestion; it is not the durable store model.

`store()` is insert-only through the domain port:

- `STORED`: its independent transaction has committed, not merely flushed.
- `DUPLICATE`: the named device/time unique constraint rejected an insert; that
  transaction rolled back, and a fresh transaction found identical committed
  sensor values. The first receipt time and station snapshot are unchanged.
- `CONFLICT`: the same key has different sensor values. The first row is unchanged.

Only MariaDB duplicate-key error 1062 for `uq_measurement_device_time` is treated
as a replay candidate. Other integrity, connection, read, and commit failures
propagate; absence after a key conflict is not silently reported as a duplicate.
Decimal canonicalization makes numeric equality independent of input scale.

Both insert and lookup transactions use `REQUIRES_NEW`, so an insert can never
return `STORED` while waiting for a caller's transaction to commit. A surrounding
caller rollback cannot undo a successful `store()`; callers must not assume
atomicity with unrelated outer work. No retries, admission-control policy,
transport response mapping, or custom timeout guarantee is implemented here;
those remain #28/#29 responsibilities.

## Device clocks and configurable admission

The shared, framework-free `MeasurementTimePolicy` is applied before the current
HTTP/MQTT service maps/enqueues a reading, and before the new repository inserts
one. The server captures receipt time from a UTC `Clock`; a device timestamp is
never replaced with that time. `application.yml` supplies:

```yaml
measurement:
  earliest-timestamp: 2020-01-01T00:00:00Z
  future-tolerance: 1m
```

Zero/negative timestamps are always rejected. The default earliest date also
rejects an unsynchronized ESP's epoch-plus-uptime values. Valid delayed readings
from the configured earliest date onward remain eligible; there is no rolling
backlog expiry. Measured time equal to receipt plus tolerance is accepted; later
values are rejected. Zero tolerance is allowed; negative tolerance and invalid
earliest-date configuration fail startup.

Rejected MQTT readings are discarded with a safe rejection warning; HTTP returns
400, not a queued success. Neither reaches the mapper/queue or storage adapter's
insert transaction. Previously stored history remains readable if the configured
admission limits change. Wire-number precision/unit handling beyond timestamps
remains part of #28.

Linux containers use the host's realtime clock. Run NTP synchronization on the
host, not a privileged daemon inside Home Monitor. Do not grant `SYS_TIME`,
`--privileged`, or host clock access to solve a perceived container clock issue.
Timezone display differences are not clock skew. See the runbook's clock checks.

## Database privileges and deployment

Use the existing backup and migration procedure before an approved deployment.
The migration account needs `CREATE` (including table constraints/indexes) within
the application database, Flyway history read/write access, and the privileges
needed for existing migrations. Later upgrades may require `ALTER`; assess each
new migration. Do not edit an applied V5 or automatically downgrade/drop it.

For this measurement capability, a separate runtime account needs **SELECT and
INSERT on `measurement`**, plus access to schema metadata for Hibernate
validation. No measurement `UPDATE`, `DELETE`, global grants, or MariaDB ADMIN
account is needed. Existing identity-table/lock privileges remain required.
If one account also runs Flyway, it necessarily retains migration privileges;
separate migration credentials are supported by the existing runbook.

Durability after commit depends on MariaDB/InnoDB and the operator's durability,
disk, and backup configuration. Application restart tests do not prove recovery
from power loss or a destroyed database. History must be included with identity
data in coherent backups.

## Focused verification

Tests use real disposable MariaDB 11.8. The measurement integration fixture first
migrates an empty database to V4, creates representative identity data, then applies
V5 and verifies that data is unchanged. Normal existing application/repository
tests also migrate fresh databases to the latest version.

```sh
export DOCKER_HOST="unix://${XDG_RUNTIME_DIR}/podman/podman.sock"
export TESTCONTAINERS_RYUK_DISABLED=true
mvn -B -Dtest=MeasurementTest,MeasurementArchitectureTest,JpaMeasurementRepositoryAdapterTest,MeasurementTimePolicyTest,MeasurementIngestionTimeTest \
  -Dit.test=MeasurementStoreIT verify
```

Without a Docker-compatible socket, supply the existing dedicated
`TEST_DATABASE_URL`, `TEST_DATABASE_USERNAME`, and `TEST_DATABASE_PASSWORD` plus
a **different empty `TEST_MIGRATION_DATABASE_URL`** accessible with the same test
credentials. The migration fixture intentionally refuses an initialized Flyway
database and never clears/downgrades one to manufacture an upgrade test. It leaves
the migrated schema in place; supply a fresh migration database on the next run.
Never use the live `homemonitor` database for either test URL.

Focused cases cover exact values and timestamp extremes across context restart,
case-sensitive keys, JVM/Hibernate/SQL-session timezone independence, replay and
conflict outcomes, concurrent inserts, required fields/check constraints,
transaction rollback, credential lifecycle independence, and propagated pool/
commit failures, configurable clock boundaries, and discard-before-enqueue.
No excluded broker/network scenarios are added.
