# Phase 2 — Durable measurement storage

## Goal and baseline

Phase 2 adds durable MariaDB storage for measurements. Phase 1 supplied secured
HTTP/MQTT ingestion and identity storage; it did not supply measurement storage.
The phase 1 `Bme680Service` queued, logged, and discarded measurements. #28
replaces that path with synchronous committed storage; replay identity is now
database-backed rather than an in-memory hash-code register.

The owner-approved development cutover on 2026-12-06 verified committed normal
`living-room` rows, ADMIN access, retention of a committed key, and fresh ingestion
after container restart. Disposable automated tests—not live failure injection—
verify DB failure/recovery. Neither establishes complete topic isolation or
lossless delivery. See the [verification/handoff record](measurement-storage-handoff.md).

## Implementation issues

#26–#29 are merged (storage PRs #33/#36/#38). #30 extends packaged-JVM
restart/replay/resumption evidence and completes the documentation handoff.
Its final optimized local clean verification passed 88 tests with zero failures/errors/skips
and zero Checkstyle violations; review/merge remains separate.
The owner separately authorized and performed the dev cutover through this
assistant; #30 work itself does not authorize another deployment or live restore.

| Order | Issue | Deliverable | Dependencies |
| --- | --- | --- | --- |
| 1 | [#26 — Measurement and delivery contract](https://github.com/mcslooff/home-monitor/issues/26) | Agree on fields, units, timestamps, duplicate/conflict rules, commit/acknowledgement semantics, and failure guarantees. | Phase 1 |
| 2 | [#27 — Schema and persistence adapter](https://github.com/mcslooff/home-monitor/issues/27) | Add an additive Flyway migration, constraints/indexes, repository port, JPA adapter, and MariaDB round-trip tests. | #26 |
| 3 | [#28 — Persist HTTP and MQTT ingestion](https://github.com/mcslooff/home-monitor/issues/28) | Replace log-and-discard with committed storage while preserving valid ingress contracts and MQTT topic-derived identity. | #26, #27; coordinate with #29 |
| 4 | [#29 — Replay and failure recovery](https://github.com/mcslooff/home-monitor/issues/29) | Implement deterministic replay/conflict handling, bounded retries/backpressure, failure signals, and shutdown behavior. | #26, #27; coordinate with #28 |
| 5 | [#30 — Verification and operational handoff](https://github.com/mcslooff/home-monitor/issues/30) | Verify committed rows across restart and DB recovery; document migration, backup/restore, rollout, and actual deployment evidence. | #26–#29 |

Implement #28 and #29 as a coherent ingestion change before operational rollout;
do not ship a partially wired path that discards failed writes or claims durable
success before its required commit point.

## Accepted decisions (#26)

The accepted [measurement storage contract](measurement-storage-contract.md)
records the source review and the owner's selected commit-durability boundary.
The [storage capability notes](measurement-store.md) describe #27's schema,
repository transactions, privileges, and disposable-database verification.

- Record device ID, station-name snapshot, device measurement time, server
  receipt time, temperature, humidity, pressure, gas resistance, and battery
  voltage. Confirm actual wire units and precision against DTOs and firmware.
- Define UTC representation, timestamp precision, required/optional values,
  numeric validation, and handling of delayed or invalid/future timestamps.
  Valid queued backlog must not be relabelled as a new measurement.
- Choose a deterministic duplicate identity, including what happens when values
  change for an existing identity. Do not assume device/time alone is sufficient
  before reviewing the source contract.
- State when HTTP success and MQTT acknowledgement occur relative to commit.
  Check real Camel/Paho behavior; PUBACK is not proof of durable storage.
- Choose bounded buffering/retry/backpressure and document any loss windows
  during outages, queue overflow, process failure, or shutdown. Exactly-once and
  lossless delivery are not presumed requirements or established guarantees.

## Engineering and verification constraints

- Keep domain/application logic framework-free and persistence in adapters.
  Custom SQL in Java belongs only in repository `@Query` declarations.
- Use new Flyway migrations; preserve existing identity data and applied V1–V4
  migrations. Historical measurements must survive credential lifecycle changes.
- Preserve authentication, exact-topic subscriptions, topic-derived MQTT source
  identity, and valid HTTP/DTO behavior unless an explicit compatibility decision
  is agreed. Keep the demo producer disabled by default.
- Use focused unit tests and real disposable MariaDB 11.8 integration tests.
  Assert stored rows and transaction results, not only logs. Prefix every JUnit
  test method with `test`.
- Exercise permitted operations and policy-only tests. Do not add cross-device
  publishing, wildcard subscriptions, unauthorized retained writes, or broker
  bypass tests. Leave Moquette unchanged and retain its documented limitations.
- Do not run automated tests against the live `homemonitor` database. Keep secrets
  outside the repository and image context.

## Completion and release

Phase 2 is complete when agreed records are committed correctly, survive an
application restart, and duplicate/failure recovery follows the documented
contract. Verify fresh ingestion after restart and upgrade from the phase 1
schema. Record automated results separately from an actual approved deployment.

The operational handoff must cover privileges, coherent identity/measurement
backups, restore compatibility, failure signals, and known delivery gaps. Preparing
these issues does not authorize a deployment, destructive migration rollback, or
restore over valuable data.

Dashboards, public history APIs, additional sources, correlations, aggregation,
and a retention/partitioning platform are outside this phase.
