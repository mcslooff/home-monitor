# Historische meetgegevens en periodeoverzicht

Onderdeel van [roadmap 4](https://github.com/mcslooff/home-monitor/issues/59),
na [actuele bronwaarden](dashboard-live.md). Het
[goedgekeurde dashboardcontract](dashboard-contract.md) blijft leidend.
Alleen actieve USER; ADMIN-only niet. Geen nieuwe dependency,
broker-/account-/grant-/schemawijziging of publiek ondersteunde data-API.
De code autoriseert op zichzelf geen uitrol; de later afzonderlijk goedgekeurde
lokale deployment staat onderaan.

## Verschil voor de gebruiker

Beide schermen gebruiken hetzelfde rapportage venster en dezelfde vijf ruwe
meetwaarden: temperatuur, relatieve vochtigheid, druk, gasweerstand en batterij.
De negen berekende lucht-/gaswaarden blijven alleen op actuele kaarten/detail.

- **Historische meetgegevens:** verloop van één gekozen meetwaarde in een
  grafiek. Tot 600 metingen zijn het losse meetpunten; bij meer metingen kiest
  het systeem automatisch het fijnste passende grafiekinterval. Inclusief
  minimum, maximum, gemiddelde en zichtbare meetgaten. Geen tabel of paginering
  met individuele meetrijen, ontvangsttijden of naamsnapshots.
- **Periodeoverzicht:** de gebruiker kiest zelf het **Aggregatie niveau**
  (minuut, uur, dag, week, maand, kwartaal of jaar). De grafiek volgt dat niveau;
  daarnaast staan per periode aantal metingen en minimum/maximum/gemiddelde
  voor **alle vijf** meetwaarden. Die expliciete periodestatistieken en vrije
  aggregatiekeuze biedt het historische scherm niet.

Het historische scherm biedt dus fijnere, automatisch passende detailweergave
van één verloop; het periodeoverzicht biedt vergelijkbare cijfers per gekozen
periode. Geen verschil in brongegevens of toegangsrechten.

Na de tekstopschoning heten de filters overal **Rapportage venster**,
**Meetwaarde** en, uitsluitend bij periodes, **Aggregatie niveau**.
Verwijderde toelichtingen en aanmeldteksten blijven als contract/bedieningsuitleg
in documentatie, niet als lange schermteksten. De beheerlogin heet
**Beheer aanmelden**. Deze opschoning is afzonderlijk goedgekeurd lokaal uitgerold;
zie het deploymentbewijs hieronder.

## Routes en filters

- Vanuit iedere bronkaart of brondetail: **Historische meetgegevens** →
  `/dashboard/sources/{deviceId}/history`, **Periodeoverzicht** →
  `/dashboard/sources/{deviceId}/periods`. Bronkeuze gaat via het bronoverzicht;
  het historische scherm toont de stabiele bron-ID.
- Kies één meetwaarde: `temperature`, `humidity`, `air_pressure`,
  `gas_resistance` of `battery_voltage`. Eenheden zijn °C, %, hPa, kΩ en V.
- Presets `range=1h|24h|7d|30d`: verstreken tijd, standaard 24 uur.
  Een presetrequest neemt één server-`now`. Vorig/volgend rapportage venster,
  weergavewissel en de vaste link bewaren daarna concrete
  `from`/`to`-Instants, niet een bewegend “nu”.
- Aangepast tijdvak: beide grenzen verplicht als ISO-8601 met expliciete offset,
  van inclusief tot exclusief. UTC (`Z`/`+00:00`) is toegestaan; andere offsets
  moeten voor de ingevoerde lokale tijd in Europe/Amsterdam geldig zijn.
  `2026-10-25T02:30:00+02:00` en `...+01:00` zijn verschillende tijdstippen;
  een niet-bestaande lentetijd, verkeerde lokale offset of offsetloze tijd is 400.
  Bij handmatig samenstellen van URLs moet `+` als `%2B` worden geëncodeerd;
  de formulieren doen dit en gegenereerde links gebruiken canonieke UTC-grenzen.
- Er is **één GET-formulier** met één meetwaardekeuze en één knop **Toepassen**.
  Na een presetrequest blijft **1 uur**, **24 uur**, **7 dagen** of **30 dagen**
  geselecteerd, ook bij weergavewissel, een andere meetwaarde/aggregatie,
  vernieuwen en terug/vooruit. Concrete URLs bewaren daarvoor `preset` als
  weergavemetadata naast `from`/`to`; dit rekent nooit opnieuw vanaf nu.
  Alleen bewust een nieuw snel venster kiezen rekent opnieuw vanaf nu.
  Handmatig gewijzigde grenzen gebruiken **Aangepast tijdvak**. Zonder metadata,
  bij een onbekende preset of een niet-overeenkomende tijdsduur wordt eveneens
  **Aangepast tijdvak** getoond, niet een misleidend vensterlabel.
  ISO-grenzen zijn bereikbaar via de toetsenbordbedienbare geavanceerde optie.
  De browser verstuurt nooit tegelijk `range` en `from`/`to`.
  Beide tegelijk, dubbele/onbekende parameters, ongeldige metriek/bron/cursor
  of meer dan 366 verstreken dagen geven 400. Date-only en impliciete lokale
  `datetime-local`-invoer worden niet aangeboden.
- Volledige preset-/standaardrequests worden naar een concrete URL verwezen;
  HTMX gebruikt dezelfde concrete URL via `HX-Push-Url`. Daardoor berekenen
  refresh, vaste links en terug/vooruit niet ongemerkt een nieuw “nu”.
  Ook KNMI-historie gebruikt één meetwaardekeuze, concrete URLs en dezelfde
  formulierbediening, met de bestaande vensters van één uur, 24 uur en vier dagen.
- Zonder JavaScript werkt het concrete formulier inclusief de geavanceerde
  grenzen. Snelle vensters zijn gewone GET-links voor de getoonde meetwaarde
  (en bij periodes het getoonde aggregatieniveau). Pas een gewijzigde keuze
  eerst toe voordat je zo'n link gebruikt. Er is geen verborgen, verouderde
  tweede meetwaardeselectie en geen browseropslag.
- Periodeselectie: `minute|hour|day|week|month|quarter|year`, standaard dag.
  Minuten/uren op UTC-grenzen; dag/week/maand/kwartaal/jaar volgens Amsterdam.
  ISO-weekjaar/start op maandag; kwartalen januari/april/juli/oktober.
  Meer dan 600 periodes → 400 met korter-vensteradvies, nooit stil grover.
- Tijden in grafiek/tabel zijn server-rendered Europe/Amsterdam **met offset**.
  Het `datetime`-attribuut bewaart de UTC-Instant. Filterlinks bewaren dezelfde
  bron/metric/grenzen; een gewijzigde filterselectie bevat geen oude tabelcursor.

## Actieve locatie (#104)

De bestaande hoofdnavigatie gebruikt `page` voor haar exacte startpagina en
`location` voor de bovenliggende sectie van een onderliggende pagina.
De lokale weergavekeuze krijgt `page` voor precies de getoonde weergave:

| Scherm | Hoofdnavigatie | Lokale huidige weergave |
| --- | --- | --- |
| Bronoverzicht | Meetdashboard (`page`) | Geen; bronkaarten linken naar andere weergaven |
| Actueel brondetail | Meetdashboard (`location`) | Actuele waarden |
| Sensorhistorie | Meetdashboard (`location`) | Historische meetgegevens |
| Periodeoverzicht | Meetdashboard (`location`) | Periodeoverzicht |
| Actueel KNMI-weer | KNMI-weer (`page`) | Vernieuwen uit eigen opslag (dezelfde actuele pagina) |
| KNMI-historie | KNMI-weer (`location`) | Historische KNMI-waarnemingen |

Per navigatiegroep is hoogstens één item huidig. **Vaste link** blijft een
hulplink, geen tweede huidige weergave, ook als de URL gelijk is. De actuele
bron-/KNMI-historielink vult alleen de bestaande weergavegroep aan waar een
eigen huidige link ontbrak; geen nieuw menu of clientrouter.
De bestaande actieve kleuren volgen rechtstreeks dezelfde `aria-current`-
attributen in hoofd- en subnavigatie. Filter-/livefragmenten renderen hun
markering opnieuw op de server; JavaScript-routeherkenning is niet nodig.
Rolzichtbaarheid, skiplink en focus-/historyafhandeling blijven ongewijzigd.

Verificatie: gerichte model-, HTTP-template- en Chromium-browsertests controleren
alle zes routes, fragmenten, filterwijzigingen, live vernieuwen en terug/vooruit.
De browsertest draait met en zonder JavaScript en controleert ook de skiplink,
behouden filterfocus, mobiele overflow en overeenkomst tussen actieve CSS en
`aria-current`. Een afzonderlijke disposable app/database leverde desktop-
(1440 px) en mobiele (390 px) screenshots op; actieve markering en wrapping zijn
visueel nagekeken. KNMI-import stond daarbij uit: echte KNMI-gegevens en
screenreaderuitspraak zijn niet handmatig geverifieerd. Geen live-uitrol.

## Grafiek en periodestatistieken

Lokale HTMX 4.0.2 en server-rendered SVG, zonder CDN, chartlibrary, inline
script/eval, frontend-build of browser-MQTT. Zonder JavaScript werken dezelfde
GET-formulieren, links, grafiek en tabellen.

- Raw alleen als het **hele** geselecteerde tijdvak maximaal 600 samples bevat.
  Anders de fijnste passende backendresolutie; resolutie en echt tijdvak zijn
  zichtbaar. Grafiek en samenvatting bestrijken het hele venster.
- Ruwe samples zijn punten/lijnsegmenten; geaggregeerde punten zijn
  rekenkundige samplegemiddelden met **verticale min/max-bereikmarkeringen**.
  Uitschieters blijven zichtbaar. De tekstsamenvatting geeft aantal, minimum,
  maximum en samplegemiddelde: elke meting even zwaar, geen tijdweging of
  gemiddelde-van-gemiddelden.
- Meer meetafstand dan `dashboard.stale-after` (standaard 5 minuten) breekt raw
  lijnen. Lege buckets en backend-gapmarkers breken aggregatielijnen; een
  bucket met intern meetgat staat geïsoleerd, met bereik en punt. Geen
  nulvulling of interpolatie. Constante reeksen krijgen veilige asruimte;
  coördinaten zijn eindig, zonder BigDecimal-bronwaarden eerder te converteren.
- De ruwe tabel en bijbehorende paginalink zijn op verzoek verwijderd.
  Het dashboard haalt daarvoor ook geen ongebruikte ruwe pagina meer op.
  De bestaande backend-historie-/cursorcontracten blijven intact.
- Elke periode toont count/min/max/samplegemiddelde voor **alle vijf** metrieken.
  Gemiddelde afgerond op zes decimalen, HALF_EVEN, pas na de eindberekening.
  Lege bucket: count 0, waarden `—`, niet 0. Rand-/lopende periodes heten
  gedeeltelijk wegens tijdvakclipping; geen volledigheidspercentage,
  energie-/verbruikstotaal of luchtkwaliteitsclaim.
- SVG heeft benoemde assen/eenheden/tijdgrenzen en een tekstsamenvatting.
  Grafiek en tabellen zijn horizontaal schuifbaar op mobiel; labels en
  toetsenbordfocus blijven bruikbaar. De focusbare grafiekregio heeft geen
  hover-only betekenis nodig om min/max of gaten te begrijpen.

## Responses, concurrency en begrenzing

- Geen polling op historische schermen. HTMX-filterrequests synchroniseren
  via de blijvende `history-shell` met `replace`; oude requests worden
  afgebroken en een aanvullende XHR-identiteitscheck weigert een late response.
  Focus keert terug naar het betreffende control of een passende kop.
- Netwerkfout/timeout laat eventueel de eerdere selectie staan met expliciet
  **Niet ververst**; eerdere waarden/berekentijd horen niet bij een nieuwe
  geslaagde selectie. HTTP-fouten vervangen het resultaat door een veilige
  foutmelding, niet een lege succesvolle grafiek. Sessieverval gebruikt de
  bestaande `HX-Redirect`; geen data-POST, automatische replay of foutcache.
- Geldig leeg venster van bestaande bron is 200 met empty state; onbekende bron
  404 na autorisatie. Limiet/validatiefout 400; opslag-/query-/capaciteitsfout
  503 zonder ruwe exceptiontekst. No-store, geen HX-historysnapshots of
  local/session-storage en bfcache-herautorisatie blijven gelden.
- Bekende fouten in meetwaarde, aggregatie of tijdgrenzen en overschreden
  tijd-/sample-/puntenbudgetten houden een corrigeerbaar filterformulier op
  hetzelfde scherm. De foutensamenvatting krijgt focus; velden hebben specifieke
  meldingen en gekoppelde hulptekst. Geldige bron/meetwaarde/aggregatie en de
  ingevoerde grenzen blijven behouden. Tijdvelden worden niet automatisch
  geïnterpreteerd, gecorrigeerd of naar een andere offset omgezet.
  Een preset die een querybudget overschrijdt bewaart de al opgeloste concrete
  grenzen, zodat de gebruiker datzelfde venster kan verkorten.
- Het foutscherm bevat geen grafiek die op een geslaagde nieuwe selectie lijkt.
  Corrigeren en opnieuw toepassen werkt via HTMX en gewone GET zonder JavaScript.
  Alleen allowlisted filtervelden worden teruggegeven; onbekende parameters,
  dubbele filters, autorisatie-, bron- en infrastructuurfouten houden hun
  afzonderlijke afhandeling. Onbekende meetwaarde-/aggregatieteksten worden niet
  als opties teruggekaatst. Tijdinvoer blijft begrensd tot 64 tekens per veld.
- Het historische scherm gebruikt het bestaande **50.000-samplebudget**
  voor grafieken. De zelfstandige backend-historiepagina behoudt 200.000;
  dit UI-scherm kan geen groter venster presenteren alsof de grafiek volledig is.
  Twee gedeelde readpermits vóór connectie, statement-/transactietarget 2 s
  en bestaande connect-/socketlimieten blijven onveranderd.
- Het historische scherm gebruikt nu de bestaande series-use-case zonder
  tabelquery: één read-only repeatable-read snapshot, budgetprobe en maximaal
  drie queries voor grafiek/statistieken/gaten. De eerder gecombineerde
  grafiek-plus-tabel-use-case blijft beschikbaar in de backend en getest,
  maar wordt niet langer door dit scherm aangeroepen.
- Geen nieuw index-/schemawerk. SQL blijft repository-`@Query` met gebonden
  parameters. De bestaande losse series-/periode-use-cases blijven hun
  geteste split-statistics/gaps-pad gebruiken. Tussen aparte requests
  is geen bevroren export: nieuwe metingen kunnen de grafiek veranderen.

## Verificatie filterherstel (#103)

Op 22 december 2026 lokaal geverifieerd met Java 21 en disposable rootless
Podman-data:
`mvn -B -ntp -Dit.test=AdminBrowserIT,HttpUserSecurityIT verify`.
**224 tests geslaagd**: 174 unit/architectuur en 50 HTTP-/browserintegratie,
zonder failures, errors of skips; Checkstyle en `git diff --check` slagen.

Getest: specifieke veldproblemen, offset/DST-afwijzing zonder herinterpretatie,
begrensde invoerretentie, vastgezette vensters bij querybudgetten, onderscheid
met opslag-/onverwachte fouten, full/HX-400 met corrigeerbare velden en
fout → correctie → resultaat op sensor- en KNMI-historie.
De browsertests verifiëren focus, veldkoppelingen, afwezigheid van oude grafieken
en behoud van meetwaarde/aggregatie/tijdgrenzen met en zonder JavaScript.
De aparte opslag-/broker-/migratie-integratiesuites zijn niet opnieuw gedraaid;
andere browsers en assistieve technologie zijn niet end-to-end aangetoond.
Log buiten Git: `/tmp/opencode/103-http-browser-regression.log`.
Dit bewijs autoriseert geen deployment.

## Verificatie tekstopschoning

`mvn -B clean verify -Dit.test=HttpUserSecurityIT,AdminBrowserIT`: **147 tests
geslaagd** (115 unit/architectuur + 32 gerichte HTTP-/browserintegratietests),
nul fouten/skips/Checkstyle-overtredingen; **4:11 min.** Geen nieuwe volledige
opslag-/MQTT-/migratieregressierun voor deze UI-wijziging.

Getest: verwijderde aanmeld-/dashboardteksten, nieuwe beheerheading,
uniforme filterlabels, grafiek zonder tabel/paginering, geen ongebruikte
raw-table-read, expliciet gekozen aggregatieniveau, full/HX/zonder JavaScript,
filters/focus/mobiel, oude responses, gedeelde login/logout en autorisatie.
136 lokale Markdown-links/ankers gecontroleerd. Log buiten Git:
`/tmp/opencode/home-monitor-ui-text-cleanup-verify.log`.
De uitrol gebruikt de hieronder beschreven, opnieuw geverifieerde UI-build.

## Afzonderlijk goedgekeurde uitrol van de tekstopschoning

Op 13 december 2026 op verzoek uitgerold naar `home-monitor-dev`, image
`localhost/home-monitor:uiclean-6ce49b2d8cc1`. De definitieve bronversie is opnieuw
met dezelfde gerichte opdracht geverifieerd: **147 tests geslaagd**, nul fouten/
skips/Checkstyle-overtredingen; **4:22 min.** Log:
`/tmp/opencode/home-monitor-ui-cleanup-deploy-verify.log`.
De geteste JAR is zonder herbouw gebruikt; bronmanifest en JAR-/class-/resource-
hashes gecontroleerd.

Schema/migratiebestanden V9, berekenings-/opslagbytecode, runtimeconfiguratie,
LAN/MQTT, UID/GID en secrets zijn ongewijzigd. Versleutelde backup geïsoleerd
hersteld en vergeleken; shutdown `drained=true pending=0`. Alle 42.635 bestaande
ruwe/afgeleide meetrijen, accounts/grants/reservaties/locks, migratiehistorie en
backfillcheckpoint behouden. Acht nieuwe normale `living-room`-rijen bevestigd;
geen grants, rollen of credentials gewijzigd. Vorige V9-container gestopt
bewaard als compatibele hersteloptie, zonder live restore/downgrade.

Read-only LAN-browsersmoke bevestigt opgeschoonde loginteksten, **Beheer
aanmelden**, beheer, gedeelde sessie/logout, assets, cookie-only API 401 en
ADMIN-only 403 zonder meetdata op dashboard/historie/periodes.
Live USER-weergave blijft wegens het bestaande ADMIN-only operatoraccount een
verificatiegat; de grafiek zonder tabel en nieuwe filters/labels zijn bewezen
in disposable full/HX/JS-loze browser-/HTTP-fixtures. Geen accountverruiming,
synthetische live data of privacygevoelige screenshots/traces.

Privé-uitrolrecord buiten Git:
`/home/pixy/.local/state/home-monitor/backups/deployment-uiclean-20261213T153318Z.json`.

## Historisch bewijs vóór tekstopschoning — 13 december 2026

**`mvn -B clean verify`: 192 tests geslaagd** (105 unit/architectuur + 87
integratie), nul fouten/skips/Checkstyle-overtredingen; **10:01 min.**
24 HTTP-securitycases en zes vaste Chromium-cases groen. Bestaande
Basic-/SENSOR-/MQTT-/ingestie-/replay-/opslag-/restart-/revocatiesuites groen.

- Vaste-klok-/parsercases: vier presets, DST-offsets, niet-bestaande lokale tijd,
  offsetfout, halfopen/366-daggrens, ongeldige filters, zeven expliciete periodes,
  600-limiet en cursorbinding aan bron/metric/concrete grenzen/sortering.
- Chartcases: raw-gapgrens, alle punten, extrema, geïsoleerde interne gaps,
  lege buckets, gewogen heraggregatie, constante/extreme eindige waarden en
  afwijzing boven 600 punten.
- MariaDB: gecombineerde raw-/geaggregeerde pagina's komen overeen met de
  bestaande reeks, inclusief gapinformatie, cursor en lege/onbekende bron.
  De bestaande **1.000.000-rijen/20-bronnenfixture** bewijst de gecombineerde
  50.000-sampleweergave binnen drie statements, met gelijk resultaat en echte
  bron/tijd-indexkeuze in EXPLAIN. 50.001/200.000/200.001 samples worden door
  de gecombineerde use-case na één begrensde probe afgewezen, vóór grafiek/tabel.
- MockMvc: full/HX, tabelpaginering met ongewijzigd grafiekvenster, beide
  herfstoffsets, lege data, periodewaarden, verkeerde/dubbele filters, limits,
  onbekende bron, anoniem/ADMIN-only en niet-toegestane POST.
- Chromium met én zonder JS: custom metricfilter, veilige URL, echte HTMX-swap
  met behoud van pagina/focus, vertraagde oude filterresponse versus nieuwe
  selectie, raw-pagina 100+5, periodekeuze, gedeeltelijk/empty, mobiel, veilige
  400 zonder oude grafiek en terugkeer/logout. Geen snapshots/traces of secrets.
- Coverage: regels **94,6%** (1867/1974), branches **85,2%** (878/1031),
  methoden **97,1%** (539/555), instructies **95,8%** (11034/11516).

Log buiten Git: `/tmp/opencode/home-monitor-65-full-verify.log`.
Vier CI-filtertests, 125 lokale Markdown-links/ankers en `git diff --check`
geslaagd; geen `System.out`/`System.err` in `src`.
Tijdens deze tests geen deployment of live account-/credential-/meetmutaties. Geen Testcontainers
achtergebleven. Hosted CI, andere browsers, volledige toegankelijkheidsaudit,
echte TLS/proxy/custom-contextbrowser en een nieuwe gecombineerde read/write-
loadbenchmark zijn niet voor #65 aangetoond. De miljoenrijenfixture bewijst
de begrensde readcase, geen productieprestatiegarantie of afwezigheid van
impact op schrijvers/authenticatie. Verdere hardening/belasting volgt in #66.
Moquette en de private-LAN-beperkingen blijven ongewijzigd.

## Afzonderlijk goedgekeurde lokale deployment

Op 13 december 2026 op verzoek van de eigenaar uitgerold naar `home-monitor-dev`,
image `localhost/home-monitor:ui65-9ef1a0b3dc88`. De bij deployment nog
ongepubliceerde werkversie op `feature/65-history-dashboard` is zonder herbouw uit de 192-test-build
gebruikt. Bronmanifest/JAR-hashes staan in het privé-uitrolrecord.

LAN/MQTT, UID/GID, secrets, rootcookieconfiguratie en schema V8 behouden.
Versleutelde backup geïsoleerd hersteld en op inhoud vergeleken; de oude app
sloot af met `drained=true pending=0`. Bestaande meet-/account-/grant-/migratie-
gegevens zijn onveranderd; acht nieuwe normale `living-room`-metingen bevestigd.
De vorige #64-container is gestopt bewaard voor herstel. Geen restore/downgrade
over de live database en geen live account-/rol-/credentialwijzigingen.

Read-only LAN-browsersmoke bevestigt beheerformulieren, rootcookie/legacy-expiry,
cookie-only API 401, gezamenlijke logout en de lokale live-/historie-assets.
Het bestaande ADMIN-only account krijgt 403 zonder meetkaarten/grafiek op
dashboard, historie en periodes. Live USER-weergave is daarom niet opnieuw
bewezen; dat bewijs komt uit de disposable integratie-/browserfixtures.
Geen nieuwe live accounts of rollen aangemaakt voor de verificatie.

Privé-uitrolrecord buiten Git:
`/home/pixy/.local/state/home-monitor/backups/deployment-ui65-20261213T112724Z.json`.
