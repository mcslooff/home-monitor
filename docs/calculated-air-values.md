# Berekende luchtwaarden op het actuele dashboard

Op 13 december 2026 heeft de eigenaar gekozen voor **alleen actuele bronkaarten
en brondetail**, niet voor historische grafieken of periodegemiddelden.
Dit is een aanvulling op [het live dashboard](dashboard-live.md).
De oorspronkelijke #74-versie rekende uitsluitend tijdens lezen. #75 verplaatst
de berekening naar opslag, voegt gascompensatie toe en vult historische rijen aan:
zie [opgeslagen luchtwaarden](stored-air-values.md) voor schema, versie en herstel.
De afzonderlijke [gevoelstemperatuurindicaties uit #181](apparent-temperature.md)
zijn een expliciete actuele-readmodeluitzondering; hun Steadman/BOM-formules,
dampdrukbenadering en goedgekeurde projectgrenzen zijn niet de hieronder
beschreven AirProperties-formules/grenzen. Humidex en WBGT worden niet hernoemd.
Geen nieuwe ingestievalidatie, API, dependency, DB-query of rolwijziging.
De oorspronkelijke #65-deployment bevatte deze aanvulling nog niet;
de later afzonderlijk goedgekeurde lokale uitrol staat onderaan.

## Betekenis en invoer

Alle waarden zijn **modelbenaderingen**, uit de ongeronde temperatuur, relatieve
vochtigheid en gemeten stationsdruk van **dezelfde nieuwste meetrij**. Niet uit
de afgeronde schermwaarden en niet uit een tweede bron-/tijdlookup.
Ze delen de meettijd, ontvangsttijd, ouderdom/stale en foutstatus van de bronrij.
Verouderde of toekomstige brondata wordt niet door de berekening “vers”.

De broninvoer moet binnen −40..60 °C, 0..100% RH en 300..1100 hPa liggen.
Dit is een expliciet begrensd atmosferisch toepassingsgebied, geen
sensorcalibratiegarantie. Buiten dat gebied zijn alle afgeleide waarden
**Niet berekenbaar**; de oorspronkelijke metingen blijven zichtbaar en opgeslagen.
Geen clamp naar een verzonnen geldige temperatuur, druk of minimumvochtigheid.

Het ASHRAE-model gebruikt verzadiging boven ijs tot het tripelpunt (0,01 °C)
en boven vloeibaar water daarboven. Een verzadigingstemperatuur onder nul wordt
daarom als **rijppunt**, niet als vloeibaar-water-dauwpunt geïnterpreteerd.
Ook de RH wordt ten opzichte van deze modelreferentie geïnterpreteerd; de app
weet niet of een sensor bij vorst dezelfde RH-referentie gebruikt.
De kaarten noemen dit expliciet. Het zijn geen extra sensormetingen.

## Formules en eenheden

Notatie: `T` in °C, `P` in Pa (gemeten hPa × 100), `φ = RH/100`,
`e_s(T)` de ASHRAE-verzadigingsdampdruk, `e = φ e_s(T)`,
`W = 0,621945 e/(P−e)` en `W_s = 0,621945 e_s/(P−e_s)`.
Er wordt geen standaard zeeniveaudruk in de plaats van de gemeten druk gebruikt.

| Waarde | Definitie |
| --- | --- |
| Natteboltemperatuur, °C | Thermodynamische nattebol uit ASHRAE-vochtverhouding/energiebalans, met gemeten druk |
| Dauwpunt / rijppunt, °C | Temperatuur waarbij dezelfde verzadigingsdampdruk gelijk is aan `e` |
| Enthalpie, kJ/kg **droge lucht** | `1,006 T + W (2501 + 1,86 T)`; conventionele nulreferentie, geen energieverbruik |
| Absolute luchtvochtigheid, g/m³ | `1000 e / (461,52 (T + 273,15))`, ideale waterdamp |
| Dampdrukdeficit, kPa | `(e_s − e)/1000` |
| Humidex, **index** | `T + (5/9) (e/100 − 10)` met modeldampdruk in hPa; geen echte temperatuur |
| WBGT-schaduwschatting, °C | `0,7 T_w + 0,3 T`, met berekende thermodynamische nattebol en luchttemperatuur |
| Verzadigingsgraad, % | `100 W/W_s`; niet hetzelfde als relatieve vochtigheid |
| Gecompenseerde gasweerstand, kΩ (#75) | `R_gas × exp(0,03 × AH)` met ongeronde AH in g/m³; empirisch, geen calibratie |

De WBGT-schaduwschatting veronderstelt dat straling/globetemperatuur en
natuurlijke nattebol voldoende door lucht-/thermodynamische natteboltemperatuur
benaderd kunnen worden. Daar zijn geen sensoren voor aanwezig. **Geen officiële
WBGT-meting, grenswaarde-indeling, hitteveiligheids- of arbeidsadvies**.
Humidex is eveneens een indicatieve index, bedoeld voor warme omstandigheden,
geen fysiologische meting of Celsius-temperatuur. Geen gezondheidsdrempels.

Verzadigingsdruk en nattebolenergiebalans volgen ASHRAE 2017, hoofdstuk 1,
vergelijkingen 5/6, 20, 30, 33/35, zoals beschreven in de
[PsychroLib API-documentatie](https://psychrometrics.github.io/psychrolib/api_docs.html).
Verzadigingsgraad volgt de daar beschreven ASHRAE-2009-definitie.
Eigen begrensde bisection, maximaal 64 iteraties per temperatuur; geen runtime-
of testdependency op PsychroLib. Vaste referentiegetallen zijn onafhankelijk
vergeleken met PsychroLib 2.5.0 SI buiten de repository.

Bij 0% RH bestaat geen eindig dauwpunt; dit krijgt **Niet berekenbaar**.
Ook een verzadigingstemperatuur beneden het inversiebereik van −100 °C is
afwezig. Bij de ijs/water-energiefaseovergang wordt een niet-passende oplossing
niet als geconvergeerde nattebol/WBGT getoond. Geen NaN/Infinity of stille
vochtigheidsvloer. Bij 100% RH vallen modelnattebol en dauwpunt samen met T,
is VPD 0 en verzadigingsgraad 100%.

Transcendente functies werken met eindige doubles uit de volledige bronprecisie;
resultaten worden als BigDecimal doorgegeven. Sinds #75: eerst zes decimalen
HALF_EVEN voor opslag, daarna twee op het scherm. Geen nauwkeurigheidsclaim.

## Grenzen en verificatie

Voor de negen bestaande luchtwaarden rekent sinds #75 alleen het gedeelde
opslag-/backfillmodel; `ReadLiveMeasurements` leest die opgeslagen resultaten
zonder fallback. Historische metriekfilters,
SVG's en periodeoverzichten behouden hun vijf oorspronkelijke metrieken.
Niet-lineaire afgeleide gemiddelden mogen later niet uit gemiddelde T/RH/P
worden geconstrueerd: daarvoor is een afzonderlijk contract en sampleberekening
nodig. USER-only, dezelfde polling/fout-/sessiegrenzen en bestaande querybudgetten
blijven behouden. Sinds #180 hoogstens 25 bronrijen per overzicht;
de nieuwe gevoelstemperatuur veroorzaakt geen extra DB-werk.

Historisch bewijs van #74: `mvn -B clean verify`: **199 tests geslaagd** (111 unit/architectuur + 88
integratie), nul fouten/skips/Checkstyle-overtredingen; **9:52 min.**

- Zes rekenmodelcases: onafhankelijke 20/30 °C-referenties voor alle acht
  waarden, afwijkende gemeten druk, 0/100% RH, vorst/ijsreferentie,
  extreme/ongeldige broninvoer en randen/faseovergang zonder onmogelijke waarden.
- MockMvc full/HX/overzicht/detail: acht labels/eenheden en bekende getallen,
  stale-metadatering, late backlog uit een andere toestand beïnvloedt latest
  niet, onbruikbare temperatuur blijft als ruwe meting zichtbaar met ontbrekende
  afgeleide waarden. Geen wijziging van de oorspronkelijke rij.
- De bestaande live-browsersmoke controleert de afgeleide waarden na echte
  automatische én JS-loze verversing, mobiel, focus en sessie-intrekking.
  Historie-/periode-, Basic-/SENSOR-, MQTT-/opslag-/replay-/restartregressies groen.
- Coverage: regels **94,7%** (1936/2044), branches **84,9%** (911/1073),
  methoden **97,2%** (549/565), instructies **95,9%** (11520/12009).

Log buiten Git: `/tmp/opencode/home-monitor-air-properties-full-verify.log`.
Tijdens deze tests geen live wijzigingen of achtergebleven Testcontainers. Hosted CI voor deze
werkversie en vergelijking met gekalibreerde psychrometrische/globe-/natuurlijke-
nattebolinstrumenten zijn niet aangetoond. Geen medische of veiligheidsvalidatie.

## Afzonderlijk goedgekeurde lokale deployment

Op 13 december 2026 op verzoek van de eigenaar uitgerold naar `home-monitor-dev`,
image `localhost/home-monitor:ui65air-50bfa2d47754`. De bij deployment nog
ongepubliceerde werkversie op `feature/65-history-dashboard` is zonder herbouw uit de
199-test-build gebruikt; bronmanifest/JAR-hashes staan in het privé-uitrolrecord.

LAN/MQTT, UID/GID, secrets, rootcookieconfiguratie en schema V8 behouden.
Versleutelde backup geïsoleerd hersteld en op inhoud vergeleken; shutdown
`drained=true pending=0`. Bestaande meet-/account-/grant-/migratiegegevens
onveranderd, acht nieuwe normale `living-room`-metingen bevestigd. Vorige
#65-container gestopt bewaard voor herstel. Geen restore/downgrade over de live
database, geen live account-/rol-/credentialwijzigingen.

Read-only LAN-browsersmoke bevestigt beheer, rootcookie/legacy-expiry,
cookie-only API 401, gezamenlijke logout, lokale assets en routeautorisatie.
Het bestaande ADMIN-only account krijgt 403 zonder meet-/berekende waarden
op dashboard/historie/periodes. Live USER-weergave is daarom niet opnieuw
bewezen; referentiegetallen en weergave/verversing met USER zijn in de disposable
unit-/integratie-/browserfixtures getest, niet via een nieuw live account.

Privé-uitrolrecord buiten Git:
`/home/pixy/.local/state/home-monitor/backups/deployment-ui65air-20261213T120656Z.json`.
