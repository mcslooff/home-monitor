# POC: installatie, omschakeling en herstel

Dit runbook hoort bij roadmapstappen 1–4: identitybeheer, duurzame
meetgegevensopslag, beheer en het USER-meetdashboard met de ene ingebouwde broker.
Het introduceert geen nieuwe releaseomgeving of automatische deployment.
De opslaguitbreiding uit #75 heeft een eigen
[onderhoudsvenster-, backfill- en herstelplan](stored-air-values.md#uitrol-en-herstel-afzonderlijke-autorisatie-vereist).
Deze codeversie bevat V10-weather-tabellen en V11-importcontrole, ook bij
uitgeschakelde KNMI-client. Nieuwe import wordt niet door migratie geactiveerd.
V9 plus een afgeronde Java-backfill blijven vereist vóór ingress; geen oude
writers tijdens migratie of ongemerkt hervatten van een oude binary met ingestie.
Lees ook de API-/configuratiereferentie in [README](../README.md) en de
[fase-2-verificatie en handoff](measurement-storage-handoff.md) en de
[beheerder-handoff met goedkeuringsplan](admin-ui-handoff.md).
HTTP-succes vereist commit of identieke gecommitte replay; MQTT blijft
best-effort vóór commit. Er is geen meetgegevensqueue die later wordt opgeslagen.

## 1. Grenzen en stopvoorwaarden

- Alleen het expliciet vertrouwde private netwerk van de eigenaar. Geen publieke
  HTTP/MQTT-poorten, router-forwarding of automatische internetpublicatie.
- Wachtwoordhashes beschermen opslag, niet HTTP Basic of MQTT tijdens transport.
  Gebruik loopback voor lokale inrichting; plaintext op het LAN alleen als dat
  LAN daadwerkelijk vertrouwd en geïsoleerd is.
- Een eventueel later TLS-traject vereist afzonderlijke inrichting: HTTPS-
  terminatie met certificaatcontrole vóór HTTP, en een TLS-broker/listener voor
  MQTT met certificaatcontrole op alle clients. Houd plaintext listeners buiten
  bereik van andere netwerken. Dat traject is hier **niet ingericht of
  geverifieerd** en geeft geen toestemming tot publieke blootstelling.
- De geaccepteerde Moquette 0.17-beperkingen blijven gelden: last wills vallen
  buiten de normale topicpolicy; bestaande subscriptions worden niet per
  aflevering opnieuw gecontroleerd. TLS verandert die beperkingen niet.
- Bij onverwachte aflevering, verkeerde bronidentiteit, mislukte beheerlogin,
  aanhoudende SERVICE-verbindingsfouten of ontbrekende verwachte metingen:
  **pauzeer de omschakeling**. Stop zo nodig de applicatie of sluit de listener
  af via de bestaande netwerk-/containerbediening. Verbreed nooit rechten om een
  client alsnog werkend te krijgen.

## 2. Inventaris vóór de wijziging

Leg zonder secrets per apparaat vast:

| Gegeven | In te vullen door operator |
| --- | --- |
| Apparaat / fysieke locatie | Eigen inventarisnaam |
| Huidige firmwarecommit en herstelimage | Exacte versie, offline beschikbaar |
| Stabiele device-ID | 1–64 letters/cijfers, `_` of `-` |
| MQTT-account / generatie / client-ID | Metadata uit beheer-API |
| Nieuw publish-topic | `sensors/<deviceId>/measur` |
| Berichtinterval / laatst ontvangen meting | Verwacht rooktestvenster |
| Herstart, stroomuitval, configuratiebehoud | Op echt apparaat te controleren |
| Beheer- en secretopslag | Alleen verwijzing, niet de secret zelf |

### Firmwarevoorwaarden en historische bronreview

Onderstaande `c6c1532`-review legde de oorspronkelijke phase-1-blokkers vast, niet
de huidige staat van ieder apparaat. De latere baseline `5b86cdc` ondersteunt de
benodigde client-ID/topicvorm; normale `living-room`-ingestie en databasebehoud
zijn op 2026-12-06 gecontroleerd. Voor een tweede of opnieuw geflasht apparaat
blijft eigen firmware-/EEPROM-verificatie nodig; zie het handoff-register.

Bronreview van
[`esp8266_bme680_display` op `c6c1532`](https://github.com/mcslooff/esp8266_bme680_display/tree/c6c1532384a3eebeed3c2e9ccb243cda797fe8c0):

- `MqttPublisher.cpp` configureert broker en credentials en heeft een
  reconnectmechanisme. Er wordt geen expliciete client-ID ingesteld.
- `MqttConfiguration` heeft geen client-ID/generatieveld. Ondersteuning voor
  `<username>:v<generation>` en opslag/herladen daarvan is dus vereist.
- `ConfigManager.h` gebruikt een topicbuffer van 20 bytes, inclusief afsluitende
  nulbyte. Het nieuwe topic gebruikt al 15 ASCII-bytes zonder device-ID.
  Vergroot buffer, configuratieopslag en invoerlimieten voor de volledige
  ondersteunde topiclengte (79 bytes plus nulbyte). Controleer ook migratie van
  bestaande EEPROM-configuratie; alleen het veld vergroten is onvoldoende.
- De 43-tekens MQTT-secret past in de huidige wachtwoordbuffer. Controleer
  niettemin invoer, opslag en herladen op het echte apparaat.
- Maak een eventuele listener-topic leeg: DEVICE-accounts hebben geen
  subscribe-recht. De meettopic blijft een concreet device-topic.
- TLS-inrichting is niet aangetoond in de gereviewde verbindingscode.

Deze veranderingen horen in de **firmwarerepository**, met eigen review,
build en hardwaretest; de handoff staat in
[firmware-issue #20](https://github.com/mcslooff/esp8266_bme680_display/issues/20).
Dit runbook past zelf geen firmware aan en geeft geen firmware vrij.
Werk die handoff per apparaat af vóór fysieke cutover. Herbeoordeel een nieuwere firmwareversie;
de bronreview is geen bewijs van wat momenteel op ieder apparaat draait.

## 3. Bouw, database en secrets

1. Gebruik JDK 21, Maven en MariaDB 11.8. Installeer vóór de eerste
   verificatie de vastgezette testbrowser:
   `mvn -B exec:java -Dexec.args="install --only-shell chromium"`.
   Zie [browserinstallatie en OS-bibliotheken](admin-ui-verification.md).
   Bouw met `mvn -B verify`.
   De bestaande CI gebruikt dezelfde Maven-verificatie. Voor rootless Podman:

   ```sh
   systemctl --user start podman.socket
   export DOCKER_HOST="unix://${XDG_RUNTIME_DIR}/podman/podman.sock"
   export TESTCONTAINERS_RYUK_DISABLED=true
   mvn -B verify
   ```

   Gebruik voor integratietests uitsluitend disposable containers of een aparte
   testdatabase; nooit de operationele identiteitdatabase. Zonder containers heeft
   de V4→actueel-upgradetest ook een afzonderlijke lege `TEST_MIGRATION_DATABASE_URL`
   nodig; zie [de opslagnotities](measurement-store.md).
2. Maak een eigen lege database en beperkte accounts via de bestaande
   DBA-procedure. Gebruik geen globaal beheeraccount als runtime-account.
   Flyway V1–V4 vereisen binnen die database DDL, waaronder `CREATE` en `ALTER`,
   plus toegang tot `flyway_schema_history`. Runtime vereist
   `SELECT/INSERT/UPDATE/DELETE` op identiteit-/granttabellen en
   `SELECT/UPDATE` op de twee administration-locktabellen. Zorg dat de
   afzonderlijke Flyway-gebruiker de history kan lezen/schrijven en dat
   Hibernate via runtimecredentials zijn schemametadata kan valideren.
   Beoordeel nieuwe migraties afzonderlijk. Hibernate blijft `validate`.
   V5 voegt de meetgegevenstabel toe; HTTP en MQTT gebruiken de synchrone opslag.
   Een apart runtime-account heeft hiervoor alleen `SELECT/INSERT` op
   `measurement` en toegang tot schemametadata nodig; bestaande identity- en
   lockprivileges blijven nodig. Zie [schema en transacties](measurement-store.md).
3. Gebruik [het niet-geheime configuratievoorbeeld](../config/runtime.env.example).
   Adressen en accountnamen zijn voorbeelden, geen operationele defaults om blind
   over te nemen.
4. Laat een secretmanager/operator de benodigde bestanden buiten Git aanleveren.
   Met `SPRING_CONFIG_IMPORT=configtree:/run/secrets/home-monitor/` heten de
   bestanden exact `DB_PASSWORD`, `BOOTSTRAP_ADMIN_PASSWORD` en later
   `MQTT_PASSWORD`. Voor gescheiden migratiecredentials kan ook
   `SPRING_FLYWAY_PASSWORD` als bestand worden aangeboden. Bestandsinhoud is
   uitsluitend de secret; voorkom onbedoelde afsluitende tekens.
5. Alleen de applicatiegebruiker en bevoegde operator mogen secrets lezen.
   Gebruik bijvoorbeeld eigenaarrechten `0600` voor bestanden en `0700` voor de
   directory. De containergebruiker `appuser` moet de gemounte bestanden kunnen
   lezen; controleer werkelijke UID/GID en mountrechten. Gebruik read-only mounts.
   Configtree-bestanden worden bij startup gelezen; wijzigen vereist herstart.
6. Zet geen secrets in CLI-argumenten, shellgeschiedenis, screenshots, Git,
   onbeschermde env-bestanden of logs. Een secretmanager die environmentvariabelen
   levert is ook mogelijk, maar environment-/containerinspectie kan deze zichtbaar
   maken voor bevoegde hostgebruikers. Schakel shelltracing en HTTP-bodylogging uit.
   Deel alleen veilige metadata. Bewaar eenmalige API-responsen direct in de
   secretopslag, niet in terminaltranscripten.

Het voorbeeld vereist dat de secret-directory bestaat. Ontbrekende verplichte
waarden zijn een configuratiefout, geen reden om defaults toe te voegen.
Verwijder bootstrapsecret en bootstrapgebruikersnaam na de eerste inrichting.
Een bestaande gebruikerstabel wordt niet door nieuwe bootstrapcredentials gewijzigd.

### Browserbeheer en sessies

De basisinterface is `/admin/ui` (gedeelde login `/login`); alleen bestaande,
actieve ADMIN-accounts krijgen toegang. De startpagina en afmelden zijn aanwezig,
evenals [MQTT-beheer](mqtt-admin-ui.md) en
[gebruikers-/HTTP-accountbeheer](http-user-admin-ui.md). De
bestaande JSON-API's blijven stateless Basic met hun bestaande 401/403-contract;
een browsercookie verleent geen API-toegang.
Het [meetdashboard](dashboard-handoff.md) onder `/dashboard`
vereist **USER**; ADMIN-only niet. Beheer blijft ADMIN-only. Er worden geen rollen
automatisch toegevoegd. Een documentatie- of codewijziging verandert de bestaande
devinstallatie niet; iedere nieuwe uitrol vereist een afzonderlijke opdracht.
Het [bronoverzicht en brondetail uit #64](dashboard-live.md) tonen nieuwste
gecommitte metingen, niet de verbindingsstatus. Tijdlabels zijn Europe/Amsterdam
met offset. Ververssucces en meetouderdom zijn verschillende zaken; de lange
ververs-/modeltoelichtingen zijn op verzoek uit de schermen verwijderd.
Een fout laat eventueel vorige waarden staan met “Niet ververst”; dat is geen
nieuwe succesvolle meting of dashboardrefresh. Zonder JS gebruik je Vernieuwen.
De #64-werkversie is op 13 december 2026 afzonderlijk goedgekeurd lokaal
uitgerold; zie [deploymentbewijs en grenzen](dashboard-live.md#afzonderlijk-goedgekeurde-lokale-deployment).
De [historische schermen uit #65](dashboard-history.md) zijn bereikbaar vanuit
een bron via **Historische meetgegevens**/**Periodeoverzicht**. Gebruik expliciete
offsets of UTC bij aangepaste tijden; presets zijn verstreken tijd. Beide
schermen hanteren het 50.000-samplebudget; historie heeft geen meetrijtabel meer.
Bij 400 een korter rapportage venster kiezen, geen limieten verruimen.
Leeg is niet nul en verversfout is geen succes. Historie pollt niet. De #65-
werkversie is op 13 december 2026 afzonderlijk goedgekeurd lokaal uitgerold;
zie [deploymentbewijs en grenzen](dashboard-history.md#afzonderlijk-goedgekeurde-lokale-deployment).
Live accounts/rollen wijzigen is geen onderdeel van deze bediening.
De [KNMI-weergave uit #85](weather-dashboard.md) voegt in de nieuwe code
`/dashboard/weather` en eigen historie toe, uitsluitend voor USER en alleen
uit eigen weather-opslag. Een apart blok op het bronoverzicht mengt de
Rotterdam Airport-waarneming niet met lokale sensoren. Verouderd is hier meer
dan dertig minuten; historie maximaal vier dagen, zonder aggregaties.
Deze UI is afzonderlijk goedgekeurd naar dev uitgerold met V11; zie het
uitvoeringsregister in die documentatie. De eigenaar heeft op 2026-12-15 de
beperkte grants toegekend en KNMI laten activeren met readonly keymount.
Na een native opslagrechtenfout is de insertquery gericht gecorrigeerd;
de eerste normale live-import is op 2026-12-15 19:53 UTC succesvol opgeslagen.
Respecteer een eventuele opgeslagen backoff; een draaiende importer is op
zichzelf geen geslaagde dataverzameling.
Begin voor KNMI-bediening, sleutelrotatie, authstop, quota en het afzonderlijk
te autoriseren uitrolplan bij het [KNMI-runbook en de overdracht](weather-handoff.md).
De latere [berekende luchtwaarden](calculated-air-values.md) zijn op
13 december 2026 afzonderlijk goedgekeurd lokaal uitgerold. Ze gebruiken
uitsluitend de opgeslagen berekeningen uit de actuele bronrij en hebben hetzelfde
stale-/foutlabel. “Niet berekenbaar” verandert de bronmeting niet. Gebruik
Humidex/WBGT niet als gekalibreerde hitteveiligheidsmeting; zie de modelgrenzen.

- Formulierlogin gebruikt CSRF, een nieuw sessie-ID na login en 30 minuten
  idle-timeout zonder sessieverzoeken. Dashboard en beheer delen één login;
  POST-afmelden op één plek invalideert beide en verwijdert de cookie.
  Zichtbare dashboardpolling houdt dus ook een gedeelde ADMIN-login actief.
  Normaal 10 seconden na afronding, tijdelijk foutbackoff 20/40/80 seconden;
  verborgen tabs pauzeren en autorisatiefouten stoppen. Meld expliciet af.
  Een restart verwijdert alle in-memory logins. Geen remember-me of sessieopslag
  in MariaDB; dit is één applicatie-instantie, geen gedeelde sessiecluster.
- De cookie is HttpOnly, SameSite=Lax en heeft nu pad `/`. Het oude `/admin/ui`-
  pad wordt expliciet geëxpireerd bij UI-verzoeken. Cookie-only geeft ook op
  het rootpad geen API-authenticatie; Basic- en browserrollen worden niet gemengd.
  Controleer cookiepad-overrides en mogelijke `JSESSIONID`-botsingen met andere
  apps op dezelfde host (cookies zijn niet poortgebonden). Bij directe
  HTTPS-requests markeert de servletcontainer hem Secure. Bij TLS-terminatie
  vóór de app configureer expliciet `SERVER_SERVLET_SESSION_COOKIE_SECURE=true`
  en beoordeel de vertrouwde proxyconfiguratie; vertrouw niet willekeurig
  aangeleverde forwarded headers. Lokale HTTP-tests vereisen geen Secure-cookie.
  LAN-HTTP versleutelt wachtwoorden/sessie-ID's niet; publieke exposure/TLS-uitrol
   valt buiten deze handoff. Gebruik geen live credentials voor browserdiagnostiek.
- Flyway V6 voegt `http_user.session_revision` toe met default 0 en een niet-
  negatieve constraint. Werkelijke enabled-/rolwijzigingen en elke passwordreset
  verhogen de revisie transactioneel onder de bestaande administration-lock.
  Lock→unlock of rolintrekking→herstel maakt een oude sessie dus niet opnieuw
  geldig. Reset behoudt status/rollen. Verwijderde accounts hebben geen toegang.
- Iedere browserrequest controleert het stabiele account-ID, enabled-status,
  rollen en revisie opnieuw. Dit breekt al lopende requests niet met terugwerkende
  kracht af. Bij DB-uitval wordt geen gecachte ADMIN-toegang gebruikt (`503`);
  na herstel volgt een nieuwe controle. API-rechten blijven per Basic-request
  gecontroleerd. Gebruik services/API's voor mutaties, geen handmatige DB-updates
  die revisieverhoging omzeilen.
- Alle beheerresponses zijn no-store, HTMX-historysnapshots zijn uitgeschakeld
  en een uit browser-back/forward-cache herstelde pagina wordt opnieuw geladen.
  Sessieverval geeft HTMX een expliciete loginredirect, geen ingesloten login.
  Wachtwoorden/hashes staan niet in viewmodellen, meldingen, URLs of logging;
  maak geen screenshots/traces/netwerkcaptures van echte loginformulieren.
- HTMX 4.0.2 is een vastgezette WebJar, bereikbaar via de eigen app onder
  `/admin/ui/assets/` en `/dashboard/assets/`. CSP staat geen inline scripts/eval of externe CDN's toe.
  JavaScript mag uit: gewone login-, logout- en navigatieformulieren blijven werken.

Maak vóór een geautoriseerde schema-upgrade een coherente backup volgens dit
runbook. V6 wist geen identiteit- of meetgegevens; wijzig V1–V5 niet. Bij herstel
geen automatische downgrade of Flyway-repair. Een oude versie verhoogt de revisie
niet bij accountmutaties: meng oude en nieuwe schrijvers niet. Een eventuele
rollback vereist stoppen van de nieuwe app (waardoor logins vervallen) en een
expliciete beoordeling van schema-/schrijvercompatibiliteit; V6 niet blind droppen.
Deze codewijziging autoriseert geen uitrol of live migratie.
Een rollback naar de oude cookie-inrichting vereist ook browseropruiming van
root- én oud cookiepad; zie [cookie-overgang en rollback](dashboard-security.md#rootcookie-en-overgang-vanaf-adminui).

### Dagelijks meetdashboard

Start op de bedoelde private-LAN-/loopback-URL; de afzonderlijk goedgekeurde
devinstallatie gebruikt `http://192.168.1.92:8180/dashboard`.
Dit adres en een groene build zijn geen nieuwe uitrol- of inrichtingstoestemming.

| Account | Meetdashboard | Beheer | Machine-ingestie |
| --- | --- | --- | --- |
| Actieve USER | Alle opgeslagen bronnen | Nee | Alleen met extra SENSOR-rol |
| Actieve ADMIN zonder USER | Nee, 403 | Ja | Alleen met extra SENSOR-rol |
| Actieve USER + ADMIN | Beide interfaces, één sessie | Ja | Alleen met extra SENSOR-rol |
| SENSOR zonder USER/ADMIN | Nee | Nee | `POST /bme680` via Basic |
| MQTT-identity / anoniem | Geen browsertoegang | Geen browsertoegang | MQTT-identity alleen volgens eigen concrete grants |

| Taak | Bediening en betekenis |
| --- | --- |
| Aanmelden/afmelden | `/login`, normale bestaande USER-login. Gebruik **Afmelden** (POST `/logout`, CSRF); ook beheer wordt afgemeld |
| Bronnen bekijken | `/dashboard`: maximaal 25 bronnen per pagina. **Volgende bronnen** gebruikt `after`; begin opnieuw voor eerdere bronnen. Geen accountlijst of retentieverwijdering |
| Actueel brondetail | `/dashboard/sources/{deviceId}`: nieuwste **meettijd**, niet nieuwste ontvangst/insert-ID. Bron-ID is hoofdlettergevoelig; naam is de opgeslagen naamsnapshot. Late backlog zet de kaart niet terug |
| Historische meetgegevens | `/dashboard/sources/{deviceId}/history`: één meetwaarde in een grafiek, automatisch passend interval. Maximaal 600 losse punten of buckets; geen meetrijtabel/paginering |
| Periodeoverzicht | `/dashboard/sources/{deviceId}/periods`: kies **Aggregatie niveau** minuut/uur/dag/week/maand/kwartaal/jaar. Grafiek van gekozen meetwaarde plus aantal/min/max/gemiddelde voor alle vijf ruwe meetwaarden |
| Rapportage venster | Kies bewust een nieuw snel venster: 1 uur, 24 uur, 7 × 24 uur of 30 × 24 uur; standaard 24 uur. Daarna staat het venster vast als **Aangepast tijdvak**. Een andere meetwaarde/aggregatie behoudt de grenzen. Onder de geavanceerde optie kun je beide ISO-8601-grenzen met offset wijzigen, **Van inclusief, Tot exclusief**. Eén formulier en één knop **Toepassen**; nooit preset én grenzen tegelijk |
| Oudere gegevens / vaste link | **Vorig/volgend rapportage venster** en **Vaste link** bewaren bron/meetwaarde en concrete UTC-grenzen. Selecteer een ander venster voor oudere historie; geen export of publieke historie-API |
| Handmatig verversen | **Vernieuwen** op actuele pagina's. JS gebruikt dezelfde begrensde requestflow als polling; zonder JS gewone GET. Historie/periodes verversen alleen op verzoek |

**Filters corrigeren:** een bekende fout in een historische tijdgrens of een
overschreden tijd-/puntenbudget toont **Controleer je invoer** met het formulier
eronder. Bron, geldige meetwaarde/aggregatie en ingevoerde tijdgrenzen blijven
beschikbaar; corrigeer de gemarkeerde velden en kies opnieuw **Toepassen**.
Er staat dan geen oude grafiek als resultaat van de ongeldige selectie.
Ook KNMI-historie en gebruik zonder JavaScript ondersteunen deze correctiestap.
Een onbekende bron, verlopen sessie of onbeschikbare opslag blijft een andere
fout; verander daarvoor niet willekeurig de tijdgrenzen.

**Tijd en gegevens:** UI-tijden zijn Europe/Amsterdam met UTC-offset; opslag
en filtergrenzen zijn UTC/Instant. 7/30 dagen zijn verstreken tijd, geen lokale
kalenderweken/-maanden. Minuten/uren zijn UTC-buckets; kalenderdagen kunnen
23/25 uur duren. ISO-weken beginnen maandag; kwartalen januari/april/juli/oktober.
Bij terugkeer naar wintertijd onderscheidt de offset de twee lokale 02:30-
tijden. Geen offsetloze/niet-bestaande lokale tijd gebruiken.

Een periodegemiddelde weegt iedere meting even zwaar, niet ieder tijdsinterval
of iedere bucket. Afronding pas na de berekening naar zes decimalen, HALF_EVEN.
Lege buckets zijn ontbrekend (`—`, count 0), niet nul; gaten worden niet
geïnterpoleerd. **Gedeeltelijke periode** betekent dat de gekozen grenzen de
kalenderperiode doorsnijden, niet een percentage meetdekking. Temperatuur,
relatieve vochtigheid, druk, gasweerstand en batterij zijn geen verbruikstotalen.

**Actualiteit:** **Recente meting** is geen verbindingsstatus. Standaard is een
meting strikt ouder dan vijf minuten **Verouderde meting**; een toekomstige
meettijd krijgt een klokafwijkingslabel en ouderdom 0. De ontvangsttijd hoort
bij diezelfde rij en is niet automatisch het laatste brokercontact.
Een verwijderd/disabled account verwijdert zijn bronhistorie niet; de bron en
oude labels blijven zichtbaar, ook zonder huidige credentials.

De negen [opgeslagen afgeleide waarden](stored-air-values.md) staan alleen op
actuele kaarten/detail, met eenheden achter de waarden. **Niet berekenbaar**
betekent verwerkte maar onbruikbare modelinvoer/oplossing; **Nog niet berekend**
betekent ontbrekende berekeningsversie en vraagt controle van migratie/backfill,
geen browserherberekening of fictieve nul. Humidex is een index; WBGT is een
indicatieve schaduwschatting, geen officiële veiligheidsmeting. Modelbereik
en ijsreferentie staan in [de formulebeschrijving](calculated-air-values.md).

Pijlen ↑/↓/→ vergelijken de **getoonde decimalen met de vorige geslaagde
verversing van dezelfde bron/meetwaarde**, niet met de vorige database-meetrij.
Eerste weergave/ontbrekende waarde: geen pijl. Navigatie/herladen reset de
vergelijking; zonder JS geen pijlen. Geen browseropslag of extra historiequery.

**Polling:** één verzoek per actuele pagina, normaal tien seconden na afronding.
Bij tijdelijke fout 20/40/80 seconden backoff, verborgen tab gepauzeerd,
terugkeer één refresh zonder inhaalburst. 401/403 stopt en wist de waarden;
400/404 stopt tot de operator de selectie herstelt. Zichtbare polling houdt
de gedeelde USER/ADMIN-sessie actief: meld expliciet af.

| Toestand | Veilige vervolgstap |
| --- | --- |
| Leeg overzicht / leeg venster, 200 | Nog geen opgeslagen bronnen of geen metingen binnen deze grenzen. Controleer bron en venster; geen nul of opslagfout veronderstellen |
| Loginredirect / HX 401 | Open de bedoelde login en meld normaal opnieuw aan. Sessieverval, herstart of actuele accountintrekking kan de oorzaak zijn |
| 403 | Juiste account/rollen laten beoordelen; ADMIN alleen is onvoldoende. Geen zelftoegekende USER-rol, gedeelde machinecredentials of bypass |
| 400 | Bron/meetwaarde, offsets, dubbele filters en limieten controleren. Verkort het venster of kies een passend aggregatie niveau; foutmelding gaat vóór oude data |
| 404 | Na autorisatie geen opgeslagen bron, of route bestaat niet. Kies een bron uit het overzicht; een verwijderde identity alleen hoort historie niet te verwijderen |
| 503 / **Niet ververst** | Tijdelijke DB-/accountcontrole-/query-/capaciteitsfout. Actuele pagina kan de laatste goede waarden bewaren; die zijn niet opnieuw bevestigd. Historische netwerkfout bewaart vorige selectie met waarschuwing; HTTP-fout kan de grafiek vervangen door een foutpagina |

Leesgrenzen: 25 bronnen per pagina, 600 punten/buckets, maximaal 366 verstreken dagen en
50.000 onderliggende samples voor UI-grafieken/periodes. Twee gedeelde
readpermits vóór repository/DB-toegang, geen wachtrij; de derde read wordt
afgewezen. Queries zijn read-only snapshots, één query voor live, maximaal
drie voor historie/periodes. De interne backend-historie houdt 100 rijen plus
lookahead en 200.000 samples; dat is geen extra UI-scherm of externe data-API.
Statement/transactietarget 2 s, connect 1 s en socket 3 s zijn geen harde
end-to-end-SLA; de HX-requesttimeout 15 s verruimt deze grenzen niet.

Bij aanhoudende 503, oplopende DB-druk, verkeerde toegang of gemiste normale
ingestie: sluit onnodige dashboardtabs, bewaar alleen veilige foutmetadata en
onderzoek via de bevoegde operator. Verbreed geen rollen, pool-/time-out-/
querylimieten of brokerrechten. Start geen live loadtest en maak geen testdata
aan om een groen scherm te krijgen. Zie de [dashboard-handoff](dashboard-handoff.md)
voor testbewijs en het afzonderlijke goedkeurings-/rooktestplan.

### Dagelijks browserbeheer

Gebruik de bedoelde private-LAN-/loopback-URL; de lokale devinstallatie is
`http://192.168.1.92:8180/admin/ui`. Een bekende URL is geen bewijs dat een
netwerk vertrouwd is. HTTP versleutelt login en sessie niet.

| Taak | Bediening en controle |
| --- | --- |
| Aan-/afmelden | Open `/login`, meld aan met een actieve ADMIN. Zonder USER start je onder `/admin/ui`; met beide rollen standaard op het dashboard, met Beheer in het menu. Gebruik **Afmelden** (POST `/logout`), niet alleen het sluiten van een tabblad |
| HTTP-account zoeken | `/admin/ui/users`: zoek naam en filter rol/status; open detail voor de actuele rollen en status |
| HTTP-account aanmaken | **HTTP-account toevoegen** (`/admin/ui/users/new`), kies naam, wachtwoord + herhaling, status en alle gewenste rollen; controleer en bevestig; controleer het detail na succes |
| Rollen/status aanpassen | Open detail → rollen of vergrendelen/inschakelen, controleer doel/gevolgen en bevestig. Het rollenformulier vervangt de volledige rollenset |
| HTTP-wachtwoord herstellen | Detail → wachtwoordreset; nieuw wachtwoord + herhaling, bevestigen. Deel via goedgekeurde secretopslag en werk HTTP-clients handmatig bij; reset ontgrendelt niet |
| HTTP-account verwijderen | Detail → verwijderen, exacte hoofdlettergevoelige accountnaam en gevolgen bevestigen. Naam blijft permanent gereserveerd; MQTT-account en meetgeschiedenis blijven behouden |
| MQTT-account zoeken | `/admin/ui/mqtt-identities`: zoek naam/device-ID, filter DEVICE/SERVICE en status; detail toont exacte grants, generatie en aanbevolen client-ID's |
| MQTT-account aanmaken | **Apparaataccount toevoegen** (`/admin/ui/mqtt-identities/new-device`) of **Serviceaccount toevoegen** (`/admin/ui/mqtt-identities/new-service`); invoer → defaults controleren → bevestigen → secret direct veilig opslaan |
| MQTT-rotatie | Detail → roteren, gevolgen bevestigen; nieuwe secret én client-ID veilig overnemen; daarna normale verbinding/ingestie controleren |
| MQTT-status/grants | Op detail gewenste status of exact aangeboden recht kiezen, gevolgen bevestigen, daarna actuele metadata en betrokken clients controleren |
| MQTT verwijderen | Detail → verwijderen, exacte accountnaam en gevolgen bevestigen; controleer bij DEVICE-delete ook iedere getroffen SERVICE op nieuwe generatie/client-ID |

De precieze schermroutes staan in [HTTP-schermen](http-user-admin-ui.md#schermen-en-bediening)
en [MQTT-bediening](mqtt-admin-ui.md#bedieningsflows). Gebruik de knoppen, niet
zelf samengestelde POSTs. Gewone formulieren werken zonder JavaScript; HTMX is
progressieve verbetering, geen authenticatiebewijs. Beheermutaties vereisen altijd
CSRF en een actuele ADMIN; ook login/logout is CSRF-beveiligd.
De Basic/JSON-API gebruikt aparte authenticatie en
contenttyperegels; plak API-voorbeelden niet in browserformulieren.

**Accountkeuze en tweede ADMIN vóór ingrijpende mutaties**

1. Houd HTTP- en MQTT-identiteiten gescheiden. Voor een HTTP-meetclient is
   `SENSOR` nodig; `ADMIN` omvat SENSOR niet. `USER` geeft meettoegang maar geen
   beheer of ingestie. Ken alleen benodigde rollen toe; inrichting/rolwijziging
   vraagt afzonderlijke toestemming en is geen rooktesthandeling.
2. Laat een bevoegde ADMIN onder **Gebruikers / HTTP-clients** een tweede,
   afzonderlijk beheerd account met `enabled=true` en rol `ADMIN` aanmaken.
   Gebruik een unieke naam en een uniek wachtwoord (minimaal 12 tekens,
   maximaal 72 UTF-8-bytes). Sla dit op in de bevoegde secretopslag.
3. Test die tweede normale login in een gescheiden browserprofiel/sessie,
   open beide accountoverzichten en meld af. Een tweede tabblad in hetzelfde
   profiel bewijst geen onafhankelijke login. Noteer alleen datum/account-ID/
   uitkomst en een verwijzing naar secretopslag, nooit credentials.
4. Pas daarna geplande resets, rol-/statuswijzigingen of verwijderingen toe.
   Twee ADMIN-rollen in de lijst bewijzen niet dat de tweede secret beschikbaar
   is. Zonder geteste tweede toegang: pauzeer ingrijpende beheeracties.

Laatste-actieve-ADMIN-bescherming blijft ook bij gelijktijdig beheer gelden;
een disabled ADMIN telt niet mee. Eigen lock/delete/intrekking van de eigen
ADMIN-rol is altijd geblokkeerd, ook met een tweede ADMIN. Laat de andere
beheerder een bewust geplande wijziging aan jouw account uitvoeren.
Eigen passwordreset mag en meldt deze browser af; ook een succesvol eigen
rollenformulier meldt lokaal af, zelfs zonder echte rollenwijziging.

Iedere echte rol-/statuswijziging en elke passwordreset trekt oude logins bij
hun volgende request in; lock→unlock herstelt ze niet. Delete trekt toegang in.
Lopende requests worden niet teruggedraaid. Basic-clients moeten hun volgende
aanvraag met actuele credentials/rechten doen: reset, SENSOR-intrekking of
lock/delete kan meetaanlevering stoppen. Een HTTP-reset verandert geen MQTT-secret.

**MQTT-keuzes en handmatige vervolgstappen**

- Een DEVICE heeft alleen eigen `PUBLISH` op `sensors/<deviceId>/measur`.
  Een SERVICE krijgt bij aanmaak exacte SUBSCRIBE-defaults voor bestaande
  apparaten. Nieuwe DEVICE-topics worden ook aan bestaande, disabled SERVICE-
  accounts toegevoegd; ingetrokken oude grants worden niet stil hersteld.
  Een preview is een momentopname: lees na succes actuele metadata.
- Er is geen vrije topic-/wildcardkeuze. Nieuwe SERVICE-PUBLISH-grants vereisen
  het expliciet geconfigureerde producer-topic van een bestaand DEVICE.
  De UI zet geen producer aan. Zie [grantmatrix](mqtt-lifecycle-grants.md).
- Rotate/disable/revoke/delete gebruiken een **brokerbrede** stop/commit/start:
  ook niet-betrokken clients reconnecten en subscriben opnieuw. In-memory
  berichten kunnen verloren gaan; geen verliesvrije levering of complete
  topicisolatie. Enable/grant-add herstellen geen oude grants of configuratie.
- Lees de actuele generatie/client-ID na elke onderbrekende actie. DEVICE
  gebruikt `<username>:v<generation>`; Camel gebruikt de SERVICE-basis-ID met
  suffixen per verbinding. Disable verhoogt de generatie; enable maakt de oude
  client-ID niet geldig. Rotatie behoudt status/grants, maar vereist ook de
  nieuwe secret. Revoke verandert de secret niet; een werkelijke revoke verhoogt
  wel de generatie. Ook een toegestane no-op revoke gebruikt de brokerbarrière.
- Bij DEVICE-delete verdwijnen SERVICE-grants op zijn topic; iedere getroffen
  SERVICE krijgt een hogere generatie. Namen/device-ID's blijven gereserveerd.
  Gebruik disable/rotate/enable voor onderhoud van dezelfde identiteit,
  niet delete + opnieuw aanmaken.
- Pas **zelf** `MQTT_CLIENT_ID` en zo nodig het `MQTT_PASSWORD`-secretbestand aan;
  configtree wordt pas bij appstart gelezen. Bij SERVICE-rotatie moeten beide
  wijzigen; bij alleen generatieverhoging blijft de secret gelijk. Verwijder
  verdwenen topics uit `MQTT_CONSUMER_TOPICS`, beoordeel producerdoel/opt-in en
  herstart de applicatie in het goedgekeurde onderhoudsvenster.
  De UI past deze bestanden/routes niet aan. Automatic reconnect met oude
  SERVICE-gegevens blijft geweigerd. DEVICE-rotatie vraagt normaal alleen
  apparaatconfiguratie; ongewijzigde SERVICE-clients kunnen opnieuw verbinden.
- Controleer normale metingen via gecommitte rijen, niet alleen via een groen
  overzicht, PUBACK of reconnectlog. Geen uitgesloten netwerkproeven.

### Fouten en onzekere uitkomst in de beheerinterface

Een foutpagina of verbroken verbinding is **geen** bewijs dat niets is gewijzigd.
Sluit oude formulieren; laat één operator eerst de actuele toestand inspecteren.

| Signaal | Veilige vervolgstap |
| --- | --- |
| 400 / veldfout | Corrigeer de aangegeven invoer/bevestiging; voer passwordvelden opnieuw in. Gebruik het nieuwe formulier, niet browser-resubmit. MQTT-invoer wordt vóór de uiteindelijke uitgifte gecontroleerd; fouten tijdens uitvoering gaan naar een veilige foutpagina |
| 401 (Basic-API) / loginredirect | Controleer account, actuele secret en enabled-status via de bevoegde beheerder. Meld normaal opnieuw aan; geen automatische replay van de eerdere POST |
| 403 / CSRF | Geen autorisatie of ongeldige CSRF; open na normale login een vers formulier. Blijft dit zo, controleer rollen, cookiepad en bedoelde origin/proxy; schakel CSRF niet uit |
| 404 | Doel ontbreekt of is gelijktijdig verwijderd; open de lijst en controleer. Bij MQTT kan een race binnen de barrière de broker al gestopt hebben: controleer listener/ingestie afzonderlijk |
| 409 | Lees het conflict: naam/device-ID bestaand of permanent gereserveerd, bestaande devicehistorie, eigen-/laatste-ADMIN-regel of verlopen/gebruikt formulier. Controleer actuele metadata en open bewust een nieuw formulier; geen naamreservering wissen of policy omzeilen |
| 503 / timeout / afgebroken HTMX / onbekende fout | Uitkomst onzeker. Niet herhalen of succes veronderstellen. Herstel DB/poort/configuratie, lees actuele lijst/detail en volg de stappen hieronder |

UI-nonces zijn sessie-/actie-/doelgebonden, tien minuten geldig, maximaal 32
per sessie en worden vóór mutatie verbruikt, ook bij fouten. Open niet onnodig
veel formulieren/tabbladen. Een vers formulier is een nieuwe bewuste opdracht,
geen veilige automatische retry van een onbekende eerdere uitkomst.

1. Noteer tijd, doel-ID, actie, statuscode en vaste veilige foutcategorie;
   geen request-/responsebody, wachtwoord, hash of sessie-/CSRF-token.
2. Herstel infrastructuur en inspecteer metadata met normale ADMIN-toegang.
   Een MQTT-mutatie kan gecommit zijn terwijl de broker gesloten blijft.
   Herstel/start de app expliciet binnen de toegestane operatie; verbreed
   geen grants. Een `404` bij delete-retry herstart de broker niet.
3. Bij onzekere create: zoek eerst de exacte accountnaam/device-ID. Maak niet
   blind een alternatief account. Bij HTTP-passwordreset is het wachtwoord
   niet uit metadata af te leiden; probeer normale login via veilige invoer,
   of laat de andere ADMIN bewust opnieuw resetten.
4. Bij verloren MQTT-create-/rotatieresponse: de secret is niet terugleesbaar.
   Controleer het bestaande account en roteer daarna bewust opnieuw met een
   nieuw formulier, na herstel en met toestemming voor de brokeronderbreking.
   Sla de nieuwe uitgifte op en werk secret/client-ID bij.
5. Controleer resultaat én beschikbaarheid apart; meld opnieuw aan indien de
   eigen sessie ongeldig is. Ontbreekt alle ADMIN-toegang, volg
   [beperkt operatorherstel](#7-herstel-door-een-beperkte-operator).
   Geen automatische restore, verborgen noodaccount of handmatige hashreset.

### Secrets, browsergegevens en diagnostiek

HTTP-wachtwoorden worden door de beheerder ingevoerd en nooit teruggetoond.
MQTT-secrets verschijnen **alleen in de succesvolle create/rotate-POST-response**,
niet later via detail/GET, sessie of download. Sla ze direct op in de bevoegde
secretmanager/configuratie; draag ze via die voorziening over, niet via chat,
mail, issue, screenshot of gedeeld terminaltranscript. Deel niet de ADMIN-secret
met een meetclient. Controleer ontvanger, minimale toegang en secretversie.

Na opslag: verlaat de uitgiftepagina via detail, wis het klembord en meld af
op een gedeelde werkplek. Op LAN-HTTP is de Clipboard API-knop mogelijk niet
beschikbaar; handmatig kopiëren verandert de transportbeperking niet.
Annuleer een browservoorstel tot POST-resubmit, vooral zonder JavaScript.
`no-store`, uitgeschakelde HTMX-snapshots en DOM-/bfcache-opruiming beperken
herweergave, maar wissen geen screenshots, clipboard, browserinterne caches
of passwordmanager. HTMX mag een niet-geheime padmarker bewaren, geen HTML-cache.

Zet browsertracing/HAR/video, HTTP-bodylogging, driverdebugging, proxyrespons-
logging en shelltracing uit bij echte credentials. Deel alleen geredigeerde
metadata; ook dumps, hashes en containerinspecties zijn gevoelig. Bij vermoedelijke
lekkage: beperk artifacttoegang en laat credentials gecontroleerd vervangen,
met aandacht voor sessie-intrekking en brokerbrede reconnect.

Thymeleaf rendert de pagina's op de server. HTMX **4.0.2** (WebJar) en eigen
CSS/JavaScript worden met de app geleverd via `/admin/ui/assets/`,
zonder CDN of aparte Node-/SPA-runtime.
CSP beperkt externe/inline scripts; omzeil die niet voor diagnose.
Playwright **1.66.0** met de bijbehorende Chromium is alleen een testafhankelijkheid,
geen runtimebrowser. Versie-updates vragen de bestaande dependency-/CI-review.
Zie de [HTMX 4-migratie](htmx4-migration.md) voor de gewijzigde request- en history-lifecycle.

### Kloksynchronisatie en meettijdstippen

Linux-containers delen de realtimeklok van de host. Laat NTP op de host draaien;
voeg geen NTP-daemon, `SYS_TIME` of `--privileged` aan Home Monitor toe.
Controleer vóór ingebruikname of bij onverwachte toekomstige metingen:

```sh
timedatectl show --property=NTP --property=NTPSynchronized
timedatectl timesync-status --no-pager
date -u
podman exec home-monitor-dev date -u
```

De host moet gesynchroniseerd zijn; een andere weergegeven tijdzone is geen
klokafwijking. Op de ontwikkelhost is op 2026-12-01 bevestigd dat
`systemd-timesyncd` actief/enabled is, `NTPSynchronized=yes` rapporteert en de
containerklok met de host overeenkomt. Dit is geen doorlopende NTP-healthcheck.

`application.yml` configureert `measurement.future-tolerance: 1m` en
`measurement.earliest-timestamp: 2020-01-01T00:00:00Z`. Dit verwerpt nul en
epoch-plus-uptime-metingen van een ESP zonder werkende NTP-klok, maar behoudt
geldige oudere backlog vanaf de ingestelde begindatum. De toekomstige tolerantie
is inclusief; negatieve tolerantie is een configuratiefout. HTTP geeft bij een
ongeldig meettijdstip 400, MQTT verwerpt de meting met een veilige waarschuwing.
Deze broncodewijziging is pas actief na een afzonderlijk goedgekeurde deployment.

### Opslagfouten en begrensd herstel (#29)

Na een goedgekeurde uitrol betekent HTTP `200 success` een bevestigde commit of
identieke opgeslagen meting; `409` is een inhoudsconflict en `503` betekent dat
geen duurzame bevestiging beschikbaar is. Herhaal na herstel dezelfde
device/tijd/waarden: een onzekere maar uitgevoerde commit wordt dan duplicate,
niet een overschrijving. MQTT heeft maximaal drie pogingen en geen gegarandeerde
replay; `outcome=storage_failed` kan dus geaccepteerd verlies vóór commit betekenen.
Een PUBACK of herverbinding bewijst geen databaseopslag.

Controleer bij `storage_failed` de veilige `reason`-categorie:
`CAPACITY` (acht oproepen bezet), `STOPPING`, `INTERRUPTED` of `STORAGE`.
Controleer DB-beschikbaarheid/pooldruk en effectieve timeoutinstellingen; verruim
geen topicgrants en voeg geen onbegrensde retryworker toe. De nieuwe gedeelde
pool-/sessielimieten gelden ook voor identityqueries. MariaDB-fout 1969 kan
een locktimeout vóór zijn en wordt niet automatisch opnieuw geprobeerd.
Zie [timeouts en herstelgrenzen](measurement-store.md) voor de precieze defaults,
driverwaarneming en verificatiegaten.

Normaal stoppen sluit eerst opslagadmission en wacht maximaal 30 seconden op
lopende opslagoproepen, vóór afbraak van databaseresources. Controleer
`Measurement shutdown drained=true pending=0`. Bij een timeout/interrupt wordt
onbevestigd werk expliciet gelogd; geforceerd stoppen bewaart geen onvoltooide
MQTT-backlog. Deze drainlimiet is geen totale wall-clockgarantie voor alle
framework-shutdownfasen. De geautoriseerde devuitrol van 2026-12-06 staat
afzonderlijk in het handoff-register. Een volgende uitrol/herstelactie vereist
opnieuw expliciete toestemming; een documentwijziging voert die niet uit.

## 4. Eerste inrichting zonder verbonden apparaten

1. Start met consumer en producer uitgeschakeld. Stel databasecredentials,
   zelfgekozen bootstrapbeheerder en beide loopback-bindadressen in.
2. Start de JAR vanuit een schone werkdirectory. Er is geen `data/`-directory
   nodig; optionele brokertelemetrie staat uit.
3. Controleer de **effectieve** listeners, niet alleen de configuratie:

   ```sh
   ss -ltnp
   ```

   Vergelijk PID, lokale adressen en poorten met de bedoelde instellingen.
   Bevestig HTTP-port/brokerhost en -port in de startlogs. Controleer in een
   container óók host-portmappings en de containerlistener.
4. Meld de beheerder aan via de bestaande HTTP-client op de bedoelde URL.
   Controleer `GET /admin/users` en `GET /admin/mqtt-identities`. Gebruik Basic
   met een interactieve secretprompt of secretmanager, niet met een secret in
   het commando. Verwacht `200` en uitsluitend veilige metadata.
5. Maak voor normale HTTP-ingestie desgewenst een afzonderlijk account met
   `SENSOR`; `ADMIN` geeft geen impliciete ingestierol. `USER` is geen beheerrol.
   Maak vóór cutover een tweede actieve `ADMIN` en test die normale login.
6. Provision twee DEVICE-accounts via
   `POST /admin/mqtt-identities/devices`, met bijvoorbeeld de niet-geheime bodies:

   ```json
   {"username":"nodeA","deviceId":"roomA"}
   ```

   ```json
   {"username":"nodeB","deviceId":"roomB"}
   ```

   Verwacht telkens `201`. Bewaar de eenmalige secret veilig en controleer
   device-ID, enabled-status, exacte publish-grant en actuele client-ID.
7. Provision apart `POST /admin/mqtt-identities/services`:

   ```json
   {"username":"backend"}
   ```

   Verwacht `201`; controleer de twee exacte subscribe-grants en bewaar de
   SERVICE-secret afzonderlijk. Er is geen apparaatwachtwoord voor Camel.
   Laat de demo-producer voor deze procedure uitgeschakeld.
8. Stop de applicatie. Configureer SERVICE-gebruikersnaam, actuele basis-client-ID,
   SERVICE-secretbestand en
   `MQTT_CONSUMER_TOPICS=sensors/roomA/measur,sensors/roomB/measur`.
   Zet alleen `MQTT_CONSUMER_ENABLED=true`. Herstart en controleer beide consumer-
   routes en de effectieve listeners opnieuw.

### Environment, argumenten en containers

Environmentselectie staat in het configuratievoorbeeld. Equivalent voor de
niet-geheime listenerinstellingen:

```sh
java -jar target/bme680-0.0.1-SNAPSHOT.jar \
  --server.address=127.0.0.1 --server.port=8181 \
  --mqtt.broker.host=127.0.0.1 --mqtt.broker.port=1884
```

Argumenten bereiken Spring sinds de entrypointcorrectie en gaan vóór
environmentinstellingen. Zet dus geen conflicterende waarden in beide vormen.
De lokale Camel-URL volgt standaard de ingestelde MQTT-poort; een expliciete
`MQTT_BROKER_URL` moet je zelf consistent houden.

Voor containers: bouw de bestaande Dockerfile via de eigen Docker/Podman-bediening.
Mount de secret-directory read-only en lever niet-geheime waarden via een
extern env-bestand. De databasehost moet vanuit de container bereikbaar zijn;
`127.0.0.1` verwijst daar naar de container zelf. Voor gepubliceerde poorten moet
de applicatie binnen de container op de bedoelde interface luisteren; bind de
hostmapping aanvankelijk uitsluitend aan loopback. `EXPOSE` publiceert geen
poorten en is geen toegangsbeveiliging. Containerimage-uitvoering is alleen
geverifieerd als dat expliciet in het verificatieregister staat.

Bij rootless Podman hoort ook de gebruikersnamespace bij de runtimeconfiguratie.
De lokale testomgeving gebruikt `--userns=keep-id --user=1000:1000`, met de
secret-directory read-only gemount. Alleen `--user=1000:1000` behouden is niet
voldoende: zonder dezelfde mapping kan de container de hostsecrets niet lezen.
Vergelijk de oorspronkelijke create-opties/UID-mapping vóór vervanging; verruim
geen secretrechten en kopieer geen secrets het image in om een mappingfout op te lossen.
Zie de [UI-basis-handoff](admin-ui-foundation.md) voor de uitgevoerde testuitrol.

## 5. Back-up en daadwerkelijke cutover

- [ ] Firmwarevoorwaarden zijn op ieder actief/in scope apparaat getest; claim
      geen tweede fysieke node als alleen `living-room` is gecontroleerd.
- [ ] Tweede ADMIN-login en secretopslag zijn beschikbaar voor een bevoegde operator.
- [ ] Bewaar een coherente, versleutelde MariaDB-back-up inclusief rollen, grants,
      generaties, locktabellen en `flyway_schema_history`, plus applicatieversie,
      niet-geheime configuratie en bijbehorende secretversies. Gebruik de
      bestaande DBA-back-upprocedure en een geteste restore op een aparte database.
      Bewaar ook het huidige apparaatimage/configuratie volgens de firmwareprocedure.
- [ ] Plan een onderhoudsvenster; ongecommitte MQTT-berichten worden niet gegarandeerd
      hersteld. Houd voldoende stopgrace voor de 30-seconden-drain plus frameworkfasen;
      gebruik niet blind de korte standaardtimeout van de containerruntime.
- [ ] Stop de oude applicatie. Geen twee applicaties met dezelfde SERVICE-basis-ID.
- [ ] Start de compatibele complete applicatie/configuratie/databasecombinatie.
      Pas geen gedeeltelijke oude securityversie toe.
- [ ] Controleer adminlogins, actuele Flyway-migratiestatus, bewaarde identities/generaties,
      effectieve listeners en geconfigureerde SERVICE-subscriptions.
- [ ] Stel per apparaat eigen account, secret, actuele client-ID en concrete
      device-topic in. Herstart/herverbind één apparaat tegelijk.
- [ ] Observeer binnen het geïnventariseerde interval normale metingen van ieder
      actief apparaat via MQTT → Camel → opslag. Controleer gecommitte DB-rijen,
      topicafgeleide device-ID, exacte waarden en beide UTC-tijden; log/PUBACK
      alleen is onvoldoende.
- [ ] Controleer afwezigheid van secrets in de normale logs zonder ze opnieuw in
      logzoekcommando's of gedeelde output te zetten. Deel geen ruwe secretresponsen.
- [ ] Herstart eenmaal en bevestig beheerlogin, dezelfde bestaande DB-sleutels/
      waarden/ontvangsttijden en nieuwe rijen van actieve apparaten. Databaseinspectie
      vervangt geen ontbrekende historie-API. Leg tijden, versies en uitkomsten vast.

Voer geen uitgesloten netwerkscenario's uit. De oorspronkelijke #8-acceptatie
voor volledige afleverisolatie is niet aantoonbaar onder de geaccepteerde #6-
beperkingen en testafspraken. Markeer die expliciet als niet uitgevoerd/geaccepteerde
beperking, niet als geslaagd.

### Coherente back-up en veilige restore

- Bewaar **de hele applicatiedatabase** op één consistent InnoDB-snapshot:
  `measurement` inclusief ruwe én afgeleide kolommen,
  `measurement_calculation_backfill`, HTTP-users/rollen,
  vanaf schema V10 ook `weather_observation` en `weather_conflict`,
  vanaf V11 ook `weather_import_control` met activering, voortgang en wachttijden,
  MQTT-identities/grants/generaties/reserveringen,
  HTTP-sessierevisies en HTTP-naamreserveringen,
   vanaf V12 ook `passkey_user` en `passkey_credential` inclusief ingetrokken
   handle-/credentialtombstones (geen handles opnieuw genereren),
   vanaf V13 ook `passkey_feature_control` met beide beschikbaarheidskeuzes en
   de configuratierevisie,
  administration-locktabellen en `flyway_schema_history`. Een identity-only of
  pre-V5-back-up bevat geen latere meetgeschiedenis. Maak tijdens de dump geen
  DDL-/migratiewijzigingen. Bewaar serveraccountprivileges, configuratie,
  image/commit en secretversies afzonderlijk via de bestaande DBA/secretprocedure;
  app-rollen/grants zijn niet hetzelfde als MariaDB-serveraccounts.
- Gebruik een bevoegd backupaccount met de voor deze dump benodigde lees-/
  metadatarechten; ken geen globale ADMIN-rechten aan de runtime toe. Gebruik
  een beschermd client-optiebestand (`0600`) of secretmanager, nooit
  `--password=...`, shelltracing of credentials in een gedeelde opdracht.
- Versleutel vóór opslag, controleer checksum en decryptie/integriteit, bewaar
  archief én herstelbare sleutel veilig en arrangeer onafhankelijke/off-host
  bewaring. Een archief en sleutel op dezelfde verloren host zijn geen disaster
  recovery. Log geen dumpinhoud of hashes.

Voorbeeld voor een door de operator ingericht optiebestand en encryptiesleutel
(paden/recipient zijn placeholders, geen kant-en-klare live-restoreopdracht):

```sh
set -o pipefail
umask 077
mariadb-dump --defaults-extra-file=/secure/backup-client.cnf \
  --single-transaction --quick --hex-blob --skip-lock-tables \
  --databases homemonitor |
  gpg --batch --encrypt --recipient '<goedgekeurde-backup-key-id>' \
    --output /secure/archives/homemonitor.sql.gpg
```

Test restore alleen na toestemming op een **aparte geïsoleerde server/container**
zonder live data of verbinding met echte apparaten. Een `--databases`-dump bevat
zelf `CREATE DATABASE`/`USE`; alleen een andere `mariadb --database=...` meegeven
maakt restore op de live server niet veilig. Importeer plaintext rechtstreeks
van decryptie naar de geïsoleerde client, niet via een onbeschermd dumpbestand.
Start een eventuele restore-app met consumer/producer en KNMI-integratie uit en loopback/afzonderlijke
poorten; voorkom verbinding met de live broker/SERVICE-sessie.

Controleer na restore vóór acceptatie:

1. De verwachte Flyway-versie/checksums en een compatibele applicatieversie.
   Geen `clean`, ongerichte `repair`, wijziging van toegepaste migraties of
   destructieve V5/V9/V10-downgrade om een oud image te laten starten.
2. HTTP-/MQTT-identities, rollen/grants en actuele generaties tegen de beschermde
   inventaris; voorkom herleving van ingetrokken toegang.
3. Meetgegevensaantallen, bestaande device/tijd-sleutels, alle exacte ruwe/
   afgeleide decimalen, berekeningsversie, gemeten/ontvangen UTC-tijden en
   backfillcheckpoint tegen de back-upinventaris. Een NULL-modelresultaat bij
   verwerkte versie 1 is niet hetzelfde als een onverwerkte rij.
   Vanaf V10 ook weather-bronsleutels, exacte snapshots/veldstatussen,
   ontvangst-/aanvultijden en conflictregistratie vergelijken.
4. Read-only ophalen na appherstart. Normale ingestie rooktesten alleen op
   geïsoleerde testidentities/topics, nooit met ongeautoriseerde brokeracties.
5. Leg gemeten uitkomsten en gaten vast. Een pre-V5-restoretest vervangt geen
   restoretest van een actuele back-up mét meetgeschiedenis.

Vóór een volgende rollout: controleer via een bevoegde read-only DB-sessie
`@@innodb_flush_log_at_trx_commit` en `@@sync_binlog` en beoordeel opslaghardware,
binlog/replicatie en herstelbeleid. `innodb_flush_log_at_trx_commit=1` is een
relevante instelling, geen uitgevoerde stroomuitvaltest; `sync_binlog=0` bewijst
geen per-commit binlogsynchronisatie. Logs of een containerherstart bewijzen geen
herstel na disk-/stroomverlies.

Het vóór opslag bewaarde phase-1-image is geen goedgekeurde phase-2-rollback:
het kan HTTP-succes zonder duurzame opslag melden. Bewaar het voor onderzoek,
maar schakel niet stilzwijgend naar log/discard terug. Pauzeer bij onzekere
migratie-/compatibiliteitsfouten en kies een gereviewde forward-fix of expliciet
goedgekeurde restore naar een geïsoleerd doel. Verwijder bestaande historie niet.

### Schema en rollbackcompatibiliteit van beheer

De **code- en devbaseline is V13**.
De afzonderlijk goedgekeurde [#136-uitrol](passkey-settings.md) op 28 december
2026 voegt een duurzame beheeroptie voor registratie en passkeylogin toe.
Beide functies blijven uitgeschakeld; de beheerder kan ze afzonderlijk aanzetten.
Dit beschrijft de stand tijdens de #136-uitrol. De eigenaar heeft daarna
registratie/login ingeschakeld en Windows/Chrome/Windows Hello en Android/Chrome
als werkend bevestigd; zie [de #122-clientmatrix en het uitrol-/smokeplan](passkey-acceptance.md).
De afzonderlijk goedgekeurde
[#121-uitrol](passkey-management-recovery.md#afzonderlijk-goedgekeurde-deployment-naar-home-monitor-dev)
op 27 december 2026 voegt eigen passkeybeheer en gecontroleerd credentialherstel
toe zonder schemawijziging. De vorige container en gecontroleerde versleutelde
backups zijn behouden; registratie en passkeylogin blijven uitgeschakeld.
De eerdere afzonderlijk goedgekeurde
[#115-uitrol](passkey-login.md#afzonderlijk-goedgekeurde-lokale-deployment) op
26 december 2026 voegt de passkeytabellen toe; registratie en passkeylogin blijven
uitgeschakeld. Backup/restore, behoud van bestaande data en de concrete vorige
binary op V12 zijn gecontroleerd. De HTTPS/proxy/cookie-instellingen zijn behouden.
Na de eerdere #83-uitrol met V10
heeft de afzonderlijk goedgekeurde #85-uitrol op 2026-12-14 V11 en de weer-UI
toegepast, met KNMI nog uitgeschakeld en ontbrekende writergrants ongewijzigd.
#75 voegde opgeslagen berekeningen en het backfillcheckpoint toe; #83 voegt
afzonderlijke [weather-opslag en conflictregistratie](weather-storage.md) toe.
#66/#67 voegen geen schema of index toe. Beoordeel naast
Flyway-validatie altijd de schrijverssemantiek:

| Migratie | Te behouden contract bij herstel/rollback |
| --- | --- |
| V1–V4 | HTTP/MQTT-identiteiten, rollen, grants, beheerlocks en MQTT-generaties/client-ID-controle |
| V5 | Meetwaarden, bron-/tijdsleutels en ontvangsttijden; geen terugkeer naar log/discard |
| V6 | Persistente HTTP-sessierevisie; oude writers verhogen deze niet en kunnen ingetrokken logins verkeerd behandelen |
| V7 | Permanente MQTT-naam/device-ID-reserveringen; oude writers kunnen hergebruik toelaten |
| V8 | Permanente HTTP-naamreserveringen; oude writers kunnen verwijderde namen opnieuw uitgeven |
| V9 | Negen opgeslagen afgeleide resultaten, berekeningsversie en hervatbaar checkpoint; oude writers laten nieuwe rijen onverwerkt achter een al compleet checkpoint |
| V10 | Twee nieuwe weather-tabellen, geen wijziging aan bestaande gegevens; oudere code kent deze opslag niet. Beoordeel Flyway/writers vóór rollback; geen automatische downgrade |
| V11 | Persistente importcontrole/lease/backoff; een oude checkpoint kan hervatting en budget beïnvloeden. Geen reset om wachttijden te omzeilen; activering blijft afzonderlijk |
| V12 | Additieve passkeytabellen met permanente handle-/credentialreserveringen. Neem beide op in de coherente backup; geen tabelverwijdering of blinde upsert. Artifactrollback laat V12 staan en houdt passkeys uit; zie [opslag-/herstelgrenzen](passkey-storage.md) |
| V13 | Duurzame passkeyschakelaars en configuratierevisie. Neem de tabel op in backups. V12 kan op het additieve schema starten, maar kent de schakelaars niet en gebruikt zijn oude opstartflags; controleer die afzonderlijk. Geen tabelverwijdering of reset; zie [beheer en uitrolgrenzen](passkey-settings.md) |

Voor V8→V9: beoordeel vóór het onderhoudsvenster de UPDATE-rechten op uitsluitend
de negen afgeleide kolommen plus `calculation_version`, en op de checkpoint-tabel.
SELECT/INSERT/DDL alleen volstaat niet voor de historische backfill. Gebruik
een afzonderlijk bevoegde DBA of laat de eigenaar beperkte grants expliciet
goedkeuren; geen brede UPDATE op ruwe historie of ad-hocrechten tijdens een
rooktest. De backfill gebruikt de Flyway-datasource; bij het standaard gedeelde
account moeten die rechten dus daar beschikbaar zijn.
De eerdere live fout daarop rolde veilig terug en is met door de
eigenaar uitgevoerde kolomgrants hervat; dat is geen automatische bevoegdheid
voor een volgende omgeving.

V9 draait schema→begrensde Java-backfill vóór applicatie-ingress, zonder
gelijktijdige oude writers. Resultaten en checkpoint committen per 250 rijen.
Wacht op `completed=1` en nul onverwerkte rijen vóór acceptatie; verwerkte NULL
is toegestaan. Bij fout blijft startup gestopt: diagnose/voorwaartse fix en
herstart hervatten vanaf het checkpoint, geen blinde Flyway-repair of restore.
Zie [opgeslagen luchtwaarden en herstel](stored-air-values.md).

Geen oude/nieuwe identity-writers mengen. Stop de app vóór een goedgekeurde
rollback; in-memory logins vervallen, maar dat maakt een oude writer niet veilig.
Een bewaarde container is alleen een rollbackkandidaat: toets schema, revisies,
reserveringen, generatiepolicy, grants, berekeningsversie/checkpoint en
opslagcontract vóór herstart. Een compatibele vorige V9-binary is niet hetzelfde
als een pre-V9-writer; laat de laatste niet ongemerkt weer ingestie accepteren.
Drop geen kolommen/tabellen en verwijder geen reserveringen of Flyway-history.
Kies bij incompatibiliteit een gereviewde forward-fix of een afzonderlijk
goedgekeurd herstelplan.

Een oudere volledige snapshot kan toegang herleven én nieuwere measurements/
accountwijzigingen verliezen. Een identity-only restore combineert mogelijk
onverenigbare generaties, revisies en historie. Herstel daarom eerst geïsoleerd,
vergelijk met de actuele beschermde inventaris en laat de eigenaar expliciet
beslissen over eventuele dataterugzetting en reconciliatie. Het bewaren van beide
histories heeft voorrang boven blind terugschakelen; zonder veilig plan blijft
de installatie gepauzeerd. Een geslaagde geïsoleerde restore autoriseert geen
restore over live data.

## 6. Rotatie en uitschakelen

Plan bij MQTT-revoke, delete, rotatie en uitschakelen een korte brokerbrede onderbreking. Alle clients
moeten reconnecten; berichten kunnen verloren gaan.

### Exact grantbeheer en verwijderen (V7)

De applicatieservices, Basic/JSON-beheer-API's en browserformulieren ondersteunen
exact grant/revoke en delete. Gebruik een gevalideerde
`deviceId` en `permission`, geen vrije topictekst. Zie het
[MQTT-lifecyclecontract](mqtt-lifecycle-grants.md) voor de toegestane matrix,
JSON-routes, foutuitkomsten en rollbackgrenzen.

- Grant-add is idempotent zonder brokerherstart. Het schakelt geen producer of
  Camel-route in en past geen `MQTT_CONSUMER_TOPICS` aan.
- Revoke en delete stoppen de volledige broker. Een werkelijke revoke verhoogt
  de generatie van de identiteit; DEVICE-delete ruimt SERVICE-grants op zijn
  topic op en verhoogt iedere getroffen SERVICE-generatie één keer. Lees de
  nieuwe client-ID's uit metadata en werk externe clients/configuratie bij.
  Secret en enabled-status blijven bij grantwijzigingen ongewijzigd.
- Deletions reserveren MQTT-usernames en DEVICE-ID's permanent, ook zonder ooit
  ontvangen metingen. Behoud/reserveer deze tabel in iedere backup/restore;
  het runtime-account heeft `SELECT`/`INSERT` op `mqtt_identity_reservation` nodig.
  Geen endpoint maakt deze namen vrij. Vervangende fysieke apparaten krijgen
  nieuwe ID's; dezelfde identiteit onderhoud je via disable/rotate/enable.
- Een SERVICE krijgt bij provisioning defaults voor bestaande DEVICE-topics.
  Andere provisioning, enable, rotatie of restart herstellen geen ingetrokken
  oude grants; nieuwe DEVICE-topics krijgen nog wel defaults, ook voor disabled
  SERVICE-accounts. Een nieuwe SERVICE is een nieuwe expliciete uitgifte.
- Een `503` na commit/herstartfout is geen bewijs van rollback. Delete kan al
  uitgevoerd zijn; een retry met die ID geeft dan `404` en herstart de listener
  niet. Inspecteer de lijst/DB-toestand en herstel de app expliciet volgens dit
  runbook. Geen blinde retries, directe grantreparatie of automatische restore.
- Bij een verbindingsfout of timeout op MQTT-accountdetail verschijnt een
  waarschuwing dat de uitkomst onzeker kan zijn. Gebruik **Actuele accountgegevens
  bekijken** voor een gewone GET met actuele metadata en nieuwe formuliernonces,
  of **Naar MQTT-accountoverzicht** als het account niet meer bestaat.
  Deze links herhalen geen mutatie en geven geen nieuw geheim uit. Controleer
  eerst de toestand en bevestig alleen daarna een eventuele bewuste nieuwe actie;
  de waarschuwing bewijst geen mislukking, succes of rollback.
- Oude runtimes negeren V7-reserveringen. Meng na deletes geen oude/nieuwe
  schrijvers en downgrade niet blind naar code die naam-/ID-hergebruik toelaat.
  Meetgeschiedenis blijft onafhankelijk en wordt niet gecascadeerd verwijderd.

### Credentialrotatie en status

- DEVICE-rotatie: `POST /admin/mqtt-identities/{id}/credentials` met `{}`.
  Bewaar nieuwe secret en metadata direct. Werk **zowel** secret als client-ID
  op het apparaat bij. Controleer daarna een normale meting.
- DEVICE uitschakelen: `PUT /admin/mqtt-identities/{id}/enabled` met
  `{"enabled":false}`. Controleer veilige metadata en brokerherstart.
  Opnieuw inschakelen herstelt geen oude generatie; lees de actuele client-ID.
- SERVICE-rotatie: dezelfde credential-API, vervolgens secretbestand en
  `MQTT_CLIENT_ID` bijwerken en applicatie herstarten. De andere SERVICE-
  verbindingen gebruiken dezelfde accountgeneratie.
- Een `503` kan betekenen dat de wijziging al gecommit is maar de broker nog
  gestopt is. Onderzoek database/poort/configuratie; herhaal zo nodig rotatie als
  de eenmalige secret niet ontvangen is. Veronderstel geen rollback op basis van
  alleen een HTTP-fout.

## 7. Herstel door een beperkte operator

1. **Andere actieve ADMIN bereikbaar:** laat die via de bestaande beheer-API
   of het browserformulier het betreffende wachtwoord en, waar nodig,
   accountstatus herstellen.
   Test daarna de normale login; HTTP-reset beëindigt geen MQTT-account.
2. **Geen bruikbare ADMIN-login:** stop de applicatie, isoleer de listeners en
   schakel de bevoegde host-/databaseoperator in. Bootstrapvariabelen resetten
   een bestaande account niet. Verwijder geen gebruikerstabel en wijzig geen
   hashes/rollen handmatig als gelegenheidsoplossing.
3. Bewaar een back-up van de huidige toestand voor onderzoek. Selecteer de
   vooraf geteste coherente back-up met een bekende actieve ADMIN en de
   bijbehorende beschikbare secretversie. Vraag afzonderlijke toestemming voor
   herstel en de gevolgen voor latere historie/accountwijzigingen. Herstel via
   de DBA-procedure naar een aparte database; controleer schema/history en start de compatibele
   applicatie alleen lokaal met consumer/producer uitgeschakeld.
4. Verifieer beide normale beheerlogins, accounts, grants en generaties. Een
   oudere back-up kan recent uitgeschakelde accounts opnieuw actief maken en
   nieuwere credentialgeneraties verliezen. Vergelijk met de inventaris en
   reconcileer status/rotaties via de beheer-API **vóór** listeners/apparaten
   opnieuw worden vrijgegeven.
5. Werk SERVICE-/apparaatcredentials en client-ID's bij indien de herstelde
   versie afwijkt. Voer de normale twee-apparatenrooktest opnieuw uit.
6. Zonder geschikte back-up of tweede beheerder blijft de installatie gestopt;
   er is geen geautomatiseerd noodaccount. Een nieuwe inrichting is een
   afzonderlijke, expliciet geplande operatie met herprovisioning, geen reset
   die bestaande gegevens stilzwijgend weggooit.

Bij een mislukte migratie: herstel de coherente back-up of maak een gereviewde
forward-fix. MariaDB-DDL kan gedeeltelijk uitgevoerd zijn. Geen automatische
schema-downgrade, `clean` of ongerichte `repair`. Een oude applicatie zonder
de huidige controles is geen veilige rollback, ook niet op hetzelfde netwerk.

## 8. Verificatieregister

Leg de echte uitvoering vast zonder secrets. Een groene CI is geen bewijs van
een fysieke apparaat- of containercutover.
Het [dashboardregister uit #67](dashboard-handoff.md#verificatieregister)
scheidt het actuele #66-test-/CI-bewijs, eerdere afzonderlijke devuitrollen en
resterende operatoracties. Het [historische Admin UI-register](admin-ui-handoff.md#verificatieregister)
bewaart daarnaast het #47-bewijs en de toenmalige installatie.
Onderstaande tabel is de historische fase-2-stand (#30, 6 december 2026),
niet de huidige UI-/back-upstatus.

| Onderdeel | Status |
| --- | --- |
| Java 21, Maven, MariaDB, HTTP, broker, Camel | #30 na testoptimalisatie: `mvn -B clean verify`, 88 tests geslaagd (49 unit/architectuur + 39 integratie), nul fouten/skips/Checkstyle-overtredingen. JaCoCo: line 92,3%, branch 79,6%; zie [handoff](measurement-storage-handoff.md). Hosted CI voor #30 nog niet geverifieerd |
| JAR met CLI-listeners, twee DEVICE-accounts en SERVICE | Packaged-app-test: onafhankelijke DB-inspectie, nieuwe JVM, bewaarde HTTP/MQTT-rijen, replay en verse MQTT-ingestie; geen tweede fysieke sensorclaim |
| Environment-listeners en configtree-secretbestanden | Geslaagd: aparte packaged-app-start, effectieve poorten, normale ADMIN-aanvraag, shutdown en vrijgegeven MQTT-poort |
| Accountopslag/herstart, rotatie, disablement | Bestaande repository-/lifecycle-integratietests |
| Normale HTTP-ingestie | Gecommitte DB-rijen, exactheid/tijden, 200/replay, 409/conflict en gecontroleerde afwijzing via packaged-app-test |
| Firmwarecapaciteiten | Alleen bronreview op hierboven vastgelegde commit |
| Echt ESP8266-apparaat en EEPROM-/firmwaremigratie | Normale `living-room`-metingen in dev bevestigd; geen nieuwe flash/EEPROM-migratietest binnen #30 |
| Containerimage-build en -uitvoering | Door eigenaar geautoriseerde devuitrol op 2026-12-06: image `dev-df81b6f`, V4→V5, ADMIN-APIs 200, rijen behouden en verse ingestie na herstart |
| TLS-terminatie / MQTT-TLS en certificaatcontrole | Niet ingericht of geverifieerd; niet bedoeld voor deze private-LAN-uitrol |
| Operationele databaseback-up en restore | Versleutelde pre-V5-back-up gemaakt en naar geïsoleerde disposable MariaDB hersteld; geen restore over live data. Actuele post-V5-historyback-up/restore en off-host bewaring blijven operatoracties |
| Volledige afleverisolatie | Geen garantie; geaccepteerde brokerbeperkingen blijven gelden |
