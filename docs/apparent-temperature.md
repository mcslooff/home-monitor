# Gevoelstemperatuur — #181

Status: geïmplementeerd, volledig geverifieerd, afzonderlijk geautoriseerd
uitgerold naar `home-monitor-dev` en door de eigenaar geaccepteerd.
Commit, push en een implementatie-PR zijn vervolgens afzonderlijk geautoriseerd.
Branch: `feature/181-apparent-temperature`, vanaf `origin/main` met #180.
Voor onderzoek en implementatie zijn geen live meetwaarden geraadpleegd;
opslagtests gebruiken uitsluitend disposable synthetische fixtures.
De latere geautoriseerde devuitrol inclusief backup en integriteitscontrole
staat hieronder; geen schema- of credentialmutatie uitgevoerd.

## Vastgelegde opslag-/leeskeuze vóór implementatie

De eerste versie wordt een expliciete **readmodelberekening** uit reeds geladen
opgeslagen invoer, niet een uitbreiding van de ingestieformules:

- Sensor: ongeronde temperatuur en RH uit dezelfde `Measurement` die
  `ReadLiveMeasurements` al selecteert. Selectie op `measured_at`, paging en
  IAQ-referenties blijven ongewijzigd.
- KNMI: uitsluitend PRESENT-waarden `ta`, `rh` en gemiddelde wind `ff` uit
  dezelfde opgeslagen `StoredWeatherObservation`. Geen `gff`, ouder tijdstip,
  andere station-ID, providerrequest of Remeha-invoer.
- Een klein frameworkvrij rekenmodel, aangeroepen vanuit de applicatie-
  readmodellaag; controllers, views, templates en JavaScript formatteren alleen.
- Geen nieuwe query, persistent resultaat, historie, migratie of backfill.
  De negen opgeslagen sensorafgeleiden en hun versies blijven intact.

Dit is een nieuwe, expliciete uitzondering op het opslagcontract van
[#75](stored-air-values.md), naast de afzonderlijke IAQ-readmodelkeuze van
[#180](indicative-iaq.md). De documentatie van #75 preciseert dat haar verbod
op refreshherberekening de negen bestaande opgeslagen resultaten blijft betreffen.

## Bevestigde modellen en eenheden

Modelidentificaties: `steadman-indoor-v1` en `steadman-bom-shade-v1`.
Dit zijn projectversies van precies de gekozen benaderingen, geen claims van
officiële certificering.

```text
e_hPa = (RH / 100) × 6,105 × exp(17,27 × T / (237,7 + T))
AT_binnen = −1,3 + 0,92 × T + 0,22 × e_hPa
AT_buiten_schaduw = T + 0,33 × e_hPa − 0,70 × v − 4,00
```

T in °C, RH in procenten, v in m/s op referentiehoogte 10 m.
Geen afronding vóór de berekening; weergave één decimaal °C, HALF_EVEN.
De binnenformule gebruikt equivalent `2,2 × e_kPa`: factor tien expliciet
testen. Geen dampdruk uit opgeslagen/afgeronde Humidex of AirProperties.

### Broncontrole op 1 januari 2027

1. [Bureau of Meteorology — Thermal Comfort observations](https://reg.bom.gov.au/info/thermal_stress/):
   rechtstreeks geraadpleegd via de `reg.bom.gov.au`-host, nadat de
   `www.bom.gov.au`-pagina niet bereikbaar bleek. Bevestigt de gekozen
   buitenformule, dampdrukformule, hPa, m/s en 10 m. Benoemt een passend
   geklede, buiten in de schaduw lopende volwassene, een breed
   temperatuurbereik en beperkingen door lokale wind, straling en natte kleding.
   De tekst geeft **geen expliciete volledige numerieke T/RH/windgrenzen**.
2. [Scientific Data — tabel 1](https://www.nature.com/articles/s41597-023-02535-y/tables/1):
   rechtstreeks geraadpleegd. Bevestigt de gekozen binnenformule met dampdruk
   in kPa. De buitenformule in deze tabel heeft **andere coëfficiënten**
   (`−2,7 + 1,04 T + 2 e_kPa − 0,65 v`) en mag dus niet als numeriek
   verificatie-orakel voor de gekozen BOM-buitenformule worden gebruikt.
   Ook deze tabel onderbouwt geen volledig numeriek toepassingsgebied.
3. Steadman (1994), *Norms of apparent temperature in Australia*:
   de PDF op
   <https://www.bom.gov.au/jshess/docs/1994/steadman.pdf>
   was niet rechtstreeks op te halen, ook niet via de `reg`-host.
   De primaire tekst en eventuele regressie-/toepassingsgrenzen zijn daarmee
   nog niet gecontroleerd. De algemene claim “breed bereik” rechtvaardigt
   niet automatisch elk eindig rekenresultaat.
4. [Mistry (2020), Atmosphere 11(8), 835, §2.3.1](https://www.mdpi.com/2073-4433/11/8/835):
   rechtstreeks geraadpleegd tijdens vervolgonderzoek. Onderscheidt precies
   de binnen-, NOAA-buiten- en BOM-buitenformule, met dampdruk in hPa.
   Benoemt beide windafhankelijke buitenvarianten als all-season, dus niet
   als een model dat alleen boven een zomerdrempel gebruikt mag worden.
   Dit geeft nog geen volledige numerieke validatiegrenzen voor de gekozen
   combinatie van dampdruk- en AT-benadering, en is geen onderbouwing om
   alle eindige binnenresultaten te tonen. De dampdrukbenadering van dit
   artikel is niet automatisch gelijk aan de hier gekozen BOM-benadering.

Geen bestaande AirProperties-grenzen, tabelassen of willekeurige
climatologische extremen als bewezen modelgeldigheid presenteren.
Geen PMV/SET, JAG/TI, gezondheidsscore, zoncorrectie of seizoensswitch.

## Besluiten vóór productimplementatie

### 1. Numeriek toepassingsgebied — goedgekeurd

De eigenaar heeft het onderstaande beperkte **project-weergavebereik**
expliciet goedgekeurd. De wetenschappelijke geldigheidsgrenzen zijn hiermee
niet vastgesteld. Dit onderscheid blijft zichtbaar in modelstatus en details.
Geen stille extrapolatie of clamp.

Goedgekeurde projectkeuze voor v1:

| Project-weergavebereik v1 | T | RH | Wind op 10 m |
| --- | --- | --- | --- |
| Binnen | 10–35 °C | 0–100% | Geen windinvoer |
| Buiten, schaduw | −10–40 °C | 0–100% | 0–20 m/s |

Alle grenzen inclusief. Dit zijn bewust beperkte productkeuzes voor een
eerste huisdashboard, geen uit de literatuur afgeleide universele
geldigheidsgrenzen. Ze sluiten extreme koude/hitte en zeer hoge windsnelheid
uit van een nauwkeurigheid suggererende numerieke presentatie. Binnen is
beperkt tot een gematigde binnencontext; buiten omvat zowel het koude
issuevoorbeeld als zomerse omstandigheden zonder modelwissel. RH=0 en
wind=0 blijven geldig; de volledige fysische RH-band is geen claim van
uniforme fysiologische nauwkeurigheid. Ook binnen dit bereik blijven
straling, tocht, kleding en activiteit ongekende beperkingen.

Bij invoer erbuiten: `—` met reden “Buiten project-weergavebereik”, geen
claim dat de wetenschappelijke formule precies daar ongeldig wordt.
Goedkeuring van productgrenzen vervangt geen wetenschappelijk bewijs.

Statuscontract voor het model:

- beschikbaar;
- invoer ontbreekt;
- invoer onbruikbaar (waaronder ongeldige veldstatus, RH buiten 0–100,
  negatieve wind en niet-eindige conversies);
- buiten goedgekeurd project-weergavebereik.

RH=0 en wind=0 zijn niet ontbrekend en worden niet op grond van nul afgewezen.
Geen fout verbergen door de gewone temperatuur of nul als resultaat te tonen.
Stale/future blijft afzonderlijk de bestaande bronstatus, met dezelfde
brontimestamp; renderen maakt oude invoer niet vers.

### 2. Bevestigde binnensensor — vastgesteld

De onderzochte bron-/dashboardmodellen bevatten geen binnen/buitenplaatsing.
Een label als “woonkamer” is geen betrouwbare metadata.

De eigenaar heeft bevestigd: er is momenteel één aangesloten sensor,
`deviceId=living-room`, en die staat binnen. Dit is een expliciete
plaatsingsbevestiging, niet een afleiding uit de naam.

De minimale configuratie is één expliciete allowlist van binnensensor-
`deviceId`s, met uitsluitend `living-room` als bevestigde initiële waarde.
De lijst is expliciet overschrijfbaar/uitschakelbaar. Alleen exact
aangewezen bronnen krijgen de binnenindicatie; onbekende en toekomstige
bronnen worden niet automatisch binnen verondersteld. Geen nieuw
databaseschema of interactieve instellingen. Applicatieproperty:
`dashboard.indoor-sensor-ids`, met omgevingsvariabele
`DASHBOARD_INDOOR_SENSOR_IDS` (komma-gescheiden, exact en hoofdlettergevoelig).
Standaard uitsluitend `living-room`; een expliciet lege waarde schakelt alle
binnenindicaties uit. Ongeldige bron-ID's blokkeren startup, geen stille
interpretatie van labels. Geen live configuratie aangepast.

## Integratie- en verificatieplan

1. Onderbouw/beslis beide open punten; werk dit document bij vóór productcode.
2. Model plus onafhankelijke referentietests: de drie issuevoorbeelden,
   eenheden, expliciete afronding, nulwaarden, grenzen en foutstatussen.
3. Voeg het resultaat toe aan sensor-/KNMI-readmodellen vanuit dezelfde geladen
   rij/waarneming, zonder extra repositoryaanroep. Test expliciete plaatsing,
   veldstatussen, gemiddelde wind versus windstoot en foutisolatie.
4. Voeg de achtste tegel voor aangewezen sensoren en de zevende KNMI-tegel toe.
   Behoud alle bestaande tegels. Link naar bestaande detailcontext met anker,
   niet naar een ongeïmplementeerde historiemetriek. Detail bevat dezelfde
   waarde, statusreden, modelversie, bron en beperkingen.
5. Test full/HX/no-JS, autorisatie, headers, tijden/stale/future, focusherstel
   na daadwerkelijke fragmentswap, query-/pollingbudgetten en responsive
   layout op 320/390/768/1440 px, zoom en toetsenbord.
6. Documenteer de readmodeluitzondering, eenheden, KNMI-middelingsintervallen,
   Rotterdam Airport versus eigen tuin en ontbrekende comfortfactoren.
   Volledige normale `mvn clean verify` vóór publicatie; geen extra
   Pythonstap in de verificatiepipeline. Alle JUnit-testmethoden beginnen
   met `test`.

## Implementatie en verificatiestatus

Het frameworkvrije model staat in `dashboard/domain/model/ApparentTemperature`.
`ReadLiveMeasurements` berekent alleen voor geselecteerde binnensensoren;
`ReadApparentTemperature` valideert de reeds geladen KNMI-velden.
`ReadWeather.Current` draagt het ongeronde resultaat naar de presentatie.
De views formatteren eenmaal naar één decimaal; onbekende binnenplaatsing
levert geen binnentegel. Brondetails behouden waarde, reden, modelversie,
oorspronkelijke bronmeettijd en beperkingen.

Eerste geïsoleerde gerichte Maven-run geslaagd: **37 model-/readmodel-/
projectie-/controller-/architectuurtests**, nul failures/errors/skips.
Log en rapporten buiten `target`:
`~/.local/state/home-monitor/verification/home-monitor-181-unit-20270101T163645Z/`.
De vervolgrun heeft **38 gerichte unit-/architectuurtests en 20
integratie-/browsertests** zonder failures/errors/skips afgerond. Dit omvat
beide details en links, drie browserzones, zonder JavaScript, 320/390/768/1440
px, fragmentswapfocus op de nieuwe sensortegel, toetsenbordnavigatie en
extra tekstschaal-/reflowstress. Op 320 px is daarna de kop aangepast zodat
“Dashboard” niet midden in het woord hoeft af te breken.

Met **25 expliciet aangewezen binnensensoren en acht tegels per bron**:
2 SQL-statements koud (laatste rijen + bestaande IAQ-batch), 1 warm.
Responsegrootte in deze synthetische proef: volledige overzichtspagina
165.072 bytes, HX-fragment 162.957 bytes. De bestaande 600-punts geschiedenis
en 600 periodebuckets bleven behouden. Deze meting is geen garantie van een
maximale productieresponstijd of -grootte.

Die gerichte `clean verify` eindigde na de geslaagde tests alsnog met een
buildfout: de bestaande JS-coverageconversie vond geen `js-coverage/raw`,
omdat de daarvoor benodigde browsersuite niet in de gerichte selectie zat.
Geen coveragecheck overgeslagen of drempel verlaagd. De volgende stap is
de normale volledige geïsoleerde `clean verify` met alle suites.

Vervolgbewijs:
`~/.local/state/home-monitor/verification/home-monitor-181-focused-20270101T164225Z/`,
inclusief beschermde logs, rapporten, `dashboard-response-evidence.json` en
synthetische screenshots onder `artifacts/ui-review/apparent181/`.
De bestaande lokale supervisie bewaart logs en resource-/exitdiagnostiek
duurzaam; de normale Maven-verificatie krijgt geen nieuwe Pythonstap.

### Volledige verificatie — geslaagd

De normale volledige geïsoleerde `mvn -B -ntp -Ppodman clean verify`
is geslaagd: **401 unit-/architectuur-/policytests en 249 integratie-/
browsertests**, nul failures/errors/skips en nul Checkstyle-overtredingen.
Ook de bestaande JavaScript-regressiechecks, brongeverifieerde V8-coverage
voor alle vijf assets en Java-coveragerapportage zijn geslaagd.
Maven-duur: **19:28 min**. Geen testselectie, coveragebypass of ruimere time-outs.

Alle implementatie-/build-/testbestanden in de checkout komen overeen met de
geverifieerde bronkopie; de oorspronkelijke bronbestanden in die kopie bleven
tijdens de run ongewijzigd. De afrondende wijziging betreft alleen documentatie.
De gedeelde build-/testcontainerbegroting bleef 3 GiB maximum, 2.304 MiB
high watermark en 150% CPU; geen OOM of OOM-kill.

Definitief bewijs:
`~/.local/state/home-monitor/verification/home-monitor-181-full-20270101T165000Z/`.
Logs, exit-/resourcediagnostiek en rapporten blijven buiten Maven-`target`
behouden; screenshots staan in `artifacts/ui-review/apparent181/`.
De 320px-weergave zonder JavaScript is ook visueel gecontroleerd na de
kopaanpassing: “Dashboard” blijft één woord.

De definitieve 25-sensorproef bevestigt opnieuw **2 statements koud / 1 warm**
met acht tegels per bron. Volledige overzichtsresponse: **165.194 bytes**;
HX-fragment: **163.079 bytes**. Zie `artifacts/dashboard-response-evidence.json`.
De browserproef controleert drie tijdzones, echte full/HX-navigatie, onveranderde
bronmeettijden, fragmentswapfocus, toetsenbord, ontbreken, en JS-loze werking.
De opslagproef bevestigt onveranderde opgeslagen sensor-/KNMI-rijen bij lezen,
latest-selectie ondanks late backlog, ontbrekende nieuwe KNMI-invoer zonder
oudere aanvulling en behoud van stale/future.

De extra zoomproef is tekstschaal plus kleinere CSS-viewport/reflowstress,
geen handmatige browsermenu-zoom of volledige toegankelijkheidsaudit.
Geen eigen sensorcalibratie, fysiologische modelvalidatie of live
geauthenticeerde UI-controle geclaimd. De goedgekeurde projectgrenzen
blijven nadrukkelijk productkeuzes, geen wetenschappelijke validatiegrenzen.

## Afzonderlijk geautoriseerde devuitrol — afgerond

De eigenaar heeft uitrol naar `home-monitor-dev` geautoriseerd; de aanvankelijke
doelnaam `home-monitor` is expliciet gecorrigeerd. Preflight is geslaagd.
Implementatie-/build-/testhashes komen overeen met de volledige geslaagde
verificatierun. De bestaande runtime bevat geen environment-/JSON-override
voor de nieuwe binnenplaatsingsselectie; de vastgelegde standaard
`living-room` blijft daarmee van toepassing.

De bestaande code-only deploymentwrapper voert opnieuw een volledige
geïsoleerde `clean verify` uit vóór downtime. Backup, decryptiecontrole,
configuratie-/migratievergelijking, datafingerprints, JAR-checksum en vertrouwde
HTTPS blijven de bestaande gates. De launcher gebruikt ditmaal `nohup` met een
onafhankelijke processessie, geen tijdelijke systemd-deployservice die na
afloop achtergebleven runtimeprocessen kan beëindigen. De gedeelde
buildbegroting blijft via de bestaande wrapper begrensd.

De deploywrapper meldde **verified** op 1 januari 2027 om 17:44:21 UTC.
De nieuwe volledige geïsoleerde `clean verify` slaagde opnieuw:
**401 unit-/architectuur-/policytests + 249 integratie-/browsertests**,
nul failures/errors/skips. De wrapper bevestigde ongewijzigde migraties
en runtimeconfiguratie, graceful drain, een verse versleutelde databasebackup
met decryptiecontrole, behouden fingerprints van vaste tabellen/bestaande
meetrijen en de geïnstalleerde artifactchecksum. Normale nieuwe ingestie
blijft mogelijk. Geen volledige database-restoretest bij deze code-only uitrol.

- Image: `localhost/home-monitor:dev-20270101t172540.572827z-062f6f5c00aa`.
- JAR SHA-256:
  `062f6f5c00aac254ee178bcf036cfb122b5fc3f5e30d079fca73d0927bc721a4`.
- Behouden rollbackcontainer:
  `home-monitor-dev-before-20270101t172540.572827z`.
- Beschermde backup, logs, testresultaten en deploymentrecord:
  `~/.local/state/home-monitor/dev-deploy/20270101T172540.572827Z/`.

De onafhankelijke nacontrole na het volledig afsluiten van de launcher
slaagde om **17:44:39 UTC**: kandidaat-ID gelijk aan het deploymentrecord,
container actief, vertrouwde HTTPS-`/login` **200** en gekopieerde
geïnstalleerde JAR-checksum gelijk aan het geverifieerde artifact.
Container en conmon draaien in hun eigen `libpod`-/`libpod-conmon`-scopes,
niet in een tijdelijke deployservice. Geen herstart of herstelactie nodig.
Dit bewijs staat in `post-launcher-verification.json` in de beschermde map;
deel deploymentlogs/inspecties niet ongefilterd.

Uitgerold uit de vastgelegde ongecommitte bronkopie, zonder fictieve commit.
De eigenaar heeft de uitgerolde wijziging geaccepteerd en vervolgens commit,
push en een PR geautoriseerd. Er is geen geautomatiseerde geauthenticeerde
live-UI-controle of calibratie geclaimd. Het deploymentrecord blijft terecht
de destijds gebruikte ongecommitte bronkopie beschrijven.
