# Gezamenlijk tegeldashboard (#170)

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
