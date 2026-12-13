# Historische grafieken, tijdvakfilters en periodeoverzichten (#65)

Onderdeel van [roadmap 4](https://github.com/mcslooff/home-monitor/issues/59),
na [actuele bronwaarden](dashboard-live.md). Het
[goedgekeurde dashboardcontract](dashboard-contract.md) blijft leidend.
Alleen actieve USER; ADMIN-only niet. Geen nieuwe dependency,
broker-/account-/grant-/schemawijziging of publiek ondersteunde data-API.
De code autoriseert op zichzelf geen uitrol; de later afzonderlijk goedgekeurde
lokale deployment staat onderaan.

## Routes en filters

- Vanuit iedere bronkaart of brondetail: **Historie** →
  `/dashboard/sources/{deviceId}/history`, **Periodeoverzicht** →
  `/dashboard/sources/{deviceId}/periods`. Bronkeuze gaat via het bronoverzicht;
  het historische scherm toont de stabiele bron-ID. De ruwe tabel bewaart de
  naamsnapshot per meetrij, niet een achteraf op alle historie toegepast label.
- Kies één metriek: `temperature`, `humidity`, `air_pressure`,
  `gas_resistance` of `battery_voltage`. Eenheden zijn °C, %, hPa, kΩ en V.
- Presets `range=1h|24h|7d|30d`: verstreken tijd, standaard 24 uur.
  Een presetrequest neemt één server-`now`. **Ouder/Nieuwer tijdvak**,
  tabelpaginering, weergavewissel en de deelbare URL bewaren daarna concrete
  `from`/`to`-Instants, niet een bewegend “nu”.
- Aangepast tijdvak: beide grenzen verplicht als ISO-8601 met expliciete offset,
  van inclusief tot exclusief. UTC (`Z`/`+00:00`) is toegestaan; andere offsets
  moeten voor de ingevoerde lokale tijd in Europe/Amsterdam geldig zijn.
  `2026-10-25T02:30:00+02:00` en `...+01:00` zijn verschillende tijdstippen;
  een niet-bestaande lentetijd, verkeerde lokale offset of offsetloze tijd is 400.
  Bij handmatig samenstellen van URLs moet `+` als `%2B` worden geëncodeerd;
  de formulieren doen dit en gegenereerde links gebruiken canonieke UTC-grenzen.
- Preset en aangepaste grenzen zijn **twee afzonderlijke GET-formulieren**;
  beide tegelijk, dubbele/onbekende parameters, ongeldige metriek/bron/cursor
  of meer dan 366 verstreken dagen geven 400. Date-only en impliciete lokale
  `datetime-local`-invoer worden niet aangeboden.
- Periodeselectie: `minute|hour|day|week|month|quarter|year`, standaard dag.
  Minuten/uren op UTC-grenzen; dag/week/maand/kwartaal/jaar volgens Amsterdam.
  ISO-weekjaar/start op maandag; kwartalen januari/april/juli/oktober.
  Meer dan 600 periodes → 400 met korter-vensteradvies, nooit stil grover.
- Tijden in grafiek/tabel zijn server-rendered Europe/Amsterdam **met offset**.
  Het `datetime`-attribuut bewaart de UTC-Instant. Filterlinks bewaren dezelfde
  bron/metric/grenzen; een gewijzigde filterselectie bevat geen oude tabelcursor.

## Grafiek, tabel en betekenis

Lokale HTMX 2.0.8 en server-rendered SVG, zonder CDN, chartlibrary, inline
script/eval, frontend-build of browser-MQTT. Zonder JavaScript werken dezelfde
GET-formulieren, links, grafiek en tabellen.

- Raw alleen als het **hele** geselecteerde tijdvak maximaal 600 samples bevat.
  Anders de fijnste passende backendresolutie; resolutie en echt tijdvak zijn
  zichtbaar. Grafiek en samenvatting bestrijken het hele venster, niet alleen
  de zichtbare ruwe tabelpagina.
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
- Ruwe tabel: maximaal 100 rijen plus lookahead, oplopende meettijd, met meet-/
  ontvangsttijd, naamsnapshot en exacte opgeslagen waarde op zes decimalen.
  Volgende pagina gebruikt een bron-/metric-/tijdvak-/sorteergebonden cursor.
  Geen OFFSET, totaaltelling of bevoegdheden in de cursor.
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
- Het grafiek-plus-tabelscherm gebruikt het bestaande **50.000-samplebudget**
  voor grafieken. De zelfstandige backend-historiepagina behoudt 200.000;
  dit UI-scherm kan geen groter venster presenteren alsof de grafiek volledig is.
  Twee gedeelde readpermits vóór connectie, statement-/transactietarget 2 s
  en bestaande connect-/socketlimieten blijven onveranderd.
- Eén nieuwe gecombineerde use-case levert grafiek en ruwe pagina uit **één
  read-only repeatable-read snapshot**. Bij maximaal 600 samples wordt de pagina
  uit dezelfde kleine raw reeks opgebouwd. Bij aggregatie delen statistieken
  en gapinformatie één SQL-statement, met smalle window-function-input;
  budgetprobe + gecombineerde aggregatie + ruwe pagina = maximaal drie queries.
  Bronbestaan wordt alleen bij een lege range apart gecontroleerd.
- Geen nieuw index-/schemawerk. SQL blijft repository-`@Query` met gebonden
  parameters. De bestaande losse series-/periode-use-cases blijven hun
  geteste split-statistics/gaps-pad gebruiken. Tussen aparte requests/pagina's
  is geen bevroren export: nieuwe backfill kan de grafiek veranderen; rijen
  vóór de cursor verschijnen pas na opnieuw openen van het venster.

## Lokale verificatie — 13 december 2026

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
