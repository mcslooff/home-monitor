# Integration-test lifecycle and performance

## Database servers and isolation

Normal integration classes use `DatabaseFixtureExtension` to borrow one
MariaDB 11.8 server for the JUnit integration-test run. The server is a root-store
`AutoCloseable` resource, closed when that run ends, including failure paths.
It is **not** a persistent Testcontainers reusable container across Maven runs.

Each class has a separate logical database, initialized by the container's
`db/test/shared-databases.sql` entrypoint script:

- `identitystoreit`
- `httpusersecurityit`
- `mqttaccountsecurityit`
- `packagedapplicationit`
- `measurementstoreit`
- `adminbrowserit`
- `measurementreadit`

The migration class's database starts empty, so V4 seeding and the V4-to-V5
upgrade still run unchanged. Sharing a server does not mean sharing bootstrap
users, last-ADMIN state, device grants, measurement keys, or Flyway history.
New borrowing test classes must have a distinct database in that init script.
The fixture's `close()` cannot stop or pause a borrowed server.

`StorageFailureRecoveryIT` retains its **own** disposable server. A container
pause is server-wide; a separate database on the shared server would not isolate
the outage from other connection pools. Its cleanup unpauses the server and
closes its pool/container. No live database is used for these tests.

An explicitly configured external test database retains the prior URL/credential
behavior, including the separate empty migration URL. That path does not create
shared containers and skips the disposable-container pause case. It is not the
performance benchmark below.

## Spring context reuse

`AdminBrowserIT` shares one in-process application and one pinned Chromium
process across six cases, each with fresh browser contexts. It borrows the
shared database server rather than starting a container per case. Browser
installation now belongs to Maven's pre-integration-test phase (#179). The
historical benchmarks below used a preinstalled browser.
See [admin UI verification](admin-ui-verification.md) for reproduction and limits.
The third case from #63 verifies legacy-cookie retirement, the shared dashboard/
admin root session and joint logout with and without JavaScript; see
[dashboard security](dashboard-security.md). No extra server/container per variant.
Two #64 cases add a disposable live-reading refresh (also without JavaScript)
and a credential-free virtual-clock polling-policy harness; see
[live dashboard verification](dashboard-live.md). They reuse the same browser
process and application/database fixture.
The #65 case adds historical filters, SVG/table pagination and period selection,
including an older response racing a newer filter, mobile and no-JavaScript
fallback. The combined chart/table read is also exercised on the existing
million-row fixture without adding a database container or relaxing read budgets;
see [historical dashboard verification](dashboard-history.md).

Repository tests keep a class-level context and still clean their owned rows
after each test. Fresh contexts remain where they are part of the assertion:

- Identity and measurement repository reopen/restart checks.
- Recovery from intentionally closed pools.
- Alternate pool sizes, clock-policy configuration, and JDBC timezone tests;
  configuration is reset before another test can use the fixture.
- The V4 legacy context is separate from the V5 repository context.

`MeasurementReadIT` runs its one-million-row query fixture last. On the shared
disposable server, root-fixture disposal removes that entire test database;
deleting a million soon-to-be-discarded rows is not part of each test's cleanup.
For an explicitly supplied external test database, cleanup still selects only
the unique owned prefix's indexed IDs and deletes at most 500 keys per batch.
Other cases retain per-test cleanup. This ordering is intentional, unlike the
older randomized-order repository check recorded below.
See [bounded measurement query verification](measurement-queries.md).
The #62 aggregation extension keeps that lifecycle and the same two read
admission permits. Its final local `clean verify` passed 163 tests in 9m38s;
13 read/aggregation integration cases took 69.37s, including the million-row
fixture and repeated query observations. These are individual observations,
not a controlled speed comparison. See [aggregation verification and limits](measurement-aggregations.md).
Temporary console diagnostics and repeated timing loops were subsequently
removed after review; permanent tests retain their data/budget/query-plan
assertions. The recorded timings above describe the earlier measured runs,
not ongoing console reporting from every verification.

Repository/DB-reader/cleanup configurations exclude unused Camel auto-configuration
and are marked `@TestConfiguration`, so those exclusions cannot leak into the
real application through component scanning. The full HTTP/MQTT application
fixtures and all packaged application JVM starts retain real Camel/broker startup.

JUnit execution remains explicitly serial. JVM-global timezone changes and
application/broker lifecycle scenarios have not been redesigned for parallel
execution. Tests remain independently named/reported; no assertions or real
retry/timeout budgets are removed to make the run faster.

## Local benchmark — 2026-12-06

Same local host, Java 21, rootless Podman, disposable MariaDB 11.8, and
`mvn -B clean verify`. These are individual observed runs, not a statistical
benchmark or a hosted-CI speed guarantee; host load and warm caches vary.

| Version | Total Maven time | DB containers | In-process Boot starts | Result |
| --- | ---: | ---: | ---: | --- |
| #30 before optimization | 7m05s | 6 | 36 | 86 tests passed |
| Shared server with per-class databases | 5m42s | 2 | 36 | 88 tests passed |
| Shared server plus context reuse / unused Camel exclusion | 5m09s | 2 | 17 | 88 tests passed |

The two additional unit tests check distinct database URLs, borrower ownership,
name validation, and rejection of pause/resume on the borrowed server. Existing
39 integration tests and their restart/replay/security/failure assertions remain.
The first stage reduced observed total time by **83 seconds (19.5%)**. Container
startup alone fell from about **115 seconds to 31 seconds**.

The final stage saved another **33 seconds**, for **116 seconds (27.3%)** less
total time than baseline. It passed 49 unit/architecture and 39 integration tests
with zero failures, errors, skips, or Checkstyle violations. Zero-route Camel
starts fell to zero in the integration JVM, while real application/broker/JVM
restart scenarios remained. No Testcontainers containers remained after the run.

The existing coverage-summary script reported line **92.3%**, branch **79.6%**,
method **94.4%**, and instruction **93.5%**. Line/method/instruction counts were
unchanged from baseline; recorded branch coverage was 304/382 versus 305/382 in
the initial run. No coverage threshold or assertion was removed.

A separate fixed-seed randomized-method-order check passed all **22** repository/
failure integration tests (seed `30030`), with no failures, errors, or skips.
This exercised per-test cleanup and configuration reset with reused contexts in
a different method order. Its log is
`/tmp/opencode/home-monitor-30-random-order-verify.log`. The final standalone
Checkstyle check also passed after import-only cleanup.

External logs are under `/tmp/opencode/home-monitor-30-{full,shared-container,context-reuse}-verify.log`;
they are not committed. The initial full-run log has the exact name
`home-monitor-30-full-verify.log`.
