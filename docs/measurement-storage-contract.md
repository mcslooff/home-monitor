# Measurement storage contract — phase 2

Issue: [#26](https://github.com/mcslooff/home-monitor/issues/26).

Status: **accepted implementation contract**. The owner selected commit durability
with explicitly best-effort MQTT delivery before commit on 2026-12-01, merged
[PR #32](https://github.com/mcslooff/home-monitor/pull/32), and requested closure of
#26. Acceptance of the design is not a claim that storage is implemented end to
end; #27–#30 implement and verify the contract.

Owner amendment during #27: use a configurable **one-minute** future tolerance
and configurable **2020-01-01 UTC** earliest measurement date to discard
unsynchronized epoch-plus-uptime readings. These replace the original fixed
five-minute/epoch-second-one admission defaults.

## 1. Guarantee and non-goals

A successful storage result means a measurement transaction committed in MariaDB,
or an identical measurement was already committed. HTTP `200` with body `success`
must mean one of those results. No success is returned just because a record was
put in memory, logged, flushed by JPA, or queued to a transport.

MQTT is best-effort until commit with the current ESP firmware and broker setup.
There is **no lossless, end-to-end at-least-once, or exactly-once guarantee**. The
owner explicitly accepted this boundary for phase 2; no firmware or broker change
is a prerequisite for this selected guarantee. A later stronger guarantee needs
a separate firmware/application acknowledgement and durable-handoff design.

After commit, rows must survive application/container restarts and credential
rotation or disablement. This assumes MariaDB's configured transactional storage
and durability settings; backup, disk failure, database power-loss guarantees, and
disaster recovery are separate concerns. Deleting a credential must not cascade
to measurement history.

No dashboard, public history API, retention/aggregation platform, new sensor
source, or Moquette modification is included.

## 2. Evidence and compatibility baseline

Home Monitor source reviewed at `80b64d9`:

- `controller/dto/*`: timestamp is a `Long` Unix-second value; sensor numbers and
  voltage enter as `BigDecimal`. Unit labels are currently ignored by the mapper.
  Existing packaged HTTP/MQTT fixtures omit units.
- `services/Bme680Mapper.java`: converts all five numbers to `Double` and seconds
  to `Date`. All five values are dereferenced, so partial measurements are not a
  working supported profile today.
- `services/Bme680Service.java`: a 100-element volatile queue, hash-code duplicate
  register, and scheduled logging/draining do not store measurement rows.
- `controller/Bme680Controller.java`: authenticated HTTP `POST /bme680` returns
  `200 success` after registration. Bean Validation does not currently enforce
  all required nested values.
- `routes/MqttMeasurementSource.java`: replaces both station ID and name with the
  device segment of the subscribed exact topic before calling the service.
- `routes/MqttRoutes.java`: subscribes at QoS 1 with `cleanSession=true`; does not
  enable manual acknowledgements; catches processing exceptions and logs a
  warning. MQTT deserialization does not itself run the HTTP Bean Validation path.
- `config/EmbeddedMqttConfiguration.java`: broker persistence is disabled.

Paths above are relative to `src/main/java/nl/tufa/poc/bme680/`.

Firmware reviewed at
[`5b86cdcaec6b7a2769764e4e01825f69f696e671`](https://github.com/mcslooff/esp8266_bme680_display/tree/5b86cdcaec6b7a2769764e4e01825f69f696e671):

- `src/sensor/BME680Sensor.cpp` uses `time(nullptr)` and records pressure in Pa
  and gas resistance in ohms internally.
- `src/model/Measurement.h` converts Pa to hPa by dividing by 100 and ohms to
  kOhm by dividing by 1000.
- `src/publishing/MeasurementJsonSerializer.cpp` emits temperature `C`, pressure
  `hPa`, humidity `%`, and gas resistance `kOhm`. Temperature, pressure, humidity,
  and battery voltage have three decimal places; gas resistance has one.
  This is serialization precision, not a sensor-accuracy claim.
- `esp8266_bme680_display.ino` samples with an interval of at least one second
  (default ten). Firmware can disable individual serialized sensor fields; that
  partial profile is not added to Home Monitor's scope here.
- `src/publishing/MqttPublisher.cpp` calls `publish(topic, 0, false, ...)`:
  QoS 0, not retained. Returning true means locally queued, not broker/DB success.
- `src/publishing/Publisher.cpp` treats success on either enabled transport as
  publication success. `BufferedPublisher.cpp` advances replay after that
  result; locally queued MQTT data may therefore leave the ESP backlog before
  Home Monitor receives or commits it.
- `src/publishing/HttpPublisher.cpp` treats completed 2xx responses as success;
  its request timeout is five seconds. A timeout is not proof of no DB commit.

These are source-review findings, not new runtime transport/failure-test evidence.

## 3. Record and normalization

Store one row per device and measurement second, with a generated internal row
ID and a database unique constraint on **(device ID, measured time)**.

| Field | Required | Meaning |
| --- | --- | --- |
| Device ID | Yes | Exact, case-sensitive source identity, 1–64 ASCII letters, digits, `_` or `-`; never lowercase or rename implicitly. |
| Station name | Yes | Name snapshot, 1–64 characters under the existing station-name format; not a foreign key or duplicate key. |
| Measured time | Yes | Original device Unix seconds, represented as a UTC `Instant` with whole-second precision. |
| Received time | Yes | Server UTC time captured once at service entry after MQTT source binding, before storage attempts; millisecond precision. |
| Temperature | Yes | Degrees Celsius (`C`). |
| Relative humidity | Yes | Percent (`%`). |
| Air pressure | Yes | hPa, not Pa. |
| Gas resistance | Yes | kOhm, not ohms, VOC concentration, or an air-quality index. |
| Battery voltage | Yes | Volts (`V`); the current payload has no voltage unit field. |

MQTT device ID and station name both remain the topic-derived device ID. Do not
store the untrusted payload station name as an alternate source identity.

HTTP retains its existing source selection: nonblank `station.id`, otherwise
`station.name`. Keep existing HTTP ID/name validation unchanged (ID is currently
alphanumeric; name also allows `_` and `-`). HTTP remains SENSOR-authorized
ingestion, not a new per-device identity-binding scheme. MQTT and HTTP share the
same measurement namespace: dual-transport deduplication requires the same stable
device ID on both paths. The current firmware's HTTP MAC-derived ID may differ
from an MQTT provisioned ID such as `living-room`; there is no automatic alias.

Firmware version, raw JSON, MQTT packet IDs, receipt time, station name, credential
generation, and HTTP username do not participate in measurement identity. No
credential/account foreign key is required to retain history.

### Numeric precision and units

Preserve `BigDecimal` end-to-end; do not persist via `doubleValue()`. Use exact
decimal storage equivalent to `DECIMAL(20,6)` for all five numbers. Let
`M = 99999999999999.999999` (14 integral and six fractional digits).

| Value | Inclusive limits, except where noted |
| --- | --- |
| Temperature | -273.15 to M |
| Humidity | 0 to 100 |
| Pressure | Greater than 0, at most M |
| Gas resistance | 0 to M |
| Battery voltage | 0 to 5, preserving the existing HTTP bound |

These are storage/sanity limits, not calibrated BME680 operating ranges. Do not
clip, silently round, or manufacture a zero for missing data. Strip insignificant
trailing zeroes before enforcing scale; `18.2930000` is representable, whereas
`18.2930001` is rejected. Normalize negative zero to zero. Reject non-finite,
out-of-range, or unrepresentable numbers before SQL.

Unit labels may be absent or null for compatibility with existing clients/tests;
in that case the field's canonical unit above is assumed. If supplied, labels
must exactly match `C`, `%`, `hPa`, or `kOhm`. Reject blank/unknown/mismatched
labels; do not silently interpret Pa as hPa or convert arbitrary units. Units are
fixed by the schema/contract, not stored as arbitrary per-row strings.

### Timestamps and incomplete input

- Represent integer Unix seconds from 1 through 253402300799 (end of year 9999).
  For admission, require measured time at or after `measurement.earliest-timestamp`
  (default `2020-01-01T00:00:00Z`) and no more than `measurement.future-tolerance`
  after this submission's received time (default `1m`, inclusive).
  Reject zero, negative, epoch-era, fractional, overflowing, or further-future
  values under this policy. The earliest-date bound also catches an unsynchronized
  ESP clock advancing from zero. Validate before multiplication/conversion; reject fractional JSON input
  rather than allowing a deserializer to truncate it into the `Long` DTO field.
- Do not impose a rolling maximum age. Delayed valid backlog retains its original
  measured time; it must never be replaced with current server time.
- Received time is generated by the server, not supplied by the device; persist
  it consistently as UTC milliseconds, independent of host/session timezone.
- Linux containers use the host clock; ensure the host is NTP-synchronized.
  Do not add a clock-setting daemon or `SYS_TIME` capability inside the container.
  Configurable admission bounds belong to application policy, not an immutable
  SQL check or persisted-model constructor; changing them must not prevent
  reading historical rows.
- Use UTC `DATETIME(0)` and `DATETIME(3)` or an equivalently tested representation
  supporting the specified range; do not accidentally inherit a 2038-limited
  column. Mapping/session settings must be explicit and round-trip tested.
- Require the station, power, measurement object, all four sensor objects, all
  their numeric values, and voltage. Reject incomplete input as a whole; no
  partial row and no null-to-zero conversion. Optional station version and unit
  labels remain optional.
- Apply common domain validation on both ingress paths after MQTT source binding.
  Do not simply apply HTTP's station-ID validator to the rewritten MQTT DTO,
  because MQTT IDs such as `living-room` are valid.

These policies intentionally make previously unchecked invalid/partial input a
controlled rejection instead of an NPE or log-only failure. Decimal limits,
supplied-unit checks, physical sanity checks, and future-time checks are explicit
compatibility restrictions; ordinary current firmware and existing valid fixtures
remain supported. Supporting disabled sensor fields or higher precision later
requires an explicit contract/schema decision, not an accidental mapper change.

## 4. Replay and conflicts

The one-sample-per-device-per-second identity fits the current firmware's normal
sample path. Manual extra samples or a clock stepping backward can collide; they
must follow the conflict rule, not overwrite history. Sub-second/multi-sample
sources need a future event-ID contract.

1. Insert the normalized row in a transaction.
2. On the named measurement-key unique conflict, roll back that attempt and read
   the committed row in a fresh transaction. Compare all five normalized numeric
   values with scale-insensitive numeric equality.
3. If all five match, return `DUPLICATE`: an already stored measurement, not an
   error. Retain the original receipt time and station snapshot; metadata-only
   name changes do not create a new reading.
4. If any value differs, return `CONFLICT`: first committed values win. Never
   overwrite, merge, or silently accept changed content for the same key.
5. Do not treat other integrity failures as duplicates. If the competing row
   cannot be read or commit outcome is uncertain, report a storage failure and
   allow a later replay to resolve it. Do not cache a failed write as stored.

The database constraint arbitrates concurrent requests and survives restart.
Java `hashCode`, JSON byte ordering, MQTT packet IDs, and expiring in-memory
registers are not duplicate ledgers. A commit followed by a lost HTTP response
is safe to replay with the same device/time/values.

## 5. Transactions, responses, and acknowledgement

### HTTP

Use the common synchronous storage use case; remove the volatile enqueue/scheduled
drain from the success path. Return only after the transactional adapter has
committed (a JPA flush alone is insufficient).

| Outcome | HTTP response |
| --- | --- |
| `STORED` or committed identical `DUPLICATE` | `200`, body `success` |
| Invalid structure/value/unit/time | `400`, safe field/reason information |
| Same key, changed sensor values | `409`, safe conflict information |
| Storage unavailable, commit outcome unknown, or admission limit reached | `503`, no durable-success claim |

Preserve `401`/`403` authentication/role behavior. Clients may retry the same
measurement after `503`, connection loss, or timeout; a committed-but-unconfirmed
attempt resolves through the duplicate rule. Do not return `202` for memory-only
acceptance. No inline HTTP retry is required: caller replay is the retry boundary,
and avoiding repeated transaction waits helps the firmware's five-second timeout.

### Actual MQTT acknowledgement behavior

The following source review covers Camel Paho **4.22.0 and 4.23.0** with Java Paho
**1.2.5**, rather than assuming a subscribed QoS is an end-to-end guarantee:

- Camel `PahoConfiguration.manualAcksEnabled` defaults to false. `PahoConsumer`
  invokes `getAsyncProcessor().process(exchange, callback)` from `messageArrived`;
  this may return before an asynchronous route finishes.
- Paho `CommsCallback.handleMessage` sends automatic QoS 1 PUBACK after the
  `messageArrived` callback returns. It is not coupled to a MariaDB transaction.
  No acknowledgement exists for a QoS 0 publication.
- Camel's optional manual-ack mode attaches acknowledgement to successful exchange
  completion, not a database commit by itself. A catch block that handles a
  storage exception as success undermines that distinction. Enabling this option
  alone is not a durability or replay solution.
- A publisher-to-broker PUBACK (if a future publisher uses QoS 1) is separate from
  the broker-to-Camel delivery acknowledgement. Neither makes the ESP wait for
  MariaDB. Subscribing at QoS 1 cannot upgrade the ESP's QoS 0 publication.
- Current clean sessions, memory-only broker state, and volatile client buffering
  cannot supply durable offline delivery across broker/container restart.

Phase 2 keeps the existing QoS/session settings and uses bounded synchronous
storage/retry within the processing path. Application outcomes, not transport
acknowledgements, describe persistence. On exhausted storage failure emit
`storage_failed`, not `stored` or an unqualified "processed" success.

After a rejected/failed MQTT record the route remains available for later records.
The current transport cannot ask the ESP to restore a replay record already
discarded after local queueing. Handling that failure is an **explicit accepted
loss outcome**, not successful durable ingestion. No application ACK topic,
wildcard subscription, or broader SERVICE grant is introduced.

Source references:

- [Camel 4.23 PahoConsumer](https://github.com/apache/camel/blob/camel-4.23.0/components/camel-paho/src/main/java/org/apache/camel/component/paho/PahoConsumer.java)
  and [4.22 counterpart](https://github.com/apache/camel/blob/camel-4.22.0/components/camel-paho/src/main/java/org/apache/camel/component/paho/PahoConsumer.java).
- [Camel 4.23 PahoConfiguration](https://github.com/apache/camel/blob/camel-4.23.0/components/camel-paho/src/main/java/org/apache/camel/component/paho/PahoConfiguration.java)
  and [Paho version declaration](https://github.com/apache/camel/blob/camel-4.23.0/parent/pom.xml).
- [Paho 1.2.5 CommsCallback](https://github.com/eclipse-paho/paho.mqtt.java/blob/v1.2.5/org.eclipse.paho.client.mqttv3/src/main/java/org/eclipse/paho/client/mqttv3/internal/CommsCallback.java).

## 6. Bounded failure handling and lifecycle

- No application-owned asynchronous measurement queue or durable spool is added.
  Each admitted ingress call owns at most one normalized measurement until its
  storage outcome; the existing queue and duplicate cache are removed.
- Admit at most **eight** concurrent measurement storage calls across both ingress
  paths. Admission is nonblocking: HTTP returns `503` when full; MQTT emits an
  explicit `storage_failed`/capacity outcome and accepts the documented loss.
  This limit does not claim to bound HTTP-server, TCP, Paho, or ESP buffers.
- HTTP makes **one** transaction attempt per request. MQTT makes at most **three**
  attempts total for transient connection/deadlock/lock-timeout failures, waiting
  **100 ms then 500 ms** between attempts. Start a fresh transaction each time;
  preserve the original received time. No sleeping in a live transaction.
- Invalid data and conflicts are terminal and never retried. Unknown DB/schema
  errors are failures, not successful duplicates. A commit connection failure may
  be ambiguous; replay must resolve it through the unique key, not assume rollback.
- Use finite connection acquisition, statement/lock, and transaction timeouts.
  Target acquisition at most **one second** and a transaction timeout of **two
  seconds** per attempt. #29 must verify actual driver/database timeout behavior;
  these are configuration targets, not a measured hard wall-clock guarantee.
  No unbounded retry worker, queue growth, or busy loop is acceptable.
- Ordinary success/duplicate results are produced only after the confirmed
  transaction boundary. Commit/DB failures never produce `200 success` or
  increment a committed count. Later records can be admitted after recovery.
- Graceful shutdown stops admission and allows in-flight work to finish within
  the existing shutdown budget (initial target **30 seconds**). Unfinished work
  has no durable-success result. Forced termination may lose all uncommitted
  MQTT work; there is no volatile queue to claim was saved.
- Log safe device/key/outcome metadata for `stored`, `duplicate`, `conflict`,
  `rejected`, and `storage_failed`, with accurate aggregate counts as needed.
  Avoid full payloads, secrets, or DB connection credentials. Logs do not replace
  a committed row, and a queue-drained message must not be called persistence.

### Failure boundary summary

| Event | Required behavior / remaining loss window |
| --- | --- |
| Database fails before commit | HTTP has no success; MQTT retries only within its bounded budget, then reports possible loss. |
| Commit outcome cannot be confirmed | Report failure/uncertainty; replay resolves committed versus absent state. |
| HTTP response is lost after commit | The row remains; identical retry returns `200 success`. |
| Process/container is stopped before commit | Uncommitted work may be absent; HTTP can replay, current MQTT has no guaranteed replay. |
| Process/container restarts after commit | The row remains; the database unique key still handles replay. |
| ESP local queueing succeeds but delivery fails | Firmware may discard its backlog record; Home Monitor cannot recover data it never received. |
| Broker/consumer unavailable or session reset | Readings may be missed; reconnect is not historical catch-up proof. |
| Ingress/admission capacity exhausted | No memory-only durable success; HTTP `503`, explicit MQTT loss signal. |
| Invalid payload / same-key changed data | No partial write or overwrite; controlled rejection/conflict. |

## 7. Implementation handoff and verification

| Issue | Required work |
| --- | --- |
| [#27](https://github.com/mcslooff/home-monitor/issues/27) | Additive Flyway migration; exact decimal fields, UTC time mapping, case-sensitive device/time unique key, minimal device/time index, repository port/adapter, no credential cascade. |
| [#28](https://github.com/mcslooff/home-monitor/issues/28) | Common normalization/validation and commit-aware synchronous ingestion for HTTP and MQTT; preserve topic binding, valid DTOs, and HTTP `200 success`. |
| [#29](https://github.com/mcslooff/home-monitor/issues/29) | Unique-race handling, scale-insensitive comparison, conflicts, admission bounds, timeouts, MQTT retry budget, accurate failures, and graceful shutdown. |
| [#30](https://github.com/mcslooff/home-monitor/issues/30) | Disposable-MariaDB row/restart/outage tests, packaged ingress checks, documented backup/durability settings and approved operational evidence. |

Implement #28/#29 together before deployment. Keep domain/application logic
framework-free, migrations in Flyway, and Java custom SQL only in repository
`@Query` declarations. No current live database or container changes are
authorized by this design task.

Minimum distinct cases for implementation tests (not claims that they pass now):

1. Full firmware-shaped payload round-trips exact values and UTC times; a valid
   delayed record has old measured time and current received time.
2. Missing unit labels preserve existing valid HTTP fixtures; supplied canonical
   units are accepted, mismatches rejected without writing.
3. Missing required objects/numbers, nonrepresentable decimals, invalid/future
   times, and numeric bounds reject predictably on both ingress paths.
4. Same device/time/numbers with different JSON order, numeric scale, receipt time,
   or station snapshot yields one row; replay after restart is still duplicate.
5. Same device/time with changed sensor values is a conflict, not an overwrite;
   independent device/time keys remain distinct, including case-distinct IDs.
6. Concurrent identical inserts produce one committed row; a failed/rolled-back
   attempt does not suppress later success.
7. HTTP success observes a commit, and ambiguous/lost-response replay is safe.
8. Permitted MQTT ingestion commits a row with topic-derived identity; test
   acknowledgement behavior separately rather than treating PUBACK as storage.
9. Disposable-DB failure/recovery, admission saturation, finite retry/timeout
   behavior, and shutdown match the accepted loss boundary.
10. Existing identity data survives migration; committed measurements survive
    application restart and credential changes; new readings resume.

Use real disposable MariaDB 11.8 for database evidence; never the live
`homemonitor` database. Prefix JUnit test methods with `test`. Only permitted-
operation integration tests and policy-only unit tests are allowed; no excluded
broker scenarios or claims of complete topic isolation.

## 8. Acceptance record

The owner selected **commit durability / pre-commit best-effort MQTT** and accepted
the detailed contract by merging PR #32 and closing #26. The full-field profile,
six-decimal numeric limits, per-second first-write-wins identity, and resource/retry
defaults are the baseline for #27–#30. The owner amended timestamp admission during
#27 to a configurable one-minute future allowance and configurable 2020 earliest
date. Implementation test evidence must still be recorded separately from the
design/source review.

## 9. Verification record — 2026-12-01

- Reviewed the local DTOs, mapper, service, controller, topic binding, and broker
  configuration against the baseline in section 2.
- Checked both Camel versions' Paho consumer/configuration sources for async
  dispatch, default manual-ack behavior, completion callbacks, clean sessions, and
  memory persistence. Reviewed Paho 1.2.5 automatic-ack dispatch separately.
- Checked the pinned firmware serializer, unit conversions, MQTT QoS, publication
  success rule, sample interval, buffering, and HTTP timeout/response handling.
- Checked the documented decimal capacity/scale/equality examples and year-9999
  timestamp boundary with independent Python arithmetic; checked relative
  documentation links and `git diff --check`.
- No application code, schema, live DB, credentials, or running container changed.
  No new transport failure scenario or persistence behavior was executed. Maven
  application tests were not run for this documentation-only task.
