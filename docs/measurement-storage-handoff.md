# Phase 2 — verification and operational handoff (#30)

This records evidence, not a new delivery guarantee. The
[accepted contract](measurement-storage-contract.md), [storage reference](measurement-store.md),
and [operations runbook](operations.md) remain authoritative. There is no dashboard,
public history API, retention job, or new broker/firmware functionality in this phase.

## Automated evidence

**PASS — 2026-12-06:** final optimized `mvn -B clean verify` completed with **88 tests**
(49 unit/architecture and 39 integration), zero failures, errors, skips, and
Checkstyle violations, using disposable MariaDB 11.8. The packaged test now
includes the additional real JVM restart/replay/resumption assertions. Two new
unit tests validate shared-database fixture ownership/isolation guards; the
39 integration-test methods and their assertions remain. Hosted CI for these
#30 changes is not yet verified.

The existing CI summary script, `python3 .github/scripts/coverage-summary.py`,
reported the following clean-run JaCoCo results:

| Metric | Coverage | Covered / total |
| --- | ---: | ---: |
| Line | 92.3% | 718 / 778 |
| Branch | 79.6% | 304 / 382 |
| Method | 94.4% | 237 / 251 |
| Instruction | 93.5% | 3903 / 4176 |

These are whole-application instrumented-process figures, not a threshold or a
claim that every failure mode is covered. Local Markdown link-target checks and
`git diff --check` also passed. The full verification log is retained externally
at `/tmp/opencode/home-monitor-30-context-reuse-verify.log`, not checked into Git.
The initial 86-test, six-container run is retained as
`/tmp/opencode/home-monitor-30-full-verify.log`; timing and lifecycle comparisons
are recorded in [test performance](test-performance.md).

| Requirement | Evidence / boundary |
| --- | --- |
| Permitted MQTT and authorized HTTP reach committed storage | `PackagedApplicationIT` reads exact values and UTC times through an independent MariaDB connection; HTTP success is checked before any DB polling. |
| Real application restart retains history | The packaged test stops the ingestion JVM, starts a new JVM against the same DB and credentials/topics, and compares row IDs, all readings, source metadata, and both timestamps for HTTP/MQTT rows. |
| Replay and fresh ingestion after restart | A permitted identical MQTT replay retains the same row/content/count; a fresh reading then commits through Camel with the original DEVICE/SERVICE configuration. A duplicate log is only a synchronization signal, not the persistence assertion. |
| Unique races / conflicts / failed writes | `MeasurementStoreIT` verifies concurrent inserts, restart replay, scale-insensitive values, first-write-wins conflicts, rollback and later success, and credential-independent history. |
| Phase 1 upgrade | A separate empty MariaDB is migrated to V4, populated with identity/role/grant/generation data, upgraded to V5, and checked by `MeasurementStoreIT`. Packaged tests separately cover ingestion on the resulting schema shape; the approved dev cutover below exercised an actual V4-to-V5 application start. |
| Bounded DB outage/recovery | `StorageFailureRecoveryIT` freezes only its own disposable DB, observes failed single-attempt HTTP-use-case and three-attempt MQTT-use-case calls, then verifies commit/replay after recovery. No live outage is induced. |
| Unknown commit confirmation | A failure is injected after a real commit, then replay resolves as duplicate. This is not a physically timed network cut during COMMIT. |
| Timeouts / capacity / shutdown | Real pool/session/statement/contended-insert limits; shared eight-call capacity, exact backoffs, interrupt release, and Spring context-close ordering tests. Whole-second JDBC deadline rounding can surface terminal 1969 before retryable 1205. |
| Existing security / compatibility | Existing identity, permitted broker operations, HTTP role/security, timestamp policy, and architecture tests remain part of `mvn clean verify`. |

Use disposable MariaDB **11.8**, not the dev `homemonitor` database. An explicitly
supplied external **test** database skips only the disposable-container freeze
case; it also needs a distinct empty migration database. See the storage reference.

JaCoCo reports are `target/site/jacoco/index.html` and `jacoco.xml`. No new threshold
is introduced. Child packaged JVMs are **not instrumented**, so their additional
assertions provide functional evidence, not extra application line coverage.

## Approved local dev cutover — 2026-12-06

This was explicitly authorized by the owner before #30 work began. It is separate
from automated tests and does not authorize another deployment, outage, restore
over valuable data, or credential mutation.

| Observation | Result |
| --- | --- |
| Source | Merged `df81b6f1ef0fb732ba585b982f03e127868e1b05` (PR #38); no #30 runtime code changes. |
| Image | `localhost/home-monitor:dev-df81b6f`, ID `cd752457b8bdbcacf258ad4cdc5c09cd397f6fedc7c3ad8506fb9e131c8ec687`; successful clean-snapshot image build. Registry-qualified base image names were a build-only adjustment. |
| Runtime | `home-monitor-dev`, non-root UID/GID 1000, host network, read-only external secrets; HTTP loopback 8180, MQTT trusted-network 1883. Producer disabled; exact `sensors/living-room/measur` consumer. |
| Preflight | Schema V4; one HTTP user, two MQTT identities. Both ADMIN APIs returned 200. Host `NTP=yes`, `NTPSynchronized=yes`. |
| Backup before migration | A coherent single-transaction V4 dump was AES-256 encrypted, decrypt/integrity checked, and restored into a separate network-isolated disposable MariaDB 11.8. Restored V4 and HTTP-user/role/MQTT-identity/grant counts were 1/1/2/2. |
| Migration / device | V5 applied; normal physical `living-room` publications committed rows with topic-derived identity. At the first check, four rows existed; latest measured UTC `11:18:28`, received UTC `11:18:28.683`, receipt age one second. No synthetic live publication was used. |
| Controlled restart | Seven committed device rows before restart, nine after recovery. A previously committed key remained; fresh MQTT ingestion resumed with unchanged credentials/topics. |
| Operational signals | Both ADMIN APIs returned 200 after restart; `Measurement shutdown drained=true pending=0`; no `storage_failed` observed during the cutover/restart window. Mounted secret values were checked for absence from logs without printing them. |
| Retained artifacts | Previous image `974dca8f7223c7dad2c93e736c89dce75b9cb66cc8e6d4cbbedd3e2712032d5e`, stopped container `home-monitor-dev-before-storage-20261206T111515Z`, encrypted backup and protected separate key. Unrelated `open-webui` was untouched. |

The private deployment record is
`$HOME/.local/state/home-monitor/backups/deployment-20261206T111515Z.json`.
It references the encrypted archive, checksum, and separately protected key; no
secret values or database dumps belong in Git, logs, or PRs. Protect and retain
both the key and archive according to the operator's backup policy.

**The restored pre-upgrade backup has no measurement table/history.** It proves
the V4 backup was usable, not that post-cutover history has been backed up or
restored. Future coherent backups must include V5/history and the current
identity state. A post-V5 backup/restore exercise and off-host archive/key
retention remain operator follow-ups; this task has not performed them on live data.

The retained phase-1 container is an artifact, **not an approved durable-ingestion
rollback**: its old HTTP success path does not mean committed measurement storage.
Do not silently re-enable it as the phase-2 service or downgrade/drop V5. Prefer
a compatible forward fix, or an explicitly approved restore to an isolated target
followed by reconciliation. See the runbook.

## Remaining limits and operator handoff

- Current MQTT firmware publishes QoS 0; broker sessions/storage and client queues
  are not a durable application handoff. Reconnect is not historical catch-up.
  MQTT may lose uncommitted records during DB failure, overload, maintenance, or
  termination. HTTP may replay an uncertain commit; neither path overwrites history.
- MariaDB preflight reported `innodb_flush_log_at_trx_commit=1` and `sync_binlog=0`.
  This is configuration evidence, not a power-loss, storage-hardware, binary-log
  recovery, or replication guarantee. Binary-log enablement and recovery behavior
  were not established by that observation.
- Forced process kill during a transaction, disk/power loss, live DB outage,
  wire-level PUBACK timing, and backup restoration of post-cutover history remain
  unverified. Automated committed-row checks do not prove these stronger guarantees.
- Only one physical sensor was verified. The older two-device firmware/hardware
  checklist is not evidence that a second physical device was cut over. Current
  firmware capabilities were previously reviewed at `5b86cdcaec6b7a2769764e4e01825f69f696e671`;
  no new flash, EEPROM migration, or firmware fingerprint check was performed here.
- Only one HTTP user was present at cutover. Arrange a second ADMIN and remove
  bootstrap secret injection after confirming recovery access; neither change was
  silently performed. Assess least-privilege separation for migration/runtime/backup
  accounts and verify effective settings before any subsequent rollout.
- Private trusted network only. No TLS/public exposure or complete topic-isolation
  claim; accepted Moquette limitations and excluded network scenarios remain.

Phase 2's implementation completion is committed, repository-retrievable rows
with tested replay/failure semantics and documented operational evidence—not a
dashboard, a queue-drain message, or completion of every future backup/security
operational task. Ticket closure/review remains the owner's decision.
