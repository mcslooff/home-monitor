# Begrensde meetqueries (#61)

Deze leeslaag implementeert de bron-/latest-/historiebasis uit het
[goedgekeurde dashboardcontract](dashboard-contract.md), naast de bestaande
[insert-/replayopslag](measurement-store.md).
Er zijn nog geen dashboardroutes, nieuwe autorisatieregels, aggregaties of
grafieken. Die horen bij #62–#65. Geen account-/grant-/broker-/schemawijziging,
geen nieuwe databaseprivileges of uitrol.
De [aggregatie-uitbreiding uit #62](measurement-aggregations.md) beschrijft de
afzonderlijk goedgekeurde limiet van 50.000 samples voor reeksen/periodes en de
bijbehorende verificatie; onderstaande resultaten blijven het historische
#61-bewijs voor bron-/latest-/historiequeries.
De [beveiligde startpagina uit #63](dashboard-security.md) staat los van deze
interne leeslaag; [#64](dashboard-live.md) sluit actuele waarden aan en
[#65](dashboard-history.md) historie/periodes. De gecombineerde grafiek/tabel-
use-case uit #65 deelt één snapshot en maximaal drie queries; het grafiekbudget
is daar 50.000 samples, terwijl deze zelfstandige historiepagina 200.000 behoudt.

## Use-case en modellen

`ReadMeasurements` wordt als één Spring-bean geconfigureerd, maar is zelf
frameworkvrij en gebruikt uitsluitend de `MeasurementReadRepository`-port.
Ingestie blijft `MeasurementRepository`/`StoreMeasurement` gebruiken.

| Operatie | Resultaat |
| --- | --- |
| `sources(after)` | Tot 100 bronnen met hun nieuwste volledige meetrij; optionele volgende bron-ID |
| `latest(deviceId)` | Eén nieuwste volledige meting; onbekende bron is een expliciete niet-gevondenuitkomst |
| `history(window, cursor)` | Tot 100 volledige metingen op oplopende meettijd; optionele bron-/venstergebonden keysetcursor |

`MeasurementWindow` valideert bronformaat, opslagbereik, `from < to` en maximaal
366 verstreken dagen. `MeasurementHistoryCursor` bewaart de volledige bron/
range en een hele UTC-meetseconde binnen het venster. Een cursor voor een andere
bron of andere grenzen wordt vóór SQL geweigerd. De sortering ligt vast;
metriek-/HTTP-cursorencoding hoort later bij de UI, niet bij deze port.
Page-records maken defensieve, onveranderbare lijstkopieën.

Dit is een interne use-case, geen autorisatiegrens. De latere browseradapter moet
bij ieder verzoek de actuele USER-rol en sessierevisie controleren; ADMIN-only
krijgt geen meettoegang. Geen cookie-/API-authenticatiegedrag gewijzigd in #61.

## Bronidentiteit en paginering

- Bronnen komen uit `measurement`, zonder credentialjoin. Labels en alle waarden/
  tijden komen van dezelfde rij met maximale `measured_at`.
- De bestaande binaire bron-ID-/tijdindex houdt hoofdletterverschillen intact.
  Een recent ontvangen oudere meting verandert latest niet.
- De catalogus combineert gegroepeerde maxima met een join op de unieke sleutel
  in **één SQL-query**, niet één latest-query per bron. Hoogstens 101 rijen komen
  naar Java; de extra rij bepaalt of er een volgende pagina is.
- Keyset `device_id > after` voor bronnen en `measured_at > cursor.after` voor
  historie; geen grote OFFSET en geen onbeperkte `findAll()`-route.
- Delete/disable van een MQTT-account verandert deze historie niet. Een DEVICE
  zonder meetrij verschijnt niet in de catalogus.
- Een bestaand device met een leeg tijdvak geeft een lege pagina, een bron
  zonder enige historie geeft `MeasurementSourceNotFoundException`. DB-uitval
  wordt nooit vertaald naar een leeg of niet-gevondenresultaat.

## Venster, snapshot en grenzen

Querygrenzen zijn halfopen UTC `[from,to)`. Omdat opgeslagen meettijden hele
seconden zijn, rondt de adapter beide zoekgrenzen **omhoog** op hele seconden.
Dit behoudt de exacte verzameling rijen, ook bij subsecond-invoer: `(t + 1 ns)`
sluit de rij op `t` uit, maar sluit de volgende seconde niet uit. De exclusieve
grens net boven de laatste opslagseconde wordt binnen MariaDB's datumtype
gerepresenteerd zonder een jaar-10000-datum te binden.
Native zoekparameters worden als gebonden, canonieke UTC-datumstrings
meegegeven, niet via SQL-interpolatie. Daardoor kan Hibernate's JDBC-tijdzone
een `LocalDateTime`-parameter niet verschuiven. De entiteit blijft JDBC 4.2
`LocalDateTime` gebruiken voor de opgeslagen UTC-kolommen.

Elke operatie bezit één onafhankelijke read-only `REQUIRES_NEW`-transactie met
`REPEATABLE_READ` en een timeouttarget van 2 seconden. Historie gebruikt:

1. Een telling over een **begrensde subquery** met hoogstens 200.001 geïndexeerde
   sleutels. Meer dan 200.000 samples in het hele gekozen venster:
   `MeasurementWindowLimitException`, ook op volgende pagina's.
2. Bij een leeg venster een extra latest-lookup om een onbekende bron te
   onderscheiden van een bestaand device zonder metingen in dat venster.
3. De maximaal 101 gewenste rijen, na de keysetcursor.

Zo zijn er maximaal drie meetqueries binnen hetzelfde snapshot, zonder alle
bronmetingen in Java te laden. Een gelijktijdige insert kan de budgetcontrole
en het resultaat binnen die response niet op verschillende snapshots baseren.
Andere pagina's/verversingen hebben een nieuw snapshot: later ontvangen oudere
rijen vóór een al gepasseerde cursor verschijnen pas na herladen van het venster.
Dit is geen snapshot-exportgarantie.

De grens van 200.000 is een logische rangegrens, geen bovengrens voor alle
fysiek door de optimizer gelezen indexpages. Voor de catalogus voorkomt het
indexplan onnodig werk; de bestaande statementlimiet blijft ook daar nodig.
Een response-/puntlimiet alleen is geen voldoende scanlimiet.

## Capaciteit en fouten

Eén use-case-instantie laat hoogstens twee data-aanvragen tegelijk toe, met een
nonblocking permit **vóór** repository-/connectiegebruik. Een derde aanvraag
krijgt `MeasurementReadException(CAPACITY)`; geen queue of retry. Permits komen
bij succes en fouten vrij. Een reeds onderbroken thread krijgt `INTERRUPTED`
zonder SQL; het interruptflag wordt niet gewist.

Repository-/pool-/transactiefouten worden `MeasurementReadException(STORAGE)`,
met een vaste veilige melding. Oorzaken blijven intern; toekomstige webadapters
mogen geen exceptions/SQL/dumps renderen of loggen als response.
Ongeldige selectie, te grote range en onbekende bron blijven onderscheiden
van een tijdelijke opslagfout.

De bestaande gedeelde pool-/driver-/statementlimieten worden niet verruimd.
Twee leespermits reserveren geen capaciteit voor alle schrijvers en identity-
queries; concurrency-/pooldruk moet bij de vervolgverificatie worden gemeten.
Een transactietarget is geen harde end-to-endlimiet: connectie, socket, rollback
en cleanup kunnen extra tijd kosten. Geen nieuwe gelezen-data-/retrycache.

## Verificatie

`ReadMeasurementsTest` toetst selectie-/cursorvalidatie vóór repositorytoegang,
vaste foutmeldingen, niet-gevonden-/samplelimietuitkomsten, interruptstatus,
derde-read-afwijzing, herbruikbare permits en onveranderbare lijsten.
De bestaande architectuurregels bewaken frameworkvrije modellen/ports/use-cases.

`MeasurementReadIT` gebruikt de gedeelde disposable MariaDB 11.8-server met
eigen database `measurementreadit`, of de bestaande expliciet aangeleverde lege
testdatabase. Andere cases ruimen uitsluitend hun unieke testprefix op met
geïndexeerde ID-selectie en maximaal 500 primaire sleutels per delete.
De grote fixture draait als laatste: bij een disposable server verwijdert de
JUnit-rootfixture de hele server/database, inclusief die rijen. Een externe
testdatabase houdt ook voor deze fixture expliciete prefix-opruiming.
Geen live database-/account-/credentialwijzigingen of MQTT-netwerkprobes.
De cases dekken casegevoeligheid, latest/backlog, historie zonder MQTT-account,
bron-/tijdpaginering onder inserts, subsecond-/lege vensters en poolfout/herstel.
Een concurrent gecommitte insert tussen budgetprobe en pagina bewijst dat beide
hetzelfde snapshot gebruiken. De tijdzonecase combineert afwijkende JVM-,
Hibernate JDBC- en DB-sessionzones én een na opslag aangescherpte admissiongrens;
oude historie moet ongewijzigd leesbaar blijven.
Een aparte grote case maakt 1.000.000 rijen over 20 bronnen met ongelijke volumes,
controleert 200.000/200.001-grenzen en toetst de gebruikte queryplannen met
assertions. De hieronder opgenomen timingmetingen zijn historische
onderzoeksresultaten; tijdelijke console-uitvoer en meetlussen zijn na review
verwijderd uit de permanente test.

### Lokale resultaten — 12 december 2026

- **`mvn -B clean verify`: 154 tests geslaagd** (83 unit/architectuur + 71
  integratie), nul failures/errors/skips en nul Checkstyle-overtredingen.
  Totale Maven-tijd **8 min. 42 sec.** De negen `MeasurementReadIT`-cases namen
  **33,96 sec.** in beslag, inclusief contextwissels en miljoenrijfixture.
  De bestaande API-/ingestie-/replay-/revocatie-/restart-/browserregressies bleven
  groen; geen runtime- of migratie-instellingen verruimd.
- Querydataset: **1.000.000 rijen, 20 bronnen**; één bron met 200.001 samples,
  overige 799.999 verdeeld over 19 bronnen. Daarnaast aparte 105-bronnenfixture
  voor cataloguspaginering. Platform: Linux/ARM64, vier Cortex-A76-cores (max.
  2,4 GHz), JDK 21, rootless Podman, echte disposable MariaDB 11.8.
- EXPLAIN historie: `range` op `uq_measurement_device_time`, beide sleutelvelden.
  Catalogus: `using_index_for_group_by=true` op dezelfde index en een `eq_ref`-
  join om de volledige laatste rij op te halen. Geen extra index/migratie nodig.
- Warm, twintig waarnemingen per query:

| Use-case | p95 | Maximum |
| --- | ---: | ---: |
| Broncatalogus/latest-overzicht | 15 ms | 17 ms |
| Latest van één bron | 10 ms | 10 ms |
| Historiepagina met budgetprobe over 200.000 samples | 136 ms | 139 ms |

De eerste historieaanvraag na seeding/tellingen nam **314 ms** in beslag.
DB-/OS-caches zijn niet geflusht: dit is **geen** echte cold-cachemeting.
Het warme p95-streefdoel van 1 seconde werd lokaal gehaald; deze individuele
run is geen universele SLA, statistische vergelijking of hosted-CI-bewijs.
De assertions bewaken limieten/SQL-aantallen; tijdmetingen worden gerapporteerd
zonder een nieuwe flaky CI-snelheidsdrempel.

- Bestaande coverage-samenvatting: regels **94,1%** (1346/1430), branches
  **83,2%** (569/684), methoden **96,3%** (411/427), instructies **95,2%**
  (7358/7727). Geen nieuwe drempel; packaged child-JVM's blijven niet
  geïnstrumenteerd.
- Tests legden aanvankelijk twee grensproblemen bloot: native datumparameters
  erfden een JDBC-tijdzone en een `IllegalArgumentException`-subtype werd door
  Spring onterecht als persistencefout vertaald. Canoniek gebonden UTC-strings
  en een afzonderlijke limietexception verhelpen dit; regressies blijven staan.
  De grote fixture-opruiming is aangepast zonder runtime-timeouts te verruimen.
- Vier bestaande CI-wijzigingsfiltertests, 92 lokale Markdown-links/ankers en
  `git diff --check` geslaagd. Na de run bleven geen Testcontainers-containers
  achter, ook niet gestopt.

Log buiten Git: `/tmp/opencode/home-monitor-61-full-verify.log`.
Het aggregatie-/nieuwe-dashboardbrowserbewijs uit #62/#66, echte cold-cache-
meting, gelijktijdige lees-/write-/identitybelasting en hosted CI zijn nog niet
uitgevoerd. Het externe-testdatabasepad is niet afzonderlijk uitgevoerd.
De unitcase bewijst admission van twee reads/afwijzing van een derde;
de snapshotcase bewijst één concurrente write, geen maximale belasting.
Deze gaten zijn geen bewijs van volledige poolisolatie of nul ingestievertraging.
