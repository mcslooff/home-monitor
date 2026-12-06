# POC: installatie, omschakeling en herstel

Dit runbook hoort bij roadmapstap 1. Het beschrijft bediening van de ene ingebouwde
broker, geen nieuwe releaseomgeving. Lees ook de API- en configuratiereferentie in
[README](../README.md). Metingen blijven in-memory; duurzame meetopslag is latere
functionaliteit.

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

### Firmwareafhankelijkheid — nog niet klaar voor fysieke omschakeling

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
Hier is geen firmware aangepast, geflasht of vrijgegeven.
Werk die handoff af vóór fysieke cutover. Herbeoordeel een nieuwere firmwareversie;
de bronreview is geen bewijs van wat momenteel op ieder apparaat draait.

## 3. Bouw, database en secrets

1. Gebruik JDK 21, Maven en MariaDB 11.8. Bouw met `mvn -B verify`.
   De bestaande CI gebruikt dezelfde Maven-verificatie. Voor rootless Podman:

   ```sh
   systemctl --user start podman.socket
   export DOCKER_HOST="unix://${XDG_RUNTIME_DIR}/podman/podman.sock"
   export TESTCONTAINERS_RYUK_DISABLED=true
   mvn -B verify
   ```

   Gebruik voor integratietests uitsluitend disposable containers of een aparte
   testdatabase; nooit de operationele identiteitdatabase. Zonder containers heeft
   de V4→V5-upgradetest ook een afzonderlijke lege `TEST_MIGRATION_DATABASE_URL`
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
   V5 voegt de meetgegevenstabel toe zonder ingestie al aan te sluiten.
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
framework-shutdownfasen. #30 en afzonderlijke uitrolgoedkeuring blijven vereist;
hiermee is geen draaiende container aangepast.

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

## 5. Back-up en daadwerkelijke cutover

- [ ] Firmwarevoorwaarden hierboven zijn afgerond en op beide apparaten getest.
- [ ] Tweede ADMIN-login en secretopslag zijn beschikbaar voor een bevoegde operator.
- [ ] Bewaar een coherente, versleutelde MariaDB-back-up inclusief rollen, grants,
      generaties, locktabellen en `flyway_schema_history`, plus applicatieversie,
      niet-geheime configuratie en bijbehorende secretversies. Gebruik de
      bestaande DBA-back-upprocedure en een geteste restore op een aparte database.
      Bewaar ook het huidige apparaatimage/configuratie volgens de firmwareprocedure.
- [ ] Plan een onderhoudsvenster; in-memory berichten/queues worden niet hersteld.
- [ ] Stop de oude applicatie. Geen twee applicaties met dezelfde SERVICE-basis-ID.
- [ ] Start de compatibele complete applicatie/configuratie/databasecombinatie.
      Pas geen gedeeltelijke oude securityversie toe.
- [ ] Controleer adminlogins, migratiestatus, effectieve listeners en beide
      SERVICE-subscriptions voordat apparaten verbinden.
- [ ] Stel per apparaat eigen account, secret, actuele client-ID en concrete
      device-topic in. Herstart/herverbind één apparaat tegelijk.
- [ ] Observeer binnen het geïnventariseerde interval een normale meting van beide
      apparaten via MQTT → Camel → `Bme680Service`. Controleer de topicafgeleide
      device-ID en meetwaarden; een client-PUBACK alleen is onvoldoende.
- [ ] Controleer afwezigheid van secrets in de normale logs zonder ze opnieuw in
      logzoekcommando's of gedeelde output te zetten. Deel geen ruwe secretresponsen.
- [ ] Herstart de applicatie eenmaal en bevestig normale beheerlogin en beide
      metingen opnieuw. Leg tijden, versies en veilige uitkomsten vast.

Voer geen uitgesloten netwerkscenario's uit. De oorspronkelijke #8-acceptatie
voor volledige afleverisolatie is niet aantoonbaar onder de geaccepteerde #6-
beperkingen en testafspraken. Markeer die expliciet als niet uitgevoerd/geaccepteerde
beperking, niet als geslaagd.

## 6. Rotatie en uitschakelen

Plan bij iedere MQTT-mutatie een korte brokerbrede onderbreking. Alle clients
moeten reconnecten; berichten kunnen verloren gaan.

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

1. **Andere actieve ADMIN bereikbaar:** laat die via de bestaande beheer-API het
   betreffende wachtwoord herstellen en, waar nodig, accountstatus herstellen.
   Test daarna de normale login; HTTP-reset beëindigt geen MQTT-account.
2. **Geen bruikbare ADMIN-login:** stop de applicatie, isoleer de listeners en
   schakel de bevoegde host-/databaseoperator in. Bootstrapvariabelen resetten
   een bestaande account niet. Verwijder geen gebruikerstabel en wijzig geen
   hashes/rollen handmatig als gelegenheidsoplossing.
3. Bewaar een back-up van de huidige toestand voor onderzoek. Selecteer de
   vooraf geteste coherente back-up met een bekende actieve ADMIN en de
   bijbehorende beschikbare secretversie. Herstel via de DBA-procedure naar
   een aparte database; controleer schema/history en start de compatibele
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

| Onderdeel | Status |
| --- | --- |
| Java 21, Maven, MariaDB, HTTP, broker, Camel | Lokale `mvn -B clean verify`: 44 tests geslaagd (20 unit + 24 integratie), echte tijdelijke MariaDB 11.8; hosted CI voor deze wijziging nog niet geverifieerd |
| JAR met CLI-listeners, twee DEVICE-accounts en SERVICE | Geautomatiseerde packaged-app-test |
| Environment-listeners en configtree-secretbestanden | Geslaagd: aparte packaged-app-start, effectieve poorten, normale ADMIN-aanvraag, shutdown en vrijgegeven MQTT-poort |
| Accountopslag/herstart, rotatie, disablement | Bestaande repository-/lifecycle-integratietests |
| Normale HTTP-ingestie | Bestaande HTTP-compatibiliteitstest |
| Firmwarecapaciteiten | Alleen bronreview op hierboven vastgelegde commit |
| Echt ESP8266-apparaat en EEPROM-/firmwaremigratie | Niet uitgevoerd; cutovervoorwaarde |
| Containerimage-build en -uitvoering | Niet uitgevoerd |
| TLS-terminatie / MQTT-TLS en certificaatcontrole | Niet ingericht of geverifieerd; niet bedoeld voor deze private-LAN-uitrol |
| Operationele databaseback-up en restore | Operatoractie; niet uitgevoerd op de operationele installatie |
| Volledige afleverisolatie | Geen garantie; geaccepteerde brokerbeperkingen blijven gelden |
