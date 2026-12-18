# KNMI-weergave (#85)

De eigenaar heeft de schermscope goedgekeurd: een compact apart KNMI-blok op
het bronoverzicht, een eigen weerpagina met alle 16 contractvelden en historie
per parameter. Standaard 24 uur, maximaal vier verstreken dagen; het label
**Verouderde waarneming** geldt bij meer dan dertig minuten bronouderdom.
Het [gegevenscontract v1.0](https://github.com/mcslooff/home-monitor/issues/81#issuecomment-7679544073)
en [eigenaarsakkoord](https://github.com/mcslooff/home-monitor/issues/81#issuecomment-7679629313)
blijven leidend.

## Routes en toegang

- `/dashboard`: afzonderlijk KNMI-blok, geen lokale sensorbron of wijziging aan
  de BME680-kaarten. Ook bij ontbrekende KNMI-data blijft het bronoverzicht werken.
- `/dashboard/weather`: één opgeslagen bronmeettijdstip met alle 16 velden,
  eerste ontvangst, eventuele laatste aanvulling en ontvangsttijd per veld.
- `/dashboard/weather/history`: één gekozen parameter, standaard temperatuur
  gedurende de laatste 24 uur; 1 uur en 4 dagen zijn vooringestelde alternatieven.
  Een expliciet ISO-8601-venster met offset gebruikt `[van, tot)` en hele seconden.
  Een voorinstelling combineren met expliciete grenzen is ongeldig.

Alle routes vallen onder de bestaande actieve **USER**-sessie. ADMIN zonder USER
is onvoldoende; gedeelde sessie/logout, no-store en aparte Basic/SENSOR-grenzen
blijven intact. Gewone GET-formulieren en server-side SVG/tabellen werken zonder
JavaScript. Er zijn geen nieuwe externe assets of scripts; links naar KNMI en
de licentie worden niet automatisch opgehaald.

De weerpagina en historie pollen niet. Op het bestaande automatisch verversende
bronoverzicht wordt het KNMI-blok meegenomen in dezelfde HTML-response.
Dat voegt geen browsertimer of request toe. Alle weerlezingen zijn uitsluitend
uit eigen opslag: geen KNMI-client/importer als dashboarddependency, geen key
of API-response in browsercode, geen KNMI-verzoek door pagina's te openen.

## Tijd, waarden en status

Rotterdam Airport (`0-20000-0-06344`) is circa 24 km verwijderd van het publieke
dorpspunt Zuid-Beijerland, niet van een huisadres. Het blok claimt geen lokale
meting, gebiedsgemiddelde, representativiteitsgarantie of verbindingsstatus.
Near-real-time-waarnemingen zijn niet handmatig gevalideerd; geen verwachtingen.

De actuele pagina leest de laatst **gemeten** opgeslagen rij, ook als die
gedeeltelijk is. Een recentere ontvangst van oude gegevens verjongt de kaart
niet. Er worden geen oudere goede veldwaarden onder een nieuwe bronmeettijd
gekopieerd. De afzonderlijke importmetadata kan tijdens een lopende import
achterlopen: de twee opslaglezingen zijn geen gezamenlijke snapshotsessie.

- Exacte ouderdom naast het label: tot en met 30 minuten recent, daarboven
  verouderd. Een toekomstige bronmeettijd krijgt een klokafwijkingslabel en
  ouderdom 0; niet stilzwijgend als recent presenteren.
- Ontbrekende stationswaarneming, parameter ontbreekt, NULL en onbruikbare
  waarde blijven verschillende toestanden. Geldige nullen blijven zichtbaar.
- Import uit/nog niet gestart, authstop, pauze en tijdelijk onleesbare
  importstatus zijn afzonderlijk benoemd.
- De laatste importfout wordt alleen als actuele fout getoond als er geen
  latere succesvolle import is vastgelegd. De laatste goede bronmeettijd en
  laatste volledig geslaagde API-import blijven eigen tijden; een lege
  succesvolle response is geen nieuwe bronmeting.
- Een mislukte weather-read wordt niet als lege succesvolle waarneming
  gepresenteerd. Het KNMI-blok meldt de storing zonder de lokale sensorkaarten
  te vervangen. Een mislukte history-read geeft een veilige 503.

Tijden worden in Europe/Amsterdam met UTC-offset gepresenteerd. De filters
accepteren ook UTC; vier dagen betekent maximaal 96 verstreken uren, niet
vier lokale kalenderdagen rondom een zomertijdwissel.

Temperatuur, druk, vochtigheid, snelheid, neerslag, zonduur en straling krijgen
twee decimalen; richting, zicht en duur in seconden geen decimalen. HALF_EVEN
gebeurt uitsluitend bij presentatie, niet bij opslag. Extreem geschaalde
brongetallen blijven als wetenschappelijke bronnotatie zichtbaar, in plaats van
onbegrensd veel nullen te produceren; niet grafisch representeerbare waarden
worden niet als punt getekend.

Alle veldnamen, eenheden en meetvensters blijven herkenbaar: beide
drukreferenties, voortschrijdende uurhoeveelheid, gemiddelde regenintensiteit
over tien minuten en neerslagduur binnen tien minuten. De pagina benoemt MD,
de grondnabije (niet bodem-)temperatuur en de bijzondere windcoderingsgap.
`dd=0` krijgt geen onbewezen noord-/windstil-label of kompas; `ff=0` wordt
als gerapporteerde 0 m/s getoond. Onbekende neerslagcodes blijven onbekend met
broncode, nooit automatisch droog. Code 87 wordt niet naar 89 herschreven;
de toelichting vermeldt de gelijkstelling uit het KNMI-handboek.

## Historie en grenzen

De server tekent uitsluitend losse punten op echte bronmeettijden. Geen lijnen,
interpolatie, correlatie of automatische periodeaggregaties. De tabel blijft
zonder scripts beschikbaar met ontvangsttijd van het geselecteerde veld,
ontbreekstatussen en expliciete meetgaten vóór/tussen/na de gevonden rijen.
Neerslagtype is een categorietijdlijn als chronologische tabel met code en label,
niet een numerieke grafiek. Windrichting heeft geen hoekgemiddelden of
verbindingslijn over 359°/1°; onbevestigde bijzondere codes ontbreken op de hoekas.

`R1H` wordt niet opgeteld over overlappende updates. Er komen geen dagtotalen,
gemiddelde windstoten, energie uit W/m² of verbruikstotalen bij.

- Actueel: één geïndexeerde vaste-bronquery met `ORDER BY measured_at DESC LIMIT 1`
  en één lezing van de singleton-importstatus. Geen N+1 per veld.
- Historie: één begrensde query, maximaal 600 rijen plus lookahead, inclusief
  veldmetadata; maximaal vier dagen (normaal 576 tienminutenpunten).
- Bij onverwacht meer dan 600 bronpunten: veilige 400 met verzoek het venster
  te verkorten. Geen willekeurige afkapping of generieke aggregatie.
- Geen wijziging aan bestaande lokale sensorgrafieken, hun querybudgetten of
  opslag-/replaysemantiek. Het bronoverzicht krijgt expliciet twee extra
  begrensde weather-queries per verversing; brondetail niet.

## Attributie en operationele grenzen

De pagina's verwijzen naar de KNMI-tienminutendataset en CC BY 4.0 en vermelden
eigen presentatieronding, tijdnotatie en selectie uit opslag. Geen
KNMI-endorsementclaim.

De UI-code voegt geen migratie toe. De eigenaar heeft daarna afzonderlijk
opdracht gegeven om de geteste versie inclusief [V11 uit #84](knmi-import.md)
naar dev uit te rollen; het uitvoeringsregister staat hieronder. Bij die
eerste #85-uitrol bleef KNMI uitgeschakeld. De later afzonderlijk goedgekeurde
activering en opslagcorrectie op 2026-12-15 staan onderaan.

Nieuwe bronwaarden en controletabel moeten voor runtime leesbaar zijn.
De eigenaar heeft de beperkte writergrants op 2026-12-15 toegekend; de agent
heeft geen grants verruimd. Er wordt niet automatisch een account/rol aangemaakt
om deze UI live te testen.

## Verificatie

Gerichte unit-/architectuur-, MariaDB-, HTTP-security- en Chromiumtests zijn
toegevoegd voor deze UI, met representatieve bestaande dashboard-/sessiecases.
Alle data/gebruikers komen uit disposable testfixtures, zonder echte KNMI-key
of externe weerrequests.

Gerichte eindrun op 2026-12-14: **39 tests geslaagd** (22 unit/architectuur,
17 integratie), nul failures/errors/skips en nul Checkstyle-overtredingen;
**3:03 min**.

- Acht nieuwe read-/presentatiecases: bronouderdom, ontbreekstatussen, nul/codes,
  importstatus/fout/herstel, tijdvensters/DST, overflowweigering en losse punten/gaten.
- Bestaande live-/historical-read- en foutafhandelingscases, plus
  weather-/measurementarchitectuur. Dashboard mag domain/ports gebruiken,
  maar geen weather-client, importer of infrastructure-adapter; BME680-ingestie
  blijft onafhankelijk van weather.
- Tien MariaDB-weather-opslagcases, waaronder nieuwste bronmeettijd versus
  ontvangstvolgorde; de bestaande precisie-/aanvul-/replay-/concurrencycases blijven groen.
- Drie gerichte HTTP-securitycases: nieuwe weerweergave en bestaande
  live-/historische dashboardregressies. USER-only, ADMIN-only onvoldoende,
  gescheiden Basic-toegang, no-store, status-/codeweergave, fouten en tijdgrenzen.
- Vier Chromiumcases: nieuwe weerpagina/historie en bestaande liveverversing,
  historische filters/periodes en gedeelde sessie/logout. Met en zonder JavaScript;
  ook geselecteerd vierdagenfilter, mobiele breedte en geen externe requests bij
  de nieuwe weerweergave.

De eindrun gebruikte Maven `verify`, met uitsluitend de bovengenoemde
Surefireklassen en geselecteerde Failsafemethoden uit `WeatherStoreIT`,
`HttpUserSecurityIT` en `AdminBrowserIT`. Log:
`/tmp/opencode/home-monitor-85-focused-final.log`.
Ook 175 lokale Markdown-bestandsverwijzingen zonder ontbrekende doelen en
`git diff --check` geslaagd; geen anker-/externe-linkclaim.

De bovenstaande testrun bewijst geen volledige regressie, hosted CI, live
USER-rooktest, echte beperkte runtimegrants of KNMI-beschikbaarheid.

## Afzonderlijk goedgekeurde devuitrol — 2026-12-14

**Afgerond om 22:43:51 UTC** op `home-monitor-dev`, image
`localhost/home-monitor:weather85-8270d0672bae`.
JAR SHA-256: `8270d0672bae5828a020def28fa30eba0ef468c7d754bf2652e9116651415174`.
De bestaande 39-test-JAR is hergebruikt, zonder herbouw of regressierun.
Herkomst: de toen ongecommitte worktree van `feat/85-weather-dashboard`;
het private artifactrecord bewaart bronmanifest en basecommit. Geen hosted-CI-claim.

- Bestaande applicatie graceful gestopt: `drained=true pending=0`.
- Coherente volledige databasebackup versleuteld opgeslagen en hersteld op een
  aparte MariaDB met `--network=none`. Alle bestaande tabellen inhoudelijk
  vergeleken; daarna V10→V11 op die restore gerepeteerd zonder applicatie/importer.
- V11 vervolgens succesvol op dev toegepast. Alle **53.848 bestaande raw/derived
  meetrijen**, identities, rollen, MQTT-grants, reserveringen, locks,
  backfillcheckpoint, V1–V10-migratiehistorie en lege weather-tabellen behouden.
- Normale `living-room`-invoer hervat: zes nieuwe rijen tijdens de controle
  bevestigd; de eindinventaris telde 53.856 meetrijen. Geen synthetische
  MQTT-/sensorpublicatie gebruikt.
- Image/JAR, bestaande LAN-/MQTT-listeners, UID/GID/keep-id, readonly
  secretmount, runtimeconfiguratie en databasegrants gecontroleerd. Bestaande
  measurement-/identity-/security-/ingestiebytecode en V1–V10 onveranderd.
- Read-only live browserrooktest geslaagd: beheer, assets, gedeelde
  cookie/logout, cookie-only Basic API 401 en dashboard-/historie-/weerroute-
  toegang 403 voor de bestaande ADMIN-only operator. Geen roltoevoeging:
  daadwerkelijke USER-rendering is alleen in de disposable tests bewezen.
- Geen gelekte gemounte applicatiecredentials in de gecontroleerde logs.
  Geen live restore, accounts-, grant- of credentialmutatie.
- **KNMI blijft uitgeschakeld**, de key is niet gemount, de nieuwe controletabel
  staat op `{}` en er zijn geen weerrequests of weather-writes gedaan. Activatie
  blijft geblokkeerd op de beperkte DBA-grants, niet op een ontbrekende deployment.

De backup, sleutel en volledige uitvoeringsgegevens blijven buiten Git.
Privaat register:
`/home/pixy/.local/state/home-monitor/backups/deployment-weather85-20261214T224222Z.json`.
Dit lokale backup-/sleutelarrangement is geen onafhankelijk off-host
disaster-recoverybewijs. Geen automatische rollback naar de oude V10-binary
of schema-downgrade; beoordeel compatibiliteit en behoud de bestaande data.

## Activering en live foutonderzoek — 2026-12-15

De eigenaar heeft activering expliciet opgedragen en de beperkte runtimegrants
zelf toegekend. Beide importvlaggen staan aan; de bestaande sleutel is als
afzonderlijk bestand readonly gemount. Er zijn geen accounts/rollen gewijzigd.
De bestaande maximaal-twintig-per-uurgrens en aanvraagspreiding blijven gelden.

- Vooraf een nieuwe coherente versleutelde V11-backup gemaakt, geïsoleerd
  hersteld en op alle applicatietabellen inclusief checkpoint vergeleken.
- De activeringsgrens is **18:43:08 UTC**, eerste geplande aanvraag **18:53:15 UTC**.
  De eerste bronaanvraag gaf `REMOTE`; de oorspronkelijke HTTP-status werd toen
  nog niet bewaard en kan niet achteraf worden vastgesteld.
- De activeringscontrole schakelde bij die bronfout te streng terug naar uit.
  Dezelfde geteste versie is vervolgens hervat, met de bestaande voortgang
  en twintigminuten-backoff volledig behouden; geen directe herhaalrequest.
- Veilige HTTP-statusdiagnostiek toegevoegd: alleen categorie plus statuscode
  in de bestaande foutmetadata/UI, geen responsebody, key/header of volledige URL.
  Daarvoor **45 gerichte tests groen** (36 unit/architectuur, 9 importcontrole),
  **2:46 min**. Ongewijzigde UI-/opslagtests zijn niet opnieuw gedraaid.
- De normale aanvraag rond **19:13 UTC** kwam tot de opslag, waar MariaDB UPDATE
  op `provider` weigerde. Dit is dus niet alleen een zichtbaarheidsprobleem.
  De [opslagcorrectie](weather-storage.md) is met dezelfde beperkte grants
  gereproduceerd en positief getest; er zijn geen rechten verruimd.
- Actuele devversie: **`localhost/home-monitor:knmi-store-95a477d8b85b`**,
  op **19:22 UTC** uitgerold met de nieuwe geteste JAR. Schema V11, overige
  productiecode, configuratie, readonly mounts en voortgang/backoff behouden.
  Nieuwe normale living-room-rijen zijn tijdens de cutover bevestigd.
- KNMI staat aan, maar er zijn nog geen succesvol opgeslagen weerwaarnemingen
  bevestigd. De volgende aanvraag mag op zijn vroegst **19:53:28 UTC** worden
  toegelaten. De controle observeert alleen lokale metadata; geen API-probes
  buiten de applicatieplanning, checkpointreset of overslaan van backoff.

De daadwerkelijke live verbinding en opslag worden niet vervangen door
mocktestbewijs. Een eindstatus wordt pas na de normale import bijgewerkt.

### Eerste bevestigde live-opslag

De normale aanvraag op **2026-12-15 19:53:42 UTC** is geslaagd: één echte KNMI-
waarneming voor Rotterdam Airport opgeslagen, bronmeettijd **18:50:00 UTC**.
Dat is het eerder vastgehouden pending punt; de kaart mag dit nog terecht als
verouderd aanduiden totdat de normale vervolgplanning recente punten ophaalt.
Er is geen API-probe buiten de planning uitgevoerd of backoff gereset.
De importer heeft na succes zelf `consecutiveFailures=0` en `blockedUntil=null`
opgeslagen.

Beide importvlaggen en readonly keymount zijn actief. Sinds activering zijn
bij controle 434 nieuwe normale living-room-rijen bevestigd; de gecontroleerde
logs bevatten geen gemounte applicatiecredentials of KNMI-key. De oude fout
blijft als historische metadata bestaan, maar is na dit latere succes geen
actuele importfout meer.

Deze live bevestiging bewijst verbinding, bronvalidatie en daadwerkelijke
opslag onder de beperkte grants. De oorspronkelijke eerste HTTP-fout blijft
zonder achteraf reconstrueerbare status; er wordt geen oorzaak voor verzonnen.

De normale vervolgpoging op **19:56:42 UTC** heeft daarna de recente punten
opgehaald: **zeven opgeslagen waarnemingen**, van 18:50 tot en met **19:50 UTC**,
en bij het nieuwste punt alle **16 velden met status PRESENT**. Dit is geen
handmatige kwaliteitsvalidatie of toekomstige compleetheidsgarantie.
De legacy-inventaris bevestigt dat alle oorspronkelijke niet-weather-data
(inclusief raw/derived rijen tot de activeringsgrens, identities, rollen,
grants, reserveringen, locks, backfill en migratiehistorie) onveranderd zijn.
Sinds activering waren bij die controle 449 nieuwe living-room-rijen opgeslagen.
Geen actieve backoff, foutenteller nul; de eerdere fout is historische metadata.

Ook de volgende **reguliere tienminutencyclus** is live geslaagd om
**20:03:27 UTC**. Er waren toen nog steeds zeven bronpunten, nieuwste 19:50 UTC:
een geslaagde API-import wordt dus niet ten onrechte als een nieuwe bronmeting
gepresenteerd. Geen nieuwe importfout of actieve backoff. Nieuwe bronpunten
verschijnen afhankelijk van publicatie en volgende normale import; dit
bewijs is geen SLA of garantie van onmiddellijke beschikbaarheid.

Controle om **20:23 UTC**: negen opgeslagen waarnemingen, nieuwste bronmeettijd
**20:10 UTC**, bij die waarneming alle 16 velden PRESENT. Laatste succesvolle
import **20:23:28 UTC**, foutenteller nul en geen actieve backoff/authstop.
De normale living-room-invoer liep door.

Voor publicatie zijn de runtimebronbestanden vergeleken met het manifest van
de laatste geteste JAR en is de JAR-hash met de draaiende container vergeleken:
identiek. Daarom geen nieuwe build of ongewijzigde testrun. Ook 177 lokale
Markdown-bestandsverwijzingen zonder ontbrekende doelen en `git diff --check`
geslaagd; geen anker-/externe-linkclaim.

## Disclaimerteksten verwijderd — devuitrol 2026-12-16

Op verzoek van de eigenaar zijn algemene disclaimerteksten uit het KNMI-blok,
de KNMI-pagina's en het metingenperiodeoverzicht verwijderd. Bron, station,
licentie, eenheden, meetintervallen en echte fout-/ouderdomsmeldingen blijven
behouden. Import-, opslag- en toegangsbeleid zijn niet gewijzigd.

- **13 gerichte tests groen**: acht unittests, twee HTTP-cases en drie
  browsercases, inclusief weergave met en zonder JavaScript.
- Dezelfde geteste JAR zonder herbouw uitgerold naar `home-monitor-dev`;
  afgerond op **2026-12-16 21:07:42 UTC**.
- Image: `localhost/home-monitor:ui-disclaimers-24e0b26dbb7a`.
  JAR SHA-256:
  `24e0b26dbb7aefb21500b4fbc99859c14c1278a103d65fbdbe4b359ae803838d`.
- Bestaande configuratie, readonly keymount en KNMI-voortgang behouden; beide
  importvlaggen blijven aan. Vier nieuwe normale living-room-rijen bevestigd.
- Read-only live rooktest geslaagd voor de bestaande ADMIN-only operator:
  dashboardtoegang blijft 403, gedeelde login/logout en Basic-grens behouden.
  USER-rendering is in disposable browsertests gecontroleerd, niet met een
  live USER-account. Geen rollen toegevoegd.

Het private uitvoeringsregister blijft buiten Git:
`/home/pixy/.local/state/home-monitor/backups/deployment-ui-disclaimers-20261216T210648Z.json`.
