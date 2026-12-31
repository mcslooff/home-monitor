# Remeha-historiegrafiek (#167)

De eigenaar heeft als trendvragen bevestigd: **verloop over de hele periode**
en **uitschieters terugvinden**. Daarom wordt niet willekeurig bemonsterd,
gemiddeld of naar een representatieve eerste/laatste waarde gereduceerd.

## Exact overzicht met harde grenzen

De opslag bewaart versie-1 typed JSON-snapshots, geen afzonderlijke numerieke
tijdreeksindex. Een gegarandeerd piekbehoudend overzicht moet daarom elke
opgeslagen collectie binnen het venster kunnen lezen. Alleen een paar
snapshots per tijdvak kiezen zou uitschieters en ontbrekende waarden kunnen
missen. Een nieuwe, persistente meetwaarde-index met backfill zou een
schema-/migratieproject worden en valt buiten deze presentatiewijziging.

Er is een afzonderlijke, expliciet begrensde overzichtsread:

- Zelfde source en halfopen venster, maximaal 31 dagen.
- Hoogstens **1536 snapshots** en **8 MiB aan opgeslagen payload**.
- Eerst één geïndexeerde metadataquery met `LIMIT 1537`. Meer rijen geeft
  `ROW_LIMIT`, zonder een payloadbatch te laden.
- Binnen het rijbudget wordt de totale opgeslagen bytegrootte gecontroleerd.
  Een groter totaal geeft `BYTE_LIMIT`, eveneens zonder payloadbatch.
- Alleen als alles past volgt één gesorteerde payloadquery, in dezelfde
  read-only repeatable-read transactie met de bestaande timeout van vijf
  seconden. Aantal, volgorde en bytegroottes worden gecontroleerd.
- Geen query per apparaat, zone, meetwaarde of punt. Geen doorkliklus die
  ongemerkt alle detailpagina's uitleest. Geen nieuwe providerrequests.

Bij tien minuten interval past ongeveer een week (1008 collecties), maar
een volledig venster van 31 dagen met 4464 collecties overschrijdt het
rijbudget. Grote snapshots kunnen al eerder het bytebudget raken. Dan is
er **geen zogenaamd volledig of willekeurig verkort overzicht**: de pagina
noemt de concrete grens en biedt kleinere vensters en bestaande
detailpaginering aan.

De detailread behoudt de oorspronkelijke grens van twintig snapshots en
8 MiB per pagina. Met de bestaande nieuwste-snapshotread (maximaal 4 MiB)
is de som van de toegestane payloadreads dus maximaal **20 MiB per request**,
naast begrensde metadata en de bestaande status-/instellingsreads. Dit is
een bytebudget, geen claim over de maximale Java-/browsergeheugenpiek;
gedecodeerde objecten en HTML hebben extra overhead.

Een volledig overzicht bevat alle **opgeslagen** ophaalbeurten in het
gekozen venster, inclusief ontbrekende apparaat-/zone-/veldwaarden. Dit
bewijst geen doorlopende provider- of fysieke metingen. Uitschieters die
nooit opgeslagen zijn kunnen niet worden teruggevonden.

## Grafiek, context en tabellen

De grafiek heeft drie waarde-aslabels met eenheid en datum-/tijdlabels
met Amsterdam-offsets. Een constante reeks krijgt een zichtbare schaal
rond de constante waarde; een enkel detailpunt wordt gecentreerd. De
schaal is niet verplicht aan nul verankerd. Tooltipwaarden behouden de
opgeslagen numerieke precisie; tabelwaarden blijven zoals voorheen voor
weergave afgerond. Dicht op elkaar liggende punten kunnen visueel
overlappen, maar worden niet uit de dataset of tabel verwijderd.

Er staan afzonderlijke gegevens over:

1. het gekozen halfopen venster;
2. de oudste/nieuwste opgeslagen ophaaltijd in de betreffende dataset;
3. het aantal ophaalbeurten en het aantal numerieke waarden.

Bij een beschikbaar periodeoverzicht hoort een expliciet benoemde native
uitklapbare **overzichtstabel met alle overzichtspunten**. De oorspronkelijke
detailtabel blijft een afzonderlijke pagina van maximaal twintig collecties.
Een vervolglink verandert alleen die detailpagina, niet de dataset of schaal
van het volledige overzicht.

Als het overzicht niet binnen het budget past, hoort de getoonde
detailgrafiek juist bij de detailtabel. De pagina claimt dan niet dat twintig
punten het hele geselecteerde venster bestrijken. Paginering behoudt
apparaat, meetwaarde, zone en exacte grenzen.

Ontbrekend, expliciet null en nul blijven onderscheiden. Lijnsegmenten
stoppen bij ontbrekende numerieke waarden/apparaten/zones. Ook een
tussenpoos groter dan de **huidige** versheidsgrens onderbreekt een lijn:
dit is een visuele conservatieve grens, geen reconstructie van oude
pollinstellingen of een exact aantal gemiste metingen. Tussen twee punten
is de verbindingslijn geen extra meting. Er worden geen statuscodes
gemiddeld en geen gaten met eerdere waarden of nul gevuld.

## Mobiel en toegankelijkheid

De grafiek blijft bewust horizontaal verschuifbaar, niet zo sterk verkleind
dat alle aslabels op een smal scherm passen. De scrollregio krijgt een
naam, zichtbare uitleg, toetsenbordfocus en native pijltoetsbediening.
Na inspectie van de eerste screenshots is de minimumgrafiekbreedte van
40 naar 50 rem gebracht: de 800-eenheden-viewBox past dan op minstens
800 standaardpixels en de astekst van 14 eenheden wordt niet naar circa
11 pixels verkleind. Dit is alleen voor de Remeha-historie gescopeerd;
de grafieken van andere bronnen veranderen niet.
De gegevens zijn ook via de bijbehorende tabel beschikbaar, zonder hover
of JavaScript. Schaal, tijdlabels en werkelijk getoonde dekking worden met
synthetische data op desktop en mobiel geïnspecteerd; er is vooraf geen
bewezen visueel defect geclaimd.

## Verificatie

Gerichte tests dekken oudere uitschieters buiten de detailpagina,
constante/enkele/lege reeksen, ontbrekende waarden/apparaten, lange gaten,
volledige versus gepagineerde dekking en budgetweigering. De opslagtests
controleren halfopen grenzen met nanoseconden, queryaantallen, de volledige
1536-rijgrens en weigering van een 1537e rij vóór payloadreads. De bestaande
bytebudgetfixture controleert ook weigering van een te groot overzicht.

De browserflow controleert scrollen met het toetsenbord en de native
overzichtstabel met én zonder JavaScript. Een synthetische reeks bevat een
oude uitschieter buiten de eerste detailpagina, een null en een langere
onderbreking; de screenshots tonen ook een venster dat deze reeks omvat.
Een extra HTTP-/templatetest controleert de weergave van de budgetweigering
en het renderen van alle 1536 punten op de grens.

De eerste gerichte geïsoleerde run slaagde met **16 unit-/presentatietests
en 22 opslag-/HTTP-/browsertests**, nul failures/errors/skips en nul
Checkstyle-overtredingen. Een exacte read van 1536 kleine synthetische
snapshots nam in die run **891 ms**; dat is geen garantie voor elk
payloadtype of iedere host. Bewijs:
`/tmp/opencode/remeha167-7b73930fe9924d5b9a48ebb2b3b4fe2d/`.

Deze run was vóór de laatste CSS-afwerking en aangescherpte fixtures.

De daaropvolgende volledige geïsoleerde `clean verify` had **354 geslaagde
unit-/architectuur-/policytests** en **238 van 239 geslaagde
integratie-/browsertests**. Alle Remeha-opslag-/HTTP-/presentatie- en alle 23
gedeelde browsertests slaagden, inclusief de nieuwe fixtures. De volledige
build was echter **niet groen**: de bestaande
`MeasurementReadIT.testMillionRowQueryPlansAndBudgets` kreeg bij de
sensormetingen een `max_statement_time exceeded` tijdens de begrensde
count-query. Er zijn geen meetqueries of time-outs voor #167 gewijzigd en
de oorzaak van deze timinguitkomst is hiermee niet bewezen.

Bronmanifest bleef ongewijzigd. Bewijs:
`/tmp/opencode/remeha167-e246d4c52a28433b9e2489a6246934bd/`.
De 1536-snapshotread nam in deze run 1188 ms; de volledige
1536-puntenpagina leverde 502108 bytes HTML op. Geheugenpiek was
2440740864 bytes, 170 MemoryHigh-events en geen hardlimiet-/OOM-events.
Nieuwe desktop-/mobielbeelden tonen de uitschieter buiten de eerste
detailpagina en het onderbroken lijnsegment.

De gerichte herhaling van de bestaande miljoenrijentest is vervolgens
geslaagd: **één test**, nul failures/errors/skips, met dezelfde CPU-,
geheugen-, query- en tijdslimieten. Bronmanifest bleef ongewijzigd.
Bewijs: `/tmp/opencode/remeha167-c5faf594a9784e47a2ba0d2f88bf42c1/`.
De 354 unit- en 239 integratie-/browsertests hebben daarmee elk geslaagd
gedraaid, maar niet allemaal samen in één groene volledige run. Het
uitrolscript moet daarom opnieuw de gehele suite succesvol uitvoeren.

## Geautoriseerde devuitrol

De eigenaar heeft opdracht gegeven na groene tests naar `home-monitor-dev`
uit te rollen en de container te starten. Deze was door de eigenaar gestopt
om geheugen vrij te maken. De container bleef uit tijdens de gerichte
testherhaling. Na het groene resultaat wordt de bestaande devversie
gestart voor de verplichte gezonde preflight van het bestaande script.
Alleen als ook de nieuwe volledige scriptverificatie slaagt volgen
back-up en omschakeling. Er worden geen controles of resourcegrenzen
overgeslagen.

De eerste scriptverificatie is volledig geslaagd: **354 unit-/architectuur-/
policytests en 239 integratie-/browsertests**, nul failures/errors/skips.
Daarna weigerde de runtimecontrole terecht vóór downtime een verschil in
de `Mounts`-array. Inspectie wees uit dat uitsluitend de volgorde van de
twee disjuncte secret-mounts verschilde; alle inhoudelijke velden waren
identiek. De oude #166-container bleef draaien en HTTPS bleef 200 geven.
Bewijs van deze afgebroken uitrol:
`~/.local/state/home-monitor/dev-deploy/20261231T090659.008977Z/`.

De deployhelper vergelijkt nu mounts op unieke absolute bestemming,
zonder inhoudelijke velden te negeren. Alle **20 offline deploymenttests**
slagen, inclusief regressies voor alleen volgordeverschil en behoud van
alle mountveldcontroles. De volledige oorspronkelijke/kandidaatconfiguratie
uit het incident doorstaat die gecorrigeerde vergelijking; de kandidaat is
niet handmatig gestart. De normale uitrol wordt opnieuw uitgevoerd met
alle bestaande verificatie-, back-up- en rollbackstappen.

De volgende normale uitrolpoging, vastgelegd onder
`~/.local/state/home-monitor/dev-deploy/20261231T092508.511185Z/`,
stopte opnieuw vóór downtime. Alle Remeha- en browsertests slaagden, maar
dezelfde miljoenrijentest raakte nu de SQL-tijdslimiet al bij een
fixture-INSERT. De helpercorrectie was hierin opgenomen; omschakeling is
niet bereikt en #166 bleef draaien.

Om de testdata-opbouw minder grote individuele statements te laten doen,
is de batch van 1000 naar 250 rijen verkleind. De reeks `seq_0_to_249` en
de offsetstap 250 produceren nog steeds exact dezelfde miljoen rijen,
met dezelfde apparaat-/tijdverdeling. De bestaande expliciete telling
controleert dat totaal. Er is geen runtimequery, SQL-deadline,
test-time-out, readbudget of rijlimiet gewijzigd. Deze fixturewijziging
wordt eerst afzonderlijk geverifieerd voordat de normale uitrol opnieuw
wordt gestart.

De gerichte verificatie van de kleinere batches is geslaagd: **één test**,
nul failures/errors/skips, met ongewijzigd bronmanifest. De test behield
de exacte miljoenrijentelling en de bestaande lees-/plangrenzen.
Bewijs: `/tmp/opencode/remeha167-261880d4766049ec83e5a969f0d9ce0b/`.
Preflight slaagde en de normale uitrol met nieuwe volledige verificatie
is hervat.

### Geslaagde devuitrol — 31 december 2026

De definitieve scriptbuild is volledig groen: **354 unit-/architectuur-/
policytests en 239 integratie-/browsertests**, nul failures/errors/skips.
Dit omvat de kleinere setupbatches en de gecorrigeerde mountvergelijking.
De twintig offline deploymenttests zijn daarnaast geslaagd. Er is niet
teruggevallen op een oudere JAR of een gedeeltelijk geslaagde build.

De uitrol is geverifieerd op **10:01:37 UTC**:

- `home-monitor-dev` draait op de nieuwe #167-versie. Vertrouwde HTTPS
  `/login` geeft 200.
- Geïnstalleerde JAR SHA-256:
  `f2dd413430757a55ccdfc51d4ca2a7e150bfed8e12477e05f50e7dfdb77e1eae`.
- Het actuele buildbronmanifest komt overeen met de geverifieerde uitrol.
- Migraties byte-identiek, geen schemawijziging. Runtimeconfiguratie en
  vaste tabellen, inclusief accounts, rollen, passkeys en
  Remeha-toestemming, zijn behouden.
- Graceful measurement-drain bevestigd, verse versleutelde databasebackup
  en decryptiecontrole geslaagd. Bestaande meetrijen tot en met ID
  **193074** zijn ongewijzigd gecontroleerd; dit is geen rijentelling.
- Rollbackcontainer behouden:
  `home-monitor-dev-before-20261231t094515.995169z`.
- Beschermde backups, logs en deploymentrecord:
  `~/.local/state/home-monitor/dev-deploy/20261231T094515.995169Z/`.
  Containerinspectie en logs niet ongefilterd publiceren.

Geauthenticeerde functionele acceptatie door de eigenaar volgt
afzonderlijk. Geen echte login, accountmutaties of wijzigingen aan
Remeha-toestemming door de agent uitgevoerd. Deze lokale
rollbackvoorziening is geen nieuwe volledige restore-/off-host
disaster-recoveryproef.

### Publicatieopdracht

Na de geverifieerde devuitrol heeft de eigenaar expliciet opdracht
gegeven voor commit, push en een PR. Afzonderlijke functionele bevindingen
of gebruikte browser-/apparaatcombinaties zijn daarbij niet opgegeven.
