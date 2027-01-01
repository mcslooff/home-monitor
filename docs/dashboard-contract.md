# Meetdashboard — contract, schermflows en review (#60)

Onderdeel van [roadmap 4 / #59](https://github.com/mcslooff/home-monitor/issues/59).
**Status: D1–D5 goedgekeurd door de eigenaar op 12 december 2026;
gefaseerd geïmplementeerd.** D1 vereist uitsluitend USER; D3 omvat zeven
periodetypen en één rekenkundig samplegemiddelde waarbij elke meting even zwaar telt.
Dit akkoord autoriseert geen implementatie van vervolgissues of deployment.
Leeslaag en aggregaties horen bij #61/#62; de
[beveiligde USER-/gedeelde-sessiebasis uit #63](dashboard-security.md) is nu
beschikbaar in de code. [Actuele bronwaarden uit #64](dashboard-live.md) volgen
hetzelfde contract; [historische schermen uit #65](dashboard-history.md) sluiten
daarop aan. Geen impliciete uitrol.

Bronreview: `main` op `8ae9c8b`, na de beheerder-handoff uit #48.
Dit document wijzigt geen applicatiecode, accounts, gegevens, configuratie of
deployment. Het [beheercontract](admin-ui-contract.md) blijft de historische
roadmap-3-afspraak; het goedgekeurde D2 wijzigt het sessiepad in #63.

## 1. Basis, scope en ontbrekende onderdelen

| Bestaande basis | Betekenis voor het dashboard |
| --- | --- |
| [Measurement](../src/main/java/nl/tufa/poc/bme680/measurement/domain/model/Measurement.java) | Case-sensitive `deviceId`, stationsnaamsnapshot, UTC-meet-/ontvangsttijd, vijf exacte `BigDecimal`-waarden |
| [MeasurementRepository](../src/main/java/nl/tufa/poc/bme680/measurement/domain/port/MeasurementRepository.java) | Alleen insert/replay en exacte sleutellookup; geen bronlijst, latest, range of aggregatie |
| [Meetopslag](measurement-store.md) / Flyway V5 | Insert-only historie zonder credential-FK/cascade; index `(device_id, measured_at)`; `DATETIME(0)` en `DATETIME(3)` als UTC |
| [BrowserSecurity](../src/main/java/nl/tufa/poc/bme680/security/BrowserSecurity.java) en [BrowserSessionFilter](../src/main/java/nl/tufa/poc/bme680/security/BrowserSessionFilter.java) | ADMIN-browserchain, CSRF, controle van account-ID/status/rollen/revisie bij ieder verzoek |
| [WebSecurity](../src/main/java/nl/tufa/poc/bme680/security/WebSecurity.java) | Stateless Basic voor beheer en SENSOR-ingestie; overige routes geweigerd |
| [application.yml](../src/main/resources/application.yml) | Eén servletsession, cookiepad `/admin/ui`, idle 30 minuten; gedeelde DB-pool met begrensde connect-/socket-/statementtijd |

Deze tabel inventariseert de basis op de genoemde #60-reviewbaseline, niet de
actuele implementatiestand: #61/#62 voegden de leeslaag/aggregaties toe; #63
voegt de USER-dashboardchain toe en deelt de cookie op `/`.

Het dashboard leest uitsluitend gecommitte metingen. Live betekent opnieuw
ophalen, niet een browser-MQTT-client, pushstream of bewijs van online-status.
Nieuwe bronnen, correlaties, export/import, retentie, meetwijziging/delete,
alarmregels en een extern ondersteunde historie-API vallen buiten #59.
Moquette, firmware, HTTP-bronselectie, replay en account-/grantbeleid veranderen
niet. Geen complete topicisolatie, publieke geschiktheid of lossless delivery.

Lees-use-cases en records/ports blijven frameworkvrij; adapters verzorgen JPA,
transacties en SQL. Maatwerkqueries uitsluitend als repository-`@Query` met
gebonden parameters. Geen repositories, SQL of businesslogica in controllers/
templates. Ingestie blijft de bestaande schrijf-use-case gebruiken.

## 2. D1 — nieuwe leesbevoegdheid

**Goedgekeurd besluit:** uitsluitend actieve HTTP-accounts met de rol `USER`
mogen alle opgeslagen bronnen lezen. `ADMIN` alleen geeft geen meettoegang;
`ADMIN+USER` wel. Dit is een nieuwe bevoegdheid voor USER, niet een
rolhiërarchie, bron-ACL, MQTT-grant of per-device HTTP-binding.

| Aanvrager | Dashboarddata | `/admin/ui` | Bestaande Basic-API / ingestie |
| --- | --- | --- | --- |
| Anoniem | Loginredirect; geen data | Bestaand logincontract | Bestaand 401/403-contract |
| Alleen USER | Lezen | 403 | Geen impliciete ADMIN/SENSOR |
| Alleen ADMIN | 403 | Beheren | ADMIN, niet impliciet USER/SENSOR |
| Alleen SENSOR | 403 | 403 | Alleen bestaande SENSOR-operaties |
| Gecombineerde rollen | Alleen lezen als USER aanwezig is | Alleen met ADMIN | Alleen expliciete rollen |
| MQTT DEVICE/SERVICE | Geen HTTP-login | Geen | Geen HTTP-credentials |
| Disabled/verwijderd account of verouderde revisie | Oude login ongeldig; opnieuw aanmelden | Zelfde accountcontrole | Actuele Basic-controle blijft gelden |

Geen filter of bron-ID kan deze rechten uitbreiden. Autorisatie gaat vóór
bronlookup/validatie, zodat onbevoegden geen bronbestaan kunnen afleiden.
Geen login-/accountaanmaak, zelfregistratie of rolwijziging door het dashboard.
Een USER verliest niet vanzelf toegang wanneer alleen ADMIN wordt ingetrokken
maar USER behouden blijft: de oude sessie vervalt, een nieuwe USER-login mag lezen.
USER intrekken blokkeert meettoegang ook als ADMIN behouden blijft. Een ADMIN
krijgt niet automatisch USER toegekend: een rolwijziging blijft een afzonderlijke,
expliciete beheeractie, geen neveneffect van dashboardlogin of uitrol.

## 3. D2 — gedeelde browserlogin, expliciete cookieverruiming

**Goedgekeurd besluit:** één bestaande in-memory servletsession/securitycontext
hergebruiken voor dashboard en beheer. Cookiepad wordt expliciet `/` (of de
appcontext-root), **niet** een tweede cookie met dezelfde naam op een ander pad.
Zelfstandige sessies zouden extra sessiebeheer/isolatie vereisen; alleen een
tweede securitychain of twee gelijknamige cookies biedt die isolatie niet.

- Bestaande `/admin/ui/login` en POST-login blijven bestaan, met vaste
  succesbestemming `/admin/ui`. Nieuwe `/dashboard/login` heeft vaste
  succesbestemming `/dashboard`. Geen vrij `returnUrl` of externe redirect.
- Eén login werkt in beide interfaces, maar iedere route controleert haar eigen
  rollen: een USER-sessie levert op beheer nog steeds 403. Alleen login/assets
  expliciet openbaar; geen brede `/admin/**`- of `/dashboard/**`-permit.
- POST `/admin/ui/logout` en POST `/dashboard/logout` invalideren de gedeelde
  sessie en cookie: afmelden op één plek meldt **beide** interfaces af.
  Een restart verwijdert alle logins. Geen remember-me of sessiedatabase.
- Sessiefixatiebescherming, 30 minuten idle, HttpOnly, SameSite=Lax, geen Domain,
  Secure bij HTTPS. Bij vertrouwde TLS-terminatie expliciete secure-cookie/proxy-
  configuratie; geen willekeurige forwarded headers vertrouwen.
  Idle betekent hier **geen sessieverzoeken**, niet geen menselijke invoer:
  een zichtbaar automatisch verversend dashboard houdt de gedeelde login, ook
  de ADMIN-login, actief. Verborgen tabs pauzeren polling; sluit de pagina of
  meld expliciet af op een onbeheerde werkplek. Geen absolute sessielevensduur
  of afzonderlijke beheer-idletimer suggereren; dit gevolg is onderdeel van D2.
- Bij de eenmalige padwijziging oude `/admin/ui`-cookie expliciet expireren naast
  de nieuwe rootcookie; bestaande browsers moeten opnieuw aanmelden. Test dat
  geen dubbelzinnige sessiecookie na upgrade of logout overblijft. Ook een later
  goedgekeurde rollback moet dit meenemen, niet alleen het image terugzetten.
- Rootpad betekent dat de browser de cookie ook bij API-paden verstuurt.
  De stateless Basic-chain mag daar **geen** sessiecontext accepteren/opbouwen.
  Bewijs cookie-only → 401, cookie + ongeldige Basic → geen sessiefallback,
  en geldige Basic → alleen de Basic-gebruiker/rechten. Ook foutdispatches en
  niet-ondersteunde routes mogen geen data lekken.
- Hergebruik van accountcontrole betekent niet hergebruik van hard-coded
  `/admin/ui/login`-redirects: responses moeten de aangevraagde UI herkennen.
  Ieder volledig verzoek, fragment en eventuele toekomstige interne dataresponse
  controleert account-ID, enabled, rollen en persistente sessierevisie opnieuw.
- Iedere passwordreset en echte rol-/statuswijziging invalideert oude logins bij
  hun volgende request; lock→unlock herstelt ze niet. Lopende requests worden
  niet terugwerkend teruggedraaid. DB-fout bij autorisatie → veilige 503, geen
  gecachte toegang, ook niet als meetdata nog beschikbaar is.
- CSRF blijft op login/logout en alle browsermutaties, ongeacht contenttype of
  HX-header. Alleen GET/HEAD voor meetdata; overige methoden geen nieuwe bevoegdheid.
- `Cache-Control: no-store`, `Vary: HX-Request`, geen HTMX-historysnapshots of
  serviceworker-/local-/session-storagecache van meetdata. Een niet-geheime
  HTMX-padmarker is toegestaan. Bfcache-herstel herlaadt en autoriseert opnieuw;
  dit wist geen browserinterne caches, screenshots of passwordmanager.
- Sessieverval: gewone pagina naar passende login; HTMX expliciete
  `HX-Redirect`, geen geneste loginpagina of automatische POST-replay.
  CSP/escaping en geredigeerde foutmeldingen blijven van kracht.

Dit verruimt bewust de cookieverzending op dezelfde vertrouwde host, niet het
API-authenticatiecontract. Cookies zijn niet poortgebonden; beoordeel daarom ook
andere apps met een root-JSESSIONID op dezelfde host. De goedgekeurde verandering
is geïmplementeerd in #63, zonder de bestaande devinstallatie te wijzigen.

## 4. Schermen, routes en responses

Voorgestelde routes; alle data-GET's vereisen D1, óók directe HX-requests.

| Route | Gedrag |
| --- | --- |
| GET/POST `/dashboard/login` | Loginformulier/verwerking met CSRF; alleen veilige vaste meldingen |
| POST `/dashboard/logout` | CSRF, gedeeld afmelden, naar dashboardlogin |
| GET `/dashboard` | Gepagineerd live bronoverzicht; volledige pagina of hetzelfde overzichtsfragment |
| GET `/dashboard/sources/{deviceId}` | Nieuwste meting van één bron en links naar historie/periodes |
| GET `/dashboard/sources/{deviceId}/history` | Eén metriek, grafiek en tabel; parameters `metric`, `range` of `from`/`to`, `cursor` voor tabel |
| GET `/dashboard/sources/{deviceId}/periods` | Minuut/uur/dag/week/maand/kwartaal/jaar, `period`, `from`/`to`, statistieken voor de vijf metrieken |
| GET `/dashboard/assets/**` | Alleen lokaal vastgezette JS/CSS; geen account-/meetgegevens |

Geen los JSON-grafiekendpoint nodig voor server-rendered SVG. Komt er later
toch een interne dataroute, dan valt die onder exact hetzelfde security-,
cache-, range- en querybudget; geen publieke API/CORS of Basic-dashboardlogin.

Flow: login → bronoverzicht → bron → historie of periodes → filters als GET.
Gewone navigatie houdt URL/titel actueel. Filterformulier werkt zonder JavaScript;
HTMX vervangt alleen het resultaat en behoudt labels/focus. Geen geneste pagina's,
oude response over een recentere filterkeuze of automatische data-POST.
Bij een nieuwe filterselectie vervalt de oude tabelcursor.

Eén live-overzichtrequest ververst uitsluitend de zichtbare bronpagina, niet een
request per kaart. Brondetail ververst alleen eigen actuele waarden. Historie/
periodeoverzicht pollt niet. Zonder JS een gewone vernieuwlink.
ADMIN ziet een link naar beheer; USER geen beheerknoppen (de backend blijft leidend).

## 5. Bronidentiteit en actualiteit

- Broncatalogus = unieke `measurement.device_id` uit bestaande historie,
  hoofdlettergevoelig en gesorteerd in dezelfde binaire volgorde als de index.
  Cursor = laatste bron-ID; maximaal 25 zichtbare bronnen + één lookahead (bijgesteld in #180).
  Geen join op credentials, geen N+1-latest-query per bron en geen totaalaantal
  waarvoor iedere pollingronde alle historie telt.
- Naam is de `station_name` van de nieuwste meting op `measured_at`, uitsluitend
  label naast de stabiele bron-ID. Namen hoeven niet uniek te zijn; geen
  naamswijziging terugschrijven of historie herlabelen. Bronpaden valideren het
  bestaande formaat `[A-Za-z0-9_-]{1,64}`, met veilige URL-encoding/escaping.
- Verwijderde/disabled MQTT-identiteiten en HTTP-aangeleverde bronnen blijven
  leesbaar. Een geprovisioneerd DEVICE zonder meetrij staat niet in de catalogus;
  lege database toont “Nog geen meetgegevens”, niet alle accountnamen.
- Latest = grootste `measured_at` per bron, met waarden/naam/`received_at` van
  **dezelfde rij**. Insert-ID of recent ontvangen backlog bepaalt latest niet.
  “Ontvangen op” is niet “laatste contact”; we voegen geen brokerhealthquery toe.
- Neem per response één UTC-`now`. Ouderdom = `max(0, now - measured_at)`;
  toon een toekomstige meettijd expliciet als klokafwijking. Ook oude data die
  nu pas ontvangen is, wordt niet als actuele meting gepresenteerd.
- Standaard stale bij ouderdom **groter dan 5 minuten**, instelbaar als positieve
  duur. Geen “online/offline”-badge of automatische aanname van sensorinterval.
  Ook een verse waarde bewijst geen continue verbinding of volledige aflevering.
- Toon afzonderlijk meettijd, ontvangsttijd, berekend-op/servertijd en laatste
  geslaagde dashboardverversing. Bij uitval blijven oude waarden hoogstens met
  duidelijke “niet ververst”-melding zichtbaar, nooit met een nieuwe succestijd.
  Query's binnen één response gebruiken een consistent read-snapshot; geen
  snapshotbelofte tussen aparte verversingen of tabelpagina's.

## 6. D3 — tijd, buckets, numeriek contract

**Goedgekeurd besluit:** queries als `Instant`/UTC met halfopen interval `[from,to)`;
UI-tijdzone vast `Europe/Amsterdam`, zichtbaar vermeld. Geen nieuwe database-
timezoneconversie: behoud expliciete UTC-mapping uit de opslagadapter.

### Tijdvak en grenzen

- Default historie: 24 verstreken uren, `to = now` vastgelegd aan begin van de
  request. Presets 1 uur/24 uur/7 × 24 uur/30 × 24 uur zijn verstreken tijd,
  niet impliciet lokale kalenderdagen.
- Links/formulieren bewaren concrete ISO-8601 grenzen met expliciete offset,
  niet een relatieve “nu”-cursor. Zonder presets beide grenzen verplicht;
  gelijktijdige preset én custom-grenzen is 400. `from < to`.
- Geen offsetloze ambigue lokale tijd accepteren. Een formulier mag lokale
  tijden aanbieden, maar moet bij de teruggezette klok de bedoelde offset laten
  kiezen; een niet-bestaande lentetijd of ontbrekende keuze geeft 400.
  De server valideert offset tegen de gekozen vaste zone bij lokale invoer.
- Maximaal 366 verstreken dagen per query, ook voor periodeoverzichten.
  Date-only invoer voor kalenderperiodes wordt eerst naar lokale daggrenzen
  vertaald en daarna aan deze UTC-limiet getoetst. Oudere historie blijft via een
  ander venster bereikbaar; geen retentie of koppeling aan huidige admissiongrens.
- Toegestane grenzen binnen het opslagbereik; default `to=now` sluit meetrijen
  op/na die grens uit. Een kleine toekomstmeting kan dus al op latest staan maar
  pas later in het standaard historische venster vallen. Expliciete toekomst-
  vensters geven lege data waar niets is opgeslagen, geen verzonnen punten.

### Resolutie en statistieken

- Eén gekozen metriek per grafiek; maximaal **600** raw samples of buckets.
  Raw alleen als de volledige geselecteerde reeks binnen 600 samples past.
  Anders kies vóór de dataquery de fijnste passende resolutie uit
  1/5/15 minuten, 1/6 uur, lokale dag, ISO-week, lokale maand, lokaal kwartaal,
  lokaal jaar.
  Aantal intersecterende buckets, inclusief gedeeltelijke randen, telt mee.
- Minuten/uren op vaste UTC-grenzen; dag/week/maand/kwartaal/jaar op lokale kalendergrenzen
  in Europe/Amsterdam. ISO-week start maandag met correct ISO-weekjaar.
  DST-dagen bevatten 23/25 uur; beide lokale 02:00-uren hebben verschillende
  offsets in labels. Geen vaste 86400-seconden-aanname voor kalenderdagen.
- Alle buckets snijden eerst met `[from,to)`; rand-/lopende periodes heten
  “gedeeltelijk”. `period=minute|hour|day|week|month|quarter|year` toont maximaal
  dezelfde 600 periodes, met statistieken voor alle vijf metrieken.
  Kwartalen starten op 1 januari/april/juli/oktober; jaren op 1 januari, lokale
  middernacht, geen boekjaar. De grens van 366 verstreken dagen blijft gelden.
  Een expliciet gekozen periode wordt niet stil grover gemaakt: meer dan 600
  periodes geeft 400 met korter-vensteradvies.
- Statistieken per bucket/periode: aantal metingen, minimum, maximum en één
  **rekenkundig samplegemiddelde**: som van meetwaarden gedeeld door het aantal
  samples. Iedere meting telt even zwaar, ongeacht tijdsafstand of meetfrequentie.
  Geen afzonderlijke gemiddeldekolom, tijdweging of interpolatie voor statistieken.
  Geen volledigheidspercentage zonder samplingcontract.
  Heraggregatie: `sum/count` of aantoonbaar equivalente gewogen berekening,
  nooit ongewogen gemiddelde van bucketgemiddelden.
- Gebruik `BigDecimal` tot presentatie; controleer database-AVG-/SUM-precisie.
  Gemiddelde afronden op 6 decimalen, `HALF_EVEN`, pas na de eindberekening.
  Grafiekcoördinaten mogen daarna naar eindige getallen, niet de bronwaarden.
  UI standaard 2 decimalen, batterij 3; tabel kan de exacte opgeslagen 6 tonen.
  As/tabel vermelden C (weergave °C), %, hPa, kOhm (kΩ), V.
- Temperatuur, vochtigheid, druk, gasweerstand en batterij zijn geen optelbare
  verbruikstellers: geen totalen/energie- of luchtkwaliteitsclaims.
  Gasweerstand blijft gasweerstand, geen geconstrueerde “luchtkwaliteitsscore”.
- Lege buckets: count 0, min/max/avg afwezig, niet 0. Tabel “geen metingen”;
  SVG tekent geen waarde. Voor raw samples een lijnbreuk bij meetafstand groter
  dan de ingestelde stale-duur; voor buckets een breuk bij lege bucket of een
  tussenliggende sampleafstand boven die duur. Bewaar daarvoor eerste/laatste
  sampletijd en een gap-indicatie per bucket, niet alleen AVG.
  Binnen een bucket met gap geen ononderbroken gemiddelde-lijn suggereren.
- Downsampling toont gemiddelde met min/max-band of losse bereikmarkeringen,
  nooit alleen AVG die uitschieters verbergt. Label gekozen resolutie, counts en
  eventuele gaps; geen interpolatie van ontbrekende punten.

## 7. D4 — concrete query-, paging- en pollingbudgetten

**Goedgekeurd budget voor #61/#62/#64; nog te bewijzen, geen prestatiegarantie:**

| Budget | Afspraak |
| --- | --- |
| Bronoverzicht | Maximaal 25 bronnen, binaire keysetcursor, één lookahead; geen globale count |
| Historietabel | 100 rijen/pagina, één lookahead, `measured_at` keyset binnen bron/range, geen grote OFFSET |
| Grafiek / periodes | 600 samples/buckets; nooit stil afkappen alsof het hele interval getoond is |
| Tijdvak | Maximaal 366 dagen/request; automatisch fijnste passende bucketresolutie |
| Ruwe rijen per bron/range | Historiepagina's: maximaal 200.000; reeksen en periodeoverzichten: maximaal 50.000 onderliggende samples; groter → 400 met korter-vensteradvies |
| DB-werk per datarequest | Maximaal 3 begrensde meetqueries, één read-only snapshot; geen N+1 of onbeperkte preflight |
| Reads tegelijk | Hoogstens 2 dashboard-data-use-cases per applicatie, permit vóór connectie; geen queue/inline retry |
| SQL / transactie | Statementlimiet maximaal bestaande 2 s; read-transactietarget 2 s, bestaande connect-/socketlimieten niet verruimen |
| Live refresh | 10 s tussen afgeronde requests, één in flight per zichtbare view, geen kaart-per-request |
| Foutbackoff | 20/40/80 s, cap 80 s; succes terug naar 10 s, verborgen tab pauzeert |

[#181 — gevoelstemperatuur](apparent-temperature.md) berekent twee afzonderlijke
actuele readmodelindicaties uit reeds geladen broninvoer. Dit voegt geen query,
bronrij, historie-/periodefilter, timer of providerrequest toe. De negen
opgeslagen #75-afgeleiden blijven opslag-only; deze nieuwe uitzondering is
expliciet gedocumenteerd. Sensoren krijgen alleen na exacte binnenplaatsings-
configuratie een extra tegel; KNMI behoudt eigen stationtijd en veldstatussen.

Het rijbudget is geen database-`COUNT(*)` over onbeperkte historie: doe een
begrensde indexprobe tot 200.001 sleutels voor historiepagina's en 50.001 voor
reeksen/periodeoverzichten, waarna binnen hetzelfde snapshot geaggregeerd kan
worden. Raw-versus-bucketkeuze gebruikt eveneens een begrensde
probe of hergebruikt de budgetprobe; geen volledige metingenlijst voor die keuze.
Implementatie moet aantonen dat dit binnen drie queries past en geen
credentiallookup per meetrij vereist. Voor broncatalogus/latest-overzicht geen
globale preflight die zelf alles scant; gebruik het bestaande indexplan en
statementlimiet, en verifieer op de volledige representatieve dataset.

De samplelimiet is een logische rangegrens, geen garantie over fysieke DB-pages/
optimizerwerk. Ook binnen dat budget kan SQL time-out geven → 503, nooit
gedeeltelijke “geslaagde” grafiek. Verboden: een engine-rowlimit met stil
gedeeltelijk aggregatieresultaat. Op te grote vensters helpen minder SVG-punten
niet; vraag een kleiner venster. Een jaar aan hoge meetfrequentie hoeft dus niet
in één request beschikbaar te zijn.

Queries gebruiken index/selectieve projections; extra index alleen met EXPLAIN/
meetbewijs via **nieuwe** additive Flyway-migratie. Geen materialized rollupstore,
achtergrondjob, aparte pool of onbeperkt cachemechanisme als stil extra werk.
Zijn deze budgetten niet haalbaar, pauzeer en herreview D4 in plaats van grenzen
te verruimen of opslag opnieuw te ontwerpen.

Twee permits reserveren niet vanzelf DB-capaciteit voor acht schrijvers plus
authenticatie. Vergelijk bij verificatie lees-/write-/identitygedrag; de
bestaande begrensde afwijzingen blijven mogelijk. Geen claim van nul vertraging
of harde end-to-endlimiet van 2 s: connectie, socket, rollback en cleanup tellen
mee. Queries houden geen locks op beheerlocks; logging geeft geen SQL/meetpayloads.

Binnen één response coherent snapshot; tussen pagina's kunnen nieuwe/backfill-
rijen verschijnen. Keyset voorkomt herhaling van al gepasseerde sleutels, niet
een databasebreed bevroren export: een later ingevoegde oudere rij zie je na
herladen van het venster. Cursor is gebonden aan bron/range/metric/sortering,
wordt gevalideerd en geeft geen bevoegdheden; malformed/mismatched cursor → 400.

Bij verborgen tab geen polls; bij terugkeer één normale refresh, geen inhaalburst.
401/loginredirect, 403 of ongeldige sessie stopt polling en toont/navigereert
passend; tijdelijke 503 volgt backoff. Abort/ignore verouderde HX-responses bij
navigatie of filters. JS-loze versie heeft geen timer maar dezelfde limieten.

## 8. D5 — presentatie, fouten en veilige diagnostiek

**Goedgekeurd besluit:** Thymeleaf met lokale HTMX, server-rendered SVG voor één metriek en
een leesbare HTML-tabel/tekstsamenvatting. Geen nieuwe grafiekdependency,
Node-/SPA-build, CDN, inline-script/eval of CORS. Eigen kleine lokale JS alleen
voor pollingzichtbaarheid/foutgedrag; gewone GET-formulieren blijven bruikbaar.
Herbruik labels, skip-link, toetsenbordfocus en responsive styling zonder
beheer- of credentialgegevens voor USER te renderen.

| Situatie | Response en veilige vervolgstap |
| --- | --- |
| Geen ingelogde geldige sessie | Passende loginredirect; HX krijgt expliciete navigatie, geen meetdata |
| Actuele gebruiker zonder USER (ook ADMIN-only) | 403; geen bronlookup of pollherhaling |
| CSRF ontbreekt/ongeldig bij login/logout | 403; nieuw formulier, beveiliging niet uitschakelen |
| Ongeldige bron-ID/metric/range/cursor, te groot venster/rijbudget | 400 met veilige veld-/limietmelding; pas filters aan, geen ruwe exceptiontekst |
| Geldig gevormde maar onbekende bron | 404 na autorisatie; terug naar bronoverzicht |
| Bestaande bron, geen punten in venster | 200 met expliciete lege toestand, geen fictieve nul of 404 |
| Lege database | 200 “Nog geen meetgegevens”, geen accountinventaris |
| Oudere waarde / toekomstige meettijd | 200 met stale-/kloklabel en echte tijden, geen “online”-claim |
| DB-, autorisatieopslag-, querytimeout- of read-capaciteitsfout | 503; geen leeg succes of bijgewerkte succestijd; begrensde backoff waar toepasselijk |

Voor GET geen mutatie-409-herstel nodig: dashboard muteert geen meet-/accountdata.
Herhalen is alleen opnieuw lezen; het creëert geen backlog of ingestieretry.
Volledige pagina/fragment gebruiken dezelfde validatie, rechten en foutcodes.
Meetfout en accountcontrolefout krijgen vaste, niet-gevoelige uitleg.
Geen credentials, hashes, SQL, database-exceptions of volledige meetpayloads in
URLs/logs; bron-ID/tijd/metric zijn wel zichtbare filtermetadata, geen secrets.
Geen screenshots/traces/HAR/video/storage-state van echte login of huisdata.
Private-LAN-/TLS-grenzen uit het [runbook](operations.md) blijven gelden.

## 9. Toetsbaar bewijs en taakverdeling

| Grens | Geschikt bewijs / vervolg |
| --- | --- |
| Bron-ID/cases, latest/backlog, label uit dezelfde rij, deleted identity, keyset | #61: policy/adapter en disposable MariaDB; geen write-/identitymutatie door reads |
| UTC/DST, schrikkeljaar, ISO-weekjaar, kwartalen/jaren, halve buckets, count/samplegemiddelde/rounding/gaps | #62: vaste klok en numerieke expected values; DB-session-/JVM-zone onafhankelijk |
| D1-matrix, cookie-upgrade/logout, stale revision, HX/CSRF, API cookie-vs-Basic | #63: gerichte MockMvc-/securitycases, bestaande sessie-/lifecyclefixtures hergebruiken |
| Eén poll/view, verborgen tab, backoff, stale/future/foutstatus | #64: gecontroleerde klok/timer/policy; geen lange wall-clock sleeps |
| Filters/URL, SVG-min/max/gaps, tabel/focus/mobiel, JS-loze fallback | #65/#66: templates en kleine vaste Playwright Java-smoke |
| Grenzen, plans en belasting | #61/#62/#66: zie representatieve meting hieronder |
| Ingestie/replay/admin/Basic compatibel; historie behouden | #66: bestaande suites + gerichte nieuwe regressies; volledige `mvn -B clean verify`, Checkstyle/coverage |
| Bediening, herstel, deploybesluit en gaten | #67: runbook/register, geen impliciete live acties |

De [verificatiematrix en meetopzet van #66](dashboard-verification.md) sluiten
aan op de later door de eigenaar goedgekeurde tekstopschoning: historie toont
geen ruwe meetrijtabel meer; periodestatistieken en backend-history blijven
bestaan. De lees-, autorisatie- en tijdgrenzen veranderen daardoor niet.

Representatieve queryverificatie uitsluitend op disposable MariaDB 11.8:
1. Bouw **1.000.000 meetrijen over 20 bronnen** met ongelijke volumes, plus
   een kleine fixture met meer dan 25 bronnen voor cataloguspaginering.
   Neem sparse buckets, case-distincte IDs en vertraagde inserts op.
2. Meet cold en warm bronlijst/latest, raw pagina, maximale 600-bucketquery en
   periodeoverzicht, ook rond 50.000/50.001 samples (historie: 200.000/200.001). Registreer hardware,
   datasetverdeling, EXPLAIN, SQL-aantal, respons-/punt-/rijaantallen en tijden.
   Streef bij deze referentiedataset naar p95 ≤ 1 s voor warme datarequests
   (minimaal 20 waarnemingen per representatieve query); geen universele SLA.
   Cold gedrag en timeouts apart melden, niet wegmiddelen.
3. Vergelijk baseline met twee gelijktijdige dashboardreads, één normale
   opslagaanroep en één accountcontrole; een derde read moet snel vóór SQL als
   503 afwijzen, niet wachten op een leesqueue. Controleer vrijgave bij fouten/
   interrupt en dat de normale write-/identityprobes blijven slagen.
   Dit bewijst geen gedrag onder onbeperkte clients of maximale acht writers.
4. Niet gehaald? Vastleggen en plan/index verbeteren of D4 opnieuw laten
   beoordelen; geen stille vergroting van timeouts/limieten. Bestaande globale
   statementlimiet is geen op zichzelf gemeten responsebudget.

Geen extra browserpermutaties voor alle DB-grenzen; gebruik de bestaande
gedeelde testserver met aparte databases. Serverbrede uitval apart, tests serieel,
JUnit-methoden met `test`-prefix. Testgegevens/klokken disposable, geen live
account-/credentialwijziging, netwerkprobe of belastingsproef op `home-monitor-dev`.
Geen cross-device publishing, wildcard subscriptions, ongeautoriseerde retained
writes of broker-bypass-tests. Andere browsers, echte TLS/proxy, volledige
toegankelijkheid en herstel na disk-/stroomverlies blijven expliciete gaten
tenzij een afzonderlijke taak ze daadwerkelijk aantoont.

## 10. Reviewstatus en afronding #60

| Keuze | Afspraak | Status |
| --- | --- | --- |
| D1 | Alleen USER leest alle opgeslagen bronnen; ADMIN-only niet, ADMIN+USER wel; beheer blijft ADMIN-only | **Goedgekeurd, aangepast** |
| D2 | Gedeelde login/rootcookie, gezamenlijk logout, polling houdt ook een gedeelde ADMIN-sessie actief; migratie/API-regressies | **Goedgekeurd** |
| D3 | UTC halfopen queries, Europe/Amsterdam; minuut/uur/dag/week/maand/kwartaal/jaar; count/min/max en één samplegemiddelde, elke meting even zwaar | **Goedgekeurd, aangepast** |
| D4 | Concrete range/rij/punt/poll/query/concurrencybudgetten en meetplan | **Goedgekeurd** |
| D5 | Lokale server-rendered SVG + tabel, HTMX, geen grafiekdependency | **Goedgekeurd** |

De eigenaar heeft op 12 december 2026 expliciet D1 aangepast naar alleen USER,
D2/D4/D5 goedgekeurd en D3 uitgebreid naar zeven periodetypen. Daarna heeft de
eigenaar verduidelijkt dat het afzonderlijke gemiddelde vervalt: alleen het
rekenkundige samplegemiddelde, waarbij iedere meting even zwaar telt.
De reviewblokkades D1–D5 zijn daarmee opgeheven.
Tijdens #62 heeft de eigenaar expliciet ingestemd met een D4-bijstelling:
**50.000 samples voor reeksen en periodeoverzichten**, na timeouts op de
200.000-sample-aggregatiecase. Historiepagina's behouden 200.000; SQL-/transactie-
en driverlimieten blijven ongewijzigd. Prestatieverbeterende indexvoorstellen
zijn toegestaan, maar worden niet zonder meetbewijs of als live wijziging
ingevoerd. Zie [aggregatieverificatie en indexafweging](measurement-aggregations.md).
Dit akkoord autoriseert geen implementatie van andere issues of deployment.

Documentatieverificatie op 12 december 2026: bronreview tegen bovengenoemde
klassen/configuratie en #48-handoff; **88 lokale Markdown-links/ankers** in
README en docs gecontroleerd, `git diff --check` geslaagd.
Alleen Markdown gewijzigd; geen Maven-/browser-/performancetests opnieuw
uitgevoerd. Het meetplan hierboven moet nog worden uitgevoerd door de vervolgissues.
Geen live logins, account-/credentialmutaties, databasequeries of uitrol voor #60.
