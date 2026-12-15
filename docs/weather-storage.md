# KNMI-opslag en aanvullen (#83)

Deze uitbreiding bewaart de in [#81 goedgekeurde waarnemingen](https://github.com/mcslooff/home-monitor/issues/81#issuecomment-7679629313)
via `WeatherRepository`, los van de BME680-tabellen en identity-adapters.
De [EDR-client](knmi-edr-client.md) doet nog steeds niet zelf aan import:
de [periodieke importer uit #84](knmi-import.md) heeft eigen opt-ins en
persistente controle; live activering en presentatie (#85) blijven afzonderlijk.

## Schema V10 en precisie

V10 is uitsluitend additief:

- `weather_observation`: één rij per provider, collectie, hoofdlettergevoelig
  station-ID en KNMI-meettijd. Die unieke sleutel ondersteunt ook begrensde
  chronologische reads. De bronnaam, coördinaten en contractversie zijn
  vastgelegde bronmetadata, geen gegevens uit het huidige accountbeheer.
- `weather_conflict`: afwijkende geldige bronwaarden, inclusief oorspronkelijke
  en voorgestelde waarde/status en ontvangsttijd. Een unieke fingerprint per
  waarneming/parameter voorkomt herhaalde opslag van hetzelfde conflict.

Beide tabellen zijn InnoDB. De enige foreign key loopt van conflict naar
weerwaarneming, zonder verwijdercascade. Geen FK naar credentials of
`measurement`, geen wijzigingen aan V1–V9, geen UPDATE op BME680-historie,
berekeningsversie, checkpoint of identitygegevens.

De 16 velden staan in een **begrensde JSON-snapshot** per waarneming, met per
veld bronwaarde, status, eenheid, methode, meetvenster en ontvangsttijd.
Decimalen zijn daar decimale **strings**, teruggelezen als `BigDecimal`.
Hierdoor is geen willekeurige `DECIMAL(p,s)`-afronding van de exacte
EDR-decimalen nodig. Er worden geen onbeperkte HTTP-payloads bewaard.

De snapshot is maximaal 65.535 UTF-8-bytes; een numerieke token heeft maximaal
1000 significante cijfers en maximaal 1100 tekens, aansluitend bij begrensde
JSON-invoer. Overschrijding wordt geweigerd, niet afgerond of afgekapt.
SQL-aggregaties over zulke strings zijn **geen ondersteund leescontract**:
de eerste grafieken gebruiken begrensde losse waarnemingen. Een toekomstig
aggregatie-/indexontwerp vraagt afzonderlijke review.

KNMI-meettijden en leesgrenzen zijn gehele UTC-seconden. Ontvangst- en laatste
aanvultijd in de relationele kolommen zijn UTC-microseconden, expliciet
afgekapt in Java vóór binding. De per-veld-ontvangsttijd in de snapshot behoudt
de volledige ontvangen `Instant`-precisie. JDBC gebruikt `LocalDateTime` in UTC,
niet de JVM-/database-sessietijdzone. Dit verandert geen bronmeettijd.

## Atomaire verwerking per waarneming

`store()` valideert de bron, tijden en alle 16 veldstatussen vóór de transactie.
Een onbekend veld moet expliciet een ontbrekende/ongeldige status krijgen;
een map die een veld geheel vergeet wordt niet als volledig contract bewaard.

Binnen één onafhankelijke transactie met een timeout van twee seconden:

1. De unieke weather-sleutel wordt met een gevalideerde `INSERT IGNORE`
   aangemaakt als die nog ontbreekt. De tijdelijke lege snapshot wordt nooit
   afzonderlijk gecommit.
2. De weerwaarneming wordt met een rijvergrendeling gelezen. Gelijktijdige
   eerste import en aanvullingen op dezelfde sleutel worden geserialiseerd.
   Andere bronmeettijden gebruiken geen globale administratievergrendeling.
3. Eerste import bewaart de bronmetadata, veldstatussen en eerste ontvangst.
4. Bruikbare later geleverde waarden mogen ontbrekende/NULL/ongeldige cellen
   aanvullen. Alleen die velden krijgen een nieuwe veldontvangsttijd.
   De oorspronkelijke ontvangsttijd blijft intact; de laatste aanvultijd
   loopt niet terug door een ouder aangeleverd ontvangsttijdstip.
5. Een ontbrekende/NULL/ongeldige kandidaat wist nooit een eerder bewaarde
   waarde. Een onbekende numerieke broncode wordt wel als ontvangen code
   behouden, niet automatisch als ontbrekend behandeld of omgezet.
6. Een numeriek gelijke waarde is een replay, ook bij verschil in decimale
   schaal (`1.0` versus `1.000`). Zij verandert de oorspronkelijke token niet.
7. Een afwijkende bruikbare waarde wordt als conflict vastgelegd, **niet**
   over de bestaande waarde geschreven. Hetzelfde conflict opnieuw leveren
   maakt geen nieuwe auditrij; een andere kandidaat wel.
8. Snapshotaanvulling en nieuwe conflicten committen samen of rollen samen terug.
   Geen verborgen retries bij deadlock/DB-storing; de toekomstige importer moet
   een fout herkennen en alleen volgens het begrensde herstelbeleid hervatten.

`StoreResult` onderscheidt nieuwe opslag, ongewijzigd, aangevuld, nieuw conflict
en aangevuld met nieuw conflict. Het is geen weerkwaliteits- of importcheckpoint.
`UNCHANGED` betekent geen nieuwe wijziging/auditrij, niet dat er geen eerder
conflict voor die waarneming bestaat.
De databasefout via de port bevat geen SQL, payload of oorspronkelijke
driverexception. Zet geen Hibernate bind-/SQL-debuglogging aan met echte data.

De opslag weet niet wanneer de eigenaar de import activeert en haalt geen data
op. Het activeringsstartpunt, het zeven-dagenherstelvenster en de API-budgetten
blijven verantwoordelijkheid van #84. Er is geen initiële backfill,
automatische retentie, conflictvervanging of verwijderfunctie toegevoegd.

## Begrensde reads

- `find()` leest één exacte bronmeettijd voor de vaste KNMI-bron.
- `history()` gebruikt `[van, tot)`, maximaal 366 verstreken dagen en een
  gevraagde paginagrootte van 1–600. Eén extra rij bepaalt `nextAfter`.
- De volgende pagina gebruikt de laatste meettijd als exclusieve keysetcursor.
  Een ongeldige cursor of te ruim venster wordt vóór SQL afgewezen.
- Eén read-only query/snapshot per read, inclusief alle veldmetadata; geen
  query per veld of onbegrensde tabelmaterialisatie.
- De cursor is geen snapshot over meerdere pagina's. Latere aanvullingen kunnen
  zichtbaar worden op een volgende read. Nog geen externe HTTP-route of UI.

Ruwe neerslag-uurwaarden worden niet gesommeerd, windrichtingen/codes niet
gemiddeld en ontbrekende waarden niet als nul gepresenteerd. De opslag behoudt
de expliciete `PRESENT`, `MISSING_PARAMETER`, `NULL_VALUE`, `INVALID` en
`UNKNOWN_CODE`-status uit het clientcontract.

## Rechten, backup en compatibiliteit

De oorspronkelijke implementatie voerde geen live acties uit. De daarna
afzonderlijk goedgekeurde devuitrol staat hieronder geregistreerd; er zijn
geen grants gewijzigd. Een volgende uitrol vraagt opnieuw toestemming en beoordeelt:

- Flyway moet de twee nieuwe tabellen/indexen/constraint kunnen aanmaken en
  de schemahistorie beheren; geen aanpassing aan bestaande migraties.
- Runtime: SELECT/INSERT op `weather_observation` en SELECT/INSERT op
  `weather_conflict`. Aanvullend UPDATE op uitsluitend `weather_observation.readings`
  en `last_supplemented_at` wanneer kolomgrants worden
  gebruikt. Geen DELETE nodig; geen bredere UPDATE op oude tabellen.
- SELECT/INSERT alleen is dus onvoldoende voor de nieuwe weather-writer.
  Grants vooraf door een bevoegde operator beoordelen, niet tijdens een rooktest
  ongericht verruimen.
- Coherente backup van de **volledige database**, inclusief beide weather-tabellen,
  identiteit, raw/derived BME680-historie, Flyway en V9-backfillcheckpoint.
  Herstel eerst geïsoleerd en vergelijk ook veldstatussen/metadata en conflicten.
- Een oudere V9-binary kent deze opslag niet. De additieve tabellen veranderen
  zijn bestaande BME680-velden niet, maar dat is geen automatische vrijgave
  voor mixed-versiongebruik of rollback. Beoordeel Flyway-validatie,
  actieve writers en stilvallende weather-import vóór een omschakeling.
- Geen schema-downgrade, tabeldrop, automatische Flyway-repair of restore over
  latere waardevolle metingen. Bij fout ingress pauzeren waar nodig, data behouden
  en een voorwaartse reparatie of afzonderlijk goedgekeurd herstel kiezen.

De devuitrol van 2026-12-14 heeft V10 toegepast. Dat activeert geen weerimport;
de benodigde beperkte UPDATE-grants ontbreken nog en vragen een afzonderlijke
DBA-handeling vóór toekomstige importactivering. De nieuwe codebaseline V11
voegt importcontrole toe; die is niet als onderdeel van deze eerdere uitrol toegepast.
De latere afzonderlijk goedgekeurde #85-devuitrol heeft V11 inmiddels toegepast,
nog steeds zonder weerimport, keymount of grantmutatie; zie het uitvoeringsregister
bij de KNMI-weergave.

### Kolomgerichte writergrants — correctie 2026-12-15

De eigenaar heeft de beperkte UPDATE-grants toegekend aan `'home_monitor'@'%'`;
de activeringspreflight heeft de concrete kolomrechten bevestigd. Er zijn geen
extra rechten op bestaande sensortabellen of bredere weather-rechten nodig.

Vóór activering bleek dat Hibernate zonder expliciete immutable-mapping ook
provider/collectie/station/coördinaten/contractversie en oorspronkelijke meet-/
ontvangsttijd in zijn UPDATE-statement opnam. Een nieuwe MariaDB-regressie met
`StatementInspector` heeft dit aangetoond: ondanks slechts twee gewijzigde
velden bestond de SET-lijst uit alle elf niet-ID-kolommen.

De negen onveranderlijke bronkolommen zijn daarom nu `updatable=false`.
JPA schrijft uitsluitend `readings` en `last_supplemented_at`; in deze eerste
correctie bleef de native upsert nog behouden. Het schema bleef ongewijzigd.
De test inspecteert uitsluitend kolomnamen, geen waarden of
payloads, en bewijst deze SET-lijst voor eerste opslag én latere aanvulling.
Geen uitgesloten netwerkscenario of onbevoegde schrijfpoging toegevoegd.

Gerichte eindrun: **48 tests geslaagd** (22 unit/architectuur, 26 integratie),
nul failures/errors/skips en nul Checkstyle-overtredingen; **3:26 min**.
Elf weather-opslagcases, acht importcontrolecases, drie HTTP-securitycases en
vier Chromiumcases, plus de gerichte dashboard-/architectuur-unittests.
Log: `/tmp/opencode/home-monitor-knmi-fix-focused-final.log`.
Dit is nog geen live-import- of volledige-regressieclaim; activering en eerste
normale import worden afzonderlijk geregistreerd.

De live vervolgpoging op 2026-12-15 19:13 UTC kwam daarna tot de opslag, maar
MariaDB weigerde UPDATE op `provider` bij de native `INSERT ... ON DUPLICATE KEY
UPDATE id=id`. De ORM-mapping alleen loste dit dus niet volledig op.
`WeatherRestrictedStoreIT` heeft dezelfde fout vervolgens gereproduceerd met
de exacte runtime-kolomgrants op een eigen disposable MariaDB, zonder verbrede
rechten of negatieve/bypass-netwerkscenario's.

De native eerste insert is daarom nu `INSERT IGNORE`, gevolgd door dezelfde
gelockte rijlezing en atomaire snapshot-/aanvul-/conflictverwerking. De insert
bevat uitsluitend vaste contractmetadata en vooraf gevalideerde tijden plus
de lege JSON-placeholder. Er worden geen onbeperkte bronwaarden via IGNORE
afgekapt: de echte snapshot wordt daarna afzonderlijk gevalideerd opgeslagen.
Als geen rij ontstaat, faalt de verplichte gelockte lookup; er wordt dan geen
opslagsucces gerapporteerd. De verwachte duplicate-key is idempotent.
De `id=id`-UPDATE-grant is voor deze query niet meer nodig; bestaande grants
worden niet automatisch ingetrokken of verruimd.

De beperkte-accounttest bewijst als toegestane operaties eerste opslag,
replay, aanvulling, conflictbehoud, reads en importcontrole met dezelfde
kolomgrants. Bestaande precisie-, rollback- en concurrencytests blijven onderdeel
van de gerichte verificatie. De eerdere transport-/UI-tests worden voor deze
SQL-querywijziging niet onnodig opnieuw uitgevoerd.

Eindrun: **15 gerichte tests geslaagd** (3 architectuur, 12 MariaDB-opslag),
nul failures/errors/skips en nul Checkstyle-overtredingen; **2:40 min**.
Log: `/tmp/opencode/home-monitor-knmi-store-focused.log`.
Dezelfde geteste JAR is op dev uitgerold als
`localhost/home-monitor:knmi-store-95a477d8b85b`, zonder herbouw/herhaling van
de ongewijzigde transport-/UI-tests. Alleen de repositoryquery-bytecode
veranderde ten opzichte van de voorafgaande HTTP-diagnoseversie; schema,
configuratie, keymount, grants en opgeslagen voortgang/backoff zijn behouden.
Een geslaagde live-opslag wordt pas na de volgende toegestane import geclaimd.

Die normale import is op **2026-12-15 19:53:42 UTC** geslaagd: één echte
Rotterdam Airport-waarneming met bronmeettijd **18:50:00 UTC** opgeslagen.
Dit was het eerder vastgehouden pending venster; er is geen extra aanvraag
geforceerd of backoff gereset. De importer heeft de foutenteller zelf op nul
gezet en de pauze beëindigd. De recente bronpunten volgen via de normale
vervolgplanning. Hiermee is live opslag onder de beperkte grants bevestigd,
naast de disposable positieve-accounttest; niet alleen een mock-/fixtureclaim.

## Verificatie

De gerichte verificatie gebruikt de bestaande disposable MariaDB-fixture.
Daarin worden V9-identitygegevens, raw/derived-meetgegevens, reserveringen,
administratierijen en backfillcheckpoint geïnventariseerd vóór V10.
Weather-tests toetsen precisie, bronmetadata/tijdzone, context-heropenen,
replays, gedeeltelijke aanvullingen, conflictbehoud/deduplicatie, echte
transactierollback, concurrente import en begrensde keysetreads/indexkeuze.

De bestaande V4→actueel-opslagtest en V8→V9-backfilltest blijven onderdeel
van de gerichte migratieregressie; alleen hun aantallen/actuele schemaversie
zijn aangepast voor de extra V10-migratie.

Gerichte uitvoering:

```sh
mvn -B \
  -Dtest=WeatherArchitectureTest,WeatherSnapshotCodecTest,KnmiCoverageReaderTest,KnmiEdrClientTest,MeasurementArchitectureTest \
  -Dit.test=WeatherStoreIT,MeasurementStoreIT,AirPropertiesBackfillIT verify
```

Resultaat: **47 tests geslaagd** (27 unit/architectuur + 20 MariaDB-integratie),
nul failures/errors/skips en nul Checkstyle-overtredingen; **3:20 minuten**.
De integratietests omvatten 9 weather-opslagcases, 10 bestaande
BME680-opslagcases en de bestaande backfill-/startupcase. **167 lokale
Markdown-links/ankers** en `git diff --check` slagen.
Dit is lokale gerichte verificatie, geen volledige regressierun of hosted-CI-,
live bewaarbehoud-, SLA- of power-lossclaim.
De fixture gebruikt een eigen testaccount met brede rechten binnen uitsluitend
de disposable testdatabase. De voorgestelde productie-kolomgrants zijn niet
met een nieuw beperkt runtimeaccount beproefd; die inrichting blijft een
afzonderlijke operatoractie.

## Afzonderlijk goedgekeurde devuitrol — 2026-12-14

De eigenaar gaf expliciet toestemming voor deployment naar `home-monitor-dev`
en vervolgens voor een verse versleutelde backup met netwerkgeïsoleerde
herstelcontrole. De bestaande lokaal geteste JAR is hergebruikt: **47 gerichte
tests**, geen herbouw, nieuwe regressierun of hosted-CI-claim.

- Image: `localhost/home-monitor:weather83-9e2fca8881a0`.
- Bron: `feat/83-weather-storage` op basis `6f6f13d`, inclusief de nog niet
  gecommitte #83-implementatie; artifact en bronmanifest vastgelegd.
- Oude productiebytecode, UI-assets en V1–V9-migraties bytegelijk; uitsluitend
  de nieuwe weather-code, V10 en standaard uitgeschakelde KNMI-configuratie toegevoegd.
- Graceful stop bevestigde `drained=true pending=0`. Coherente versleutelde
  volledige backup hersteld op een aparte database zonder extern netwerk.
  Inventaris van raw/derived-historie, identities/grants/reservaties, locks,
  checkpoint en migraties kwam overeen.
- V10 eerst op die restore gerepeteerd met het kandidaatartifact. Alle oude
  gegevens en V1–V9-schemahistorie bleven gelijk; twee lege weather-tabellen
  toegevoegd. Daarna V10 op de devdatabase toegepast.
- **53.235 bestaande meetrijen behouden**; daarna **acht normale nieuwe
  `living-room`-rijen** bevestigd, geen synthetische live data.
- Read-only beheer-/assets-/gedeelde sessie-/logoutrooktest geslaagd.
  De bestaande ADMIN-only operator hield dashboard/historie/periodes **403**;
  cookie-only Basic-API bleef **401**. Geen live USER-weergave of rolelevation.
- LAN-/MQTT-configuratie, UID/GID, keep-id en readonly secretmount behouden.
  KNMI bleef uitgeschakeld, de API-key niet gemount, geen weerrequests of
  weather-writes. Accounts, credentials en grants ongewijzigd.

Beschermd uitvoeringsrecord:
`/home/pixy/.local/state/home-monitor/backups/deployment-weather83-20261214T210016Z.json`.
Backup, sleutels en exacte inventarissen blijven buiten Git. Geen live restore,
downgrade, claim van publieke brokerisolatie of bewezen stroomuitvalherstel.
