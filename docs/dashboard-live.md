# Actuele bronwaarden en begrensde verversing (#64)

Vervolg in uitvoering: [gezamenlijk tegeldashboard voor Sensor, KNMI en
Remeha (#170)](dashboard-tiles.md). Dat document beschrijft de nieuwe
overzichtsselectie en browserlokale groepstijden; onderstaande afspraken
blijven de historische basis en de basis voor het volledige sensordetail.

Onderdeel van [roadmap 4](https://github.com/mcslooff/home-monitor/issues/59),
na de [USER-/sessiebasis uit #63](dashboard-security.md). De afspraken uit het
[dashboardcontract](dashboard-contract.md) blijven leidend. Alleen actieve USER;
ADMIN-only heeft geen meettoegang. Geen account-/grant-/broker-/schemawijziging,
nieuwe dependency of publieke API.
De implementatie autoriseert op zichzelf geen uitrol; de later afzonderlijk
goedgekeurde lokale deployment staat onderaan.

## Bediening en betekenis

- `/dashboard` toont maximaal **25 bronnen** met één lookahead; “Volgende
  bronnen” bewaart de binaire keysetcursor `after`. Terug naar het begin is
  gewone navigatie. Iedere bronlink opent `/dashboard/sources/{deviceId}`.
- Bron-ID blijft stabiel; naam, vijf waarden en ontvangsttijd komen uit dezelfde
  laatst **gemeten** rij. Een later ontvangen oudere meting zet de kaart niet terug.
  Temperatuur °C, vochtigheid %, druk hPa en gasweerstand kΩ hebben twee decimalen;
  batterij V drie, HALF_EVEN, pas bij presentatie.
- De afzonderlijk goedgekeurde [berekende luchtwaarden](calculated-air-values.md)
  voegden oorspronkelijk acht modelbenaderingen toe op actuele kaarten/detail.
  #75 bewaart die plus gecompenseerde gasweerstand in dezelfde bronrij; geen
  extra leesquery of runtimeberekening. Humidex is een index en WBGT een
  schaduwschatting, geen veiligheidsmeting. De oorspronkelijke acht zijn
  afzonderlijk goedgekeurd lokaal gedeployd; #75 is later met een afzonderlijk
  goedgekeurd onderhoudsvenster en afgeronde backfill uitgerold.
- #181 voegt een afzonderlijke [gevoelstemperatuurindicatie](apparent-temperature.md)
  toe: alleen voor expliciet aangewezen binnensensor-ID's (initieel
  `living-room`) en voor KNMI Rotterdam Airport in de schaduw. Dit is een
  expliciete readmodeluitzondering uit reeds geladen invoer; de negen
  opgeslagen sensorafgeleiden blijven ongewijzigd. Geen extra query,
  pollingloop of gevoelstemperatuurhistorie; één decimaal °C, HALF_EVEN.
  Stale/future en tijdstempels blijven van de afzonderlijke bron afkomstig.
- Meet- en ontvangsttijd zijn zichtbaar in **Europe/Amsterdam**, met UTC-offset.
  Het `datetime`-attribuut bewaart de UTC-Instant. Berekentijd en ververssucces
  blijven metadata, zonder de op verzoek verwijderde toelichtingsparagrafen.
  Ontvangsttijd is geen “laatste contact”.
- Eén serverkloklezing per response; meetouderdom is nooit negatief. Een
  toekomstige meettijd krijgt expliciet een klokafwijkingslabel en ouderdom 0.
  Verouderd betekent strikt ouder dan 5 minuten. Configureer eventueel
  `dashboard.stale-after` / `DASHBOARD_STALE_AFTER` als positieve ISO-duur,
  bijvoorbeeld `PT5M`; nul/negatief is een startupfout.
- “Recente meting” is **geen** online-/verbindingsstatus, brokerhealth of
  volledigheidsclaim. Oude backlog die nu wordt ontvangen blijft oud.
- Een lege pagina toont “Nog geen meetgegevens”; onbekend detail geeft 404 na
  autorisatie, ongeldige bron-ID/cursor 400. Opslag-/timeout-/readcapaciteitsfout
  geeft veilige 503, niet leeg succes of een nieuwe succestijd.
- Zonder JavaScript werken dezelfde pagina's, bronlinks, paginering en
  **Vernieuwen** als gewone GET. Geen data-/accountmutaties.
- [Historische grafieken en periodeoverzichten uit #65](dashboard-history.md)
  zijn bereikbaar via de bronkaarten/-details. De oorspronkelijke #64-baseline
  bevatte deze nog niet; historische schermen pollen niet.

## Polling en fouten

Lokale HTMX 4.0.2 en `dashboard.js` verversen uitsluitend de zichtbare pagina
of het gekozen brondetail; geen requests per kaart, browser-MQTT of externe assets.
De persistent blijvende view heeft één timer en hoogstens één request in flight.

### Waarderichting en eenheden

De badge luidt **Recente meting**, zonder de tekst “Geen verbindingsstatus.”.
Eenheden staan achter zowel gemeten als berekende waarden; Humidex behoudt
`index` en WBGT de naam `WBGT-schaduwschatting`. Bij niet-berekenbare/onverwerkte
waarden wordt geen eenheid als onderdeel van een fictief getal getoond.

Bij automatische en handmatige JS-verversing krijgen alle vijf gemeten en negen
berekende waarden een pijl achter de eenheid: ↑ hoger, ↓ lager, → gelijk aan de
**vorige succesvol weergegeven verversing van dezelfde bron en meetwaarde**.
De vergelijking gebruikt exact de getoonde decimalen, dus een niet-zichtbare
afrondingswijziging geeft geen misleidende richting. BigInt-decimaalvergelijking
voorkomt verlies bij grote gecompenseerde gaswaarden; geen floatverschillen.
Dit is een richting sinds verversing, geen vergelijking met de vorige
database-meetrij of een uitspraak over gezondheid/meetkwaliteit.

Eerste weergave, nieuwe/teruggekeerde bron of ontbrekende vorige/huidige waarde:
geen pijl. Mislukte, verborgen of verouderde responses vervangen noch waarden
noch vergelijkingsbasis. Nieuwe HTML berekent de richting alleen na een
geaccepteerde swap. Pijlen hebben een tekstueel toegankelijk label en tooltip,
niet alleen een kleur.

De vergelijkingsbasis leeft uitsluitend tijdelijk in het DOM/geheugen.
Geen cookie/localStorage/sessionStorage, server-sessiestaat, extra queries,
geschiedenisfetch of meting-/berekeningsmutatie. Navigatie/herladen begint
opnieuw; zonder JavaScript blijft de gewone GET-knop werken, zonder pijlen.
De gewone JS-klik op **Vernieuwen** gebruikt dezelfde begrensde requestflow als
polling, met behouden focus. Gewijzigde/middelste muisklik behoudt linkgedrag.

Verificatie: `mvn -B clean verify -Dit.test=HttpUserSecurityIT,AdminBrowserIT`
geslaagd met **148 tests** (115 unit/architectuur + 33 gerichte HTTP-/browser-
integratietests), nul fouten/skips/Checkstyle-overtredingen; **4:08 min.**
Echte automatische/handmatige verversing, JS-loze eenheden, omhoog/omlaag/gelijk,
ontbrekende waarden, bronisolatie, negatieve/grote exacte decimalen,
503/verborgen responses en wissen bij 403 zijn getest. Geen nieuwe volledige
opslag-/MQTT-/migratierun voor deze presentatieaanpassing.
Log: `/tmp/opencode/home-monitor-dashboard-trends-verify.log`.

Afzonderlijk goedgekeurd uitgerold naar `home-monitor-dev` op 13 december 2026,
image `localhost/home-monitor:trends-b419ce253776`, zonder herbouw van de
148-test-JAR. Bronmanifest en verpakte classes/resources gecontroleerd;
schema/migraties V9, berekenings-/opslagbytecode en runtimeconfiguratie
ongewijzigd. Versleutelde backup geïsoleerd hersteld en op inhoud vergeleken;
shutdown `drained=true pending=0`. Alle 42.781 bestaande ruwe/afgeleide rijen,
accounts/grants/reservaties/locks, migratiehistorie en backfillcheckpoint behouden.
Negen nieuwe normale `living-room`-rijen bevestigd. Geen account-/rol-/grant-/
credentialmutatie of live restore/downgrade; vorige V9-container gestopt bewaard.

Read-only LAN-browsersmoke bevestigt beheer, loginteksten, assets, gedeelde
sessie/logout, cookie-only API 401 en ADMIN-only 403 zonder meetdata op dashboard/
historie/periodes. Live USER-pijlen/eenheden zijn wegens het bestaande ADMIN-only
operatoraccount niet opnieuw geobserveerd; daarvoor geldt het disposable
automatische/handmatige/JS-loze browserbewijs hierboven. Geen privacygevoelige
captures of secrets in applicatielogs. LAN/MQTT, UID/GID en secrets behouden.
Privé-uitrolrecord:
`/home/pixy/.local/state/home-monitor/backups/deployment-trends-20261213T155741Z.json`.

### Verversbeleid

- Normaal **10 seconden na afronding** van het vorige verzoek. Geen intervalqueue,
  overlappende requests of catch-upburst. De HX-requesttimeout is 15 seconden;
  dat verruimt geen DB-/transactielimieten of end-to-endprestatiebelofte.
- Tijdelijke HTTP-/netwerkfout: **20/40/80 seconden**, cap 80. Succes reset naar
  10. Laatste succesvolle waarden en succestijd blijven staan, met expliciete
  “Niet ververst”-melding; ouderdom geldt op de eerdere berekentijd. Geen
  errorbody die ongemerkt als nieuwe data over de kaarten wordt geswapt.
- Verborgen tab: timer uit, geen nieuwe requests; een reeds lopende request
  kan afronden, maar wordt verborgen niet ingeswapt. Terugkeer vraagt één
  verversing, eventueel na de nog lopende request, geen overlap of inhaalreeks.
- 400/404 stopt polling en verwijst naar het overzicht. 401/loginredirect of
  403 stopt ook; 401/403 wist de getoonde kaarten. Een verlopen/ingetrokken
  sessie krijgt de bestaande expliciete `HX-Redirect` naar de dashboardlogin.
  Geen POST-replay of automatische aanmelding.
- Navigatie sluit de timer en annuleert een lopende HX-request. No-store,
  uitgeschakelde HX-historysnapshots en bfcache-herautorisatie blijven intact.
  Geen meetdata in local/session storage of serviceworker.
- Automatische verversing steelt geen toetsenbordfocus. Een gefocuste link in
  het vervangen fragment krijgt focus terug via zijn stabiele ID; als die
  verdwijnt is **Vernieuwen** de fallback. Gewone beheerverversingen behouden
  het bestaande focusgedrag.

**Zichtbare polling houdt de gedeelde browsersessie, ook ADMIN, actief.**
Dat is de eerder goedgekeurde D2-consequentie; meld expliciet af op een onbeheerde
werkplek. Dashboard- en beheerlogout beëindigen beide interfaces.

## Leesbelasting

Sinds #75 komen de negen afgeleide resultaten uit dezelfde opgeslagen rij:
zie [opgeslagen luchtwaarden](stored-air-values.md). Geen runtimeherberekening
of stille fallback; NULL-versie is **Nog niet berekend**, NULL-resultaat bij
een verwerkte versie is **Niet berekenbaar**.

`ReadLiveMeasurements` gebruikt alleen `ReadMeasurements.sources/latest`:
één bestaande begrensde snapshot-query per gegevensrequest, geen N+1, totaalcount,
nieuwe SQL of achtergrondjob. Dezelfde twee readpermits vóór connectie en
statement-/connect-/transactielimieten blijven gelden. Geen ingestie-/replay-/
accountcontract veranderd. De bestaande #61-queryplans/budgettests blijven
het bewijs voor de leesadapter; dit is geen nieuwe productie-loadbenchmark.
Geen garantie dat gelijktijdige reads nooit authenticatie of schrijvers vertragen.

## Lokale verificatie — 13 december 2026

`mvn -B clean verify`: **181 tests geslaagd** (97 unit/architectuur + 84
integratie), nul fouten/skips/Checkstyle-overtredingen; **8:54 min.**
De 23 HTTP-securitycases en vijf vaste browsercases slaagden, evenals bestaande
ingestie-, Basic-/SENSOR-, MQTT-, opslag-/replay-/restart-/revocatieregressies.

- Vaste klok: één `now`, exact 5-minutengrens, stale backlog ondanks recente
  ontvangst, toekomst/0-ouderdom, configureerbare duur, lege data versus leesfout,
  eenheden/afronding/tijdzone. Architectuurcheck houdt ook dashboard-use-cases
  frameworkvrij.
- Echte MockMvc/MariaDB: 101 bronnen en keysetpagina's, latest versus late backlog,
  complete rij/tijden, full/HX, lege eindpagina, toekomstige meting, malformed
  cursor, onbekende bron, directe USER/ADMIN/SENSOR-matrix, no-store en loginredirects.
- Echte Chromium: disposable bron wordt van stale naar recent ververst,
  nieuwere meetrij wint van later ontvangen backlog; focus blijft behouden,
  mobiel past op 390 px en zonder JS werkt handmatig verversen. Een accountlock
  tijdens polling leidt naar login zonder getoonde kaarten.
- Credentialvrije policyharness met **gepauzeerde virtuele browsertijd**:
  eerste timer, wachten op afronding, netwerkfout en 503, 20/40/80/80-backoff,
  oude waarden niet vervangen door errors, reset na succes, verborgen tab/
  terugkeer zonder burst en permanent stoppen/wissen bij 403. Geen lange sleeps.
- Coverage: regels **94,6%** (1612/1704), branches **84,3%** (725/860),
  methoden **96,8%** (484/500), instructies **95,7%** (9212/9625).
  JS-beleidsbewijs komt uit de browser, niet uit JaCoCo.

Log buiten Git: `/tmp/opencode/home-monitor-64-full-verify.log`.
Geen screenshots/traces/HAR/video/storage-state of credentialdiagnostiek.
Tijdens deze tests zijn alle nieuwe account-/meetmutaties disposable fixtures;
niets op de live installatie gewijzigd. Geen Testcontainers achtergebleven.
Vier CI-filtertests, 113 lokale Markdown-links/ankers en `git diff --check`
geslaagd; geen `System.out`/`System.err` in `src`.

Hosted CI, echte 30-minuten-idle, echte OS-tabachtergrond-throttling, andere
browsers, volledige toegankelijkheid, custom-contextbrowser en TLS/proxy zijn
niet voor #64 aangetoond. Zichtbaarheid is gecontroleerd gesimuleerd; de
frameworkevents worden daarnaast in de echte update-/sessievervalflow gebruikt.
Geen nieuwe representatieve gecombineerde read/write-loadmeting; dat blijft #66.
Moquette en zijn private-LAN-beperkingen blijven ongewijzigd.

## Afzonderlijk goedgekeurde lokale deployment

Op 13 december 2026 op verzoek van de eigenaar uitgerold naar `home-monitor-dev`,
image `localhost/home-monitor:ui64-2a8f45044064`. Dit was bij deployment de nog
ongepubliceerde werkversie op `feature/64-live-dashboard`; de bronmanifest-/JAR-hashes staan
in het privé-uitrolrecord. De 181-test-build is zonder herbouw gebruikt.

LAN/MQTT, UID/GID, secrets, rootcookieconfiguratie en schema V8 zijn behouden.
Versleutelde backup geïsoleerd hersteld en op inhoud vergeleken; de oude app
sloot af met `drained=true pending=0`. Bestaande meet-/account-/grant-/migratie-
gegevens zijn onveranderd; acht nieuwe normale `living-room`-metingen bevestigd.
De vorige container is gestopt bewaard voor herstel. Geen restore/downgrade
over de live database en geen live account-/rol-/credentialwijzigingen.

Read-only LAN-browsersmoke: beheerformulieren, rootcookie/legacy-expiry,
cookie-only API 401, gezamenlijke logout en de lokale polling-asset geslaagd.
Het bestaande ADMIN-only account krijgt dashboard-403 zonder meetkaarten.
Live USER-data/polling is daarom niet opnieuw bewezen: dat bewijs komt uit de
disposable integratie-/browserfixtures, niet uit een nieuw live account.

Privé-uitrolrecord buiten Git:
`/home/pixy/.local/state/home-monitor/backups/deployment-ui64-20261213T102014Z.json`.
