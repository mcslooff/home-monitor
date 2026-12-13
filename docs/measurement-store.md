# Measurement storage, ingestion, and bounded recovery (#27–#29)

The storage foundation and synchronous ingestion implement the
[accepted measurement contract](measurement-storage-contract.md).
`Bme680Service` captures receipt time, normalizes/validates the full profile, and
calls the framework-free `StoreMeasurement` use case. The old queue, scheduled
log-and-discard drain, and hash-code duplicate register are removed.
#29 adds bounded recovery below. The [#30 handoff](measurement-storage-handoff.md)
records automated verification separately from the owner-approved 2026-12-06
dev rollout. Source changes do not authorize another deployment.
No new history API is exposed and no deployed container is upgraded by changing
these source files.
The [bounded read use cases](measurement-queries.md) add source/latest/history
queries separately from ingestion; dashboard routes and aggregation remain
separate work.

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

Issue #75 adds stored, versioned derived columns without changing raw replay
equality. Only the dedicated historical backfill may update those new columns;
raw history stays immutable. See [stored air values and recovery](stored-air-values.md).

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
atomicity with unrelated outer work. Both transaction templates have a two-second
timeout target. Timeouts cannot turn an uncertain commit into proof of rollback.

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
MQTT has the bounded transient retry budget below.
No manual-ACK, QoS, broker, or session setting changes are made.
A PUBACK remains independent of the DB commit; pre-commit MQTT loss is accepted,
not lossless delivery. The demo producer remains disabled by default.

## Bounded recovery and shutdown (#29)

`StoreMeasurement` admits at most **eight** simultaneous storage calls across
HTTP and MQTT. Admission is nonblocking; capacity/shutdown rejection is a
`MeasurementStorageException` mapped to HTTP **503** or MQTT **storage_failed**.
One permit covers the entire call, including retry waits, and is released on
every completion/failure/interruption. No queue, spool, duplicate cache, retry
worker, or new executor is added. This does not bound HTTP/Paho/TCP/ESP buffers
or authentication/database work outside measurement storage.

HTTP makes one attempt and relies on caller replay. MQTT makes at most **three**
attempts, waiting **100 ms then 500 ms** only for transient connection failures,
MariaDB deadlock (1213), or lock-wait timeout (1205). The infrastructure classifier
examines SQL causes/chained exceptions without passing framework dependencies
into the application. Unknown/schema/constraint/statement-limit failures are
not retried. Invalid input and conflicting content are terminal.
Receipt time and normalized values are reused unchanged. Every attempt re-enters
the repository's independent transaction; waits occur after rollback/commit,
never inside a transaction. A lost commit confirmation can therefore resolve
as an identical duplicate on the next attempt, not an overwrite.

Finite defaults in `application.yml`:

| Setting | Default | Scope |
| --- | --- | --- |
| Hikari connection acquisition | 1000 ms | Shared pool |
| Hikari validation | 500 ms | Shared pool |
| MariaDB JDBC connect timeout | 1000 ms | New driver connections |
| MariaDB JDBC socket timeout | 3000 ms | Socket reads, including an unresponsive DB |
| `innodb_lock_wait_timeout` | 1 s | Each pooled session |
| `lock_wait_timeout` | 2 s | Each pooled session, metadata locks |
| `max_statement_time` | 2 s | Each pooled session, SQL execution |
| Measurement transaction timeout | 2 s | Insert and fresh-row lookup |

Session limits are set on connection initialization, not globally, and also
affect identity queries/migrations using the same pool. No ADMIN/global-variable
grant is needed. Assess overrides, especially timeouts supplied in a JDBC URL,
before rollout; deployed settings are not verified merely by these source
defaults. Acquisition, execution, rollback, driver cleanup, and retry delays may
add together. These settings are **not a hard two-second wall-clock deadline**.
The outage tests measure the actual disposable-driver/database behavior with
explicit observation budgets, rather than assuming a transaction annotation
can interrupt an unresponsive socket.

Observed driver interaction: Hibernate applies the remaining transaction budget
to JDBC statements with whole-second granularity. A contended insert can hit
MariaDB execution-timeout **1969** before the one-second InnoDB lock wait emits
**1205**. That is a bounded, terminal storage failure, not silently reclassified
as a retryable deadlock. The narrow retry policy applies when an actual 1205/1213
or connection failure is reported; it does not promise automatic recovery from
every lock-contended statement. A later caller/measurement can still succeed.

On Spring context close, `MeasurementShutdown` stops admission first and waits
up to **30 seconds** for admitted calls while database resources are still alive.
It logs `drained` and the number of pending calls. This drain budget is not a
promise that every framework shutdown phase, operating-system pause, or hung
resource completes within 30 seconds. A timeout/interrupted drain leaves an
explicit unfinished-work signal; neither queued success nor saved backlog is
claimed. Interrupting a retry wait preserves the thread interrupt and releases
its permit without another attempt. Forced termination can lose uncommitted
MQTT work. Committed rows remain, and HTTP can replay an uncertain request.

Service logs report only confirmed final `stored`/`duplicate`/`conflict` results,
safe `rejected` reasons, or `storage_failed` with STORAGE/CAPACITY/STOPPING/
INTERRUPTED categories and device/time metadata. A retry is not counted/logged
as a commit. Database exceptions/credentials/full payloads are not added to these
logs or HTTP responses. The existing MQTT catch block deliberately records
failure and keeps the route available, **not** a durable success or replay ACK.

Source recheck for Camel **4.24.0**: `PahoClientCallback.messageArrived` delegates
to `PahoConsumer.onMessageArrived`, which still dispatches through the async
processor. Manual acknowledgement remains opt-in and tied to exchange completion.
The accepted automatic-PUBACK/QoS-0/clean-session loss boundary is unchanged.
This is source evidence, not a new wire-level PUBACK timing experiment:
[consumer](https://github.com/apache/camel/blob/camel-4.24.0/components/camel-paho/src/main/java/org/apache/camel/component/paho/PahoConsumer.java),
[callback](https://github.com/apache/camel/blob/camel-4.24.0/components/camel-paho/src/main/java/org/apache/camel/component/paho/PahoClientCallback.java).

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
mvn -B -Dtest=MeasurementTest,MeasurementArchitectureTest,JpaMeasurementRepositoryAdapterTest,MeasurementTimePolicyTest,MeasurementIngestionTimeTest,MeasurementIngestionTest,StorageRecoveryPolicyTest,TransientMeasurementFailureTest,MeasurementShutdownTest \
  -Dit.test=MeasurementStoreIT,StorageFailureRecoveryIT,PackagedApplicationIT,HttpUserSecurityIT verify
```

Without a Docker-compatible socket, supply the existing dedicated
`TEST_DATABASE_URL`, `TEST_DATABASE_USERNAME`, and `TEST_DATABASE_PASSWORD` plus
a **different empty `TEST_MIGRATION_DATABASE_URL`** accessible with the same test
credentials. The migration fixture intentionally refuses an initialized Flyway
database and never clears/downgrades one to manufacture an upgrade test. It leaves
the migrated schema in place; supply a fresh migration database on the next run.
Never use the live `homemonitor` database for either test URL.
The network-outage case freezes/resumes **only its own disposable MariaDB
container** and is skipped with an external test database; it never pauses or
stops an externally managed database.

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

#29 coverage adds shared admission saturation, precise retry budgets, permit
release/interruption, bounded shutdown waits and context-close resource ordering,
real session/statement/lock/acquisition limits, and disposable-DB outage/recovery.
Lost confirmation is injected **after a real commit**, verifying replay without
claiming a precisely timed physical connection cut at COMMIT.
Forced process kill during a transaction, power loss, deployed timeout overrides,
and wire-level MQTT ACK timing remain unverified here; #30's operational handoff
must preserve these distinctions. No lossless-delivery claim is made.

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

### #29 verification — 2026-12-06

`mvn -B clean verify` passed **86 tests** (47 unit/architecture and 39 integration),
with zero failures, errors, skips, or Checkstyle violations, against disposable
MariaDB 11.8. This includes the five failure/recovery cases, shared-capacity and
retry policies, shutdown/resource ordering, prior replay/concurrency/restart
checks, packaged normal HTTP/MQTT ingestion, and existing identity/security tests
under the new shared timeout defaults.

The actual outage case paused and resumed its own disposable DB, observed one
failed HTTP-use-case attempt and three failed MQTT-use-case attempts within the
test budgets, then committed and replayed the same record after recovery.
Pool/session/statement/contended-insert limits were checked against the real
driver/database. The statement-before-lock-timeout behavior described above was
observed and retained as a terminal failure, not broadened into a retry rule.
Lost-confirmation coverage injects uncertainty after a real commit; shutdown
ordering uses a Spring context and a held storage call, not a forced process kill.

Camel 4.24.0 callback/consumer ACK behavior was rechecked from source. These tests
do not establish new wire-level ACK timing or lossless delivery. No live database,
application container, credentials, or Moquette code was changed. Deployment and
#30's operational handoff remain separate.
