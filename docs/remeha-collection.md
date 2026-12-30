# Begrensde Remeha-dashboardcollector (#149)

Vijfde stap van [#140](https://github.com/mcslooff/home-monitor/issues/140):
verbind de bestaande [authenticatie](remeha-authentication.md),
[dashboarddecoder](remeha-api-contract.md) en [snapshotopslag](remeha-snapshots.md).
Dit implementeert geen energiecollectie (#150), meetpresentatie (#151) of
verwarmingsbediening. De implementatieopdracht deed geen live providerverzoek
of deployment; de later afzonderlijk goedgekeurde devuitrol staat onderaan.

Vervolg: [#150](remeha-energy.md) voegt maximaal één capability-gated
energieverzoek onder dezelfde admission/lease toe en bewaart herzienbare
perioden met een aparte V17-migratie. De hieronder beschreven V16-uitrol
activeerde die nieuwe energie-endpoints niet.

## Drie onafhankelijke poorten

1. De beheerder valideert credentials bewust via de bestaande ADMIN-/CSRF-
   formulierflow. Pas na succes worden credentials/tokens versleuteld opgeslagen.
2. Na die validatie kiest de beheerder afzonderlijk **Uitlezen inschakelen**.
   Elke geslaagde hervalidatie zet deze toestemming opnieuw uit.
3. Het proces moet `REMEHA_COLLECTION_ENABLED=true` hebben.
   Deze aanvullende killswitch is op verzoek van de eigenaar **standaard true**.
   De beheerder kan dus zonder extra procesconfiguratie collectie inschakelen.
   Expliciet `false` blokkeert alle collectie, ook bij opgeslagen toestemming.
   De beheerpagina toont of de collector in dit proces beschikbaar is.

Vervolg met V18: [instelbare planning](remeha-scheduling.md) gebruikt duurzame
beheerinstellingen, standaard **10 minuten**. De onderstaande vaste
procesintervalbeschrijving hoort bij de eerdere implementatie.

Het oorspronkelijke interval was `REMEHA_COLLECTION_INTERVAL_SECONDS`, standaard **60**,
toegestaan **60–3600 seconden**. Buiten die grenzen weigert de configuratie te
starten. Een interval loopt vanaf voltooiing van een geslaagde collectie, niet
als vaste-rate inhaalwerk. Een herstart gebruikt de bestaande duurzame keuzes,
cooldowns en eventuele authenticatiepauze, zonder wachtwoordlogin.

De aparte lifecycleworker controleert elke vijf seconden of werk mag starten.
Bij uitgeschakelde toestemming plant hij geen providerwerk; de constante
supervisietick leest alleen de database om latere beheeracties te zien. Er is
geen groeiende HTTP-taakwachtrij. De processchakelaar false start ook geen worker.

## Read-only providerpad

Contractreferentie blijft
[`msvisser/remeha_home` op `691f0c5f12666c1f0b618e252ceb9255c0ec4690`](https://github.com/msvisser/remeha_home/tree/691f0c5f12666c1f0b618e252ceb9255c0ec4690),
specifiek `custom_components/remeha_home/api.py`:

- Alleen `GET https://api.bdrthermea.net/Mobile/api/homes/dashboard?t=<epoch>`.
  Bearer token en de publieke upstream app-subscriptionidentifier gaan in headers.
- Eén request ontdekt alle appliances en beide soorten zones via de begrensde
  decoder; geen hardcoded ketel- of zone-ID en geen request per meetveld.
- Geen redirects, cookies, loginfallback, control-POST of automatische HTTP-retry.
  Succesvolle bodies worden tijdens ontvangst begrensd; foutbodies niet gelezen.
- Technische gatewaymetadata wordt **niet** opgehaald: deze stap heeft daarvoor
  nog geen afnemer. Geen onnodige technicaldetails-request bij iedere poll en geen
  onvolledige cache die als verse metadata wordt gepresenteerd.
- Eén `collectedAt` per dashboardrequest. Dit is lokale ophaaltijd, nooit een
  vervanging voor ontbrekende/sentinel-brontijd of bewijs van apparaatgezondheid.
  Geen oude appliance-/zonewaarden bij een nieuwe collectie aanvullen.

De implementatie is zelfstandig geschreven; geen upstream implementatiecode
gekopieerd. Productie-URLs zijn niet configureerbaar. Alleen tests hebben een
package-private seam naar een lokale, succesvolle fixture.

## Admission, budgetten en late resultaten

| Onderdeel | Lokale grens |
|---|---|
| Gelijktijdige collectie | Eén lokale run én één gedeelde databaselease |
| Collectielease | 120 seconden |
| Tokenrefresh | Hoogstens één flow per poll; bestaande totale deadline 60 s |
| Dashboard | Eén GET; totale header/body-deadline 15 s, connecttimeout 5 s |
| Dashboardbody | 1 MiB tijdens ontvangst; bestaande decodergrenzen blijven gelden |
| Database | Korte transacties van maximaal 5 s; authenticatie behoudt 2 s |
| Opslagretry | Hoogstens één retry van hetzelfde immutable snapshot; geen extra GET |
| Onverwachte DB-/statusfout | Minimaal 60 s lokale rem vóór nieuwe admission |
| Shutdown | Geen nieuwe admission; interrupt HTTP en maximaal 20 s worker-drain |

Er staat geen databasetransactie open tijdens refresh of dashboard-HTTP.
De lockvolgorde is overal **authenticatie → collectie**. Toestemming,
authenticatieblokkade/-lease, beide cooldowns en de collectielease worden vóór
nieuw werk gecontroleerd. De tokenrevisie wordt na eventuele refresh nogmaals
gecontroleerd vóór de dashboardrequest.

Snapshot en succesvolle collectiestatus committen in **dezelfde** korte
transactie, onder controle van bron, lease-owner, vervaltijd, actuele toestemming
en authenticatierevisie. De bestaande publieke snapshotpoort behoudt zijn
gedrag; de collectieadapter gebruikt een package-private transactiefence,
ook bij idempotente replay. Er is geen nested connection/REQUIRES_NEW onder
de auth-/collectielocks.

Validatie en enable/disable maken de collectielease en replay-owner ongeldig.
Late responses/rejections kunnen dus geen nieuwere keuzes blokkeren, toestemming
herstellen of oude-accountgegevens opslaan. Een reeds toegelaten netwerkrequest
kan nog afronden; disable wacht niet op de provider. Het resultaat wordt gefenced.
Shutdown sluit de applicationcollector vóór het onderbreken van de worker,
zodat een laat dashboardresultaat geen nieuw opslagwerk start.

`sourceId` is een opaque UUID-generatie, geen e-mailadres of token. V16 maakt
een eerste generatie voor eventuele bestaande credentials. Elke geslaagde
credentialvalidatie maakt in dezelfde transactie een nieuwe generatie en wist
de collectiestatus voor het vorige account. Tokenrefresh behoudt de generatie;
oude snapshots blijven onder de oude bron beschikbaar.

## Fouten, pauzes en versheid

- Een bruikbaar access token wordt hergebruikt; alleen een bijna verlopen token
  wordt gerefresht, nooit het opgeslagen wachtwoord. API-401/403 blokkeert de
  bijbehorende authenticatierevisie duurzaam. Refresh-400/401/403 en onbruikbare
  tokenresponses behouden de bestaande duurzame blokkade. Alleen expliciete
  succesvolle hervalidatie heft die op; daarna is nieuwe toestemming nodig.
- Bij transport/service/response/opslagfouten: volgende polls na achtereenvolgens
  **60, 120, 240, 480, 960, 1920 en maximaal 3600 seconden**. Geen HTTP-retry
  binnen dezelfde poll. Succes reset de failureteller.
- Dashboard-429 wacht minimaal **300 seconden**. Geldige `Retry-After`-seconden
  of HTTP-datum verlengen die tijd waar nodig, ook bij 5xx. OAuth-/refresh-
  responses dragen hun `Retry-After` nu eveneens naar de duurzame authcooldown.
  Een zeer groot numeriek interval houdt verzoeken conservatief tegen, in plaats
  van kort na overflow opnieuw te proberen. Onbruikbare/past-date headers verkorten
  nooit de lokale backoff. Uit-/inschakelen en credentialvervanging wissen de
  bestaande provider-/collectiecooldown niet.
- Als het proces stopt of de DB onbereikbaar wordt vóór een eindstatus is
  gecommit, blijft een onafgeronde lease over. Na leaseverval pauzeert admission
  **duurzaam voor hervalidatie**, in plaats van de onzekere request opnieuw uit
  te voeren. Zo leidt ook een ontvangen maar niet-opgeslagen authafwijzing niet
  tot een nieuwe verzoeklus na herstel/herstart. Deze conservatieve keuze kan
  ook na een onderbroken geslaagde request aandacht van de beheerder vragen.
- Snapshotopslag hergebruikt bij de ene toegestane opslagretry exact hetzelfde
  object, bron, collectietijd en inhoud. Een verloren commitbevestiging convergeert
  via replay naar één rij én dezelfde succesvolle status. Als ook de retry
  onzeker blijft, wordt geen nieuwe succes-/versheidsclaim gemaakt.

De beheerpagina toont uitsluitend veilige collectiecategorie, laatste poging,
laatste succesvolle ophaaltijd en vroegst toegestane volgende tijd. Dit is
**niet** de provider-apparaatstatus of een belofte van een volgende request.
Oude succesvolle snapshots blijven oud bij een nieuwe fout of pauze. Een
onleesbare database levert een onbeschikbare statuspagina, geen gezonde fallback.
Geen accounts, tokens, bronbodies, URLs of onderliggende exceptions in deze status.

## V16 en latere uitrol

V16 maakt alleen `remeha_collection` met één rij; V1–V15 blijven ongewijzigd.
Bestaande auth-, snapshot-, meet-, weer- en identitytabellen blijven behouden.
Runtime heeft **SELECT en UPDATE** op `remeha_collection` nodig, naast de
eerdere authenticatierechten en SELECT/INSERT op de snapshottabel. De identiteit
die V16 toepast heeft ook **CREATE en INSERT** voor tabel/seed nodig.
Er zijn in deze opdracht geen live grants of schema's veranderd.

Een latere uitrol vraagt eigen toestemming, controle van grants, versleutelde
backup/restoreproef en behoud van runtimeconfiguratie/keyfiles. Het code-only
deployscript blijft een gewijzigde migratieset weigeren. Bij een processtart kan
bestaande opgeslagen beheerderstoestemming nu tot collectie leiden, omdat de
processchakelaar standaard true is. Voor een uitrol zonder live collectie moet
dus expliciet `REMEHA_COLLECTION_ENABLED=false` in de runtimeconfiguratie staan,
of de duurzame beheerderstoestemming uit staan. Alleen een deploymentopdracht
is geen toestemming voor een live providerproef.

V15-Flywayresources kunnen de additieve V16-database accepteren. Dit is geen
uitgevoerde vorige-binary-/live-restoreproef. Bij binaryrollback moet collectie
uit blijven en moeten beheerwijzigingen vóór een nieuwe collectorstart worden
gereconcilieerd: de oude binary kent de collectielease/brongeneratie niet.
Geen automatische database-downgrade, repair of restore over waardevolle data.

## Verificatie

Synthetische accounts/payloads, fake clock, mocked clients en disposable MariaDB.
Alleen het positieve client→decoder→opslagpad doet een toegestane loopback-GET;
afwijzings-/limietpolicy wordt lokaal of met mocks getest, niet met aanvalspogingen.
Geen live cloud-, sensorpublicatie-, broker- of credentialproeven.

De gerichte selectie dekt processchakelaar, apart ADMIN-consent, intervalgrenzen,
geen overlap tussen runs/instanties, shutdown, tokenhergebruik/refresh, duurzame
authpause na API-/refreshafwijzing, restart/cooldowns, `Retry-After`, begrensde
backoff, disable/accountwisseling met late responses, streamingbytegrens,
opslagretry/lost acknowledgement en atomair rollback van successtatus bij conflict.
De bestaande auth-/UI-/snapshot- en gedeelde migratieregressies lopen mee.
Uitvoerresultaten en eventuele resterende verificatiegaten worden hieronder
vastgelegd; een testbeschrijving op zichzelf is geen geslaagde verificatie.

### Uitgevoerd — 29 december 2026

Gerichte, geïsoleerde bronbuild onder het gezamenlijke bestaande budget van
150% CPU / 3 GiB / geen swap (inclusief disposable databases):

```sh
# Alleen binnen de begrensde, geïsoleerde buildomgeving:
mvn -B \
  -Dtest=RemehaCollectorTest,RemehaHttpDashboardClientTest,RemehaArchitectureTest,RemehaOAuthClientTest,RemehaAdminControllerTest,RemehaSnapshotCodecTest \
  -Dit.test=RemehaCollectionIT,RemehaAuthenticationIT,RemehaAdminUiIT,RemehaSnapshotStoreIT,PasskeyMigrationIT,WeatherStoreIT,MeasurementStoreIT,AirPropertiesBackfillIT \
  package failsafe:integration-test failsafe:verify
```

- **35 unittests en 59 integratietests geslaagd**, nul failures/errors/skips,
  nul Checkstyle-overtredingen; BUILD SUCCESS in **4:52**.
- Daaronder 14 nieuwe collector-/databasegevallen en 45 bestaande auth-/UI-/
  snapshot-/meet-/weer-/passkeyregressies. De positieve HTTP-fixture bewaart alle
  appliance-/zonelijsten en exacte decimalen via de werkelijke client en decoder.
- V15→V16 behoudt eerdere authenticatie- en passkeyinstellingen; V15-Flyway-
  resources accepteren de uitgebreide database. De bestaande upgrades vanaf
  eerdere schema's zijn meegetest; V1–V15 zijn ongewijzigd.
- Gezamenlijke geheugenspiek **1571717120 bytes** (circa **1,46 GiB**);
  geen OOM, geen memory-high/max-overschrijding.
- De eerste pogingen stopten op een nog niet aangepaste testconstructor en
  daarna een mock-restubbingfixture die een null-collectietijd gebruikte.
  Beide testproblemen zijn gecorrigeerd vóór bovenstaande groene run.
- Bronmanifest, rapporten en budgetrecord:
  `~/.local/state/home-monitor/verification/remeha149-20261229T123537Z/`.
  De productiesources, templates, migraties en tests zijn na die run ongewijzigd.
  De manifestvergelijking meldt alleen de daarna aangevulde niet-geheime
  `config/runtime.env.example`; daarom is `source_unchanged` in het ruwe record
  false. Er is geen nieuw geverifieerd/deploybaar artifact geclaimd na die wijziging.

Geen volledige `clean verify`-/browserverificatie of nieuwe JavaScriptcoveragegate,
hosted CI, vorige-binaryproef, live login/read, grantmutatie, deployment, commit
of push uitgevoerd voor #149. Meetpresentatie/energie, werkelijke providerquota
en live gedrag blijven afzonderlijk te verifiëren. Deze run gebruikte nog de
oorspronkelijke processchakelaar-default false; de eigenaar vroeg daarna om true.
Die bronwijziging verandert geen bestaande runtimeconfiguratie of live toestemming.

### Herverificatie na default true

De eigenaar heeft daarna expliciet gevraagd de processchakelaar standaard op
true te zetten. Zowel de YAML-default, de configuratiefallback als het
runtimevoorbeeld zijn aangepast. Twee nieuwe geïsoleerde configuratietests
controleren de werkelijke YAML-/bean-/workerconfiguratie: standaard beschikbaar
zonder admission te omzeilen, en expliciet false zonder worker/providerwerk.
De uitsluitend op beheer gerichte UI-integratietest zet de processchakelaar
expliciet false, zodat deze test nooit onbedoeld live collectie kan starten.

De bovenstaande gerichte selectie, aangevuld met
`RemehaCollectionConfigurationTest`, is opnieuw uitgevoerd:
**37 unittests en 59 integratietests geslaagd**, nul failures/errors/skips.
Het volledige bronmanifest bleef ongewijzigd tijdens deze run.
Gezamenlijke geheugenspiek **1495629824 bytes** (circa **1,39 GiB**),
geen OOM of limietoverschrijding. Bewijs:
`~/.local/state/home-monitor/verification/remeha149-20261229T125654Z/`.
Geen live configuratiewijziging, cloudverzoek, deployment, commit of push.

## Afzonderlijk goedgekeurde devuitrol — 29 december 2026

De eigenaar heeft daarna deployment naar `home-monitor-dev` gevraagd. De
V16-grants SELECT/UPDATE/CREATE/INSERT zijn read-only bevestigd; geen grants
door de agent gewijzigd. De publieke CA is aan de eerder bekende fingerprint
getoetst. De runtime had geen procesflagoverride; bestaande credentials waren
gevalideerd en de duurzame beheerderstoestemming stond uit. Deze combinatie is
behouden: **collector beschikbaar, maar geen cloudcollectie geactiveerd**.

- Nieuwe volledige, geïsoleerde en begrensde `clean verify`: **300 unittests
  en 201 integratie-/browsertests geslaagd**, geen failures/errors/skips.
  Checkstyle: nul overtredingen; JavaScriptcoverage/LCOV voor alle vijf assets
  groen. Maven-duur **14:47**; gezamenlijke geheugenspiek **2326216704 bytes**
  (circa **2,17 GiB**), CPU 150%, geen swap/OOM/limietoverschrijding.
- De vijftien bestaande migraties zijn byte-identiek met de concrete vorige
  JAR. Alleen `V16__remeha_collection.sql` is toegevoegd. Het geteste artifact
  bevat aantoonbaar de nieuwe `REMEHA_COLLECTION_ENABLED:true`-default.
- De eerste uitrolpoging stopte vóór backup/downtime omdat Podman de twee
  bind mounts in een andere volgorde rapporteerde. Alle attributen waren
  identiek. De aparte migratieprocedure vergelijkt nu onafhankelijke mounts
  op bestemming, maar blijft ieder attribuut en de volledige overige
  runtimeconfiguratie vergelijken. Gewijzigde bron/rechten/propagation en
  dubbele/geneste bestemmingen zijn offline als afwijzingspolicy gecontroleerd.
  Het algemene code-only deployscript en zijn migratieguard zijn ongewijzigd.
  Daarna is hervat met exact dezelfde geverifieerde JAR/kandidaat, zonder rebuild.
- Een versleutelde preflightbackup is in een eigen **netwerkloze pod** hersteld.
  De kandidaat migreerde deze kopie van V15 naar V16; inhoud van alle **19 oude
  tabellen**, inclusief de eerdere Flyway-history en snapshotopslag, bleef
  behouden. De concrete vorige binary startte ook succesvol op V16, zonder
  wijziging van die gegevens. De proefapp had expliciet collectie uit en geen
  externe keyfile; DB/app hadden eigen CPU-/RAM-caps.
- Voor live omschakeling zijn ongewijzigde credentials/toestemming/keyfiles
  opnieuw gecontroleerd. De writer stopte graceful met
  `drained=true pending=0`; daarna is een **verse tweede versleutelde backup**
  gemaakt. Vervolgens is uitsluitend de nieuwe kandidaat gestart en V16 toegepast.
  Geen live restore, downmigratie of Flyway-repair.
- Alle **177071 bestaande meetrijen** zijn inhoudelijk behouden. Bij de
  eindcontrole zijn **vier normale nieuwe meetrijen** ontvangen; geen
  synthetische publicaties. Vaste instellingen, authenticatiegegevens,
  passkeykeuzes, snapshotinhoud en externe Remeha-keyfiles zijn ongewijzigd.
  De proxy-/Bij-Houden-diensten behielden hun PID/starttijd.
- Vertrouwde HTTPS, lokale beheerwachtwoordlogin/logout, veilige cookie en de
  read-only Remeha-pagina slagen. De pagina toont de collector als beschikbaar
  en de toestemming als uitgeschakeld. De workerthread is aanwezig.
  De nieuwe collectierij heeft **geen poging of succes**, de snapshotinhoud is
  ongewijzigd en de authenticatierij blijft byte-equivalent. Geen Remeha-login,
  refresh, API-read of enable/disable-actie door de agent.
- Geïnstalleerde JAR-checksum komt exact overeen met het volledig geteste
  artifact. Alle eigen restorecontainers/pod/datavolume en tijdelijke
  credential-/sessie-/artifactkopieën zijn opgeruimd.

Devimage: `localhost/home-monitor:schema149-20261229t131545z-25f6bb1403b1`.
Geteste/geïnstalleerde JAR-SHA-256:
`25f6bb1403b10289bea155f77695da11e97d9634878509e4f77ea33c979fb647`.
Dit was een expliciet toegestane dirty build vóór commit/push; de bronhashes
zijn vastgelegd zonder fictieve coderevisie.

De vorige container `home-monitor-dev-before-schema149-20261229t131545z`,
vorige/geteste JAR's, twee versleutelde backups en de bestaande recoverykey
blijven behouden. Beschermd bewijs en volledige rapporten:
`~/.local/state/home-monitor/dev-deploy/schema149-20261229T131545Z/deployment.json`.
Tijdens deze uitrol geen commit/push of nieuwe hosted CI. De eigenaar kon
daarna via **Beheer → Remeha → Uitlezen inschakelen** bewust de collectie activeren.

### Live bevestiging door de eigenaar

De eigenaar heeft na de uitrol op 29 december 2026 expliciet bevestigd:
**«Data collectie van remeha werkt.»** Dit is live verificatie door de eigenaar,
afzonderlijk van de agentcontroles vóór activering. De eerdere vermelding van
uitgeschakelde toestemming en ontbrekende collectiepogingen beschrijft alleen
het moment van oplevering, niet de latere gebruiksstatus.

De agent heeft voor deze bevestiging geen extra login, providerrequest of
enable/disable-actie uitgevoerd. Werkelijke providerquota, langdurige
tokenrotatie, energiecollectie en meetpresentatie zijn hiermee niet aanvullend
geverifieerd. Commit/push en een PR zijn daarna afzonderlijk door de eigenaar
gevraagd; hosted CI voor die PR moet nog draaien.
