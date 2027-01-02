# Gezamenlijk tegeldashboard (#170)

De compactere tegelteksten en gewijzigde navigatie uit #190 staan beschreven
in [linker menubalk en dashboardpresentatie](sidebar-navigation.md).

## Aanvullende windindicaties (#183)

De bestaande KNMI-tegels behouden hun hoofdwaarden in graden en m/s.
Alleen windrichting en windsnelheid krijgen een rustige tekstuele
aanduiding rechtsboven, naast het icoon: een Nederlandse
16-puntskompasrichting en `n bft`. Het IAQ-kleurrondje blijft een
afzonderlijke sensorindicatie, zonder gewijzigde kleurbetekenis.

`WindIndicationView` rekent uitsluitend met de typed opgeslagen waarden
en `PRESENT`-veldstatus uit dezelfde waarneming als de hoofdwaarden:

- Richting gebruikt `dd`, waar de wind **vandaan** komt. De sectoren van
  22,5° zijn halfopen en gecentreerd op N, NNO, NO, ONO, O, OZO, ZO,
  ZZO, Z, ZZW, ZW, WZW, W, WNW, NW en NNW. Een exacte grens hoort
  bij de volgende sector; 348,75° en 360° geven N. Alleen
  `0 <= dd <= 360` is bruikbaar. **Eigenaar bevestigd op 2 januari 2027:**
  `dd=0` betekent noord voor deze bron en krijgt dus hoofdwaarde 0° en
  aanduiding N/Noord, net als 360°. Deze bevestiging vervangt de eerdere
  beperking in issue #183. Bronpagina en historie behandelen 0° eveneens
  als een geldige richting. Dit betekent niet automatisch windstil.
- Beaufort gebruikt gemiddelde `ff` in m/s, **niet** windstoot `gff`.
  Exacte decimale ondergrenzen voor 1–12 bft zijn achtereenvolgens
  0,3; 1,6; 3,4; 5,5; 8,0; 10,8; 13,9; 17,2; 20,8; 24,5; 28,5
  en 32,7 m/s. Vanaf nul tot 0,3 m/s geldt 0 bft; vanaf 32,7 m/s
  geldt 12 bft. Deze aansluitende halfopen intervallen volgen de
  gepubliceerde ondergrenzen van de
  [KNMI-Beauforttabel](https://www.knmi.nl/kennis-en-datacentrum/uitleg/windschaal-van-beaufort).
  Classificatie gaat vóór schermformattering, zonder vooraf afronden.
  Een negatieve snelheid is niet bruikbaar.
- Ontbrekende/null/invalid/unknown-code invoer geeft geen aanvullende
  aanduiding. De bestaande hoofdwaarde/statuspresentatie blijft behouden.

De zichtbare afkorting is voor schermlezers verborgen; alleen de
volledige betekenis, zoals “Noordnoordwest” of “Windkracht 3 Beaufort”,
wordt toegevoegd aan de bestaande linknaam. Er is geen extra knop of
focusstop. Beide indicaties staan in een meebuigende kopregel, niet
absoluut over labels of waarden heen. Ook zonder JavaScript verschijnen
ze via dezelfde full-/HX-template. KNMI-meettijd, verouderings- en
toekomstwaarschuwingen blijven ongewijzigd: deze afleidingen maken een
waarneming niet verser.

Er zijn geen extra query's, providerrequests, timers, schemawijzigingen,
browseropslag of gewijzigde autorisatieregels. De bron rapporteert een
gemiddelde op 10 m referentiehoogte, maximaal over het voorafgaande
tienminuteninterval met MD; dit is geen extra lokale meting, alarm of
nieuwe kleurclassificatie.

### Verificatie #183

- Gerichte unitrun na eigenaarsbevestiging
  (`WindIndicationViewTest,DashboardTileViewTest,ReadWeatherTest`):
  **18 tests geslaagd**, geen failures/errors/skips; Checkstyle geslaagd.
  Alle richtingscentra en grenzen, 0/360°, alle Beaufortgrenzen met
  net-onder/op/net-boven, onbruikbare statussen en ongeronde invoer
  zijn afgedekt. Een afwijkende `gff=19` bewijst dat `ff` leidend is.
- Full-/HX-regressie controleert bronmeettijd, stale-/toekomstmelding,
  links, CSP/no-store, geen aanvullen vanuit een oudere rij en geen
  opslagmutatie. De bestaande dashboardbrowsertest controleert de
  toegankelijke linknamen, refresh/focusherstel, toetsenbordnavigatie
  naar beide historiepagina's en JS-loze werking.
- De eerste volledige run werd door de te korte toollooptijd afgebroken.
  De tweede is bewust gestopt na de eigenaarsbevestiging over `dd=0`,
  zodat geen resultaat voor een verouderd broncontract wordt geclaimd.
  Die run toonde ook een te strakke URL-verwachting in de nieuwe
  browsertest: de historie voegt canonieke periodeparameters toe.
  De verwachting laat die parameters nu toe, met behoud van de
  controle op de juiste `dd`-/`ff`-historie.
  De volgende volledige `mvn -B -ntp -Ppodman clean verify` gaf
  440 geslaagde unit-/architectuurtests en 254 van 255 geslaagde
  integratie-/browsertests. De ene fout was een verouderde verwachting
  in `AdminBrowserIT`: de bronpagina werd nog op de oude onbevestigde
  nulrichtingtekst gecontroleerd. De test verwacht nu geldig 0° zonder
  “onbevestigd”. De definitieve volledige run is geslaagd op **2 januari
  2027 om 10:03:43 UTC**: **440 unit-/architectuur-/policytests + 255
  integratie-/browsertests**, nul failures/errors/skips. Checkstyle en
  de volledige Java-/JavaScript-coveragerapportage zijn eveneens geslaagd.
  De dashboardbrowsertest is inmiddels geslaagd, inclusief 0° → N,
  JS-/JS-loze refresh, toegankelijke namen en toetsenbordnavigatie.
  Viewport-/overlapchecks op 320/390/768/1440 px en reflowstress met
  200% roottekstvergroting zijn geslaagd. Er zijn negen synthetische
  screenshots in `target/ui-review/wind183/`. De vier JS-viewports,
  320 px zonder JS en de reflowopname zijn visueel geïnspecteerd:
  de windindicaties blijven vrij van icoon, label en hoofdwaarde.
  De tekstkleur #596c65 op wit heeft contrast 5,59:1.
  Dit is geen volledige toegankelijkheidsaudit of fysieke
  schermlezertest.

De eigenaar heeft op 2 januari 2027 deployment naar `home-monitor-dev`
geautoriseerd zodra de volledige testrun slaagt. Daarvoor wordt de
bestaande code-only wrapper gebruikt, inclusief een nieuwe geïsoleerde
build, versleutelde backup, integriteitsgates en onafhankelijke
nacontrole na launcherafsluiting. De eerste voorbereidende preflight
tijdens de nog lopende lokale build weigerde terecht wegens minder dan
4 GiB beschikbaar geheugen; er is geen grens verlaagd of tweede build
gestart. Na de geslaagde volledige testrun is preflight opnieuw uitgevoerd
en geslaagd. De geautoriseerde uitrol wordt gestart met `nohup` en een
onafhankelijke processessie; er wordt na launcherafsluiting opnieuw
gecontroleerd.

### Geautoriseerde dev-uitrol #183 — afgerond

De wrapper meldde **verified op 2 januari 2027 om 10:25:20 UTC**.
Ook de verse geïsoleerde deploybuild slaagde volledig: **440
unit-/architectuur-/policytests + 255 integratie-/browsertests**, nul
failures/errors/skips. Het schema, runtimeconfiguratie en bestaande
gegevens zijn via de normale code-only gates gecontroleerd.

- Image: `localhost/home-monitor:dev-20270102t100419.884803z-92ff443a13d5`.
- JAR SHA-256:
  `92ff443a13d519d94a45b62e05a501b558b62494d6c1f279c550f692c1ea96ce`.
- Behouden rollbackcontainer:
  `home-monitor-dev-before-20270102t100419.884803z`.
- Beschermde backup, deploymentrecord en deploytestrapporten:
  `~/.local/state/home-monitor/dev-deploy/20270102T100419.884803Z/`.
- Lokale volledige verificatie en negen synthetische screenshots:
  `~/.local/state/home-monitor/verification/wind183-20270102T100343Z/`.

De onafhankelijke controle **na launcherafsluiting** slaagde om
**10:25:26 UTC**: kandidaat-ID gelijk aan het record, container actief,
vertrouwde HTTPS-`/login` **200**, geïnstalleerde JAR-checksum gelijk aan
het geverifieerde artifact en alle **561** implementatie-/build-/testbestanden
gelijk aan de uitgerolde bronkopie. Backup en gestopte rollbackcontainer
zijn behouden. Bewijs: `post-launcher-verification.json` in de beschermde
deploymentmap.

De versleutelde databasebackup is decryptiegecontroleerd, niet bij deze
code-only uitrol volledig op een aparte database hersteld. Geen
geautomatiseerde geauthenticeerde live-UI-controle of fysieke
schermlezertest geclaimd. Geen schema-/credential-/accountmutaties voor
#183 uitgevoerd. De eigenaar heeft na de uitrol afzonderlijk commit,
push en een PR geautoriseerd. Het deploymentrecord blijft terecht de
destijds uitgerolde ongecommitte bronkopie beschrijven; er wordt geen
fictieve commit aan de historische uitrol toegevoegd.

## Status

Implementatie in uitvoering op `feature/170-unified-tile-dashboard`.
Het goedgekeurde ontwerp staat volledig in issue
[#170](https://github.com/mcslooff/home-monitor/issues/170).
De eigenaar heeft aanvullend ingestemd met aparte Remeha-subgroepen:
apparaatwaarden eenmaal, klimaatzonewaarden bij elke klimaatzone en
warmwatertemperatuur bij elke warmwaterzone.

Op verzoek uitgerold naar `home-monitor-dev` voor eigenaarsvalidatie.
Daarna heeft de eigenaar afzonderlijk commit, push en een PR geautoriseerd.

## Bediening en ontwerp

`/dashboard` begint met **Dashboard**, **De laatste waarden, gegroepeerd
per bron.** en **Vernieuwen**. Sensoren staan voor KNMI en Remeha. Witte
kaarten, lokale lijniconen, bronkleuren groen/blauw/koper en rustige
grijsgroene achtergrond volgen het goedgekeurde prototype. De bestaande
rolafhankelijke navigatie blijft behouden.

Het overzicht toont per sensor temperatuur, luchtvochtigheid, luchtdruk,
gasweerstand, voedingsspanning en opgeslagen dauwpunt/rijppunt. Die
dauwpunttegel blijft een bestaande opgeslagen berekening, geen runtimeberekening.
Gasweerstand is geen luchtkwaliteitsscore, voedingsspanning geen
batterijcapaciteit.

#180 voegt [indicatieve IAQ](indicative-iaq.md) toe als zevende sensortegel.
#181 voegt [gevoelstemperatuur](apparent-temperature.md) toe als achtste
tegel, uitsluitend bij expliciet aangewezen binnensensoren (initieel
`living-room`). Label “Gevoelstemperatuur”, context “Binnen · indicatief”,
één decimaal °C. Geen aanname op basis van sensornamen of iedere toekomstige bron.

KNMI toont temperatuur, vochtigheid, windsnelheid, windrichting,
voortschrijdende uurhoeveelheid neerslag en druk op zeeniveau. Onbevestigde
richtingscodes worden geen gewone hoek. Stationdruk vervangt geen
ontbrekende zeeniveaudruk.

#181 voegt bij KNMI een zevende tegel “Gevoelstemperatuur” toe, context
“Buiten · schaduw”, voor Rotterdam Airport. Beide nieuwe indicaties worden
in de applicatie-readmodellen uit al geladen invoer berekend, niet in de
presentatie of tijdens ingestie. Ze linken naar `#apparent-temperature` in het
bestaande brondetail; geen nieuwe historiemetriek. De achtste sensortegel
verwijdert noch IAQ noch een oorspronkelijke waarde. Sensor-/KNMI-rasters
gebruiken 4 kolommen op breed scherm, 3 op tablet en 2 op mobiel;
Remeha behoudt zijn eigen raster.

Remeha groepeert op stabiele apparaat-ID's en zone-ID's. Waterdruk en
bedrijfsmodus staan eenmaal bij het apparaat. Elke klimaatzone houdt
kamertemperatuur, ingestelde temperatuur en oorspronkelijke
warmtevraagtekst. Elke warmwaterzone heeft een eigen temperatuurtegel.
Geen impliciete hoofdzone, geen fictief Ja/Nee voor onbekende
providerstatussen en geen aanvullen uit oudere snapshots.

Numerieke tegels linken direct naar de bestaande historie voor dezelfde
bron/meetwaarde/zone. Dauwpunt heeft geen bestaande meetwaardehistorie:
die tegel opent de volledige sensorwaarden. Statussen openen brondetails.
Groepslinks houden alle aanvullende waarden, historie en Remeha-energie
bereikbaar. Ontbrekend/onbruikbaar toont `—` met “Niet beschikbaar”,
zonder fictieve eenheid. Volledige brongegevens behouden het onderscheid
tussen ontbrekend, null en onbruikbaar. Nul blijft een echte waarde.

## Tijd en actualiteit

Groepskoppen bevatten een absolute `<time datetime>` uit dezelfde
opgeslagen rij/waarneming/snapshot. Sensor en KNMI gebruiken bronmeettijd;
Remeha gebruikt de ophaaltijd van de volledige snapshot. Een aanvulling,
nieuwe poging of weergaveverversing schuift deze tijd niet op.

De bestaande lokale `dashboard.js` formatteert alleen die zichtbare labels
met `Intl.DateTimeFormat("nl-NL", …)` in de browserzone, zonder zone-suffix.
Na een geslaagde fragmentswap gebeurt hetzelfde. Zonder JavaScript blijft
de serverweergave bruikbaar met expliciet **UTC (tijdsfallback)**; er wordt
geen gebruikerszone geraden of voorkeur opgeslagen.

Verouderde of toekomstige gegevens en onderbroken/uitgeschakelde import
krijgen compacte tekstuele waarschuwingen. Bronfouten blijven gescheiden:
een sensor- of Remeha-opslagfout hoeft KNMI niet te verbergen. De bestaande
KNMI-leesflow houdt waarnemings- en importstatusfouten afzonderlijk bij.
Er wordt geen apparaat-onlinebewijs afgeleid uit een recent geladen pagina.

## Grenzen en verversing

- De sensorquery is vanaf #180 begrensd op **25 bronnen met één
  lookahead** en dezelfde keysetcursor. Geen query per tegel.
- Alleen de eerste overzichtspagina leest KNMI en Remeha. Sensorvervolg-
  pagina's herhalen deze groepen niet en linken terug naar het begin.
- KNMI blijft één laatste opgeslagen waarneming met de bestaande
  importstatus. Remeha blijft één laatste volledige snapshot via
  `ReadRemeha.current()`, met de bestaande response-/snapshotgrenzen.
  Geen historie-, energie- of providerquery voor overzichtstegels.
- De presentatie gebruikt maximaal de reeds toegestane apparaten/zones:
  het bestaande contract begrenst 32 apparaten en per apparaat 32 zones
  per type; dit issue verruimt geen parser-/opslaglimieten.
- De ene bestaande browserloop blijft verantwoordelijk voor het hele
  overzicht: normaal 10 seconden na afronding, één verzoek in flight,
  zichtbaarheidspauze, begrensde backoff en dezelfde sessie-/foutafhandeling.
- Stabiele tegel-ID's ondersteunen focusherstel na verversen.
  Het overzicht voegt geen timers, browseropslag of trendgrafieken toe.
  Het bestaande volledige sensordetail behoudt waarden en trendpijlen.
- Geen nieuw framework, publieke API, externe fonts/iconen, CSP-uitzondering,
  schemawijziging, credentialmutatie of collectorbediening.

## Verificatie

Toegevoegd: gerichte projectie-/controllerchecks voor veldkeuze,
ontbrekend/nul/providertekst, oorspronkelijke tijden, eigen
historiecontext, zonegroepering, constante bronreads, onafhankelijke
leesfouten en het overslaan van KNMI/Remeha op vervolgpagina's.

De browserflow gebruikt uitsluitend de bestaande disposable testcontext
en synthetische gegevens. Gecontroleerd: drie gebruikerszones
(Amsterdam, New York, Auckland), twee absolute tijdstippen rond de
herhaalde wintertijd, fragmentverversing, focus, directe historielink,
geen JavaScript en 320/390/768/1440px-screenshots.

De eerste geïsoleerde run is vóór de build
gestopt omdat minder dan de vereiste **4 GiB beschikbaar geheugen** was
gemeld (circa 3,9 GiB). Geen Maven/tests gestart. De geheugendrempel is niet
verlaagd en er zijn geen bestaande diensten gestopt.

De eerste latere volledige build vond één verouderde testverwachting:
deze verwachtte nog alle berekende sensorwaarden op het startdashboard.
De test controleert nu de zes gekozen overzichtstegels, hetzelfde
opgeslagen dauwpunt en de route naar het volledige sensordetail; op dat
detail blijven alle oorspronkelijke waardes/asserties behouden.

## Dev-uitrol voor validatie

De eigenaar heeft de uitrol afzonderlijk geautoriseerd. De gestopte
bestaande devcontainer is eerst gestart en over vertrouwde HTTPS
gecontroleerd; daarna is het normale deployscript uitgevoerd.
De definitieve volledige `clean verify` is geslaagd:
**375 unit-/architectuur-/policytests en 244 integratie-/browsertests**,
nul failures/errors/skips. Daarna zijn backup, HTTPS, geïnstalleerde JAR
en gegevensintegriteit geverifieerd.

Uitrolrecord:
`~/.local/state/home-monitor/dev-deploy/20261231T153939.537135Z/`.
Geïnstalleerde JAR SHA-256:
`8a08c5be78acaf2b23176809dcb2c78c2db60c81e9cf7826a206f85c0d8b836f`.
Versleutelde databasebackup en rollbackcontainer
`home-monitor-dev-before-20261231t153939.537135z` zijn behouden.

De automatische browser-/tijdzone-/viewportchecks zijn geslaagd.
Een expliciet resultaat van visuele eigenaarsvalidatie en aanvullende
zoom-/contrastinspectie is nog niet vastgelegd. De synthetische
screenshots zijn niet als blijvende PR-bijlage bewaard; dit blijft een
verificatie-/opleverhiaat, geen bewezen volledige visuele acceptatie.
