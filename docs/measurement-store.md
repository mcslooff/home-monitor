# Measurement storage and ingestion (#27–#28)

The storage foundation and synchronous ingestion implement the
[accepted measurement contract](measurement-storage-contract.md).
`Bme680Service` captures receipt time, normalizes/validates the full profile, and
calls the framework-free `StoreMeasurement` use case. The old queue, scheduled
log-and-discard drain, and hash-code duplicate register are removed.
**Do not deploy until #29's admission, retry, timeout, and shutdown work is complete.**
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
precision already rounded/coerced by a client or deserializer. Ingress validates
wire units, rejects fractional JSON timestamps, and binds MQTT source identity
before constructing the normalized full-profile model.

## Repository contract and transactions

The framework-free `measurement.domain` contains `Measurement` and the
`MeasurementRepository` port. The JPA entity, mapping, Spring Data repository,
and transaction management live in `measurement.infrastructure.persistence`.
Lombok supplies constructor injection and named-field builders. The immutable
record's explicit constructor still validates every construction, including
`builder()` and `toBuilder()` results. Architecture checks allow only Lombok's
generated-code marker in addition to Java/domain dependencies, not runtime
framework dependencies.
The old mutable `model.Bme680Measurement` is no longer used by ingestion.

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
atomicity with unrelated outer work. Retries, admission-control policy,
custom timeouts, and coordinated shutdown remain #29 responsibilities.

## Ingress normalization and outcomes

Both ingress paths use the same `Bme680Mapper` boundary and domain validation.
All required nested objects and numeric values are checked before SQL. Decimal
values stay `BigDecimal` end-to-end. Omitted/null units assume canonical units;
supplied units must exactly match `C`, `%`, `hPa`, or `kOhm`. Invalid units,
out-of-range values, and decimals requiring rounding are rejected.
The DTO timestamp deserializer accepts only integer JSON tokens in the `Long`
range; it never truncates fractional input. The clock policy then checks the
supported date range and configured bounds before time conversion.

MQTT retains exact-topic subscription and topic-derived device ID/name, without
applying HTTP's alphanumeric-only ID validator to valid hyphenated MQTT IDs.
HTTP retains its existing SENSOR authorization, station validation, and source
selection (nonblank ID, otherwise name). These are not new per-device HTTP grants.

HTTP returns `200 success` only after `STORED` or committed `DUPLICATE`, `409` for
changed values at an existing key, `400` for invalid input, and `503` for a storage
failure or unknown commit outcome. Repository exceptions are wrapped at the
application boundary; responses do not contain database exception details.
There is no inline HTTP retry or memory-only acceptance.

MQTT invokes the same synchronous use case and records `stored`, `duplicate`,
`conflict`, `rejected`, or `storage_failed`, without full payloads or credentials.
Failed writes are not cached as stored; later input can still be processed.
**At this #28 stage MQTT makes only one attempt**; #29 adds its bounded transient
retry budget. No manual-ACK, QoS, broker, or session setting changes are made.
A PUBACK remains independent of the DB commit; pre-commit MQTT loss is accepted,
not lossless delivery. The demo producer remains disabled by default.

## Device clocks and configurable admission

The shared, framework-free `MeasurementTimePolicy` is applied before the current
HTTP/MQTT service maps/stores a reading, and before the repository inserts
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
400, not a queued success. Neither reaches the mapper or storage adapter's
insert transaction. Previously stored history remains readable if the configured
admission limits change.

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
mvn -B -Dtest=MeasurementTest,MeasurementArchitectureTest,JpaMeasurementRepositoryAdapterTest,MeasurementTimePolicyTest,MeasurementIngestionTimeTest,MeasurementIngestionTest \
  -Dit.test=MeasurementStoreIT,PackagedApplicationIT,HttpUserSecurityIT verify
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
commit failures, configurable clock boundaries, and rejection before storage.
The packaged-application checks assert rows through an independent connection
after a permitted MQTT publication, after credential rotation/reconnect, and
immediately after an authorized HTTP response. Fresh and delayed HTTP readings,
exact values, replay/conflict responses, and invalid-unit/fractional-time
rejection are covered. Unit tests hold a repository call open to ensure HTTP
cannot return success early, and verify a storage failure cannot poison replay.
These are test plans/coverage descriptions; record actual run results separately.
No excluded broker/network scenarios are added.

### #28 verification — 2026-12-06

`mvn -B verify` passed **72 tests** (38 unit/architecture and 34 integration),
with zero failures, errors, skips, or Checkstyle violations, using disposable
MariaDB 11.8. Packaged HTTP and permitted MQTT ingestion both produced the
expected committed rows; existing identity/security checks also passed.
An earlier clean run passed the unit suite but could not initialize integration
fixtures because the local Podman socket was inactive. After starting that test
socket, the complete verification above passed.

No live database, broker configuration, credentials, or application container was
changed. This does not verify #29's pending retry/admission/timeout/shutdown
requirements or authorize deployment.
