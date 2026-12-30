# Instelbare Remeha-ophaalperioden

## Instellingen

Onder **Beheer → Remeha → Ophaalperioden en verwerkingstijd** zijn de volgende
waarden in de database instelbaar, zonder herstart of nieuwe credentialvalidatie:

| Instelling | Standaard | Toegestane waarden |
|---|---:|---:|
| Dashboard | 10 minuten | 1–1440 minuten |
| DAILY, uuraggregaten | 60 minuten | 60–10080 minuten |
| MONTHLY, dagaggregaten | 1440 minuten | 60–43200 minuten |
| YEARLY, maandaggregaten | 1440 minuten | 60–43200 minuten |
| Verwerkingsmarge | 60 minuten | 60–2880 minuten |
| DAILY-historie | 15 kalenderdagen | 1–15 dagen |
| MONTHLY-historie | 18 kalendermaanden | 1–18 maanden |

De eigenaar heeft deze aggregatieresoluties, historiegrenzen en mogelijke
verwerkingsvertraging bevestigd. Het oude procesinterval
`REMEHA_COLLECTION_INTERVAL_SECONDS` vervalt als configuratiebron: de duurzame
scherminstellingen zijn leidend. `REMEHA_COLLECTION_ENABLED` blijft een aparte
processchakelaar, standaard true; administrator-toestemming blijft vereist.
Wijzigen van deze instellingen verandert geen toestemming, credentials of tokens.

Intervallen zijn **minimumwachttijden**, geen harde leveringstermijnen.
Energie blijft gekoppeld aan een toegestane dashboardcollectie, met maximaal
één extra energie-GET per dashboard. Een langer dashboardinterval, veel appliances,
backoff of een authenticatiepauze kan een energiepoll dus later laten plaatsvinden.
Voor een werkende configuratie moeten dashboardpolls voldoende vaak zijn toegelaten.

## Lopende en afgesloten kalenderperioden

- Kalendergrenzen zijn expliciet **UTC**, zoals de bestaande requesttijdstippen.
  Europe/Amsterdam wordt alleen voor de tijdweergave op het beheerscherm gebruikt.
- De request-eindtijd is maximaal `nu - verwerkingsmarge`. Een ophaaltijd is
  daarom geen claim dat de brondata tot die tijd is verwerkt.
- DAILY werkt de lopende dag bij; MONTHLY de lopende maand; YEARLY het lopende jaar.
- Na een kalendergrens wordt de vorige dag/maand/het vorige jaar nog één keer
  volledig opgevraagd, pas nadat de verwerkingsmarge is verstreken.
- Alleen een succesvol afgehandeld historisch blok verplaatst de duurzame
  `finalized_until_second` naar het volgende blok. Fouten verplaatsen niets.
  Een geldige lege historische response sluit het blok administratief af met
  status EMPTY en zonder meetrijen: **geen nulverbruik fabriceren**.
- Afgesloten blokken worden niet routinematig opnieuw aangevraagd. De aanname
  is dat zij na de ingestelde marge stabiel zijn. Als de provider langer nodig
  heeft, moet de marge vooraf ruimer worden ingesteld; een grotere marge of
  historie wist geen bestaande definitieve voortgang en heropent geen oude blokken.
- Originele providerstamps en waarden blijven behouden; herhaalde lopende
  perioden worden vervangen/herzien, nooit bij eerder verbruik opgeteld.

De uitgebreide kalenderperiodevalidatie blijft van toepassing. Er wordt geen
filter op de inhoud gelegd dat providerwaarden stilzwijgend naar een andere
dag, maand of een ander jaar verschuift.

## Begrensde historie en herstel

Ontbrekende voortgang begint bij de ingestelde DAILY-/MONTHLY-historiehorizon.
Per toegelaten request wordt maximaal **één dag / één maand / één jaar**
opgevraagd. Dat houdt uur-/dagaggregaten onder de bestaande grens van 64
perioden en voorkomt honderden writes binnen één snapshottransactie.
Bij een succesvolle historische batch mag het volgende blok na het
dashboardinterval volgen; eenmaal bij het lopende blok geldt het ingestelde
energie-interval. De oudste verschuldigde sleutel gaat eerst.

DAILY vraagt nooit verder terug dan de 15 kalenderdagen inclusief vandaag;
MONTHLY nooit verder dan 18 kalendermaanden inclusief de lopende maand.
Na langdurige uitval wordt de achterstand tot die horizon begrensd, niet
oneindig teruggewerkt. Met een minimale ingestelde historie blijft één vorige
kalenderperiode beschikbaar voor de afrondende ophaalbeurt.

YEARLY begint bij een nieuwe sleutel met het huidige, verwerkingsrijpe jaar.
Bij een bestaande cursor kan het vorige jaar nog worden afgerond; na langdurige
uitval wordt maximaal het vorige plus het huidige jaar ingehaald. Er wordt
geen onbevestigde onbeperkte YEARLY-historie verondersteld.

## Opslag, beveiliging en uitrol

**V18** voegt `remeha_collection_settings` en de nullable cursorkolom op
`remeha_energy_poll` toe. Bestaande meetwaarden, payloads, consent en source-ID's
blijven behouden. Oude polls krijgen geen ongefundeerde definitief-markering:
hun cursor blijft null en de begrensde historie kan dus eenmalig opnieuw worden
opgehaald. Oudere software kan de extra tabel/kolom negeren; de migraties tot V17
blijven ongewijzigd.

Settings worden met een eigen revision en een eenmalige, sessiegebonden nonce
opgeslagen achter de bestaande ADMIN-/CSRF-grens. Gelijktijdige oude formulieren
kunnen nieuwere instellingen niet overschrijven. Opslag gebruikt dezelfde
lockvolgorde auth → collection → settings en een transactie met vijf seconden
timeout. Het wijzigen van een interval verkort geen actieve lease of
fout-/Retry-After-cooldown en heft geen authblokkade op.

De voortgang beweegt in **dezelfde transactie** als periodes, pollstatus en
dashboardsnapshot; een fout of verloren commitbevestiging creëert geen aparte
historiecursor. Requests en retries blijven begrensd en gewone hervalidatie
blijft expliciet; geen automatische wachtwoordlogin.

Een nieuwe uitrol vereist een afzonderlijke V17→V18-migratie-uitrol, inclusief
de normale versleutelde backup, restorecontrole, rechten voor de nieuwe tabel en
rollbackbescherming. De code-only deployguard mag hiervoor niet worden omzeild.
Deze implementatie heeft de live installatie niet gewijzigd.

## Verificatie

Regressies controleren defaults/grenzen, eenmalige historische blokken,
uurinterval en dynamische wijzigingen, schrikkelmaand en jaarwisseling, de
verwerkingsmarge, lege responses versus fouten en duurzame cursorherstart.
De integratietests bewaren 24 uurrecords, testen settings via de echte
ADMIN-/CSRF-/nonce-/revisionroute en toetsen V17→V18-databehoud plus validatie
met de oude migratieset. Geen live providerprobes of uitgesloten brokerproeven.

### Verificatiestand — 30 december 2026

De geïsoleerde volledige `mvn clean verify`-run in
`~/.local/state/home-monitor/verification/remeha-diagnostics-20261230T130540Z/`
bevat **327 geslaagde unittests**, **219 geslaagde integratie-/browsertests** en
één setupfout: de nieuwe `RemehaCollectionSettingsIT` had nog geen afzonderlijke
testdatabase in `src/test/resources/db/test/shared-databases.sql`. Die fixture
is aangevuld met uitsluitend de nieuwe disposable database en bijbehorende
testaccountrechten; dit heeft geen relatie met de live V18-GRANTs.

De volledige run is daarom **niet groen**. De fixturecorrectie is nog niet
opnieuw geverifieerd: een nieuwe run werd vóór de build geweigerd omdat minder
dan de vereiste 4 GiB beschikbaar geheugen aanwezig was (circa 3,38 GiB).
De actieve SonarQube-/PostgreSQL-containers zijn niet aangepast of gestopt.
De verificatie kan worden hervat zodra voldoende geheugen vrij is.
De eerste volledige run bleef onder het gezamenlijke 3 GiB-budget (piek
2245885952 bytes), zonder OOM; bronmanifest ongewijzigd tijdens de run.
Er is geen nieuwe uitrol, commit of push uitgevoerd.

### Hercontrole geslaagd

Na het vrijmaken van geheugen door de eigenaar is de volledige geïsoleerde
`mvn clean verify` opnieuw uitgevoerd:

- **327 unittests en 220 integratie-/browsertests geslaagd**, geen failures,
  errors of skips; nul Checkstyle-overtredingen en BUILD SUCCESS in **14:42**.
- De herstelde V18-migratietest slaagt nu ook, inclusief data-/consentbehoud
  en validatie van de oude migratieset.
- Gezamenlijk budget 150% CPU / 3 GiB / geen swap; piek 2417360896 bytes
  (circa 2,25 GiB). De MemoryHigh-watermark veroorzaakte begrenzing, maar
  geen hardlimietoverschrijding, OOM of OOM-kill.
- Bronmanifest ongewijzigd tijdens de run.
- Bewijs: `~/.local/state/home-monitor/verification/remeha-diagnostics-20261230T133131Z/`.

De eigenaar heeft `home-monitor-dev` gestopt om geheugen vrij te maken.
Deze verificatie heeft die container niet gestart of vervangen; V18 is
nog niet uitgerold. Geen commit of push uitgevoerd.

### Geautoriseerde V18-uitrol — 30 december 2026

V18 is op verzoek uitgerold naar `home-monitor-dev`, afgerond **13:53:49 UTC**.
De eerder beschreven niet-uitgerolde stand is hiermee historisch.

- Exact de zojuist volledig geverifieerde JAR gebruikt, na controle dat het
  bronmanifest nog identiek was; geen onnodige nieuwe zware build.
  **327 unit- en 220 integratie-/browsertests groen**.
- Geïnstalleerde JAR:
  `2be001ceeab76e8fa242910e0ee7908ffd577fff5b87ab74e2c3368ad08cf56c`.
- V18-GRANTs gecontroleerd: CREATE/SELECT/INSERT/UPDATE op
  `remeha_collection_settings`, ALTER en bestaande runtime-rechten op
  `remeha_energy_poll`; geen rechten door de deploy gewijzigd.
- Online versleutelde backup in een netwerkgeïsoleerde database hersteld,
  V17→V18 gemigreerd en de echte vorige binary op V18 gestart. Alle **22
  bestaande tabellen** behouden; voor de gewijzigde polltabel zijn de oude
  kolommen expliciet vergeleken. Nieuwe cursors blijven null en defaults kloppen.
  Alleen in de geïsoleerde processen stond de collector expliciet uit, zonder
  de herstelde consent of live instellingen te veranderen.
- In een idle-venster gestopt met bevestigde measurement-drain; daarna een
  tweede, verse versleutelde backup gemaakt met decryptiecontrole.
  185824 bestaande metingen, 115 dashboardsnapshots, instellingen, secretfiles
  en service-identiteiten gecontroleerd/behouden. Geïsoleerde resources opgeruimd.
- Live schema V18, trusted HTTPS gereed. Op **13:56:14 UTC** zijn **23 nieuwe
  normale sensormetingen** waargenomen. De zeven opgeslagen instellingen zijn
  10/60/1440/1440/60 minuten en 15 dagen/18 maanden historie.
- Toestemming staat uit (`enabled=0`, collector DISABLED), zonder authblokkade
  of authfouten. Dit komt overeen met de bewaarde instellingen; de deploy
  heeft geen toestemming gewijzigd. Nieuwe dashboard-/energiecollectie met V18
  is daarom nog niet live bevestigd. De eerdere SUCCESS-polls zijn van vóór V18.
- Rollbackcontainer: `home-monitor-dev-before-schema18-20261230t135019z`.
  Bewijs/backups: `~/.local/state/home-monitor/dev-deploy/schema18-20261230T135019Z/`.
  Geen handmatige providerrequests, commit of push uitgevoerd.

### Normale collectie na inschakelen

De eigenaar heeft het uitlezen daarna ingeschakeld. Read-only observatie van
de normale collector, zonder extra providerrequests, bevestigde op 30 december:

| Granulariteit | Ophaaltijd UTC | Uitkomst |
|---|---|---|
| YEARLY | 13:59:42 | SUCCESS, één periode opgeslagen; volgend regulier moment 31 december 13:59 UTC |
| DAILY | 14:09:43 | SUCCESS, eerste historieblok opgeslagen; cursor naar 17 december 00:00 UTC |
| MONTHLY | 14:19:44 | TRANSPORT/TIMEOUT na 15 seconden, vóór ontvangst van HTTP-headers |

Het dashboard is eveneens succesvol opgeslagen. De historische DAILY-planning
vervolgt in dashboardstappen; de volledige historie is hiermee nog niet voltooid.
MONTHLY behoudt zijn vier eerder opgeslagen perioden en de cursor blijft null:
een mislukte request sluit geen historie af. De volgende MONTHLY-poging staat
op 31 december rond 14:19 UTC, volgens het ingestelde daginterval.

De timeout bewijst geen fout in de JSON-/venstervalidatie of database en is
met deze wijziging niet als opgelost aangemerkt. Er zijn geen instellingen
of tijdsbudgetten aangepast om de observatie te forceren.
