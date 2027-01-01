# Home Monitor

Home Monitor is een Java-project voor het verzamelen, bewaren en bekijken van meetgegevens in en rond huis. Het groeit uit tot een platform voor thuismonitoring, geïnspireerd door Domoticz. Het doel is om op één plek live te zien wat er gebeurt, terug te kijken in de tijd en metingen uit verschillende bronnen naast elkaar te leggen.

## Bouwen

**Vereisten:** Linux (amd64 of ARM64), JDK 21, Maven 3.9.9 of nieuwer,
Git en een bereikbare Docker-compatibele containerengine. Installeer ook
OpenSSL, NSS-`certutil` (`libnss3-tools` op Debian/Ubuntu) en de
[Chromium-systeembibliotheken](.github/workflows/maven.yml).
Maven installeert geen OS-pakketten en start geen containerengine.

Clone de repository en bouw de applicatie:

```sh
git clone https://github.com/mcslooff/home-monitor.git
cd home-monitor
mvn clean verify
```

Gebruik je rootless Podman? Zorg dat de gebruikerssocket bereikbaar is en
vervang het laatste commando door:

```sh
mvn -Ppodman clean verify
```

Dit compileert de applicatie en voert alle build-/applicatietests uit, inclusief
integratie- en browsertests. De gebouwde JAR staat in
**`target/bme680-0.0.1-SNAPSHOT.jar`**.
Maven downloadt zelf de vastgezette Node/npm-toolchain en Chromium;
een globale Node/npm/Python-installatie, vooraf ingerichte applicatiedatabase
of live secrets zijn niet nodig. De eerste build vereist internettoegang.

Zie [build- en testdetails](#build--en-testdetails) voor caches en overrides,
en het [operationele runbook](docs/operations.md) om de applicatie te configureren
en te starten.

## Projectstatus

Home Monitor bevindt zich in de proof-of-conceptfase (POC). De Java-applicatie gebruikt Spring Boot, Apache Camel en Eclipse Paho voor MQTT-verwerking, Moquette als ingebouwde broker en MariaDB voor gebruikers, MQTT-identiteiten, topicrechten en meetgegevens. De ESP8266/BME680-node levert operationeel MQTT-metingen; geldige HTTP- en MQTT-metingen worden synchroon opgeslagen. De ADMIN-beheerinterface en het USER-meetdashboard met actuele waarden, historische grafieken en periodeoverzichten zijn gerealiseerd en afzonderlijk goedgekeurd lokaal uitgerold. Schema V9 bewaart ook negen berekende waarden. KNMI-waarnemingen van Rotterdam Airport worden afzonderlijk opgeslagen en getoond; import is na aparte toestemming op dev geactiveerd. Een publieke historie-API, Remeha-meetpresentatie, slimme meter en correlaties zijn niet gerealiseerd. Zie de [dashboard-handoff](docs/dashboard-handoff.md) en [KNMI-overdracht](docs/weather-handoff.md) voor bewijs- en uitrolgrenzen.

## Gegevensbronnen

| Bron | Koppeling | Voorbeelden van gegevens |
| --- | --- | --- |
| [ESP8266/BME680-sensornodes](https://github.com/mcslooff/esp8266_bme680_display) | MQTT (operationeel) | Temperatuur, relatieve luchtvochtigheid, luchtdruk en gasweerstand |
| Remeha-cv-installatie | Remeha Home-cloud-API (collector op dev beschikbaar; collectie na ADMIN-toestemming) | Bedrijfsstatus, ruimtetemperatuur, setpoints en waterdruk waar beschikbaar |
| Weer | KNMI EDR, Rotterdam Airport (gerealiseerd; afzonderlijk geactiveerd op dev) | 16 waarnemingsvelden, waaronder temperatuur, neerslag en wind; geen verwachtingen |
| Slimme meter | Uitleesinterface nog te bepalen | Actueel elektriciteitsvermogen, meterstanden, teruglevering en gasverbruik waar beschikbaar |

Voor Remeha zijn het [cloud-API-responscontract](docs/remeha-api-contract.md)
(#142), de [authenticatie-/opslagbasis](docs/remeha-authentication.md) (#143, V14)
en het [ADMIN-scherm voor validate/save/enable](docs/remeha-admin-ui.md) (#141)
gerealiseerd. De backend valideert uitsluitend op expliciet verzoek,
bewaart credentials versleuteld na succes en voorkomt automatische loginlussen.
De volgende opslagstap biedt [dashboard-snapshots en begrensde reads](docs/remeha-snapshots.md)
(#148, additieve V15), afzonderlijk goedgekeurd naar dev uitgerold; zonder automatische collectie.
De [begrensde dashboardcollector](docs/remeha-collection.md) (#149, additieve V16)
verbindt authenticatie en snapshotopslag, met duurzame pauze en backoff.
De collector is standaard beschikbaar; ophalen vereist gevalideerde credentials en
afzonderlijke ADMIN-toestemming. `REMEHA_COLLECTION_ENABLED=false` blijft een
processchakelaar om alle collectie te blokkeren. Afzonderlijk goedgekeurd naar
dev uitgerold; de eigenaar heeft werkende Remeha-datacollectie bevestigd.
De [herzienbare energiecollectie](docs/remeha-energy.md) (#150, additieve V17)
voegt begrensde daily/monthly/yearly-reads toe zonder dubbeltelling en is
afzonderlijk goedgekeurd naar dev uitgerold. Bij oplevering stond de
beheerderstoestemming uit; er is nog geen live energieverificatie.
Eenheden/kalendergrenzen blijven expliciet beperkt tot het beschikbare
upstreambewijs. Meetpresentatie volgt afzonderlijk.

## Van meting naar inzicht

De Java-backend brengt metingen uit de verschillende bronnen samen en slaat ze op in MariaDB. Bij elke meting horen een bron, een meettijdstip en, waar van toepassing, een eenheid. Zo kunnen gegevens met verschillende meetintervallen op dezelfde tijdlijn worden weergegeven.

- **Meetdashboard:** nieuwste opgeslagen meting per bron, meet-/ontvangsttijd en ouderdom; geen online-/brokerstatus.
- **Historische meetgegevens en periodeoverzicht:** grafiek van één meetwaarde of aantallen/minimum/maximum/gemiddelde per gekozen periode voor de vijf ruwe meetwaarden; geen energieverbruik of luchtkwaliteitsscore.
- **KNMI:** afzonderlijk weerblok, actuele waarneming en historie uit eigen opslag. Begin bij het [KNMI-runbook](docs/weather-handoff.md).
- **Later, roadmap 5/6:** Remeha en slimme meter aansluiten en meetreeksen naast elkaar leggen om verbanden te onderzoeken; nog geen gerealiseerde correlatiefunctie.

## Fase 2 — duurzame meetgegevensopslag

Fase 2 vervangt de in-memory log-/discardqueue door gecommitte opslag in MariaDB. Het
[fase-2-plan](docs/phase-2-measurement-storage.md) beschrijft issues
[#26–#30](https://github.com/mcslooff/home-monitor/issues/26), hun afhankelijkheden,
het geaccepteerde contract en de verificatiecriteria. Zie de
[opslagreferentie](docs/measurement-store.md) en
[verificatie/operationele handoff](docs/measurement-storage-handoff.md) voor de
testdekking, uitgevoerde devuitrol en resterende grenzen.

### Opslag- en aflevercontract

- Bewaar bron-ID, stationsnaam, oorspronkelijke UTC-meettijd, één serverontvangsttijd
  en exacte `BigDecimal`-waarden (C, %, hPa, kOhm en V) via Flyway V5.
- MQTT-bron-ID en stationsnaam komen uitsluitend uit het concrete geabonneerde
  topic. HTTP behoudt de bestaande SENSOR-autorisatie en ID-/naamselectie.
- De hoofdlettergevoelige sleutel `(device_id, measured_at)` bepaalt replay:
  identieke waarden geven `duplicate`, gewijzigde waarden geven `conflict`.
  De eerste commit blijft behouden, inclusief oorspronkelijke ontvangsttijd.
- HTTP geeft alleen na commit of een identiek gecommitte exemplaar `200 success`.
  Ongeldige invoer geeft `400`, conflicten `409`, opslag-/capaciteitsfouten `503`.
  Een onzekere commit kan na herstel met dezelfde meting worden herhaald.
- Maximaal acht opslagoproepen tegelijk; HTTP één poging, MQTT maximaal drie
  pogingen voor de nauw begrensde tijdelijke DB-fouten. Wachttijden zijn 100/500 ms.
  Een statementtimeout is niet automatisch retrybaar; zie de drivergrens in de
  opslagreferentie. Shutdown sluit admission en probeert lopend werk te draineren.
- MQTT blijft **best-effort vóór commit**. Firmware-queueing, PUBACK, reconnect of
  een logregel bewijzen geen databaseopslag. Uitval, capaciteitsverlies en
  geforceerd stoppen kunnen ongecommitte MQTT-metingen verliezen. Geen lossless-
  of exactly-oncegarantie; de geaccepteerde Moquette-beperkingen blijven gelden.

Controleer opgeslagen geschiedenis via de interne repository of bevoegde
read-only database-inspectie, niet via een nog niet bestaande historie-API.

## Admin UI — bediening en overdracht

Roadmapitem 3 gebruikt Thymeleaf en HTMX voor gebruikers-/HTTP-accountbeheer en
MQTT-client-/rechtenbeheer. Het [beheercontract en de schermflows](docs/admin-ui-contract.md)
voor [#41](https://github.com/mcslooff/home-monitor/issues/41) inventariseren de
bestaande API's en leggen de door de eigenaar goedgekeurde lifecycle-/
securityuitgangspunten vast.
De basis uit #42 biedt `/admin/ui`: aanmelden met een bestaande actieve ADMIN,
een server-rendered startpagina, HTMX-fragmenten en POST-afmelden. Thymeleaf en
HTMX 4.0.2 worden lokaal uit de applicatie geleverd, zonder CDN/frontend-build.
De [HTMX 4-migratie](docs/htmx4-migration.md) beschrijft de event-, fout- en historyafhandeling.
Het [MQTT-beheerscherm uit #45](docs/mqtt-admin-ui.md) onder
`/admin/ui/mqtt-identities` biedt DEVICE/SERVICE-provisioning, detail, enable/
disable, rotatie, delete en exact grant/revoke. Secrets verschijnen uitsluitend
in de eenmalige succesvolle POST-response, zonder opslag in sessie of history-
snapshots; aparte formuliernonces blokkeren herhaalde uitvoering. Bevestigingen
waarschuwen voor brokerbrede reconnect, mogelijk verlies en handmatige
SERVICE-configuratie.
De [gebruikers-/HTTP-schermen uit #46](docs/http-user-admin-ui.md) onder
`/admin/ui/users` bieden overzicht, detail, aanmaken, gecombineerde rollen,
wachtwoordreset, vergrendelen/inschakelen en verwijderen. Bevestigingen tonen
sessie- en HTTP-clientgevolgen; wachtwoorden worden nooit teruggevuld of opnieuw
getoond. Eigen lock/delete/demote en het verwijderen van de laatste actieve
beheerder blijven door de backend geblokkeerd.

## Meetdashboard — bediening en overdracht

De [dashboardbasis uit #63](docs/dashboard-security.md) biedt `/dashboard`
met login/logout en volledige-pagina-/HTMX-startpagina, uitsluitend voor USER.
ADMIN alleen geeft geen meettoegang; USER+ADMIN kan beide interfaces gebruiken.
Het [live bronoverzicht uit #64](docs/dashboard-live.md) toont laatste meetwaarden,
meet-/ontvangsttijden, ouderdom/stale en klokafwijking. Eén begrensde pollingloop
per zichtbare pagina; zonder JavaScript handmatig verversen.
[#170](docs/dashboard-tiles.md) werkt aan één gezamenlijk tegeloverzicht
voor Sensor, KNMI en Remeha, met behoud van de bestaande brondetails.
[Historie en periodeoverzichten uit #65](docs/dashboard-history.md) bieden
begrensde SVG-grafieken, rapportagevensters, meetwaardefilters en zeven
aggregatieniveaus. De losse meettabel is op verzoek verwijderd.
Nieuwe code is geen opdracht voor uitrol.
De [dashboardverificatie uit #66](docs/dashboard-verification.md) beschrijft
security-/browserregressies, query-/responsebudgetten en reproduceerbare
metingen op disposable data, inclusief de niet-aangetoonde garanties.
Begin voor dagelijks gebruik bij het [dashboardrunbook](docs/operations.md#dagelijks-meetdashboard).
De [dashboard-handoff uit #67](docs/dashboard-handoff.md) bundelt rollen, grenzen,
test-/CI-bewijs, eerdere afzonderlijke uitrollen en het goedkeurings-/rooktestplan
voor een volgende uitrol. Documentatie voert geen live login of mutatie uit.
Actuele kaarten/detail hebben daarnaast [berekende luchtwaarden](docs/calculated-air-values.md),
waaronder nattebol/dauwpunt, enthalpie en
absolute vochtigheid. Humidex is een index; WBGT een indicatieve schaduwschatting.
De oorspronkelijke acht waarden zijn afzonderlijk goedgekeurd lokaal uitgerold.
#75 voegt [opslag bij ingestie, hervatbare historische backfill en gecompenseerde
gasweerstand](docs/stored-air-values.md) toe; het dashboard leest uitsluitend de
negen opgeslagen resultaten. Deze opslaguitbreiding is afzonderlijk goedgekeurd
lokaal uitgerold; zie het gekoppelde migratie-/deploymentbewijs.

Browserlogin verloopt via één [aanmeldpagina `/login`](docs/shared-login.md),
met rolafhankelijke startpagina en hoofdnavigatie. De oude loginadressen blijven
compatibele ingangen. Login gebruikt één gedeelde in-memory sessie (30 minuten zonder
sessieverzoeken) met CSRF, sessiefixatiebescherming en een HttpOnly/SameSite=Lax-
cookie op `/`. Login en logout gelden voor dashboard én beheer. Een UI-filter
verwijdert de oude `/admin/ui`-cookie; herstart vereist opnieuw aanmelden.
Status, rollen, account-ID en persistente sessierevisie worden bij ieder verzoek
opnieuw gecontroleerd. Lock/unlock, rolwijzigingen en passwordreset maken oude
logins ongeldig; opnieuw aanmelden is nodig. De bestaande JSON-API's blijven
stateless Basic en accepteren de browsercookie niet als authenticatie.
Er is ook [eigen passkeybeheer en gecontroleerd herstel](docs/passkey-management-recovery.md)
naast de behouden wachtwoordmethode. Een gewone wachtwoordreset behoudt passkeys;
expliciet volledig herstel trekt ze in.
Zie het [runbook](docs/operations.md#browserbeheer-en-sessies) voor cookies/TLS,
V6, veilige diagnostiek en operationele grenzen, en de
[lokale verificatie van de UI-basis](docs/admin-ui-foundation.md) voor testbewijs
en resterende verificatiegaten.

Passkeys naast wachtwoorden zijn geïmplementeerd voor #112. Het
[RP-/account-/librarycontract uit #113](docs/passkey-contract.md) beschrijft de
private HTTPS-integratie voor `pai01.home`, accountbinding en herstel.
[Passkeylogin uit #115](docs/passkey-login.md) en
[eigen passkeyregistratie uit #120](docs/passkey-registration.md) zijn
afzonderlijk opt-in. Sinds V13 beheert een ADMIN de duurzame keuzes via
[Beheer → Passkeys instellen](docs/passkey-settings.md); opstartflags zijn alleen
initiële waarden en standaard uit.
Wachtwoordlogin en Basic/JSON-/SENSOR-clients blijven behouden.
De [duurzame opslag en accountlifecycle uit #119](docs/passkey-storage.md)
leggen de V12-credentialbindingen vast; V13 voegt de beschikbaarheidskeuzes toe.
Het [private-HTTPS-runbook uit #114](docs/private-https.md) en de
voorbeelden onder `config/private-https/` beschrijven DNS, interne CA, proxy en
Secure-cookies. De afzonderlijk goedgekeurde devinrichting is actief op
**https://pai01.home:8443/login**, met een eigen Nginx-instantie en leaf/key onder
de bestaande CA; Bij-Houden behoudt 443. De eigenaar heeft passkeys als werkend
gevalideerd in Chrome op Windows met Windows Hello en Chrome op Android.
Zie de [clientmatrix, regressies en het private uitrolplan (#122)](docs/passkey-acceptance.md)
voor de precieze bewijsscope en ongeteste combinaties.

**Begin als beheerder bij het [bedieningsrunbook](docs/operations.md#dagelijks-browserbeheer).**
Daar staan de normale accounttaken, tweede-ADMIN-inrichting, veilige vervolgstappen
bij 400/409/503 en verlies van toegang. De
[beheerder-handoff](docs/admin-ui-handoff.md) scheidt testbewijs van de al
afzonderlijk goedgekeurde devinstallatie en bevat het goedkeurings-/rooktestplan
voor een volgende uitrol. Documentatie of een geslaagde build is geen toestemming
voor deployment, credentialmutaties of restore over waardevolle gegevens.

## Werken met de POC

Voor eerste installatie, secrets, firmwarevoorwaarden, omschakeling en herstel:
zie het [operationele runbook](docs/operations.md) en de
[niet-geheime configuratievoorbeelden](config/runtime.env.example).

Voor herhaalde, expliciet goedgekeurde code-only devuitrollen: zie het
[backup/build/deploy-script](docs/dev-deployment.md). Dit bewaart een
tijdgestempelde rollbackcontainer en versleutelde databasebackup, voert een
nieuwe `clean verify` uit en bewaakt de omschakeling zonder commit/push.

| Onderdeel | Standaardinstelling |
| --- | --- |
| HTTP-poort van de applicatie | `8180` |
| MQTT-poort | `1883` |
| Broker-URL voor Camel | `tcp://127.0.0.1:1883` |
| MQTT-demotopic | `sensors/demo/measur` |

De instellingen staan in [application.yml](src/main/resources/application.yml). `MQTT_BROKER_URL` bepaalt waar Camel verbindt; de ingebouwde broker blijft afzonderlijk op zijn ingestelde host/poort draaien. Een andere URL configureert of beveiligt de externe broker niet. Die vereist zelfstandig equivalente account-, topic- en client-ID-controles. Lokale provisioning, revocatie en Flyway-migraties veranderen geen externe broker.

### Build- en testdetails

De [buildinstructies](#bouwen) gebruiken één Maven-lifecycle, lokaal en in CI.
Maven bereidt Node 22.22.0/npm 10.9.4, de rapportagetooling en het bij
Java-Playwright 1.66.1 behorende Chromium headless shell voor.
Dit voegt geen frontend-build of runtimeafhankelijkheid toe.
Zie [SonarQube en coverage](docs/sonar-quality.md) voor rapporten en issuetriage.

Het `podman`-profiel gebruikt `unix://${XDG_RUNTIME_DIR}/podman/podman.sock` en schakelt
Ryuk alleen voor deze Podman-testprocessen uit. De gebruikerssocket moet al
bereikbaar zijn. Een afwijkend socket kan via `-Dtest.docker.host=unix:///pad/naar/socket`.
Zonder profiel blijft normale Docker/Testcontainers-discovery behouden.
`HOME_MONITOR_TEST_CGROUP_PARENT` en de bestaande containercaps blijven ondersteund.

Versiegebonden Node/npm- en browserinstallaties staan onder `.local/build-tools/`,
buiten `target`, en blijven behouden bij `clean`. Overrides:
`-Dbuild.tools.directory=/absoluut/cachepad` of
`-Dplaywright.browsers.path=/absoluut/browsercachepad`.
Installeerder en alle browserfixtures gebruiken hetzelfde browserpad, ook bij
geïsoleerd browser-HOME. Eerste runs mogen tools, images en browsers downloaden;
een warme run hergebruikt passende caches. Offline bouwen is niet geverifieerd.

CI richt de OS-bibliotheken op `ubuntu-24.04` expliciet in
(zie `.github/workflows/maven.yml`) en gebruikt daarna dezelfde Maven-lifecycle.
De hostcontrole en een echte korte Chromium-start gebeuren vóór de integratietests.
Ontbrekende tooling/bibliotheken geven een fout met hersteladvies, geen skip,
uitgeschakelde TLS-controle of systeembrowserfallback.
Zie [browser-/securityverificatie](docs/admin-ui-verification.md) voor de kleine
Java/JUnit-smoke, privacymaatregelen en verificatiegrenzen.

`verify` start met Testcontainers tijdelijke MariaDB 11.8-databases en test migraties, databaseconstraints, repositories en begrensd DB-herstel. Ook wordt de gebouwde JAR gestart in een tijdelijke werkmap met lokale, geïsoleerde HTTP- en MQTT-poorten. De packaged-app-test controleert gecommitte HTTP-/MQTT-rijen, behoud van exacte waarden en tijden na een nieuwe JVM-start, identieke replay en verse MQTT-ingestie na herstart. Een andere test verifieert dat een databasefout het opstarten blokkeert voordat HTTP of MQTT verbindingen accepteert. Containers en processen worden na afloop gestopt. `mvn test` voert alleen de unittests uit.

Normale integratietestklassen delen één disposable MariaDB-server, met een eigen
database per klasse. De serverbrede uitvaltest houdt een afzonderlijke container.
Repositorytests hergebruiken hun Spring-context waar herstart geen onderdeel van
de test is; echte herstart-/configuratie-/foutscenario's blijven behouden.
Zie [testlevenscyclus en timings](docs/test-performance.md). Er is geen
containerhergebruik tussen builds en tests worden niet parallel uitgevoerd.

Checkstyle controleert Java-bronnen en tests tijdens Maven `validate`, dus ook bij
`test` en `verify`. CI gebruikt dezelfde lifecycle, zonder aparte style- of
browserinstallatiegoals. Lokaal zonder database/container:

```sh
mvn -B checkstyle:check
```

De basisregels staan in [config/checkstyle.xml](config/checkstyle.xml): imports,
type-/methodenamen, modifier-volgorde en enkele eenvoudige broncodecontroles.
Er wordt geen nieuwe inspringstijl of volledige herformattering opgelegd.
JUnit-testmethoden moeten met `test` beginnen; Checkstyle controleert dit voor
`@Test`, `@ParameterizedTest`, `@RepeatedTest`, `@TestFactory` en `@TestTemplate`.
Lifecyclemethoden en helpers vallen niet onder deze naamregel.

### Wanneer CI draait

De Maven-workflow voert eerst een lichte wijzigingscontrole uit. Wanneer alle
gewijzigde bestanden Markdown (`**/*.md`, inclusief `README.md`) of bestanden onder
`docs/` zijn, worden build, dependency review en dependency submission overgeslagen.
De workflow zelf blijft starten, zodat de checks zichtbaar blijven en verplichte
checks niet door een workflow-padfilter op `Pending` blijven staan. GitHub accepteert
een op jobniveau overgeslagen check voor branch protection.

Gemengde wijzigingen en wijzigingen aan code, tests, configuratie, dependencies
of workflows blijven de volledige CI activeren. Bij PR's geldt de volledige diff
vanaf de gemeenschappelijke voorouder, niet alleen de laatste commit; pushes
vergelijken de oude en nieuwe branch-tip. Nieuwe branches vergelijken met de
gemeenschappelijke voorouder op de default branch. Onzekere detectie start uit
voorzorg een build. Houd `docs/` uitsluitend voor documentatie.
Zonder build volgt geen nieuw coverage-rapport of coverage-comment; de
coverage-workflow controleert eerst of een rapport aanwezig is.

Repositoryregels worden niet door deze workflowwijziging aangepast.

### Dependency-updates en controles

[Dependabot](.github/dependabot.yml) controleert wekelijks Maven-dependencies en
GitHub Actions op nieuwe versies. Versie-updates worden per ecosysteem gebundeld,
met maximaal één open Maven-update-PR en één open GitHub Actions-update-PR.
De limiet geldt niet voor afzonderlijke security-update-PR's. Bestaande losse PR's
en lopende builds worden door deze configuratiewijziging niet direct gesloten of
geannuleerd. Er is geen automatische merge; update-PR's moeten de gewone CI doorlopen.

De aparte PR-check **Dependency review** gebruikt de GitHub dependency graph en
faalt bij nieuwe dependencywijzigingen met bekende kwetsbaarheden vanaf severity
`low`. De actie is vastgezet op een commit en gebruikt uitsluitend leesrechten.
Dit is geen volledige scan van alle bestaande dependencies op iedere push.
De bestaande Maven dependency-submission draait alleen op vertrouwde `main`-
pushes; volledige opgeloste transitive PR-snapshots worden niet geüpload.

Activeer/controleer in de repository-instellingen ook **Dependency graph**,
**Dependabot alerts** en **Dependabot security updates**. Die instellingen worden
niet door `dependabot.yml` aangezet en zijn hier niet als ingeschakeld geverifieerd.
Alerts signaleren ook later bekendgemaakte problemen in bestaande graph-data.
Maak **Dependency review** desgewenst verplicht in branch protection/rulesets;
een rode check blokkeert anders niet automatisch alle merges. Voor publieke
repositories zijn deze GitHub-functionaliteiten gratis. De configuratie voor
periodieke Dependabot-updates wordt actief nadat deze op de default branch staat.

### Testdekking op pull requests

JaCoCo verzamelt unit- en integratietestdekking tijdens `mvn verify` en schrijft
HTML/XML naar `target/site/jacoco/`. Maven genereert daarna ook
`target/site/coverage-summary.json` (schema 1, LINE/BRANCH/METHOD/INSTRUCTION).
De CI-build toont die bestaande samenvatting en bewaart het rapport zeven dagen
als artifact **coverage**, met `target/site/` als vaste artifactroot.
Browser-V8→LCOV en de JS-summary staan onder `target/js-coverage/`, in een apart
artifact. JS-regressiechecks en CI-/artifactcontracttests horen ook bij `verify`.
Gebruik lokaal `mvn clean verify` voor een vers rapport zonder eerdere meetdata.

Na een geslaagde PR-build plaatst de afzonderlijke workflow **PR coverage report**
één bijgewerkte PR-comment met line-, branch-, method- en instruction-dekking en een
downloadlink. De PR-beschrijving wordt niet overschreven. Oude resultaten voor een
inmiddels gewijzigd PR-commit worden niet gepubliceerd. Deze publicatieworkflow
moet eerst op de default branch staan voordat GitHub hem automatisch uitvoert.

De PR-build houdt leesrechten; alleen de default-branch-publicatieworkflow mag
comments wijzigen. Die voert geen PR-code uit en verwerkt alleen gevalideerde
numerieke rapportdata. Er is geen extra token of externe rapportdienst nodig.
Er geldt nog geen minimale dekkingsdrempel. De apart gestarte packaged-JAR-
processen zijn niet geïnstrumenteerd; hun interne uitvoering telt niet mee in
de JaCoCo-percentages. Een gefaalde build publiceert geen nieuw dekkingsrapport.

De volledige `verify` weigert ingestelde `TEST_DATABASE_*`- en
`TEST_MIGRATION_DATABASE_*`-variabelen: de uitvaltest en passkeyfixture vereisen
disposable MariaDB. Een externe database is geen bewijs voor de volledige suite.
Alleen voor een **expliciete beperkte testselectie** kun je een aparte, lege
MariaDB 11.8 gebruiken via `TEST_DATABASE_URL`, `TEST_DATABASE_USERNAME` en
`TEST_DATABASE_PASSWORD`, bijvoorbeeld:

```sh
mvn test-compile failsafe:integration-test failsafe:verify -Dit.test=IdentityStoreIT
```

Dit is geen vervanging van `clean verify`; er is geen H2-fallback. De tests passen
echte migraties toe: gebruik nooit een productie- of ontwikkeldatabase met
waardevolle gegevens. Een extern beheerde database wordt nooit gepauzeerd.

De V4→actueel-upgradetest (inclusief V5–V7) vereist daarnaast een **andere lege database** via
`TEST_MIGRATION_DATABASE_URL`, met dezelfde testcredentials. Deze database mag
geen bestaande Flyway-history hebben; de test wist of downgradet geen schema.
Zie de [meetgegevensopslagreferentie](docs/measurement-store.md) voor schema,
privileges, transacties, timeouts en testinstructies. Beide ingestiepaden gebruiken
dezelfde opslag-use-case; de oude queue en hashcode-deduplicatie zijn verwijderd.

### Databaseconfiguratie en migraties

Maak vooraf een lege database en een eigen databaseaccount aan; de applicatie maakt geen database of databasegebruikers aan. Lever de volgende variabelen aan via je shell, container- of secretconfiguratie:

| Variabele | Betekenis |
| --- | --- |
| `DB_URL` | MariaDB JDBC-URL, bijvoorbeeld `jdbc:mariadb://127.0.0.1:3306/home_monitor` |
| `DB_USERNAME` | Eigen databaseaccount van de applicatie |
| `DB_PASSWORD` | Wachtwoord van dat account; geen standaardwaarde |
| `BOOTSTRAP_ADMIN_USERNAME` | Zelf gekozen beheerdernaam, alleen nodig bij een volledig lege gebruikerstabel |
| `BOOTSTRAP_ADMIN_PASSWORD` | Uniek beheerderswachtwoord, alleen nodig bij de eerste initialisatie |

Start daarna met:

```sh
java -jar target/bme680-0.0.1-SNAPSHOT.jar
```

Flyway voert bij het opstarten de SQL-migraties uit [db/migration](src/main/resources/db/migration) uit en valideert eerder toegepaste migraties. Bij een onbereikbare database, ongeldige inloggegevens of migratiefout start de MQTT-broker niet en wordt de applicatie niet beschikbaar. Schakel Flyway niet uit om een fout te omzeilen. Er is geen automatische tabelgeneratie, `clean` is uitgeschakeld en een bestaande database wordt niet automatisch gebaselined.

Voor de eerste migratie heeft het migratieaccount binnen de eigen database `CREATE`, `SELECT`, `INSERT`, `UPDATE` en `DELETE` nodig, inclusief toegang tot `flyway_schema_history`. Latere migraties kunnen aanvullende DDL-rechten zoals `ALTER`, `INDEX` of `DROP` vereisen; beoordeel dat per migratie. Geef geen globale beheerdersrechten. Standaard gebruikt Flyway het applicatieaccount; voor een afzonderlijk migratieaccount kun je `SPRING_FLYWAY_URL`, `SPRING_FLYWAY_USER` en `SPRING_FLYWAY_PASSWORD` instellen. Het runtime-account heeft de benodigde `SELECT/INSERT/UPDATE/DELETE`-rechten op identiteitstabellen, `SELECT/UPDATE` op administration-locktabellen, schemametadatatoegang en `SELECT/INSERT` op `measurement` nodig; **geen UPDATE op ruwe meetkolommen**. Historie heeft geen credential-foreign-key of verwijdercascade.

De V9-backfill gebruikt de **Flyway-datasource** en vereist aanvullend beperkte
UPDATE-rechten op de negen afgeleide kolommen plus `calculation_version`, en op
`measurement_calculation_backfill`. Bij het standaard gedeelde account zijn
die rechten dus ook daar nodig. Regel dit afzonderlijk met de bevoegde DBA;
schema- of opstartrechten alleen zijn niet voldoende. Zie
[V9-migratie en herstel](docs/stored-air-values.md).

V1–V4 beheren identiteit, grants en credentialgeneraties; V5 voegt `measurement`
toe zonder bestaande identiteitgegevens te vervangen. V6 voegt de persistente
HTTP-sessierevisie toe (bestaande accounts beginnen op 0); V7/V8 bewaren permanente
naamreserveringen. V9 voegt de negen afgeleide meetkolommen, berekeningsversie en
backfillcheckpoint toe. Na de SQL-migraties voltooit de begrensde Java-backfill
oude rijen vóór applicatie-ingress; een fout blokkeert startup en is hervatbaar.
V10 voegt uitsluitend `weather_observation` en `weather_conflict` toe, ook
wanneer de KNMI-client uitgeschakeld blijft. V11 voegt persistente importcontrole
toe, zonder import te activeren. Voor de toekomstige weather-writer
zijn SELECT/INSERT en beperkte UPDATE op de nieuwe observatietabel nodig;
zie [weather-opslag, rechten en herstel](docs/weather-storage.md).
De identiteitstabellen zijn:

- `http_user` en `http_user_role`: unieke, hoofdlettergevoelige gebruikersnamen, wachtwoordhashes, actieve status en de rollen `USER`, `ADMIN` en `SENSOR`.
- `mqtt_identity`: aparte MQTT-gebruikersnamen, hashes en actieve status voor `DEVICE`- en `SERVICE`-accounts. Elk apparaat heeft een unieke, stabiele apparaat-ID; serviceaccounts hebben geen apparaat-ID.
- `mqtt_grant`: exacte topics per MQTT-account, met aparte `PUBLISH`- en `SUBSCRIBE`-rechten. Wildcards en systeemtopics zijn in deze opslagbasis niet toegestaan.
- `mqtt_identity_reservation` (V7): permanente, hoofdlettergevoelige reserveringen
  van verwijderde MQTT-usernames en DEVICE-ID's, zonder wachtwoordhash of secret.
  Het runtime-account heeft hiervoor alleen `SELECT`/`INSERT` nodig.
- `http_user_reservation` (V8): permanente, hoofdlettergevoelige reserveringen
  van verwijderde HTTP-gebruikersnamen, eveneens zonder secret.

De opslag volgt een naar binnen gerichte afhankelijkheidsstructuur:

```text
identity/domain/model                Frameworkvrije domeinmodellen
identity/domain/port                 Repositoryinterfaces voor opslag en ophalen
identity/application                 Frameworkvrije gebruikersbeheer-use-cases en veilige uitvoermodellen
identity/application/port            Grenzen voor hashing en exclusieve beheertransacties
identity/infrastructure/persistence   JPA-entiteiten, Spring Data-repositories en adapters
identity/infrastructure/web           Gevalideerde HTTP-requestmodellen, controllers en foutafhandeling
```

Applicatielogica gebruikt de domeininterfaces, niet de JPA-entiteiten of Spring Data-repositories. De adapters vertalen tussen domeinmodellen en database-entiteiten en begrenzen transacties. Normale opslag-/leesqueries gebruiken Spring Data, inclusief begrensde native `@Query`-selecties; de eenmalige V9-backfill gebruikt gebonden JDBC in de migratieadapter. Querydetails blijven buiten controllers/templates; geen onbegrensde tabel in Java. Testrepositories hebben aanvullende probes voor constraints, queryplannen en fixtures. De tests bewaken dat domein en applicatielogica niet van Spring, JPA of infrastructuur afhankelijk zijn.

Flyway blijft als enige verantwoordelijk voor schemawijzigingen. Hibernate valideert uitsluitend de entiteitmapping tegen het bestaande schema (`ddl-auto: validate`) en wijzigt geen tabellen; `open-in-view` is uitgeschakeld.

Er worden geen accounts, wachtwoorden of topicrechten door migraties aangemaakt. Nieuwe wachtwoorden worden met de gedeelde Spring `PasswordEncoder` als BCrypt-hash met `{bcrypt}`-prefix opgeslagen. De Java-modellen en databaseconstraints weigeren plaintext en `{noop}`-waarden. Hashes worden in modeldiagnostiek afgeschermd; gebruik deze interne opslagmodellen niet als API-respons. Een nieuw hashalgoritme vraagt een expliciete beleids- en schemamigratie; de prefix maakt gecontroleerde ondersteuning van meerdere algoritmen mogelijk.

Wijzig nooit een toegepaste migratie. Voeg een nieuwe versie toe, maak vóór een migratie een databaseback-up en herstel bij een probleem een compatibele versie of pas een gecontroleerde forward-fix toe. MariaDB-DDL is niet als geheel transactioneel: een mislukte migratie kan gedeeltelijke tabellen achterlaten. Onderzoek en herstel die situatie voordat je Flyway opnieuw uitvoert; gebruik geen automatische `clean` of `repair` als herstelstrategie.

HTTP-authenticatie gebruikt de opgeslagen gebruikers. Repositoryfouten worden doorgegeven, niet vertaald naar ontbrekende accounts of een permissieve fallback. MQTT-authenticatie gebruikt uitsluitend afzonderlijke MQTT-accounts; normale MQTT-publish- en subscribe-operaties controleren exacte opgeslagen grants. Zie hieronder de geaccepteerde brokerbeperkingen. Geldige metingen worden onafhankelijk van credentiallevenscycli opgeslagen en behouden.

### Eerste beheerder en gebruikersbeheer

Bij de eerste start met een lege gebruikerstabel moet de operator `BOOTSTRAP_ADMIN_USERNAME` en `BOOTSTRAP_ADMIN_PASSWORD` via de secretconfiguratie aanbieden. Er bestaat geen standaardaccount en geen publiek bootstrapendpoint. Namen bevatten 1–64 ASCII-tekens uit `A-Z`, `a-z`, `0-9`, `_`, `.`, `@` en `-`. Wachtwoorden hebben minimaal 12 tekens en maximaal 72 UTF-8-bytes, passend bij BCrypt.

De initialisatie maakt precies één actieve `ADMIN` aan en wordt vóór beschikbaarheid van HTTP en MQTT uitgevoerd. Zodra er gebruikers bestaan, worden bootstrapcredentials genegeerd: opnieuw starten wijzigt geen accounts of wachtwoorden. Verwijder de bootstrapsecret na de eerste start uit de configuratie. Een niet-lege database zonder actieve beheerder wordt niet automatisch hersteld met een nieuw account; opstarten faalt en vereist een beperkte operatorherstelactie of een bekende, compatibele back-up. Een beheerder kan wachtwoorden van bestaande accounts via de beheer-API herstellen.

De HTTP-JSON-API's gebruiken stateless Basic-authenticatie, geen browsersessies
of tokens. `/admin/ui` en `/dashboard` delen formulierlogin en één browsersessie. Ontbrekende,
onjuiste en uitgeschakelde credentials leveren bij geldige JSON-API-aanvragen
`401` op; onvoldoende rechten leveren `403` op.

| Aanvraag | Vereiste rol | JSON-inhoud |
| --- | --- | --- |
| `POST /bme680` | `SENSOR` | Bestaand meetgegevensformaat |
| `GET /admin/users` | `ADMIN` | Geen; retourneert alleen ID, naam, actieve status en rollen |
| `POST /admin/users` | `ADMIN` | `username`, `password`, `enabled` en niet-lege `roles` |
| `PUT /admin/users/{id}/roles` | `ADMIN` | `{"roles":["USER"]}` |
| `PUT /admin/users/{id}/password` | `ADMIN` | `password`; bij succes `204`, geen responsbody |
| `PUT /admin/users/{id}/enabled` | `ADMIN` | `{"enabled":false}` |
| `DELETE /admin/users/{id}` | `ADMIN` | Geen body; wel `Content-Type: application/json`; bij succes `204` |

Rollen zijn `USER`, `ADMIN` en `SENSOR`; meerdere rollen kunnen expliciet worden toegekend. `ADMIN` geeft niet automatisch toegang tot ingestie en `USER` geeft geen impliciete beheer- of ingestietoegang. Niet-genoemde API-mogelijkheden zijn standaard geblokkeerd, inclusief geneste `/bme680/...`-paden. MQTT-accounts kunnen zich niet als HTTP-gebruiker aanmelden.

Alle mutaties vereisen `Content-Type: application/json`; behalve DELETE vereisen ze een gevalideerde JSON-body. Verplicht ontbrekende of ongeldige velden leveren `400` op; een bestaande/gereserveerde gebruikersnaam of verwijderen, blokkeren of demoveren van de laatste actieve beheerder geeft `409`; een onbekende gebruikers-ID geeft `404`. Eigen delete, lock en verwijderen van de eigen ADMIN-rol geven eveneens `409`, ook met een tweede ADMIN. Eigen passwordreset mag. Gebruikersnamen zijn niet wijzigbaar. Aanmaken geeft `201` met uitsluitend veilige accountmetadata terug. Wachtwoorden en hashes worden nooit teruggestuurd of als requestdiagnostiek gelogd.

Delete verwijdert uitsluitend account en rollen, behoudt meetgeschiedenis en MQTT-identiteiten en reserveert de HTTP-gebruikersnaam permanent en hoofdlettergevoelig via Flyway V8. Geen restore/hergebruikendpoint. Zie [HTTP-accountlifecycle](docs/http-user-lifecycle.md) voor transacties, sessies en migratievoorwaarden.

Rolwijzigingen, wachtwoordresets, uitschakelen en verwijderen gelden voor de volgende aanvraag; gebruikersgegevens worden niet gecachet. Alle gebruikersmutaties en bootstrap delen een transactionele database-rijlock (`V2__serialize_user_administration.sql`), zodat ook twee applicatie-instanties niet gelijktijdig de laatste actieve beheerder kunnen uitschakelen, verwijderen of diens beheerrol verwijderen. Het runtime-databaseaccount heeft ook `SELECT`/`UPDATE` op `user_administration_lock` nodig.

**CSRF-keuze:** Basic-credentials kunnen door browsers automatisch worden meegestuurd; statelessness is daarom geen reden om CSRF uit te schakelen. De CSRF-filter blijft actief voor eenvoudige browseraanvragen zoals formulieren en `text/plain`. Alleen de genoemde JSON-mutaties zijn uitgezonderd: `application/json` is geen CORS-safelisted content type en cross-origin browseraanvragen vereisen een preflight. De applicatie staat geen cross-origin toegang toe. Voeg niet zonder herbeoordeling CORS-toestemming, alternatieve eenvoudige contenttypes of muterende GET/DELETE-endpoints toe. De bestaande JSON-sensorclients hebben hierdoor geen nieuw CSRF-token nodig.

**Overstap vanaf de POC:** de drie vaste HTTP-testaccounts zijn verwijderd. Beschouw alle eerder ingecheckte wachtwoorden als gecompromitteerd; hergebruik ze niet voor nieuwe accounts. Initialiseer de beheerder en maak vóór omschakelen van HTTP-clients nieuwe accounts met de vereiste rollen aan. HTTP Basic beveiligt het transport niet: gebruik HTTPS (eventueel via een reverse proxy) buiten een expliciet vertrouwd, geïsoleerd netwerk.

De applicatie-entrypoint is `nl.tufa.poc.bme680.App`. Instellingen kunnen ook via command-line-argumenten worden overschreven, bijvoorbeeld voor uitsluitend lokale toegang:

```sh
java -jar target/bme680-0.0.1-SNAPSHOT.jar \
  --server.address=127.0.0.1 --server.port=8181 \
  --mqtt.broker.host=127.0.0.1 --mqtt.broker.port=1884
```

De MQTT-broker weigert anonieme verbindingen en controleert normale publish- en subscribe-operaties. **Uitsluitend bedoeld voor het private, vertrouwde netwerk van de eigenaar; niet publiek bereikbaar maken.** De eigenaar accepteert expliciet de hieronder beschreven Moquette-beperkingen. Dit is geen volledige topicisolatie. Bereid operationele provisioning en apparaatomschakeling voor volgens het [runbook](docs/operations.md); de firmwarevoorwaarden zijn een expliciete cutovervoorwaarde.

### MQTT-accounts en topicrechten beheren

Moquette 0.17 controleert actieve MQTT-accounts en BCrypt-hashes via zijn `IAuthenticator`-extensie. Ontbrekende, ongeldige of onjuist UTF-8-gecodeerde credentials en databasefouten worden geweigerd; HTTP-accounts geven geen MQTT-toegang. De autorisatiepolicy controleert actuele accounts en exacte grants zonder permissiecache. Camel consumeert concrete apparaatgebonden topics en gebruikt de topicidentiteit voor MQTT-meetgegevens. Verander operationele sensornodes niet zonder de gecoördineerde omschakeling.

Alle onderstaande aanvragen vereisen HTTP Basic met de rol `ADMIN`. Mutaties vereisen `Content-Type: application/json`; dezelfde JSON/CSRF-regels als bij gebruikersbeheer gelden.

| Aanvraag | JSON-inhoud | Resultaat |
| --- | --- | --- |
| `GET /admin/mqtt-identities` | Geen | Alleen niet-geheime accountmetadata en exacte grants |
| `POST /admin/mqtt-identities/devices` | `username`, `deviceId` | `201`: accountmetadata en eenmalig gegenereerde `secret` |
| `POST /admin/mqtt-identities/services` | `username` | `201`: apart backendaccount en eenmalige `secret` |
| `POST /admin/mqtt-identities/{id}/credentials` | `{}` | `200`: metadata en eenmalige vervangende `secret` |
| `PUT /admin/mqtt-identities/{id}/enabled` | `{"enabled":false}` of `{"enabled":true}` | Alleen metadata, nooit een secret |
| `PUT /admin/mqtt-identities/{id}/grants` | `deviceId`, `permission` (`PUBLISH`/`SUBSCRIBE`) | `200`: idempotent toekennen; alleen begrensde combinaties |
| `DELETE /admin/mqtt-identities/{id}/grants` | `deviceId`, `permission` | `200`: intrekken via brokerbarrière; actuele metadata/client-ID's |
| `DELETE /admin/mqtt-identities/{id}` | `{}` | `200`: verwijderde ID en metadata van getroffen SERVICE-identiteiten |

Een apparaat-ID bevat 1–64 ASCII-tekens uit `A-Z`, `a-z`, `0-9`, `_` en `-`; slash, punten, wildcards en `$`-systeemnamen zijn verboden. MQTT-gebruikersnamen volgen hetzelfde naamformaat als HTTP-gebruikersnamen, maar worden in een afzonderlijk accountdomein opgeslagen. Dubbele/gereserveerde MQTT-namen of apparaat-ID's en al aanwezige meethistorie voor een nieuw DEVICE geven `409`; ongeldige invoer geeft `400`; een onbekende account- of grantdoel-device-ID geeft `404`.

Nieuwe accounts worden ingeschakeld aangemaakt. Elk apparaat krijgt uitsluitend
`PUBLISH` op `sensors/<deviceId>/measur` en geen subscribe-recht. Dat eigen
publishrecht kan worden ingetrokken en expliciet hersteld; geen ander device-topic
of subscription is toegestaan. Grantbeheer accepteert een gevalideerde device-ID,
geen vrije topictekst. SERVICE mag subscriben op concrete topics van bestaande
DEVICE-identiteiten, ook disabled; nieuwe SERVICE-PUBLISH-grants vereisen exact
het expliciet ingeschakelde producer-topic van een bestaand DEVICE. Een bestaande
producergrant kan na producer-opt-out nog worden ingetrokken, niet opnieuw toegekend.

Gebruikersnaam, apparaat-ID en accounttype zijn niet wijzigbaar. Bij verwijderen
blijven naam en DEVICE-ID permanent gereserveerd, ook zonder meetrijen; er is geen
restore-/vrijgave-endpoint. Gebruik disable/rotate/enable voor dezelfde identiteit;
een vervangend apparaat krijgt een nieuwe device-ID. Historie blijft behouden.

SERVICE-accounts staan los van apparaten en van HTTP-gebruikers. Elk nieuw
backendaccount krijgt afzonderlijke `SUBSCRIBE`-grants op de exacte meettopics van
alle geregistreerde apparaten. Een nieuw DEVICE voegt alleen zijn **nieuwe**
topic toe aan bestaande SERVICE-accounts, ook disabled accounts. Andere provisioning,
enable, rotatie of restart herstellen geen handmatig ingetrokken oude grants.
Dit is geen opt-out voor toekomstige DEVICE-topics. De defaults en latere mutaties
worden onder dezelfde exclusieve `mqtt_administration_lock` toegepast.

Secrets worden server-side gemaakt met 32 cryptografisch willekeurige bytes (256 bits), weergegeven als 43 Base64URL-tekens. De API accepteert geen zelf opgegeven wachtwoorden. Alleen een BCrypt-hash wordt opgeslagen. Alleen de succesvolle aanmaak- of rotatierespons bevat de plaintext `secret`, met `Cache-Control: no-store`; kopieer deze direct naar de beveiligde apparaat- of backendconfiguratie. List- en enabled-responses bevatten geen secrets of hashes. Bij verlies van een secret moet deze worden geroteerd, niet teruggelezen. Gebruik HTTPS en voorkom het loggen van secret-responsen door clients of proxies.

Rotatie vervangt de hash atomair en bewaart apparaat-ID, grants en enabled-status; een uitgeschakeld account wordt daardoor niet opnieuw ingeschakeld. De oude secret matcht daarna niet meer met de opgeslagen hash. De enabled-status wordt eveneens persistent bijgewerkt.

**Client-ID en credentialgeneratie:** metadata bevat `credentialGeneration` en aanbevolen `clientIds`. Een DEVICE gebruikt exact `<username>:v<generation>`; een SERVICE mag bovendien een suffix `:<connection>` gebruiken (1–32 tekens uit letters, cijfers, `_` en `-`), zoals `backend:v1:consumer` en `backend:v1:producer`. De broker controleert gebruikersnaam, generatie, accounttype én wachtwoord vóór sessieovername. Een client-ID is geen authenticatiemiddel. Flyway V4 voegt de persistente generatie toe; bestaande accounts beginnen bij 1.

**Revocatie met brokerbrede herstart:** rotatie en uitschakelen sluiten eerst brokeradmissie en stoppen de ingebouwde broker, inclusief alle verbindingen, subscriptions en in-memory wachtrijen. Daarna commit de databasewijziging en start een nieuwe broker. Ook niet-betrokken clients moeten opnieuw verbinden en subscriben; verwacht kortstondig verlies van beschikbaarheid en mogelijk berichtenverlies (geen duurzame sessies/opslag). Zowel rotatie als uitschakelen verhogen de generatie; opnieuw inschakelen maakt een oude client-ID niet geldig. Rotatie vereist de nieuwe secret én client-ID.

Grantrevoke en delete gebruiken dezelfde barrière. Een werkelijke revoke verhoogt
de accountgeneratie; een toegestane ontbrekende grant intrekken is een no-op maar
gebruikt de barrière wel. DEVICE-delete verwijdert ook SERVICE-grants op zijn topic
en verhoogt de generatie van iedere getroffen SERVICE één keer. De response bevat
hun nieuwe client-ID's; secrets/status blijven ongewijzigd. Add van een grant
vereist geen disconnect en verhoogt de generatie niet. Pas externe client-ID's
en zo nodig Camel-configuratie handmatig aan; de API verandert die niet.
Zie [MQTT-lifecycle en grants](docs/mqtt-lifecycle-grants.md) voor de uitkomsten,
verificatie en schema-/rollbackgrenzen.

Een database-/commitfout tijdens deze operatie laat de listener uitgeschakeld. Een mislukte brokerherstart geeft `503`; de credentialwijziging kan dan al gecommit zijn en de eenmalige secret is niet uitleesbaar. Herstel database/poort/configuratie en herhaal een rotatie of herstart de applicatie; roteer opnieuw als een secret niet ontvangen is. Er is nooit een anonieme fallback. Onbekende account-ID's worden vóór de herstart afgewezen. Meerdere applicatiereplica's en directe databasewijzigingen zijn niet ondersteund: beheer loopt via deze API op de ene ingebouwde broker.

Optionele Moquette-telemetrie is expliciet uitgeschakeld met `telemetry_enabled=false`; starten vereist geen `data/`-map en maakt geen telemetry-UUID-bestand. Authenticatieweigeringen worden zonder wachtwoorden/hashes gelogd.

### Topiccontroles en geaccepteerde beperkingen

Bij normale publish- en subscribe-aanvragen wordt de ingelogde MQTT-gebruikersnaam opnieuw opgezocht. Enabled-status, credentialgeneratie en een exact passende grant zijn vereist. DEVICE-accounts mogen uitsluitend publiceren op hun eigen `sensors/<deviceId>/measur` en niet subscriben, ook niet als er per ongeluk extra grants zijn opgeslagen. SERVICE-accounts hebben alleen de expliciete operatie per exact topic; geen beheerdersprivileges. Alleen concrete meettopics worden toegestaan, zonder wildcarduitbreiding, root-/systeemtopics of gedeelde subscriptions. Camel gebruikt een expliciete lijst concrete meettopics, met een afzonderlijke subscription per topic.

Lookupfouten weigeren de normale operatie. Een succesvolle client-API-call of MQTT PUBACK is op zichzelf geen bewijs van toegestane aflevering; afhandeling en time-outs verschillen per QoS en clientbibliotheek. Retained replay via een nieuwe subscription vereist dat die exacte subscription wordt toegestaan.

**Expliciet door de eigenaar geaccepteerd voor het private netwerk:** Moquette 0.17 roept deze policy niet aan voor last wills en controleert bestaande subscriptions niet opnieuw bij iedere aflevering. Een last will valt daardoor buiten deze topiccontrole. Alleen een DB-grantwijziging (of een databasefout na het subscriben) stopt een bestaande subscription niet gegarandeerd; bestaande queues en retained delivery vormen evenmin een nieuwe autorisatiecheck. Gebruik de beheer-API: revoke/delete, uitschakelen en rotatie gebruiken de brokerbrede herstartbarrière. Dat maakt de will-beperking niet ongedaan.

Er wordt geen Moquette-fork, dependencywijziging of aanvullende featureblokkade ingevoerd. De oorspronkelijke volledige-isolatiecriteria van #6 zijn daarmee niet allemaal afgedekt. Verificatie blijft op verzoek beperkt tot policy-only unittests en toegestane netwerkoperaties; er zijn geen nieuwe netwerktests voor de uitgesloten operaties.

### Optionele demo-publisher

Zowel de Camel-consumer als `direct:publishMeasurement` zijn standaard gestopt. Zo kan een lege installatie beveiligd starten voor provisioning, zonder anonieme fallback. Schakel gewenste routes pas in nadat een apart SERVICE-account is aangemaakt.

| Variabele | Standaard | Betekenis |
| --- | --- | --- |
| `MQTT_CONSUMER_ENABLED` | `false` | Expliciet starten van MQTT-ingestie |
| `MQTT_CONSUMER_TOPICS` | Huidige `mqtt.topic` | Komma-gescheiden lijst van 1–64 verschillende concrete meettopics, in vaste volgorde |
| `MQTT_USERNAME` | Leeg | Gebruikersnaam van het SERVICE-account voor Camel |
| `MQTT_PASSWORD` | Leeg | Eenmalig verkregen SERVICE-secret |
| `MQTT_CLIENT_ID` | `unconfigured:v1` | Actuele basis-ID uit metadata; Camel voegt `:consumer`, `:consumer-2`, enzovoort en `:producer` toe |
| `MQTT_PRODUCER_ENABLED` | `false` | Expliciet starten van de demo-publisher |
| `MQTT_PRODUCER_TOPIC` | Huidige `mqtt.topic` | Eén concreet publish-topic |

Als de publisher ingeschakeld is, krijgt een nieuw SERVICE-account aanvullend uitsluitend `PUBLISH` op het geconfigureerde producer-topic. Dat topic moet exact `sensors/<deviceId>/measur` zijn en verwijzen naar een al geprovisiond apparaat; anders wordt serviceprovisioning geweigerd. Provision daarom eerst het betreffende apparaat. Bij uitgeschakelde publisher krijgen nieuwe serviceaccounts geen publish-grant.

Een configuratiewijziging herschrijft bestaande grants niet automatisch. Schakel een eerder serviceaccount uit en provision een nieuw, passend account als de publisherfunctie of het producer-topic verandert. Configureer SERVICE-credentials expliciet via een secret store/omgeving, niet in broncode of commandoregels. Ingeschakelde routes vereisen niet-lege credentials en een passende basis-client-ID; een ingeschakelde producer controleert de verbinding al bij opstarten. Er is geen anonieme fallback. Na SERVICE-rotatie/uitschakelen moet de Camel-configuratie worden bijgewerkt en de applicatie opnieuw gestart; automatic reconnect met oude credentials blijft terecht geweigerd. Externe clients moeten dezelfde generatie-update uitvoeren. De huidige listener is plaintext MQTT: gebruik uitsluitend het private, vertrouwde netwerk; TLS kan het transport aanvullend beveiligen maar lost de geaccepteerde brokerbeperkingen niet op.

### MQTT-bronidentiteit en meerdere apparaten

Configureer bijvoorbeeld `MQTT_CONSUMER_TOPICS=sensors/roomA/measur,sensors/roomB/measur`. Provision eerst beide apparaten en het afzonderlijke SERVICE-account. Elk topic vereist een expliciete subscribe-grant; nieuw geprovisionde apparaten worden niet automatisch aan de Camel-configuratie toegevoegd. Werk de lijst bij en herstart de applicatie. Houd de volgorde stabiel: elke positie krijgt een eigen consumer-client-ID. Gebruik één applicatie per SERVICE-basis-ID om onbedoelde sessievervanging te voorkomen.

De ontvangen MQTT-topic wordt vóór JSON-verwerking bewaard. Vóór `Bme680Service` worden uitsluitend `station.id` en `station.name` vervangen door de apparaat-ID uit dat concrete topic. Payloadlabels zijn dus geen bronidentiteit. Timestamp, versie, power en meetwaarden blijven behouden. Ook oudere payloadlabels kunnen daardoor ongewijzigd worden aangeleverd. De bestaande HTTP-ingestie en DTO's veranderen niet; daar vindt deze MQTT-specifieke normalisatie niet plaats. Ongeldige MQTT-meetgegevens worden niet verwerkt; de route logt een generieke melding zonder payload of credentials.

Na een brokerherstart verbindt Camel Paho automatisch opnieuw en herstelt het zijn exacte subscriptions met dezelfde SERVICE-credentials. Dit helpt bij een DEVICE-rotatie of tijdelijke brokeronderbreking; het herstelt geen verloren in-memory berichten en vervangt geen gewijzigde SERVICE-credentials. De topicidentiteit is alleen zo betrouwbaar als de autorisatie van de gebruikte broker. De geaccepteerde Moquette-beperkingen blijven bestaan; er wordt geen volledige bronisolatie beloofd.

## Roadmap

1. **Beveiligingsbasis voor de POC leggen.** Richt Spring Security in voor gebruikersauthenticatie en toegangsbeheer. Sluit MariaDB aan voor gebruikersbeheer en leg per aangesloten apparaat een eigen MQTT-account vast. Sla wachtwoorden van gebruikers en apparaten als hashes op. Laat de MQTT-broker de inloggegevens van apparaten controleren en beperk per apparaat op welke topics het mag publiceren.
2. **Metingen bewaren.** Sla sensorgegevens op in MariaDB en maak ze opvraagbaar per bron en periode.
3. **Beheerinterface als eerste UI-stap.** Bouw met **Thymeleaf en HTMX** een
   uitsluitend voor beheerders toegankelijke webinterface:
   - MQTT- en HTTP-clients bekijken, toevoegen en verwijderen, credentials beheren
     en rechten toekennen en intrekken.
   - Gebruikers bekijken, toevoegen, verwijderen, vergrendelen en ontgrendelen,
     plus rollenbeheer.
   - Bestaande applicatieservices hergebruiken. Login, HTTP-accountschermen,
     MQTT-beheer, lifecyclebescherming en vaste browser-/securityverificatie zijn
     gerealiseerd (#41–#47); [runbook en overdracht](docs/admin-ui-handoff.md)
     beschrijven de bediening en resterende operationele voorwaarden (#48).
   - De scheiding tussen MQTT-identiteiten en HTTP-accounts, bescherming van de
     laatste actieve beheerder en bestaande autorisatiegrenzen behouden.
   - Formulieren en HTMX-mutaties met CSRF-bescherming beveiligen en nieuw
     uitgegeven MQTT-secrets uitsluitend eenmalig tonen. Verwijderen of intrekken
     van toegang mag opgeslagen meetgeschiedenis niet verwijderen.
4. **Metingen zichtbaar maken — gerealiseerde functies.** USER-only actuele
   waarden, historische grafieken en periodeoverzichten zijn beschikbaar.
   [Roadmap 4 / #59](https://github.com/mcslooff/home-monitor/issues/59) bevat acht
   deelissues (#60–#67). Het [dashboardcontract uit #60](docs/dashboard-contract.md)
   beschrijft schermen, leesrechten, sessies, tijd-/aggregatieregels en
   querybudgetten. Alleen USER krijgt meettoegang (ADMIN alleen niet).
   De eigenaar heeft D1–D5 goedgekeurd, met minuut-/uur-/dag-/week-/maand-/
   kwartaal-/jaaroverzichten en één samplegemiddelde: elke meting telt even zwaar.
   #60–#66 zijn gerealiseerd en gemerged; #66 bevestigt 208 tests en begrensde
   gemengde read/write-/identitymetingen. #75 voegt de afzonderlijk gevraagde
   opgeslagen luchtwaarden toe. De [#67-overdracht](docs/dashboard-handoff.md)
   is voorbereid voor review; dit sluit #59 niet automatisch en verleent geen
   nieuwe uitroltoestemming. Eerdere devuitrollen staan apart in het register.
5. **Meer bronnen aansluiten — KNMI gerealiseerd; overige bronnen gepland.** Remeha en slimme meter blijven toekomstig werk.
   [Feature #79](https://github.com/mcslooff/home-monitor/issues/79) begint met
   KNMI-waarnemingen van Rotterdam Airport. Het gegevenscontract is goedgekeurd;
   de [EDR-client uit #82](docs/knmi-edr-client.md) is standaard uitgeschakeld
   en bewaakt na het #84-besluit minimaal drie minuten tussen aanvragen
   (maximaal twintig per voortschrijdend uur). De
   [periodieke import uit #84](docs/knmi-import.md) plant actuele reads op
   tienminutencadans en benut vrije capaciteit alleen voor nodig herstel.
   De [KNMI-weergave uit #85](docs/weather-dashboard.md) toont een afzonderlijke
   bronkaart, alle 16 velden en begrensde historie uit eigen opslag; de
   [V10-opslag uit #83](docs/weather-storage.md) bewaart waarnemingen en
   conflicten afzonderlijk van BME680-historie. V10 is op 2026-12-14
   afzonderlijk goedgekeurd naar dev uitgerold; bij die uitrol bleef KNMI uitgeschakeld.
   De afzonderlijk goedgekeurde #85-devuitrol heeft daarna ook V11 en de
   weer-UI toegepast; de 39-test-JAR is zonder herbouw hergebruikt.
   Op 2026-12-15 zijn de beperkte grants door de eigenaar toegekend en is import
   met beide opt-ins en readonly keymount geactiveerd. Een native opslagrechten-
   probleem is gericht gecorrigeerd en uitgerold; de eerste echte waarneming
   is op 2026-12-15 19:53 UTC via de normale planning opgeslagen.
   Zie het live uitvoeringsregister bij de KNMI-weergave.
   De [ketenverificatie uit #86](docs/weather-verification.md) hergebruikt de
   groene project-CI en vult die aan met disposable EDR→opslag→HTML- en
    gelijktijdigheidstests; geen nieuwe live belasting of deployment.
    #80–#86 zijn gemerged. Het [runbook en de overdracht uit #87](docs/weather-handoff.md)
    bundelen station-/veldsemantiek, keybeheer, quota, diagnose en een afzonderlijk
    te autoriseren uitrol-/rooktestplan. De overdracht is voorbereid voor review;
    geen automatische sluiting van #79 of nieuwe uitvoeringsmachtiging.
6. **Bronnen vergelijken — gepland.** Toon meerdere meetreeksen op één tijdlijn en voeg functies toe om correlaties te onderzoeken.
