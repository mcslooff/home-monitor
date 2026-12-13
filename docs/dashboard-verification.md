# Dashboardverificatie (#66)

Deze taak verifieert het bestaande [dashboardcontract](dashboard-contract.md)
na #61–#65 en #75/#76. Geen nieuwe functionaliteit, schema, broker, grants
of dependencies. De verificatietests doen geen live deployment; de later
afzonderlijk gevraagde uitrol staat onderaan. De eerder door de eigenaar gevraagde
UI-vereenvoudiging blijft leidend: historie heeft geen meetrijtabel meer;
het periodeoverzicht behoudt de tabellen met statistieken.

## Bewijsmatrix

| Onderwerp | Bewijs |
| --- | --- |
| USER/ADMIN/USER+ADMIN/SENSOR en combinaties | `HttpUserSecurityIT.testDashboardRoleMatrixCoversFullPagesFragmentsAndUnimplementedDataPaths`; overzicht/detail én directe historie-/periode-URLs; full/HX dezelfde rollen, HX verleent geen vertrouwen |
| Anoniem/ontbrekende sessie en ingetrokken sessie | Loginredirect voor volledige pagina, 401 + HX-Redirect voor fragment; geen SVG/meetwaarden of informatie over bronbestaan. Een echte dertigminuten-idle blijft apart onbewezen |
| CSRF/sessiefixatie/gedeelde login/logout | Bestaande `testDashboardLoginCsrfFixationSharedLogoutAndLegacyCookieExpiry` en echte Chromium-smoke; GET logout en POST zonder token afgewezen |
| Lock/unlock, reset, rolintrekking, delete | Bestaande dashboard-/beheerlifecyclecases plus nieuwe `testHistoricalFullAndFragmentRequestsRejectEveryRevokedSessionWithoutRevealingSourceExistence`: alle vier wijzigingen op beide historische routes, full/HX, elk eigen oude sessie |
| Basic/SENSOR gescheiden van cookie | Bestaande `testRootBrowserSessionCannotAuthenticateOrOverrideBasicApiRequests`, API-/MQTT-/packaged-regressies; browsercookie maakt geen API-authenticatie |
| Latest/backlog/case/deleted identity/paginering/UTC | Bestaande `MeasurementReadIT`, zonder nieuwe bron-/accountlookup per rij |
| DST/kalender/afronding/600 grens en gaten | Bestaande MariaDB-/domein-/grafiekcases: 23/25 uur, ISO-week, maand/kwartaal/jaar, sampleweging, extrema en halfopen grenzen |
| Database- en capaciteitsfout, geen leeg succes | Echte adapter/poolfouten + HTTP 503 zonder succestijd/diagnostiek; derde read afgewezen vóór SQL; bestaande fout-/interruptcases bewijzen permitvrijgave |
| Bron-/punt-/periode-/responsebudget | Nieuwe HTTP full/HX-case met 100 bronnen × 14 waarden, 600 grafiekpunten, 600 periodes × vijf statistieken; daadwerkelijke UTF-8-bytes in JSON, 601 periodes is veilige 400 |
| Queryplan en dataset | Bestaande miljoenrijenfixture, 20 ongelijke bronnen, echte bron/tijd-indexkeuze in EXPLAIN; 50.000/50.001 en 200.000/200.001 probes behouden |
| Gemengde lees-/write-/identitydruk | Dezelfde fixture/pool: twee normale dashboardreads + één normale atomische store + één bestaande identitylookup, 20 gesynchroniseerde rondes; onafhankelijke probes voltooien ook terwijl twee echte readtransacties gecontroleerd openstaan |
| Browser/JS-loos/focus/mobiel | Bestaande kleine, vastgezette Playwright Java/JUnit-smoke; echte login, live/handmatig verversen, opgeslagen berekeningen en richtingpijlen, filters, grafiek, periodetabel, logout en fallback |
| Oude response/netwerkfout/503 | Bestaande identiteitsswap- en klokcases; historische filterflow uitgebreid met request-abort (eerdere grafiek + expliciete foutmelding), herstel en 503 zonder SVG/stale-success |
| Privacy | Geen screenshots, traces, HAR, video, storage-state of meetpayloads in artifacts; geredigeerde browserfouten, alleen disposable data |

Er wordt geen oude raw-tabel in de UI teruggebracht om een historisch
issuecriterium letterlijk te laten passen. Het bestaande backend-history/
cursorcontract blijft apart getest. De negen afgeleide resultaten blijven
buiten de historische metriekkeuze, zoals door de eigenaar afgesproken.

## Reproduceerbaar uitvoeren

Java 21, Maven, de vastgezette Playwright-browser en disposable MariaDB 11.8.
De [bestaande testconfiguratie](admin-ui-verification.md) blijft gelden.

```sh
mvn -B exec:java -Dexec.args="install --only-shell chromium"
mvn -B clean verify
python3 .github/scripts/coverage-summary.py
```

Voor rootless Podman:

```sh
export DOCKER_HOST="unix://${XDG_RUNTIME_DIR}/podman/podman.sock"
export TESTCONTAINERS_RYUK_DISABLED=true
```

Geen `TEST_DATABASE_URL` naar een huis-/live database instellen. Normale
integratieklassen delen de bestaande disposable server, met eigen database
per klasse. Geen extra containers per browsercase of benchmark. De bestaande
serverbrede uitvaltest behoudt zijn eigen disposable server. Timezone- en
lifecycletests blijven serieel.

## Meetopzet en artifacts

`MeasurementReadIT.testMillionRowQueryPlansAndBudgets` hergebruikt de reeds
bestaande 1.000.000-rijenfixture: grootste bron 200.001 rijen, overige 799.999
verdeeld over negentien bronnen. Er komen alleen enkele normale, eigen
write-/identityprobes bij; geen extra miljoenrijenfixture.

Per representatief datapad: één eerste observatie en twintig daaropvolgende
metingen. Pad/resultaat en maximaal SQL-aantal worden gecontroleerd:

| Pad | Begrensde uitkomst | SQL-budget |
| --- | --- | --- |
| Bronoverzicht | twintig bronnen in deze dataset | 1 |
| Latest | één bronrij | 1 |
| Backend-historie | 200.000 toegestane samples, pagina van 100 | 2 |
| Ruwe grafiek | 600 punten | 2 |
| Automatische aggregatie | 50.000 onderliggende samples | 3 |
| Minuutperiodes | 600 buckets / 36.000 onderliggende samples | 3 |

Daarna twintig rondes van twee reads, één store en één identitylookup in
dezelfde bestaande pool. Een latch start vier daadwerkelijk gereedstaande
workers samen; geen willekeurige sleeps, leesqueue, lange loadtest of burst
met onbeperkte clients. Per-operatie SQL-aantallen worden **niet** uit gedeelde
Hibernate-counters aan individuele concurrente threads toegeschreven.

Een aparte korte coördinatieproef houdt twee echte readtransacties na hun
budgetprobe open. De derde read krijgt CAPACITY zonder SQL; write en
identitylookup voltooien vóór de readtransacties worden vrijgegeven. Deze
kunstmatige wachttijd hoort niet bij de latency-waarnemingen.

De referentiestreefwaarde uit D4 is warm p95 ≤ 1 s. De rapportage gebruikt de
nearest-rank p95 van twintig waarnemingen, bewaart alle duren/min/max, en geeft
aan of die streefwaarde is gehaald. Dit is geen nieuwe arbitraire CI-timinggrens
of universele prestatiegarantie; bestaande SQL-/connect-/transactielimieten
worden niet verruimd.

**De eerste observatie is niet bewezen cold-cache.** Seeding en EXPLAIN kunnen
databasepagina's al verwarmen. Er is bewust geen buffer-pool-/OS-cache-reset
op de gedeelde server en geen koude- of stroomverliesgarantie.

Na uitvoering:

- `target/dashboard-query-evidence.json`: dataset/pool/JVM-omgeving, gecontroleerde
  EXPLAIN-plannen met generieke fixture-ID, eerste/warm/gemengd tijden en querybudgetten.
- `target/dashboard-response-evidence.json`: aantallen en bytes van full/HX
  bij 100 bronnen, 600 punten en 600 periodes. Geen response-inhoud.
- `target/site/coverage-summary.json`: bestaande numerieke JaCoCo-samenvatting.

De bestaande CI uploadt de twee dashboardrapporten als `dashboard-verification`
met zeven dagen retentie. Ontbreken ze doordat een eerdere test faalt, dan is er
geen stilzwijgend meetbewijs; geen browserfallback/skip of wijziging van CI-gates.

## Grenzen

Geen live load-/account-/credentialtests of deployment. Geen Moquette-wijziging
of uitgesloten netwerkoperaties. Geen claim over onbeperkte clients, maximale
acht writers, langdurige fairness, echte dertigminuten-idle, andere browsers,
volledige toegankelijkheid, TLS/proxy of disk-/stroomverlies.
De identityprobe is een repositorylookup in dezelfde pool, geen benchmark van
de volledige BCrypt-/HTTP-authenticatieketen. Fysiek cold-cache gedrag blijft
onbewezen. Response-bytes zijn waarnemingen bij bestaande aantalsgrenzen,
geen stil geïntroduceerde absolute byte- of end-to-endlimiet.

## Resultaat — 13 december 2026

**`mvn -B clean verify`: 208 tests geslaagd** (115 unit/architectuur + 93
integratie), nul fouten/skips/Checkstyle-overtredingen; **9:31 min.**
De bestaande coverage-samenvatting is uitgevoerd zonder nieuwe drempels:
regels 94,7%, branches 84,4%, methoden 97,2%, instructies 95,8%.
Ook actionlint en de vier bestaande CI-filtertests slagen.

Referentie: Linux aarch64, vier beschikbare processors, Java 21.0.13.1,
test-JVM maximumheap circa 2 GiB, disposable MariaDB 11.8 en de bestaande
Hikari-pool van tien connecties. Geen bewijs voor dezelfde latency op andere
hardware. Per rij twintig warmmetingen; gemengd twintig gezamenlijke starts.

| Pad | Eerste observatie ms | Warm p95 ms | Gemengd p95 ms | Max. gemengd ms |
| --- | ---: | ---: | ---: | ---: |
| Bronoverzicht | 9,99 | 3,75 | — | — |
| Latest | 2,14 | 3,06 | — | — |
| Backend-historie, 200.000 samples / 100 rijen | 107,44 | 109,04 | — | — |
| Ruwe grafiek, 600 punten | 11,64 | 14,74 | — | — |
| Reeks, 50.000 samples | 423,64 | 436,54 | 449,67 | 489,89 |
| 600 minuutperiodes | 332,34 | 341,29 | 360,53 | 392,78 |
| Normale store | 3,64 | 2,95 | 14,66 | 21,10 |
| Identitylookup | 6,03 | 1,66 | 4,82 | 5,99 |

Alle gemeten warme/gemengde p95-waarden voldoen aan de referentiestreefwaarde
van één seconde. Gemengde writes/lookups zijn wel trager dan baseline; geen
claim van nul beïnvloeding of langdurige fairness. De gecontroleerde
verzadigingsproef bevestigt afwijzing van de derde read vóór SQL, en succesvolle
write/identitylookup voordat de twee readtransacties vrijgegeven worden.
De verwachte één/twee/drie-statementbudgetten en echte indexkeuze zijn bevestigd.

| HTTP-weergave | Full bytes | HX-fragment bytes | Omvang |
| --- | ---: | ---: | --- |
| Actuele bronnen | 355.051 | 352.960 | 100 bronnen × 14 waarden |
| Historische grafiek | 59.903 | 58.036 | 600 punten, geen meetrijtabel |
| Periodeoverzicht | 845.863 | 843.996 | 600 periodes, vijf statistiekrijen per periode |

601 periodes geeft veilige 400. Deze responsmetingen hebben vaste
fixturelabels/waarden; maximale veldlengtes of een transportbreed bytebudget
zijn niet afzonderlijk bewezen. De aantalslimieten blijven bepalend.

Log buiten Git: `/tmp/opencode/home-monitor-66-full-verify.log`.
De twee JSON-meetrapporten en de JaCoCo-samenvatting staan onder `target/`;
CI-publicatie van deze nieuwe branch is nog niet aangetoond.
Tijdens de verificatie is niets op `home-monitor-dev` gewijzigd of gedeployd.

## Afzonderlijk goedgekeurde lokale deployment

Op 13 december 2026 op verzoek van de eigenaar uitgerold naar
`home-monitor-dev`, image `localhost/home-monitor:verify66-46c79859a9a5`.
Op expliciet verzoek **geen nieuwe regressierun en geen JAR-herbouw**:
het artifact uit de geslaagde 208-test-run is gebruikt. Bronmanifest en
verpakte classes/resources/JAR-hash zijn gecontroleerd. Applicatieclasses,
templates, assets, migraties en configuratie zijn byte-identiek aan de
voorgaande functionele release; #66 is verificatie-/CI-/documentatiewerk.

Versleutelde backup geïsoleerd hersteld en op inhoud vergeleken; shutdown
`drained=true pending=0`. Alle 43.118 bestaande ruwe/afgeleide rijen,
accounts/grants/reservaties/locks, migratiehistorie en compleet V9-
backfillcheckpoint behouden. Nieuwe normale `living-room`-metingen bevestigd.
Geen schema-, account-, rol-, grant-, credential- of LAN/MQTT-wijziging.
Vorige V9-container gestopt bewaard voor compatibel herstel; geen live restore
of downgrade.

Korte read-only LAN-smoke bevestigt beheer, login/headings, assets, gedeelde
sessie/logout, cookie-only API 401 en ADMIN-only 403 zonder meetdata op dashboard/
historie/periodes. Live USER-weergave is wegens het bestaande ADMIN-only
operatoraccount niet opnieuw geobserveerd; daarvoor geldt het disposable
browser-/HTTP-bewijs. Geen live load-/accounttest of privacygevoelige captures.

Privé-uitrolrecord buiten Git:
`/home/pixy/.local/state/home-monitor/backups/deployment-verify66-20261213T165353Z.json`.
