# Verwarmingsanalyse (#182)

Status: geïmplementeerd, volledig geverifieerd, afzonderlijk geautoriseerd
uitgerold naar `home-monitor-dev` en door de eigenaar geaccepteerd.
Commit, push en een implementatie-PR zijn vervolgens afzonderlijk geautoriseerd.

## UX-herstel na gebruikersreview — geïmplementeerd en geverifieerd

De eigenaar heeft de UI-review expliciet voor implementatie opgedragen.
Dit betreft een verbetering van de bestaande analyse, geen wijziging van de
energie-/temperatuurformules. De implementatieopdracht gaf op zichzelf geen
toestemming voor een nieuwe deployment; de latere afzonderlijk geautoriseerde
UX-uitrol staat hieronder. De eerdere uitrol verderop bevatte nog de oorspronkelijke UI.

- Keuzes en grafieken gebruiken huis-/ruimtenamen en sensorbenamingen,
  zonder toegevoegde apparaat-ID, UUID of credentialgeneratie. Ontbrekende
  namen krijgen neutrale aanduidingen; dubbele namen krijgen stabiele,
  niet-technische volgnummers. Identiteiten blijven onveranderd in interne
  sleutels en GET-selecties; er worden geen fysieke locaties verzonnen.
- De extra sensor wordt uit een begrensde lijst gekozen, niet als device-ID
  ingevoerd. De catalogus combineert de bestaande generatiekeuze en
  latest-per-device-metadata in één statement, met maximaal 256 keuzes plus
  één lookahead. Het volledige analysebudget blijft maximaal zeven statements.
- Bij ongeldige datumkeuzes blijven de ruimte-/sensoropties bereikbaar via
  een afzonderlijke metadataread van maximaal vier statements. Geen
  periodeberekening op ongeldige invoer en geen fictieve melding dat een
  eerder gekozen ruimte verdwenen is.
- Datumvelden gebruiken Nederlandse lokale tijd; oude offset-/UTC-bookmarks
  behouden exact hun instants, inclusief nanoseconden. Niet-bestaande lokale
  tijden worden geweigerd. Dubbele herfsturen vragen expliciet om de eerste
  (zomer-) of tweede (winter-)tijd, ook zonder JavaScript.
- Compacte resultaatkaarten tonen gekoppeld cv-verbruik, index en werkelijk
  gebruikte tijd, bijvoorbeeld **“1 van 2 uur gebruikt”**. Geen claim dat een
  gedeeltelijk gekoppeld verbruik het volledige gekozen venster omvat.
- Schermteksten bevatten geen eigenaar-/developerafspraken, SQL-/payload-/
  revisiecursor-/snapshotdiagnostiek of provider-veldnamen. Gebruikersgerichte
  uitleg blijft beschikbaar, inclusief invloed van andere warmtebronnen,
  beperkte bronmeettijdzekerheid en KNMI als buitenbron op afstand.
- Per meetsoort passende Nederlandse getalnotatie: temperaturen één decimaal,
  kWh twee en index drie. Kleine positieve energie-/indexwaarden krijgen zo
  nodig een “kleiner dan”-notatie in plaats van een schijnbaar exacte nul.
  Dit verandert geen opgeslagen waarde of tussenberekening.
- Compacte temperatuurdeelgrafieken delen een vaste plotuitlijning, tijdas
  en °C-schaal. De assen staan als leesbare HTML buiten de SVG, zodat schalen
  niet onleesbaar meekrimpen op mobiel. Tijdlabels worden van vijf naar drie
  teruggebracht op smalle schermen, zonder data af te kappen. Geen horizontaal
  scrollen om de gekozen grafiekperiode te zien. Alleen tabellen mogen
  afzonderlijk scrollen.
- De afkoelgrafiek heeft een expliciete nullijn. Tabelwaarden behouden richting
  met plus/min en afkoeling/opwarming. Energie-, index-, temperatuur- en
  afkoeltabellen hebben passende kolommen, zonder dubbel herhaalde scalarwaarden.
- Bestaande USER-autorisatie, no-store/CSP, server-rendering, afwezigheid van
  nieuwe gebruikersvoorkeuren, grenzen en onafhankelijke bronfouten blijven behouden.

De eerste gerichte verificatie slaagde met **37 tests** en nul fouten/skips,
inclusief datumovergangen, bronisolatie en kleine niet-nulwaarden.
Beschermd bewijs:
`~/.local/state/home-monitor/verification/heating182-ux-units-20270101T211017Z/`.
De uitgebreidere opslag-/browserproef en definitieve volledige `clean verify`
zijn inmiddels geslaagd; de resultaten staan hieronder. De afzonderlijke
deploymentautorisatie en acceptatie volgen later in deze chronologie.

De eerste gerichte opslagrun bevestigde 20 opslag-/HTTP-regressies, inclusief
de nieuwe UUID-/dubbele-naam-/datumherstelproef en het behouden querybudget.
Vier browsergevallen konden niet starten omdat de gerichte Maven-aanroep
`package failsafe:integration-test` de bestaande `pre-integration-test`-
browserinstallatie oversloeg. De run is daarom niet groen.
Herhaling gebruikt de bestaande voorbereidingsfase; Mavenconfiguratie,
browserpin, time-outs en coveragegates zijn niet aangepast.
Bewijs:
`~/.local/state/home-monitor/verification/heating182-ux-browser-20270101T211427Z/`.

De voorbereide herhaling is geslaagd: **38 gerichte tests + 24 opslag-/HTTP-/
browsertests**, nul failures/errors/skips. Vier schermbreedtes, lokale
datumvelden/presets, login-return, behoud van keuzes en toetsenbord/reflow
werken met en zonder JavaScript. De standaardweergave en uitgeklapte tabellen
zijn vastgelegd met leesbare ontwerpfixtures. De 320px-weergave zonder
JavaScript en desktopweergave zijn visueel beoordeeld.
Bewijs:
`~/.local/state/home-monitor/verification/heating182-ux-browser-ready-20270101T212259Z/`.

De diagnostiek liet bij de grote 31-dagenfixture nog een energie-timeout zien:
de energiequery begon pas na het decoderen van de volledige temperatuurreeks.
Die read gebeurt nu één keer zodra de gekozen apparaatidentiteit bekend is,
binnen dezelfde repeatable-read-snapshot en vóór de resterende projectie.
Geen extra statements, automatische retry of ruimere time-out. De regressie
eist dat een werkelijk lege energiebron EMPTY blijft, niet STORAGE door een
verlopen SQL-deadline. De definitieve volledige verificatie bevestigt deze
afrondende wijziging.

### Definitieve volledige UX-verificatie — geslaagd

De normale geïsoleerde `mvn -B -ntp -Ppodman clean verify` is geslaagd:
**436 unit-/architectuur-/policytests + 254 integratie-/browsertests**,
nul failures/errors/skips. Checkstyle en de volledige bestaande JS-/Java-
coveragerapportage zijn groen. Maven-duur **19:38**. Alle implementatie-/build-/
testbestanden in de checkout komen overeen met de geverifieerde bronkopie.
De afrondende wijziging betreft alleen deze documentatie.

De 31-dagenregressie bevestigt dat de werkelijk lege energiebron als EMPTY
wordt gerapporteerd; er zijn in deze run geen energie-SQL-timeouts gelogd.
Het maximum van zeven analysequeries en vier metadataqueries bij invoerherstel
blijft behouden. De laatste naamgeving, lokale datumflow, richtingen rond de
nullijn, kleine niet-nulwaarden en de versimpelde tabellen zijn meegenomen.

De browserproef bevestigt alle vier schermbreedtes, lokale tijdvelden,
presets, behoud van ruimte/sensor na navigatie en login, toetsenbord/details,
reflow en gebruik zonder JavaScript. Er zijn twaalf screenshots opgeslagen:
standaardoverzichten en weergaven met geopende waardetabel.
De definitieve 320px-standaardweergave zonder JavaScript en de 1440px-
desktopweergave zijn visueel beoordeeld. Geen handmatige browsermenu-zoom
of volledige toegankelijkheidsaudit geclaimd.

Het gezamenlijke budget bleef 150% CPU / 3 GiB / geen swap; piek
2.417.934.336 bytes, geen hardlimiet-/OOM-events.
Beschermde logs, rapporten en screenshots:
`~/.local/state/home-monitor/verification/heating182-ux-full-20270101T213420Z/`.
Bij deze verificatie was de UX-update **nog niet gedeployd of gepubliceerd**.
Geen nieuwe live database-/providerproef of wijziging van berekeningen,
credentials of schema.

### Afzonderlijk geautoriseerde UX-uitrol — afgerond

De eigenaar heeft vervolgens deployment van de UX-update naar
`home-monitor-dev` geautoriseerd. Preflight is geslaagd; de implementatie-/
build-/testhashes komen overeen met de volledige geslaagde 690-testverificatie.
De bestaande code-only wrapper voert opnieuw een volledige geïsoleerde
`clean verify` uit vóór downtime, gevolgd door backup/decryptiecontrole,
migratie-/runtimevergelijking, datafingerprints, artifactchecksum en vertrouwde
HTTPS. De launcher gebruikte opnieuw `nohup` met een onafhankelijke processessie.
De wrapper meldde **verified** op 1 januari 2027 om **22:17:04 UTC**.
De verse volledige deploybuild slaagde opnieuw: **436 unit-/architectuur-/
policytests + 254 integratie-/browsertests**, nul failures/errors/skips.

- Image: `localhost/home-monitor:dev-20270101t215615.854699z-6c997c2a46d3`.
- JAR SHA-256:
  `6c997c2a46d38b0d4af306729648c27e93b3c9a7750842e897e69587f75c00a3`.
- Behouden rollbackcontainer:
  `home-monitor-dev-before-20270101t215615.854699z`.
- Beschermde backup, logs, testresultaten en deploymentrecord:
  `~/.local/state/home-monitor/dev-deploy/20270101T215615.854699Z/`.

De onafhankelijke nacontrole na launcherafsluiting slaagde om **22:17:24 UTC**:
kandidaat-ID gelijk aan het record, container actief, vertrouwde HTTPS-`/login`
**200**, geïnstalleerde JAR-checksum gelijk aan het geverifieerde artifact en
implementatie-/build-/testhashes gelijk aan de uitgerolde bronkopie.
Container en conmon draaien in eigen libpod-/libpod-conmon-scopes.
Bewijs: `post-launcher-verification.json` in de beschermde map.

De versleutelde backup is decryptiegecontroleerd, niet bij deze code-only
uitrol volledig op een aparte database hersteld. Geen schema-/credentialmutatie,
providerproef of geautomatiseerde geauthenticeerde live-UI-controle geclaimd.
De eigenaar heeft de uitgerolde UX-update geaccepteerd en vervolgens commit,
push en een PR geautoriseerd. Het deploymentrecord blijft terecht de destijds
uitgerolde ongecommitte bronkopie beschrijven; er wordt geen fictieve commit
aan de historische uitrol toegevoegd.

## Eigenaarbevestiging en voortzetting — 1 januari 2027

De eigenaar heeft na de eerste complete verificatie expliciet bevestigd:

- verbruik is het **totaal binnen de periode**, geen cumulatieve teller;
- het tijdlabel is het **begin van de periode**;
- de ingestelde Remeha-tijdzone is **Europe/Amsterdam**, met automatische
  zomer-/wintertijd.

Dit vervangt de eerdere semantiekblokkade hieronder voor deze installatie.
Het is eigenaarbevestiging, geen nieuwe live providerproef of onafhankelijke
fysieke verificatie. De bestaande indeling DAILY=uurgegevens blijft de enige
energiegranulariteit voor de analyse; MONTHLY/YEARLY worden niet bijgemengd.

De implementatie is uitgebreid met begrensde reads van de laatste opgeslagen
energierrevisies, binnen **dezelfde repeatable-read-snapshot als de
Remeha-temperatuurread**. Maximaal 1.024 headers/perioden, 8 MiB energiepayload,
en zeven bronstatements voor de volledige selectie inclusief extra sensor.
Headers gaan vooraf aan payloadreads. Alleen de gekozen credentialgeneratie en
het apparaat van de expliciet gekozen klimaatzone tellen mee.

Een uurlabel moet op een heel uur in Amsterdam vallen. Het einde is het
volgende werkelijk verstreken uur via de zoned tijdlijn: beide 02:00-uren in
de herfst blijven verschillend, de lentedag heeft geen verzonnen extra uur.
Afwijkende labels weigeren de energiebron expliciet, zonder temperatuurplots
te verliezen. Een periode die nog niet op/na het einde is opgehaald krijgt
geen geldig verbruik toegekend; een latere revisie mag dit herstellen.
Ook een na afloop opgehaalde waarde blijft herzienbaar.

De energie- en indexgrafieken hebben afzonderlijke eenheden en dezelfde echte
tijdas als de temperatuurplots. Tot 300 groepen complete bronperioden;
som(E)/som(D), nooit een gemiddelde van uurindices. Alleen volledig gekoppelde
energie-/temperatuurintervallen tellen mee. Gaten, randperioden en onbruikbare
waarden blijven uitgesloten en zichtbaar, zonder verdelen van randenergie,
oude-waardeaanvulling of nul-fallback.

**De eerdere 684 groene tests betreffen de versie vóór deze uitbreiding.**
De actieve energie-index is daarna volledig geverifieerd, inclusief laatste
revisie, genegeerde MONTHLY-data, exacte gelijke dekking, zeven statements en
23-/25-uursdagen. Geen deployment of publicatie.

De eerste volledige run van de energie-uitbreiding vond één templatefout
in de bestaande 400-filterherstelcontrole: `th:each` evalueerde de
energiegrafieken vóór de `th:if` op hetzelfde element, terwijl het model bij
ongeldige filters ontbreekt. De overige 252 integratie-/browsertests slaagden;
de volledige run was dus **niet groen**. Hersteld met een afzonderlijke
buitenste conditie. Ook de nieuwe energie-/overzichtskoppen hebben afzonderlijke
IDs en de toetsenbordtest richt zich expliciet op de kamertemperatuurtabel.
De nieuwe volledige verificatie is geslaagd zonder verzwakte gates.
Bewijs van de eerste run:
`~/.local/state/home-monitor/verification/heating182-energy-20270101T192954Z/`.

### Actieve energie-index: definitieve verificatie — geslaagd

De normale geïsoleerde `mvn -B -ntp -Ppodman clean verify` is geslaagd:
**432 unit-/architectuur-/policytests + 253 integratie-/browsertests**,
nul failures/errors/skips. Checkstyle en de volledige bestaande JS-/Java-
coveragerapportage zijn groen. Maven-duur **18:46**. Alle implementatie-/build-/
testbestanden in de checkout komen overeen met de geverifieerde bronkopie;
de afrondende wijziging betreft alleen documentatie.

De opslag-/browserproef bevestigt dat alleen de laatste DAILY-revisie telt
en MONTHLY niet wordt bijgeteld. In de synthetische twee-uursselectie vervalt
het tweede uur door een ontbrekend KNMI-punt: **E=6 kWh, D=16,25 K·uur,
I≈0,3692 kWh/(K·uur)** over precies het eerste gedekte uur, niet E=12 gedeeld
door gedeeltelijke temperatuurbelasting. Beide energie-/indextabellen en
grafieken blijven bereikbaar met/zonder JavaScript. Login-return, 400-herstel,
unieke HTML-IDs, toetsenbord/details en vier schermbreedtes slagen.
De definitieve desktopweergave is ook visueel beoordeeld.

Het gezamenlijke budget bleef 150% CPU / 3 GiB / geen swap; piek
2.418.507.776 bytes, geen hardlimiet-/OOM-events.
Beschermde logs, rapporten en screenshots:
`~/.local/state/home-monitor/verification/heating182-energy-final-20270101T194959Z/`.
Geen live cloudproef, database-inhoudsonderzoek, commit, push, PR of deployment.

Werkafspraak: ontbrekende contractfeiten of beslissingen voortaan vooraf
expliciet aan de eigenaar voorleggen, niet alleen als blokkade documenteren
en het werk stilzwijgend laten rusten.

## Afzonderlijk geautoriseerde devuitrol — afgerond

De eigenaar heeft vervolgens deployment naar `home-monitor-dev` geautoriseerd.
Preflight is geslaagd; de implementatie-/build-/testhashes komen overeen met
de geslaagde volledige 685-testverificatie. De bestaande code-only wrapper
voert opnieuw een volledige geïsoleerde `clean verify` uit vóór downtime.
Backup/decryptiecontrole, migratie-/runtimevergelijking, datafingerprints,
artifactchecksum en vertrouwde HTTPS blijven de bestaande gates.

De launcher gebruikte `nohup` met een onafhankelijke processessie, geen
tijdelijke deployservice. De wrapper meldde **verified** op 1 januari 2027
om **20:30:59 UTC**. De verse volledige build slaagde opnieuw:
**432 unit-/architectuur-/policytests + 253 integratie-/browsertests**,
nul failures/errors/skips.

De wrapper bevestigde ongewijzigde migraties/runtimeconfiguratie, graceful
drain, een verse versleutelde databasebackup met decryptiecontrole, behouden
datafingerprints en de geïnstalleerde artifactchecksum. Normale nieuwe ingestie
blijft mogelijk. Geen volledige database-restoretest bij deze code-only uitrol.

- Image: `localhost/home-monitor:dev-20270101t201156.002609z-8d7da9cbd5b6`.
- JAR SHA-256:
  `8d7da9cbd5b644011027825bc8b064b8f9c9e751b23a16a56bb9b87f01e3602a`.
- Behouden rollbackcontainer:
  `home-monitor-dev-before-20270101t201156.002609z`.
- Beschermde backup, logs, testresultaten en deploymentrecord:
  `~/.local/state/home-monitor/dev-deploy/20270101T201156.002609Z/`.

De onafhankelijke nacontrole na launcherafsluiting slaagde om **20:31:16 UTC**:
kandidaat-ID gelijk aan het record, container actief, vertrouwde HTTPS-`/login`
**200** en geïnstalleerde JAR-checksum gelijk aan het geverifieerde artifact.
Container en conmon draaien in eigen libpod-/libpod-conmon-scopes, niet in een
tijdelijke deployservice. Bewijs: `post-launcher-verification.json` in de
beschermde map. Deel deploymentlogs niet ongefilterd.

De eigenaar moet opnieuw aanmelden en de analyse met de eigen bronnen beoordelen;
geen geautomatiseerde geauthenticeerde live-UI-controle of calibratie geclaimd.
Uitgerold uit de vastgelegde ongecommitte bronkopie, zonder fictieve commit.
Geen commit, push of PR geautoriseerd of uitgevoerd.

## Historie: eerste implementatie vóór eigenaarbevestiging

Status: gestart op `feature/182-heating-analysis`, vanaf de gemergde #181.
Het frameworkvrije rekenmodel, de storage-only readservice, gerichte
databaseprojecties en `/dashboard/heating` zijn toegevoegd.
De pagina is bereikbaar vanaf de bestaande Remeha-pagina. De definitieve volledige
opslag-/browser-/projectverificatie is geslaagd; de energiebetekenisblokkade
blijft expliciet gehandhaafd.
Geen live database geraadpleegd, providerrequest, deployment, commit of push.

## Energie: gegevensblokkade blijft leidend

Het bestaande [energiecontract](remeha-energy.md#contractbewijs-en-expliciete-onzekerheden)
bevestigt de betekenis van de providerperioden onvoldoende voor numerieke analyse:

- kWh is een upstreamlabel, geen onafhankelijke garantie;
- energie per interval tegenover cumulatieve teller is niet voldoende bevestigd;
- intervalbegin/-einde, timestampbetekenis, providerkalender/-tijdzone,
  inclusiviteit en revisietermijn zijn niet bewezen;
- de lokale finalized-cursor bewijst geen definitieve providerwaarden.

De toekomstige Remeha-koppeling moet daarom `PeriodMeaning.UNCONFIRMED` gebruiken.
De uitkomst is dan `PERIOD_MEANING_UNCONFIRMED`, zonder E, D of index.
UI-tekst wordt **“Niet berekenbaar — periodebetekenis onvoldoende bevestigd”**.
Er komt geen gebruiker-/environment-switch om dit bewijs te omzeilen.
Het rekenmodel kan bevestigde, synthetische intervalenergie verwerken voor
rekentests; dit verklaart de opgeslagen providerdata nadrukkelijk niet bevestigd.

Geen bestaande 64-periodenpagina als volledige analyse gebruiken. Geen
granulariteiten combineren, extrapoleren, randenergie naar rato verdelen,
ontbrekende energie als nul lezen of revisies optellen. Alleen
`heatingEnergyConsumed` komt in aanmerking, als de gegevensblokkade ooit
op basis van geautoriseerd bewijs wordt opgeheven.

## Rekenkeuzes vóór koppeling aan gegevens/UI

### Tijd en temperatuurondersteuning

- Selectie maximaal **31 verstreken dagen**, op echte UTC-instants; lokale
  23-/25-uursdagen zijn geen vaste 24 uur. Energie-intervallen moeten geheel
  binnen de selectie vallen. Een temperatuurpunt exact op de eindgrens mag
  een fit/interpolatie ondersteunen, maar voegt geen verstreken tijd toe.
- Eén `TemperatureSeries` staat voor één expliciete bronidentiteit, inclusief
  credentialgeneratie, apparaat en zone waar van toepassing. De readservice
  moet dit bewaken; het generieke rekenmodel ontdekt geen verkeerd gelabelde
  bronidentiteit. Geen middelen van thermostaat, BME680 of KNMI.
- Temperatuurpunten zijn strikt oplopend en uniek; duplicaten worden niet
  stil gemiddeld. Null is expliciet ontbrekend/onbruikbaar en breekt dekking.
- Hoogstens **20 minuten** tussen twee bruikbare punten; inclusief de grens.
  Dit is een conservatieve productkeuze bij de gedocumenteerde standaardcadans
  van tien minuten voor Remeha en KNMI, geen claim over geobserveerde live
  cadans. Een langere ingestelde collectorinterval levert minder/geen uitkomsten.
- Lineaire interpolatie uitsluitend tussen aangrenzende geldige punten binnen
  die afstand. Geen hold, extrapolatie of aanvullen over grotere gaten.
  Ophaaltijd van Remeha blijft **collectedAt**, geen bewezen bronmeettijd.
  De toekomstige tabel/legenda moet die tijdsonzekerheid expliciet vermelden.

### Cv-verbruik per graaduur — indicatief

```text
D = integraal max(T_binnen(t) − T_buiten(t), 0) dt   [K·uur]
I = som(E_cv) / som(D)                            [kWh/(K·uur)]
```

Het model integreert tijdgewogen op de gecombineerde temperatuurknopen,
inclusief exacte nuldoorgangen van de lineair geïnterpoleerde ΔT. Alleen
complete energieperioden met volledige ondersteuning van **beide**
temperatuurreeksen dragen bij. Bij één ongeldig deel vervalt de gehele
energieperiode uit zowel E als D; geen gedeeltelijke energietoerekening.

Minimum voor een index: **D ≥ 1 K·uur én gemiddelde positieve ΔT ≥ 1 K**
over de werkelijk gematchte tijd. Beide grenzen zijn lokale conservatieve
stabiliteitskeuzes, geen natuurkundige of gekalibreerde gebouwgrenzen.
De eerste vermijdt een heel kleine deler, de tweede een index bij nauwelijks
temperatuurbelasting gedurende een lang venster. Een kleine D, negatieve/null
energie of ontbrekende dekking wordt geen index nul. Werkelijk E=0 met geldige
dekking en voldoende D mag wél index nul geven.

Rekenen gebruikt DECIMAL128 zonder tussentijdse UI-afronding. De toekomstige
presentatie moet HALF_EVEN gebruiken en afgeronde waarden niet terugvoeren.
De referentie E=12 kWh, ΔT=10 K gedurende zes uur geeft D=60 K·uur en I=0,2.
E/D is geen W/K, gasbesparing of causaal effect van een maatregel.

### Netto afkoelsnelheid

- Vaste **twee-uursvensters**, verankerd aan het gekozen begin, met eventueel
  een laatste verkort venster. Beide panelen krijgen dezelfde echte tijdas.
- Least-squares rechte door de oorspronkelijke, onafhankelijke tijdpunten
  met echte tijdcoördinaten. Geen vooraf geïnterpoleerde punten als extra
  waarnemingen gebruiken; geen afgeleide tussen willekeurige losse punten.
- Minimaal **drie** onafhankelijke punten en **90 minuten** waargenomen span.
  Bij normale tienminutencadans zijn dit uiteraard meer dan drie punten.
- Geen ontbrekende punten of gaten >20 minuten binnen een fit; ook de afstand
  van de vensterranden tot eerste/laatste punt mag niet groter zijn.
- `r = −dT/dt`, **°C/uur**: positief bij afkoelen, negatief bij opwarming.
  Geen clamp. Een lineaire daling 21→20 °C in twee uur geeft +0,5 °C/uur.
- Dit is netto temperatuurverandering, geen verwarmingsuitdetectie,
  haard-/deurstatus, isolatie-event of warmteverlies in watt.

## Lees-/presentatiebudget

De nieuwe analysepoort handhaaft eigen budgetten zonder bestaande pagina-/
providergrenzen globaal op te heffen. De hieronder beschreven integratietests
en volledige verificatierun bevestigen de implementatie:

| Onderdeel | Voorgenomen maximum per aanvraag |
|---|---:|
| Remeha-snapshots | 8.192 headers; 32 MiB totale typed payload |
| KNMI-temperatuurpunten | 8.192 geprojecteerde rijen |
| Optionele BME680-punten | 100.000 geprojecteerde rijen |
| Energieperioden (één granulariteit) | 1.024, laatste opgeslagen revisie |
| Grafiek | 300 temperatuurpunten/-tijdvakken per deelgrafiek; 372 afkoelvensters bij 31 dagen |
| Database | Maximaal 5 bronstatements inclusief generatie en optionele sensor; geen query per punt |
| Readtransactie | Hergebruik repeatable-read en vijf seconden timeout |
| HTML-response | Maximaal 1 MiB, met expliciete 422-weigering bij overschrijding |

Headers/byte-admission vóór payloadreads. Overschrijding moet de betrokken
bron expliciet onbeschikbaar maken met verzoek om een kleiner venster, nooit
een gezond ogend prefix. Geen onbegrensde paginalus of hele tabel laden.
Bronfouten laten de andere temperatuurreeksen niet verdwijnen. Remeha-headers
en payloadprojectie vallen in één repeatable-read-snapshot; de volledige typed
payload wordt per rij gedecodeerd en direct naar de gekozen zone geprojecteerd.
De codec blijft intern in de Remeha-persistencelaag. KNMI leest alleen de
temperatuurprojectie en controleert station-/veldmetadata. BME680 leest alleen
exact device-ID, tijd en temperatuur. Iedere bron heeft een eigen readtransactie,
geen fictieve atomaire providerwaarneming of gezamenlijke meetklok.
Energie-revisies zouden binnen één consistente readbasis geselecteerd moeten
worden; de huidige onzekere energiebetekenis rechtvaardigt geen payloadread.

Tot 300 punten worden oorspronkelijke tijdstippen getoond, met alleen korte
onderbroken verbindingslijnen. Grotere reeksen worden volledig verwerkt naar
maximaal 300 tijdvakken met min/max-banden, zonder gemiddelde of
schijnmeetpunten. Bandbreedte is het expliciete tijdvak; arcering markeert
interne gaten. De bijbehorende tabel toont dezelfde grenzen, extrema en
aantallen ontbrekende/geldige waarden. Alle geselecteerde bronpunten tellen
mee, ook het eindgrenspunt. Resolutie en werkelijk beschikbare periode staan
erbij. Alle temperatuurdeelgrafieken delen tijdas én °C-schaal; de
afkoelvensters staan als afzonderlijke punten op een eigen °C/uur-schaal.
Er wordt geen energiegrafiek met fictieve waarden getoond.

Zoneselecties zijn generatie-/apparaat-/zonegebonden opaque sleutels.
Een onbekende/verdwenen zone blijft ontbreken; er is geen automatische
hoofdzone. De catalogus bevat hoogstens 256 expliciete keuzes uit het gekozen
venster; overschrijding weigert de bron, zonder afgekapt keuzeprefix.
De optionele extra sensor wordt met exact device-ID geselecteerd.
GET-formulieren behouden bron, zone, sensor en offset-datumgrenzen.
Presets redirecten naar vaste UTC-grenzen. De bestaande veilige login-return,
USER-autorisatie, no-store, CSP en native formulier-/SVG-/tabelpatronen
worden hergebruikt. Er is geen nieuw browserscript of refreshwerk.

## Verificatie en resterende beperkingen

- Toegevoegde opslag-/sessie-/browserregressies geslaagd: complete 31-dagenread,
  bronisolatie/-fouten, expliciete weigering, UTC-tijdsuitlijning en constant
  querybudget. De gegevensinventarisatie gebeurt uitsluitend in dit opgeslagen
  applicatiepad, niet via live cloudproeven.
- Browserbewijs op 320/390/768/1440 px, toetsenbord/reflow en zonder JavaScript
  geslaagd; de definitieve 320px-weergave zonder JavaScript is ook bekeken.
- Volledige normale `mvn clean verify` geslaagd. Geen aanvullende Pythonstap in Maven.
- Energieperiodebetekenis blijft onvoldoende bevestigd: geen numerieke energie-index.

Wind, zon, haard, ventilatie, interne warmte, radiatorrestwarmte en andere
verwarmde ruimten kunnen beide indicaties beïnvloeden. Eén geselecteerde zone
vertegenwoordigt niet het hele huis. Er komen geen gebeurtenissenlogboek,
maatregeleninvoer, opgeslagen annotaties of automatische besparingsclaims.

## Uitgevoerde verificatie

De eerste geïsoleerde `mvn -B -ntp
-Dtest=HeatingAnalysisTest,RemehaArchitectureTest clean test` is geslaagd:
**19 nieuwe rekentests + 3 bestaande architectuurtests**, nul failures/errors/skips
en nul Checkstyle-overtredingen. Het gezamenlijke buildbudget bleef 150% CPU,
3 GiB maximum en geen swap. Bewijs:
`~/.local/state/home-monitor/verification/heating182-model-20270101T181155Z/`.

Daarna zijn aparte tijdknopen en ongewijzigde decimale precisie extra getest,
en is sommatie in K·seconden aangescherpt zodat terugkerende decimale uren de
exacte minimumgrens niet verplaatsen. De definitieve rekenkern is vervolgens
met `mvn -B -ntp clean test` geverifieerd: **421 unit-/architectuur-/policytests
geslaagd**, waaronder 20 nieuwe rekentests; nul failures/errors/skips.
BUILD SUCCESS in 2:47; de implementatiebron bleef tijdens de run ongewijzigd.
Bewijs:
`~/.local/state/home-monitor/verification/heating182-units-20270101T181447Z/`.
Deze vroege run betrof nog geen integratie-/browserverificatie of volledige
`clean verify`; de latere verificatie van de pagina staat hieronder.

### Eerste volledige pagina-/opslagverificatie — geslaagd

De geïsoleerde normale `mvn -B -ntp -Ppodman clean verify` is geslaagd:
**429 unit-/architectuur-/policytests + 253 integratie-/browsertests**,
nul failures/errors/skips en nul Checkstyle-overtredingen. Brongeverifieerde
V8-coverage/LCOV voor alle vijf bestaande scripts en Java-coveragerapportage
zijn geslaagd. Maven-duur **18:13**; gezamenlijk budget 150% CPU / 3 GiB /
geen swap, zonder hardlimiet-/OOM-events.

De vier nieuwe opslag-/sessie-/browserregressies zijn groen:

- 31 dagen / 4.465 tienminutensnapshots volledig gelezen, alle punten in de
  300 presentatiebakken verwerkt, 372 afkoelvensters, generatie-isolatie en
  onveranderde opgeslagen rijtelling;
- expliciete rijlimietweigering, met onafhankelijk behouden KNMI-temperatuur;
- vijf bronstatements inclusief huidige generatie, twee Remeha-reads, KNMI
  en extra sensor; exacte UTC-tijden en nanoseconde-randselectie;
- veilige login-return, USER/SENSOR-rolscheiding, 400-filterherstel,
  vaste presetredirect, toetsenbord/details en 320/390/768/1440 px, met/zonder
  JavaScript; acht screenshots vastgelegd.

Beschermd bewijs:
`~/.local/state/home-monitor/verification/heating182-full-20270101T183818Z/`.
De 320px-weergave zonder JavaScript en de desktopweergave zijn bekeken.
Daarna zijn gatmarkeringen aan geaggregeerde bakranden aangescherpt,
de te smalle mobiele kop verkleind en de browserfixture uitgebreid naar alle
drie temperatuurbronnen inclusief een expliciet ontbrekend KNMI-punt.
De definitieve volledige herverificatie moet deze laatste wijzigingen nog dekken.
Zoomcontrole is tekstschaal plus kleinere CSS-viewport/reflowstress, geen
handmatige browsermenu-zoom of volledige toegankelijkheidsaudit.
Geen live cloudproef, database-inhoudsonderzoek, calibratie, hosted CI of deployment.

### Definitieve volledige herverificatie — geslaagd

De normale geïsoleerde `mvn -B -ntp -Ppodman clean verify` is opnieuw geslaagd:
**431 unit-/architectuur-/policytests + 253 integratie-/browsertests**,
nul failures/errors/skips; Checkstyle en de volledige bestaande JS-/Java-
coveragerapportage groen. Maven-duur **19:48**. Alle implementatie-/build-/
testbestanden in de checkout komen exact overeen met de geverifieerde bronkopie.
De afrondende wijziging betreft alleen deze documentatie.

De laatste bakrand-gatmarkering en extra framework-/provider-onafhankelijkheids-
regressie zijn meegenomen. De browserproef toont nu thermostaat, KNMI en
extra BME680 afzonderlijk op dezelfde tijdas en °C-schaal, met een expliciet
ontbrekend KNMI-punt en twee onderbroken lijnsegmenten. Alle drie tabellen
behouden dezelfde geselecteerde bronpunten. De mobiele kop past zonder
woordbreuk; de definitieve 320px-weergave zonder JavaScript is bekeken.

Het gezamenlijke budget bleef 150% CPU / 3 GiB / geen swap; piek
2.417.917.952 bytes, geen hardlimiet-/OOM-events.
Beschermde logs, rapporten, resource-/exitdiagnostiek en screenshots:
`~/.local/state/home-monitor/verification/heating182-final-20270101T185850Z/`.
Screenshots staan in `source/target/ui-review/heating182/`.

Geen commit, push, PR of deployment uitgevoerd. Geen live gegevens/providertoegang
of wetenschappelijke bevestiging van energiebetekenis, sensorcalibratie,
fysiologie of gebouwprestatie geclaimd.
