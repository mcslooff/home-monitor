# KNMI-ketenverificatie (#86)

Onderdeel van [#79](https://github.com/mcslooff/home-monitor/issues/79), na
client, opslag, import en [weergave](weather-dashboard.md). De goedgekeurde
gegevens- en rechtencontracten blijven ongewijzigd.

## Scope en hergebruik van bewijs

Basis: `72ae0433b9e29a0eaa65c0c96b78c428ef7a5671`, merge van
[PR #91](https://github.com/mcslooff/home-monitor/pull/91).
Deze taak wijzigt **geen productiecode, providerconfiguratie, grants, schema
of live deployment**. De runtimebronbestanden zijn ongewijzigd tegenover deze
basis. De bestaande devimport blijft buiten de tests normaal draaien.

De [build van #91](https://github.com/mcslooff/home-monitor/actions/runs/49639789680/job/152883359191)
is op 2026-12-15 20:33:24 UTC geslaagd. De bijbehorende workflow voert
Checkstyle, de gepinde Chromium-installatie en `mvn -B verify` uit.
Dat geïntegreerde project-/regressiebewijs wordt hergebruikt: geen nieuwe
volledige run alleen omdat een verificatietaak begint. De dependency review
en change-detectioncheck waren eveneens groen; dependency submission was
voor die PR terecht overgeslagen.

Nieuwe checks richten zich uitsluitend op twee overgebleven verbindingen:
de volledige loopback-EDR→opslag→HTML-keten en gelijktijdige lokale
sensoropslag/dashboardreads terwijl het HTTP-antwoord nog wordt vastgehouden.

## Bewijsmatrix

| Contract / risico | Bestaand bewijs uit #91 | Aanvulling #86 |
| --- | --- | --- |
| Station, 16 velden, exacte decimalen, bron-/ontvangsttijd | `KnmiCoverageReaderTest`, `WeatherSnapshotCodecTest`, `WeatherStoreIT` | Echte client/parser en MariaDB door de importer verbonden met gerenderde weerpagina/historie |
| Geldige nul, ontbrekend/NULL/invalid, onbekende wind-/neerslagcode | Parser-, store- en `ReadWeatherTest`; browsercase voor 16 velden | NULL-temperatuur vóór aanvulling, zichtbare ingevulde waarde erna; onbekende neerslagcode 999 blijft onbekend |
| Drukreferenties / neerslagvensters | Metadata-validatie, veldlabels/eenheden, fixture/browser | `p0` en `pp` afzonderlijk gecontroleerd; drie ruwe `R1H`-waarden zichtbaar zonder som/aggregatie |
| Replay en late aanvulling | Store-/importer-/planner-/controlecases | Dezelfde HTTP-fixture tweemaal verwerkt zonder duplicaten; late aanvulling behoudt eerste ontvangst en geeft eigen veldontvangsttijd |
| Afwijkende geldige waarde | Atomaire audit, rollback en deduplicatie in store | Gewijzigde HTTP-fixture en herhaling leveren één conflict, niet een overschreven meetwaarde |
| Quota, foutbackoff, Retry-After, authstop, disabled/keys | `KnmiEdrClientTest`, `WeatherImportConfigurationTest`, `WeatherImporterTest`, `WeatherImportIT` | Geen duplicatie van deze reeds groene foutpermutaties; nieuwe keten gebruikt alleen loopback en dummykey |
| Restart en begrensd herstel | `WeatherImportIT`, `WeatherImportPlannerTest`: persistente voortgang/pauze/authstop, pending venster, zeven dagen na activering | Hergebruik; geen live restart of checkpointreset voor testbewijs |
| Beperkte writergrants | `WeatherRestrictedStoreIT`, gegenereerde UPDATE-kolommen en storageconcurrency | Hergebruik van de positieve beperkte-accounttest die de live MariaDB-upsertfout afdekt |
| USER/ADMIN/SENSOR/Basic, gedeelde sessie/logout, no-store | Volledige `HttpUserSecurityIT`, `AdminBrowserIT` en policy-unittests in CI | De EDR-keten wordt ook als echte USER-sessie via MVC/Thymeleaf gerenderd |
| JS-loze werking, lokale assets, escaping | Bestaande browserfixtures met/zonder JS, mobiele breedte en geen externe requests | Hergebruik; geen nieuwe browserfixture met een nagebouwde DOM |
| Sensoringestie/V9/replay terwijl weerrequest wacht | Bestaande BME680/MQTT/store-/backfill-/V9-cases | Gated HTTP-antwoord: sensorcommit en echte dashboardread moeten klaar zijn vóór vrijgave; replay/conflict bewaren ruwe sensorwaarden en berekeningsversie |
| Query-/request-/responsegrenzen | Client: één request, max. 1 MiB/145 punten/24 uur; store: 600+lookahead; UI: vier dagen, overflow weigeren | SQL-statementaantallen via Hibernate-statistiek, requestteller en numerieke HTML-responsmaten voor de ketenfixture |

De historische live import en de MariaDB-rechtenfout uit #85 staan in het
[uitvoeringsregister](weather-dashboard.md). Dat live bewijs wordt niet
verward met deze disposable checks of een nieuwe toestemming voor API-proeven.

## Nieuwe ketenfixture

`WeatherPipelineIT` gebruikt de bestaande synthetische
`weather/rotterdam-synthetic.json`, een echte `KnmiEdrClient` tegen een
loopback-HTTP-server, de echte parser/importer/JPA-adapters en een eigen
klassespecifieke MariaDB-database.

De volledige applicatie start uitsluitend op loopback, met MQTT-consumer en
-producer uit en beide productie-KNMI-schakelaars expliciet uit. Host-environment
en JVM-configuratie worden uit de Spring environment verwijderd; de echte
keylocatie wordt niet gebruikt. De test heeft alleen een tijdelijke dummykey.
Een externe `TEST_DATABASE_URL` is voor deze test niet toegestaan: de fixture
moet aantoonbaar disposable zijn.

De importer wordt met een controleerbare UTC-klok aangeroepen. Het echte
productieschema en de echte MVC/Thymeleaf-weergave blijven in gebruik.
De test is geen tweede implementatie van de parser of een kale HTML-mock.

### Geen willekeurige timinggrens

De concurrencycase houdt het weerantwoord tegen met een latch. Sensorcommit
en dashboardresponse moeten voltooid zijn terwijl die latch nog dicht is.
Dat controleert de relevante volgorde en transactiescheiding; er wordt geen
“sneller dan X ms”-performanceclaim gemaakt.
De future-/test-/HTTP-timeouts zijn uitsluitend anti-hang/deadlockgrenzen.

De SQL-teller wordt pas na alle concurrente taken gewist. De twee statement-
budgetten horen bij de pure weather-readservice: geen verborgen N+1 per veld.
HTTP-sessie-/autorisatiequeries vallen niet onder die twee getallen en worden
niet uit totale routekosten weggepoetst.

De HTML-bytes in het evidencebestand zijn concrete maten van de
driepuntsfixture, **geen bewezen bovengrens voor ieder mogelijk 600-puntsvenster**.
De harde limieten worden door de afzonderlijke parser/store/UI-tests afgedekt.

## Uitvoering en provenance

Nieuwe gerichte run:

```sh
DOCKER_HOST=unix:///run/user/1000/podman/podman.sock mvn -B \
  -Dverification.commit=72ae043 \
  -Dtest=WeatherArchitectureTest -Dit.test=WeatherPipelineIT verify
```

**Geslaagd: vijf tests** (drie architectuurchecks en twee nieuwe ketencases),
nul failures/errors/skips en nul Checkstyle-overtredingen; **2:05 min**.
Log: `/tmp/opencode/home-monitor-86-pipeline.log`.

Het numerieke evidencebestand bevat:

| Meting voor deze fixture | Waarde |
| --- | ---: |
| HTTP-aanvragen voor eerste import, replay, aanvulling en twee conflictpogingen | 5 |
| Opgeslagen unieke bronpunten | 3 |
| Actuele HTML-response | 8.862 bytes |
| Historische HTML-response | 7.307 bytes |
| SQL-statements actuele weather-readservice | 2 |
| SQL-statements historische weather-readservice | 1 |
| Sensorcommit en dashboardread voltooid vóór weerantwoord | ja |

Het veld `base_commit` in
`target/weather-pipeline-evidence.json` duidt de bovenstaande basis aan,
niet een al gecommitte #86-testversie. Zolang de nieuwe tests ongecommit zijn,
worden basiscommit en testbronmanifest afzonderlijk vastgelegd; geen fictieve
artifactcommit of hosted-CI-claim voor deze nieuwe checks.
In de toekomstige CI-run vult de Maven-opdracht dit veld met `github.sha`:
de exacte door die job uitgecheckte/testbare commit, niet een verzonnen lokale
publicatiecommit. Dit is alleen provenance, geen andere testselectie of extra run.
De CI-workflow neemt het numerieke evidencebestand mee in het bestaande
verification-artifact; geen credentials of providerpayloads in dat bestand.

Lokale inputidentiteit:

- Nieuwe `WeatherPipelineIT.java` SHA-256:
  `8f1aafea837f4e046016af0d380440081d43a5b2a437ec3949495506aff37302`.
- Hergebruikte synthetische JSON-fixture SHA-256:
  `3810c100a7bc9edae3b1afb3f5bbc7fe82b674f6eb3b9a291a1139bc9006ebb8`.
- Runtimebronmanifest vergeleken met de eerder geteste/uitgerolde code:
  ongewijzigd. Geen nieuwe runtimeversie of deployment nodig.
- Volledige lokale input-/evidenceregistratie:
  `/tmp/opencode/home-monitor-86-provenance.json`.

De gewijzigde workflow is met `actionlint 1.7.12` gevalideerd; ook
181 lokale Markdown-bestandsverwijzingen zonder ontbrekende doelen en
`git diff --check` zijn geslaagd (geen anker-/externe-linkclaim).
De nieuwe ketencases zijn nog niet in hosted CI
gedraaid; de groene #91-run en de nieuwe lokale run blijven expliciet apart.

### Overdrachtsupdate — 2026-12-18

De bovenstaande provenance beschrijft het moment van lokale #86-publicatie.
Inmiddels zijn #92 en #93 gemerged. De eerste
[#92-build](https://github.com/mcslooff/home-monitor/actions/runs/49903354372/job/153796456675)
faalde; dit is geen groen ketenbewijs.
De opvolgende geïntegreerde [#93-build](https://github.com/mcslooff/home-monitor/actions/runs/50369102039/job/155391100775)
is op 2026-12-18 geslaagd, met de volledige Maven-workflow inclusief de
ketencases. Dat bewijs wordt voor de documentatieoverdracht hergebruikt;
geen nieuwe Maven-run of devherstart. De [#87-overdracht](weather-handoff.md)
scheidt dit CI-bewijs van de eerdere live uitrollen en resterende hiaten.

## Grenzen en expliciete hiaten

- Geen nieuwe live KNMI-aanvragen, real-key-test, loadtest, migration/deployment,
  grants-/accountmutatie of herstelactie op dev.
- De concurrencycase verbindt sensoropslag met HTTP/MVC-reads. Het is geen
  nieuwe volledige MQTT-through-broker-loadtest. De afzonderlijke toegestane
  MQTT-/ingestie-/replaycases zijn bestaand CI-bewijs.
- Geen fysiek tweede apparaat, langdurige publicatie-/beschikbaarheidsmeting,
  throughput-/latency-SLA of volledigheidsgarantie voor late aanvullingen.
- Geen uitgesloten cross-device publishing, wildcard subscriptions,
  onbevoegde retained writes of brokerbypass. Moquette blijft ongewijzigd;
  geen claim over volledige topicisolatie of publieke inzetbaarheid.
- Geen automatische retentie, interpolatie, correlatie of meteorologische
   periodeaggregaties. De operationele [runbooktaak #87](weather-handoff.md)
   blijft een afzonderlijke documentatieoverdracht, geen uitvoeringsopdracht.
