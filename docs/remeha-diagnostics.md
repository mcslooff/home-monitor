# Veilige Remeha-foutdiagnostiek

Deze wijziging vult het diagnosegat bij werkende DAILY-collectie en `RESPONSE`
voor MONTHLY/YEARLY aan. Het is **logging**, geen versoepeling van validatie,
nieuw retrybeleid, schemawijziging of live providerproef. De daadwerkelijke
maand-/jaaroorzaak is hiermee nog niet vastgesteld: de nieuwe diagnostiek moet
eerst afzonderlijk worden uitgerold en een normale mislukte poll observeren.

## Metadata en logniveaus

Fouten worden standaard WARN, onverwachte runtimefouten ERROR. Succesvolle GETs
zijn DEBUG om de normale collectie niet met INFO-regels te vullen.
BUSY/STALE/DISABLED-admission is geen WARN-storm. Backoff/authpauze blijven gelden.

| Laag | Veilige metadata |
|---|---|
| HTTP | Willekeurig attempt-ID, DASHBOARD/ENERGY, granulariteit, HTTP-status, JSON/HTML/MISSING/OTHER-contentcategorie, gelezen bytes, byte-/tijdbudget, genormaliseerde Retry-After-tijd en duur |
| Transport | TIMEOUT, DNS, CONNECT, TLS, IO, INTERRUPTED, BODY_LIMIT of HTTP_CLIENT_FAILURE; geen exceptiontekst |
| JSON/schema | Parser-/limiet-/veldtype-/timestamp-/lijst-/identiteitscategorie, allowlisted veldnaam, werkelijke JSON-typecategorie, structurele aantallen/grenzen en HTTP-metadata van hetzelfde request |
| Energievalidatie | Granulariteit, UTC-requestvenster, aantal/max perioden, ROW_LIMIT/BEFORE_WINDOW/AFTER_WINDOW/DUPLICATE_PERIOD enz., index en afstand buiten de marge |
| Applicatie | Authenticatie-/dashboard-/energy-plan/-fetch-/persist-/admissionfase, veilige reden, bestaande ene opslagretry en onverwachte fouten |
| Persistence | Auth-/collection-/snapshot-/energyoperatie, categorie, SQLSTATE en vendorcode waar beschikbaar, vóór het maskeren naar een veilige domeinfout |

HTTP- en decoderingsfouten van hetzelfde request dragen hetzelfde willekeurige
attempt-ID, niet afgeleid van account/appliance/token/brongeneratie.
Granulariteit en tijd koppelen de aanvullende applicatie-/validatie-/opslagevents
aan de geserialiseerde poll. Dit is geen volledige distributed trace.

## Onderscheid dat voorheen ontbrak

Synthetische voorbeelden, **niet** de bewezen live oorzaak:

```text
Remeha request attempt=<uuid> operation=ENERGY granularity=MONTHLY event=failed phase=HTTP reason=RESPONSE detail=HTTP_STATUS http_status=400 ...
Remeha request attempt=<uuid> operation=ENERGY granularity=YEARLY event=failed phase=DECODE reason=RESPONSE detail=ARRAY_TYPE field=data kind=OBJECT http_status=200 ...
Remeha energy event=validation_failed granularity=MONTHLY detail=AFTER_WINDOW ... outside_window_seconds=60 margin_hours=36
Remeha persistence event=failed operation=ENERGY_WRITE kind=SQL ... sql_state=42000 vendor_code=1142
```

- `phase=HTTP`, niet-200: providerafwijzing. De errorbody blijft ongelezen;
  status/requestvenster sturen vervolgonderzoek.
- `phase=DECODE`, HTTP 200: transport gelukt, JSON/schema onbruikbaar.
  Veldtype, timestamp en parser-/streaminglimiet zijn afzonderlijk herkenbaar.
- `validation_failed`: model gedecodeerd, maar bijvoorbeeld perioden buiten
  het requestvenster plus marge. De daadwerkelijke bronwaarde wordt niet gelogd.
- `Remeha persistence`: operatie en SQL-/commitmetadata in plaats van alleen
  anonieme STORAGE. Geslaagde idempotente duplicate replay is geen fout.

Een later dashboard kan weer SUCCESS tonen terwijl energie eerder faalde.
Controleer daarom ook de duurzame **per-granulariteit**-status:

```sql
SELECT granularity, outcome, period_count, collected_second, next_attempt_ms
FROM homemonitor.remeha_energy_poll
ORDER BY collected_second DESC
LIMIT 12;
```

Een stabiel aantal `remeha_energy_period`-rijen betekent niet dat polling
stilstaat: ophaaltijden/payload/revisie worden binnen dezelfde sleutel bijgewerkt.
Dit blijft gescheiden van een mislukte maand-/jaarpoll.

## Privacy en architectuur

- Geen credentials, tokens, API-keyheaders, account-/appliance-/source-ID's,
  volledige URLs/queries, responsebody's, meet-/energiegetallen, SQL/bindwaarden,
  providerfoutteksten of onderliggende exceptionmessages.
- Content-Type wordt een enum; onbetrouwbare headerwaarden en onbekende
  capabilitynamen verschijnen niet letterlijk. Alleen allowlisted veldnamen
  komen door; anders `CAPABILITY` of `OTHER`.
- SQLSTATE: maximaal vijf alfanumerieke tekens, plus numerieke vendorcode.
  Causes worden begrensd op veilige typen/codevelden onderzocht, nooit als
  Throwable aan de logger gegeven. Geen stacktraces met verborgen bronwaarden.
- Requests, validatiegrenzen, sleutels, backoff, toestemming en login-/refresh-
  gedrag veranderen niet. De applicatie blijft frameworkvrij via een kleine
  loggingpoort met uitsluitend enums/tijden/aantallen.
- Zet **geen HTTP-wire-/bodylogging of JDBC-bindlogging** aan: daarmee kunnen
  geheimen/woninggegevens buiten deze afbakening terechtkomen.

Veilige fouttypes behouden hun publieke reden en bewaren geen oorspronkelijke
oorzaak/bronwaarde. Geen extra requests om een fout te reproduceren.

## Verificatie

Policy-only tests controleren HTTPstatus versus HTTP-200-decoding, veldtypen,
timestamps, parserlimieten, transportcategorieën, bytebudget en energievensters.
Logcapturing toetst dat private fixtures, headers/URLs, providerwaarden,
exceptionmessages en stacktraces ontbreken. Persistence heeft een afzonderlijke
SQLSTATE/vendorcode-test. Collectorregressies dekken de eerder stille admission-,
onverwachte client- en statuswrite-fouten en behoud van lokale backoff.
Bestaande Remeha-functionaliteits-/database-/architectuurtests lopen mee.

Alleen toegestane positieve bestaande loopback-fixtures gebruiken HTTP.
Geen negatieve providerprobes, live login, settingsmutatie of deployment.
Uitvoerresultaten volgen na de begrensde, geïsoleerde verificatie.

### Uitgevoerd — 30 december 2026

```sh
# Alleen binnen de begrensde, geïsoleerde buildomgeving:
mvn -B '-Dtest=Remeha*Test' \
  -Dit.test=RemehaEnergyStoreIT,RemehaCollectionIT,RemehaAuthenticationIT,RemehaAdminUiIT,RemehaSnapshotStoreIT \
  package failsafe:integration-test failsafe:verify
```

- **63 unittests en 50 integratietests geslaagd**, geen failures/errors/skips;
  tien nieuwe log-/privacygevallen naast de bestaande Remeha-regressies.
- Nul Checkstyle-overtredingen; BUILD SUCCESS in **5:33**. Domein/applicatie
  blijven onafhankelijk van logger/frameworks volgens de architectuurtests.
- Gezamenlijk budget 150% CPU / 3 GiB / geen swap, inclusief disposable DB.
  Geheugenspiek **1529872384 bytes** (circa **1,42 GiB**), geen OOM/limietoverschrijding.
- Definitieve bronhashes zijn ongewijzigd tijdens de run en na verificatie;
  daarna is uitsluitend documentatie aangevuld. `git diff --check` groen.
- Bewijs: `~/.local/state/home-monitor/verification/remeha-diagnostics-20261230T112432Z/`.

Bij deze eerste gerichte verificatie: geen volledige `clean verify`-/browserverificatie of nieuwe JavaScriptcoveragegate,
hosted CI, schema-/grantmutatie, commit/push, containerherstart of deployment
voor deze wijziging. Geen nieuwe live Remeha-login/-probe; bestaande normale
collectie is niet door deze codewijziging veranderd. De daadwerkelijke live
MONTHLY/YEARLY-oorzaak blijft tot afzonderlijke uitrol/observatie ongeverifieerd.

### Geautoriseerde dev-uitrol — 30 december 2026

Na expliciet verzoek uitgerold naar `home-monitor-dev`, afgerond **11:51:33 UTC**.

- Nieuwe geïsoleerde volledige `mvn clean verify`: **316 unittests en 215
  integratie-/browsertests**, geen failures/errors/skips, nul Checkstyle-overtredingen.
  BUILD SUCCESS in **14:53**, geheugenspiek 2271035392 bytes (circa 2,12 GiB),
  geen OOM, gezamenlijk budget 150% CPU / 3 GiB / geen swap.
- Geïnstalleerde JAR gecontroleerd:
  `09614f48aab3eb1960e6ccf5f4148ff6ebdc5778c1504cce7b1d76aea72a9af3`.
- Migraties ongewijzigd; schema blijft V17. Bestaande runtimeconfiguratie,
  secretbestanden, toestemming, source-identiteit, 185090 metingen en 67 bestaande
  dashboardsnapshots behouden. Stop in idle-venster met bevestigde measurement-drain.
- Versleutelde databasebackup inclusief decryptiecontrole en vorige JAR bewaard.
  Rollbackcontainer: `home-monitor-dev-before-20261230t113544.303848z`.
- Trusted HTTPS gereed, nieuwe normale dashboardcollectie geslaagd en vier
  nieuwe sensormetingen waargenomen. Authenticatie niet geblokkeerd, nul authfouten.
- DAILY blijft SUCCESS; MONTHLY/YEARLY staan bij de nacontrole nog op hun eerdere
  RESPONSE. Nog geen nieuw diagnostisch faalevent waargenomen; de oorzaak blijft
  onbekend tot een normale mislukte energiepoll. Geen handmatige providerrequests.
- Bewijs: `~/.local/state/home-monitor/dev-deploy/20261230T113544.303848Z/`.
  Geen commit of push uitgevoerd.

### Diagnose en validatiefix — volledige kalenderperioden

De normale polls na uitrol bevestigden op 30 december 2026:

- **11:57:55 UTC, MONTHLY**: vier perioden, vierde afgewezen met `AFTER_WINDOW`.
- **12:00:56 UTC, YEARLY**: drie perioden, derde afgewezen met `AFTER_WINDOW`.

HTTP en decoding slagen. De oude validatie paste ook bij MONTHLY/YEARLY alleen
`request.to + 36 uur` toe en verwierp hierdoor de hele response vóór periodeopslag.
De eigenaar bevestigt dat de provider volledige maanden/jaren levert.

De vervolgwijziging accepteert de volledige kalenderperiode waarin de
request-eindgrens valt: MONTHLY tot begin daaropvolgende maand plus 36 uur,
YEARLY tot begin daaropvolgend jaar plus 36 uur (exclusief). DAILY, ondergrens,
rowlimiet, duplicatecontrole, providerstamps en requestplanning blijven gelijk.
De foutlog vermeldt nu ook `accepted_until_exclusive`, zodat de afstand buiten
het toegestane venster tegen de daadwerkelijk gebruikte grens te begrijpen is.

Regressies dekken de vierde maand/het derde jaar, schrikkeljaar, exacte grenzen,
ongewijzigde DAILY-validatie, duplicaten/rowlimiet en succesvolle opslag via de
normale collector met een disposable database. Dit betreft een codewijziging,
nog geen nieuwe uitrol; de eerder beschreven deployment bevat deze fix niet.

Gerichte, geïsoleerde verificatie van deze fix:
**67 unittests en 51 integratietests geslaagd**, geen failures/errors/skips en
nul Checkstyle-overtredingen. De collectorregressie bevestigt dat alle vier
maandperioden en drie jaarperioden met hun oorspronkelijke timestamps worden
opgeslagen en beide polls SUCCESS worden. BUILD SUCCESS in 3:47, bronmanifest
ongewijzigd, geheugenspiek 1578532864 bytes (circa 1,47 GiB), geen OOM.
Bewijs: `~/.local/state/home-monitor/verification/remeha-diagnostics-20261230T120608Z/`.
Geen volledige nieuwe browserverificatie of live providerproef uitgevoerd.

### Geautoriseerde uitrol kalenderfix — 30 december 2026

De validatiefix is uitgerold naar `home-monitor-dev`, afgerond **12:30:47 UTC**.

- Nieuwe volledige geïsoleerde `clean verify`: **320 unittests en 216
  integratie-/browsertests geslaagd**, geen failures/errors/skips en nul
  Checkstyle-overtredingen. BUILD SUCCESS in **16:34**.
- Budget 150% CPU / 3 GiB / geen swap, geheugenspiek 2202157056 bytes
  (circa 2,05 GiB), geen OOM.
- Geïnstalleerde JAR gecontroleerd:
  `7e30fd673b2438d775d1b9279c8a57e0d319c371532a072575556ece07730779`.
- Schema V17 en migraties ongewijzigd. Runtimeconfiguratie, secretbestanden,
  toestemming/source-identiteit, 185326 bestaande metingen en 104 bestaande
  dashboardsnapshots bij omschakeling gecontroleerd/behouden.
- Versleutelde databasebackup inclusief decryptiecontrole en vorige JAR bewaard.
  Rollbackcontainer: `home-monitor-dev-before-20261230t121323.386940z`.
- Nacontrole **12:33:12 UTC**: container draait, trusted HTTPS gereed en 22 nieuwe
  normale sensormetingen. De gecombineerde sensor/dashboard-nacontrole haalde
  haar timeout omdat geen nieuwe geslaagde dashboardcollectie werd waargenomen.
  Read-only onderzoek toont `enabled=0`, collector `DISABLED`, authenticatie
  niet geblokkeerd en nul authfouten. Toestemming is door deze uitrol niet gewijzigd.
- Daarom is succesvolle MONTHLY/YEARLY-opslag met deze build **nog niet live
  bevestigd**: hun zichtbare RESPONSE-statussen dateren van vóór de uitrol.
  De instelling blijft ongemoeid; geen handmatige providerrequests uitgevoerd.
- Bewijs: `~/.local/state/home-monitor/dev-deploy/20261230T121323.386940Z/`.
  Geen commit of push uitgevoerd.
