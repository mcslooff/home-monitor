# Browser-, security- en compatibiliteitsverificatie (#47)

De vaste beheerinterface-smoke draait met Java/JUnit in Maven `verify` en de
bestaande CI. Geen aparte Node-/SPA-build en geen live installatie of accounts.
De applicatiecode, broker en het toegangsbeleid veranderen niet.

Dit document beschrijft de oorspronkelijke #47-baseline. De
[dashboardsecurity-uitbreiding uit #63](dashboard-security.md) voegt een derde
vaste browsercase toe en controleert de nieuwe rootcookie/gedeelde login;
de historische #47-test- en uitrolresultaten hieronder blijven afzonderlijk bewijs.

## Installeren en uitvoeren

Playwright Java is test-only vastgezet op **1.66.0** in `pom.xml`. De CLI
installeert de bij die versie behorende Chromium Headless Shell. De tests
gebruiken geen systeembrowser of executable-path-override. Installeer na een
Playwright-update ook de bijbehorende browser opnieuw.
Installeer de bijbehorende browser expliciet vóór de eerste `verify`:

```sh
mvn -B exec:java -Dexec.args="install --only-shell chromium"
```

Op een geschikte Linux-testmachine zonder de vereiste OS-bibliotheken kan de
CLI die installeren met `install --with-deps --only-shell chromium`.
Dit kan systeembeheerrechten vereisen. CI doet dit expliciet op `ubuntu-24.04`.
Een ontbrekende browser/bibliotheek veroorzaakt een testfout, geen skip of
stilzwijgende download tijdens een test.

Met JDK 21 en een Docker-compatibele testomgeving:

```sh
mvn -B clean verify
python3 .github/scripts/coverage-summary.py
```

Voor rootless Podman blijft de bestaande configuratie gelden:

```sh
export DOCKER_HOST="unix://${XDG_RUNTIME_DIR}/podman/podman.sock"
export TESTCONTAINERS_RYUK_DISABLED=true
mvn -B clean verify
python3 .github/scripts/coverage-summary.py
```

Gerichte browser-/securitycontrole:

```sh
mvn -B -Dtest=BrowserSmokeChecksTest -Dit.test=AdminBrowserIT,HttpUserSecurityIT verify
```

`mvn test` blijft unit-only. Browsercases heten `*IT` en draaien via Failsafe.
De browserinstallatie is een afzonderlijke Maven-opdracht, niet een impliciete
testvoorwaarde die bij ontbreken overgeslagen wordt.

## Fixture en levenscyclus

`AdminBrowserIT` leent via `DatabaseFixtureExtension` de bestaande gedeelde
disposable MariaDB 11.8-server, met eigen database `adminbrowserit`. De twee
browsercases delen één echte Spring Boot-app en één Chromium-proces, maar
gebruiken ieder een verse browsercontext. Geen container per browsercase.

De app draait in de JaCoCo-geïnstrumenteerde integratie-JVM, op loopback met een
ephemere HTTP-poort en afzonderlijke MQTT-poort. De echte broker en Camel starten;
consumer en demo-producer blijven uit. Er zijn geen nieuwe MQTT-netwerkprobes.
De Spring-omgeving erft geen systeem-/environmentconfiguratie van de ontwikkelaar;
DB-/bootstrapinstellingen komen uit de fixture en gegenereerde testdata.

Ook bij fouten sluiten browser, app en fixture. Opruiming selecteert uitsluitend
de unieke suiteprefix, ook bij de bestaande externe test-DB-optie. Daarvoor
blijft een aparte lege testdatabase vereist: nooit een operationele database.
Er zijn geen account-/credentialmutaties op `home-monitor-dev`.

JUnit/lifecycle en Playwright blijven op dezelfde thread en serieel. De
serverbrede uitvaltest behoudt zijn eigen container; timezone-, restart- en
concurrencytests worden niet parallel gemaakt.

## Bewijsmatrix

| Grens/gedrag | Geschikt bewijs |
| --- | --- |
| Echte login, navigatie, cookiepad/HttpOnly/SameSite, logout en back/refresh | `AdminBrowserIT` met vastgezette Chromium |
| HTTP-account aanmaken met gecombineerde rollen, echte HTMX-validatie/400/focus en rollenupdate/redirect, verwijderen | Browser met JavaScript; requestheader en `HX-Redirect` worden gecontroleerd |
| Volledige-paginafallback | Verse browsercontext zonder JavaScript, normale HTTP-accountformulieren en MQTT-aanmaak |
| MQTT-aanmaken/roteren, eenmalige POST-secret, no-store, geen HTMX-uitgifte | Browser met JavaScript |
| Na secretpagina verlaten, terug en vernieuwen | Secret blijft weg; POST-tellers bewijzen geen tweede create/rotatie |
| POST-refresh zonder JavaScript | Expliciete resubmit krijgt 409; geen tweede uitgifte of secret in foutpagina |
| Geen browsercookie-auth op stateless API | Echte browsercontext naar Basic-API geeft 401; bredere API-matrix blijft MockMvc |
| Directe pagina-/fragmentmutaties, ADMIN/CSRF, ongeldige invoer, conflicten, onzekere fout, nonce/replay | Bestaande policy-/adapter-/MockMvc-tests uit #42/#45/#46, plus expliciete HX-mutatiegrenzen |
| Reset/lock/delete/rolwijziging trekt bestaande sessies in, lock→unlock herleeft niet | `HttpUserSecurityIT` en `BrowserSessionFilterTest` |
| Eigen-accountregels, laatste-ADMIN-concurrency, reserveringen en historie-/MQTT-identiteitsbehoud | Bestaand #43-bewijs op service-/disposable-DB-niveau |
| Normale MQTT-reconnect/revocatie en duurzame HTTP/MQTT-opslag/replay/restart | Bestaande broker-, packaged-JAR- en opslag-/herstelsuites |

Een HX-header geeft nooit rechten. De extra MockMvc-case controleert een
CSRF-loze fragmentmutatie, stale login na rolintrekking, actuele niet-ADMIN en
ontbrekende login. Er gaat geen accountmutatie door. De bestaande
volledige-pagina- en sessierevisietests blijven behouden.

## Gevoelige testdata en artifacts

- Alleen gegenereerde disposable accounts, wachtwoorden en MQTT-secrets.
  Geen testparameters of datagedreven testnamen met credentials.
- Geen screenshots, traces, HAR, video of storage-state-bestanden in deze suite.
  CI uploadt uitsluitend het bestaande `target/site/`-coverage-artifact.
- Driverdebugging/inspector en automatische browserdownload zijn expliciet uit.
  `BrowserSmokeChecks` laat fouten falen met vaste fase, bronregel en fouttype,
  zonder Playwright-calllogs, verworpen waarden, cause of suppressed exceptions.
  Unitregressies dekken ook gevoelige cleanup-exceptions.
- Asserties op credentialvelden gebruiken booleans met vaste meldingen, geen
  expected/actual-output met een secret. Passwordvrije fout-/GET-responses en
  verdwenen secretvelden worden gecontroleerd.
- Geen HTML-/credentialcache in local/session storage. HTMX 4.0.2 gebruikt
  volledige-paginaherlaadacties bij history traversal (`history: "reload"`).
  De test controleert dat beide opslagruimten leeg blijven en terug/refresh
  geen geheim herstelt. Zie de [HTMX 4-migratie](htmx4-migration.md).
- Geen gevoelige browserdocumenten dumpen voor diagnose. Geheimen bestaan alleen
  in testgeheugen en tijdens de toegestane eenmalige POST-uitgifte.

## Coverage, looptijd en grenzen

Checkstyle en de bestaande numerieke coverage-samenvatting blijven behouden.
Geen nieuwe dekkingsdrempel. Browserrequests tellen mee via de applicatie in de
integratie-JVM; bestaande packaged-JAR-kindprocessen blijven niet-geïnstrumenteerd.
De percentages meten Java-code, niet JavaScript/CSS/HTML-dekking.
De expliciete browserinstallatie valt buiten de gemeten `verify`-looptijd.

De smoke is bewust klein: geen browserherhaling van alle storage-, concurrency-,
SERVICE-provisioning- of sessiepermutaties. Andere browsers, volledige
toegankelijkheid, echte HTTPS/proxycookies, 30 minuten echte idle-timeout,
herstel na stroom-/diskverlies en browserinterne geheugencaches/
wachtwoordmanagers zijn niet end-to-end aangetoond.

Moquette blijft ongewijzigd, uitsluitend voor het private vertrouwde netwerk,
zonder garantie van volledige topicisolatie of verliesvrije levering. Geen
cross-device publicatie, wildcard-subscriptions, ongeautoriseerde retained
writes of broker-bypass-tests. Dit issue geeft geen toestemming voor een
uitrol of echte account-/credentialmutaties.

## Lokale verificatie (12 december 2026)

- `mvn -B clean verify` met rootless Podman: **139 tests geslaagd**
  (77 unit/architectuur + 62 integratie), nul failures/errors/skips en nul
  Checkstyle-overtredingen. Bestaande API-/ingestie-/replay-/revocatie-,
  historie-/concurrency- en packaged-restartsuites blijven groen.
- Totale Maven-looptijd **7 min. 3 sec.** De twee browsercases namen als suite
  **16,84 sec.** in beslag, inclusief hun applicatie-/browserlifecycle, met de
  gedeelde DB-server al beschikbaar. Een losse gerichte browser/privacy-run
  slaagde ook: 4 tests, 1 min. 24 sec. Maven-tijd; browsersuite 52,29 sec. met
  een nieuwe gedeelde fixture. Dit zijn afzonderlijke lokale waarnemingen met
  warme Maven-/browsercaches, geen statistische vergelijking of CI-tijdgarantie.
- De bestaande coverage-samenvatting is uitgevoerd:

| Metric | Dekking | Gedekt / totaal |
| --- | ---: | ---: |
| Line | 93,7% | 1259 / 1343 |
| Branch | 82,5% | 525 / 636 |
| Method | 96,0% | 383 / 399 |
| Instruction | 94,9% | 6873 / 7240 |

- De vier bestaande CI-wijzigingsfiltertests, relatieve documentatielinks en
  `git diff --check` zijn geslaagd.
- Chromium revision 1200 is expliciet geïnstalleerd en gebruikt op de lokale
  Linux/ARM64-host. Na publicatie is ook de
  [hosted PR-build op Ubuntu 24.04](https://github.com/mcslooff/home-monitor/actions/runs/48967174600/job/150609534293)
  geslaagd voor `cb191255e5ad96a7d6c0660566418fd371f391a7` (12 december 2026).
  Het [handoff-register](admin-ui-handoff.md#verificatieregister) scheidt dit
  testbewijs van de apart goedgekeurde installatie en resterende operatoracties.
- Voor deze verificatie geen uitrol of live account-/credentialmutaties.
  De later afzonderlijk opgedragen devinstallatie staat hieronder. Logs staan buiten Git onder
  `/tmp/opencode/home-monitor-47-*`; er zijn geen browsertraces/screenshots
  vastgelegd of als artifact toegevoegd.

## Afzonderlijk goedgekeurde lokale installatie (12 december 2026)

Op expliciet verzoek van de eigenaar draait `home-monitor-dev` nu
`localhost/home-monitor:ui47-685bebc0fd29`, gebouwd uit de JAR van de
139-test-`clean verify` bij commit `cb191255e5ad96a7d6c0660566418fd371f391a7`.
PR #57 was bij de aanvraag nog open en de hosted CI liep nog; deze installatie
gebruikt de lokaal geverifieerde brancheversie, niet een ongemelde merge.

- Alle runtimeklassen, ook dependencyclasses, en de applicatieresources zijn
  bytegelijk aan de vorige installatie. Playwright is test-only en niet
  opgenomen in de runtime-JAR. Dit is geen functionele UI-/policywijziging.
- Image en container-JAR hebben dezelfde artifactchecksum. Migratiebestanden en
  `application.yml` zijn ongewijzigd; database blijft V8.
- Bestaande LAN-binding **192.168.1.92:8180**, hostnetwerk, MQTT 1883,
  keep-id/UID/GID, read-only secretmount en volledige runtimeconfiguratie
  behouden. Consumer blijft `sensors/living-room/measur`; producer blijft uit.
  Geen secrets, gebruikers, accountrechten of firewallregels gewijzigd.
- Graceful stop met bevestigde `drained=true pending=0`. Een actuele volledige
  databaseback-up is versleuteld en naar een afzonderlijke MariaDB met
  `--network=none` hersteld/gecontroleerd. Alle gegevens kwamen overeen met de
  gestopte bron; geen restore over live data.
- Alle **32450** bestaande meetrijen bleven exact behouden, inclusief waarden
  en tijdstippen. Identiteiten, rollen/rechten, generaties, reserveringen, locks
  en migratiehistorie onveranderd. Na herstart **8** nieuwe normale
  `living-room`-metingen opgeslagen, totaal **32458** tijdens verificatie.
- Beide ADMIN-lijst-API's geven 200. De afzonderlijke read-only Chromium-
  rooktest op het bestaande LAN-adres controleerde login/logout, HTTP-overzicht/
  detail, alle beheerformulieren, mobiele layout en bestaand MQTT-overzicht.
  Alle POSTs behalve login/logout waren geblokkeerd. Geen live accountmutaties,
  screenshots of traces; geen credentials in gecontroleerde applicatielogs.
  LAN-login gaf ook na afronding HTTP 200.
- Vorige container bewaard als
  `home-monitor-dev-before-ui47-20261212T111537Z`; vorige image blijft aanwezig.
  Geen downgrade of extra post-cutover herstart uitgevoerd. Externe LAN-clients,
  TLS en off-host back-upbewaring zijn niet geverifieerd; de lokale back-up
  bevat geen latere metingen.

Beschermd record buiten Git:
`~/.local/state/home-monitor/backups/deployment-ui47-20261212T111537Z.json`.
Logs staan onder `/tmp/opencode/home-monitor-47-*`.
De beheeromgeving blijft **http://192.168.1.92:8180/admin/ui**.
De herstart heeft bestaande browsersessies beëindigd; meld opnieuw aan met het
bestaande beheerdersaccount.
