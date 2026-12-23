# Gebruikers en HTTP-clients beheren (#46)

De ADMIN-interface onder `/admin/ui/users` gebruikt dezelfde
`UserAdministrationService` en lifecycle-operaties als de Basic/JSON-API.
Controllers en templates gebruiken geen repositories of SQL. De nieuwe
detail-use-case retourneert uitsluitend een veilige `UserSummary`.
Er zijn geen migraties, nieuwe accountstores, meetgeschiedeniswijzigingen,
MQTT-accountmutaties of Moquette-wijzigingen.

## Schermen en bediening

| GET-scherm | POST-actie |
| --- | --- |
| `/admin/ui/users` | Geen; zoeken op naam en filteren op rol/status |
| `/admin/ui/users/new` | `/admin/ui/users` |
| `/admin/ui/users/{id}` | Geen; metadata en beheeracties |
| `/admin/ui/users/{id}/roles` | Hetzelfde pad; alle gewenste rollen |
| `/admin/ui/users/{id}/password` | Hetzelfde pad; nieuw wachtwoord en herhaling |
| `/admin/ui/users/{id}/enabled` | Hetzelfde pad; expliciete gewenste status |
| `/admin/ui/users/{id}/delete` | Hetzelfde pad; exacte accountnaam en bevestiging |

- Menselijke gebruikers en HTTP-meetclients zijn dezelfde bestaande
  HTTP-accounts. USER, ADMIN en SENSOR zijn combineerbare, niet-hiërarchische
  rollen. “Met rol SENSOR” is een filter, geen exclusief clienttype.
  USER geeft toegang tot actuele en historische metingen op het meetdashboard.
  ADMIN geeft niet automatisch USER- of SENSOR-toegang; SENSOR geeft
  HTTP-ingestietoegang, geen MQTT-toegang.
- Het overzicht, accountdetail en de formulieren gebruiken de gedeelde
  navigatie, responsieve vormgeving, labels en toetsenbordfocus. Mutatieformulieren
  ondersteunen HTMX-fragmenten én gewone volledige pagina's zonder JavaScript.
  GET-navigatie houdt de browser-URL en titel actueel.
- Accountstatus “Vergrendeld” is exact `enabled=false`, geen nieuw accounttype,
  tijdslot of mislukte-login-teller. Status is geen verbindings-/activiteitsmeting.
- Rollen, status, wachtwoord en verwijderen vereisen expliciete bevestiging
  van doel en gevolgen. Verwijderen vraagt de exacte actuele accountnaam.
  Eigen lock/delete zijn niet als actieknoppen beschikbaar; directe POSTs blijven
  door dezelfde actorbewuste backendregels beschermd.
- Een gebruikersnaam is hoofdlettergevoelig, niet wijzigbaar en na verwijderen
  permanent gereserveerd. Er is geen herstel-/hergebruikfunctie of automatisch
  permanent herstelaccount.

## Zoekresultaten behouden (#105)

Vanuit een gefilterd overzicht nemen detail- en formulierlinks een begrensde
`overview`-navigatiehint mee: uitsluitend zoekterm (maximaal 64 tekens), een
toegestane rol en enabled/disabled-filter. De hint bevat geen vrije terug-URL,
accountmodel, password, nonce of overige POST-inhoud. Onbekende, dubbele,
ongeldige of te grote context wordt genegeerd; de vaste lokale overzichtsroute
blijft de fallback. Dit is geen autorisatie- of bevestigingsbewijs.

**Terug naar resultaten**, breadcrumbs en annuleren herstellen dezelfde filters,
ook zonder JavaScript. Een geslaagde actie met context keert terug naar die
actuele lijst met de bestaande resultaatmelding. Als het gewijzigde account niet
meer past, blijft het buiten de resultaten; filters worden niet stilzwijgend
aangepast. Rechtstreeks geopend detail zonder context houdt de oude teruglink.
Eigen rol-/passwordwijzigingen blijven afmelden; bij aanwezige context bevat de
login alleen een veilige GET-bestemming naar de gefilterde lijst, geen replay.

De context staat uitsluitend in de betreffende navigatie/formulieren. Er is geen
local/session storage of globale sessievoorkeur, zodat tabbladen onafhankelijk
kunnen zoeken. Alleen de echte actiegegevens blijven onder de bestaande
CSRF-/nonce-/bevestigings- en backendregels vallen.

## Sessies, rollen en machineverkeer

De bestaande browserchain vereist een actuele, actieve ADMIN en CSRF op iedere
POST, inclusief JSON naar UI-paden. De actor komt uit `StoredUserDetails`,
nooit uit formulierdata. De JSON-API blijft stateless Basic.

Backendregels blijven leidend, ook bij verouderde formulieren/concurrentie:
geen eigen delete, lock of intrekking van de eigen ADMIN-rol; er moet minstens
één ingeschakelde ADMIN overblijven. Een vergrendelde ADMIN telt niet mee.

Werkelijke rol-/statuswijzigingen en iedere passwordreset verhogen de bestaande
sessierevisie. Volgende browserrequests trekken oude logins in; lopende requests
worden niet met terugwerkende kracht afgebroken. Lock→unlock herstelt oude sessies
niet. Eigen passwordreset is toegestaan. Na een geslaagde eigen password-/rollen-
POST meldt deze browser expliciet af en navigeert naar login met een vaste,
niet-gevoelige bevestiging. Dit lokale afmelden gebeurt bij het eigen rollen-
formulier ook wanneer de rollen gelijk blijven; de backend verhoogt in dat
geval geen revisie voor andere sessies.

De formulieren waarschuwen dat volgende Basic-aanvragen actuele rollen, status
en credentials gebruiken. SENSOR intrekken, vergrendelen of verwijderen kan
HTTP-meetaanlevering stoppen. Een passwordreset vereist handmatig bijwerken van
de betreffende HTTP-clients en ontgrendelt niet. MQTT-accounts en meetgeschiedenis
blijven behouden. HTTP-accounts introduceren geen per-device bronbinding.

## Wachtwoorden en herhaling

- Een beheerder voert het wachtwoord en een herhaling in. De backend behoudt de
  bestaande eis van minimaal 12 tekens en maximaal 72 UTF-8-bytes. Formuliervalidatie
  geeft veilige veldfouten; de applicatieservice valideert altijd opnieuw.
- Geen passwordhoudende formulier-/BindingResult-objecten in het model.
  Alleen veilige metadata, geselecteerde rollen, niet-geheime invoer, foutcodes/
  vaste teksten en nonces komen in pagina's/fragmenten. Passwordvelden krijgen
  nooit een `value` uit request- of accountgegevens, ook niet bij 400/409.
  Hashes en bestaande wachtwoorden zijn niet opvraagbaar.
- Alle beheerresponses zijn no-store, HTMX-historysnapshots blijven uitgeschakeld.
  Geen password in redirect, flash, sessie, local/session storage of logging.
  Met JavaScript worden passwordvelden na een HTMX-request en bij `pagehide`
  gewist; de bestaande bfcache-guard herlaadt herstelde pagina's.
  Zonder JavaScript blijft de serverrespons passwordvrij; browserinterne
  wachtwoordmanagers/geheugencaches vallen niet onder een servergarantie.
- Iedere mutatie consumeert vooraf een actie-/doelgebonden, sessiegebonden nonce.
  HTTP en MQTT delen de bestaande noncewerkwijze via `AdminFormNonces`: maximaal
  32 tokens per sessie, tien minuten geldig. De MQTT-adapter behoudt zijn
  bestaande foutcontract; HTTP gebruikt een afzonderlijke bindingsprefix.
  Nonces bevatten nooit credentials. Ook een fout consumeert de ingediende nonce.
- Bij invoerfouten verschijnt een nieuw, nog niet uitgevoerd formulier.
  Bevestiging/passwordvelden worden niet teruggevuld. Een normaal succes geeft
  303 naar een GET; HTMX krijgt een expliciete `HX-Redirect`.
  Geen automatische POST-replay bij login, refresh of historyherstel.

## Fouten en herstel

400 toont het formulier met veldfouten en niet-geheime invoer. Een naamconflict
bij aanmaken geeft 409 met dezelfde veilige velden. Andere beleidsconflicten,
404, rechten-/CSRF-fouten en gebruikte/verlopen formulieren krijgen een veilige
foutpagina of fragment. Bekende backendbeleidsredenen worden vertaald zonder
onbekende exceptionteksten of verworpen wachtwoorden te tonen.

Opslag-/transactiefouten en onbekende fouten geven 503 met **onzekere uitkomst**:
de wijziging kan al opgeslagen zijn. Geen succesmelding of automatische retry;
eerst de actuele toestand inspecteren na herstel. Een onderbroken HTMX-verbinding
toont dezelfde voorzichtige vervolgstap en wist passwordvelden. Een nieuwe
bewuste actie vereist opnieuw een formulier en zo nodig het wachtwoord.

## Verificatie filtercontext (#105)

Op 23 december 2026 lokaal geverifieerd met Java 21 en disposable rootless
Podman-data:
`mvn -B -ntp -Dit.test=AdminBrowserIT,HttpUserSecurityIT verify`.
**235 tests geslaagd**: 181 unit/architectuur en 54 HTTP-/browserintegratie,
zonder failures, errors of skips; Checkstyle en `git diff --check` slagen.

Nieuwe checks dekken begrensde/allowlisted context, encoding, lokale vaste
bestemmingen, contextpad, onafhankelijke tabbladen, behoud van nonce-/actorbeleid,
eigen wijziging met logout en veilige GET-loginbestemming, directe details zonder
context en terugkeer naar ongewijzigde filters na een geslaagde wijziging.
Chromium verifieert HTTP-/MQTT-detail, annuleren, twee tabbladen, wijzigingen die
een account buiten de filters plaatsen en eenmalige MQTT-uitgifte zonder replay,
steeds met en zonder JavaScript.

Geen standalone opslag-/broker-/migratie-integratierun voor deze navigatiewijziging.
Andere browsers, echte proxies/HTTPS en browserinterne passwordmanagers zijn
hiermee niet end-to-end aangetoond. Log buiten Git:
`/tmp/opencode/105-http-browser-regression.log`. Dit autoriseert geen deployment.

## Verificatie en scope

- Volledige `mvn -B verify` via de bestaande rootless-Podman-testconfiguratie:
  **134 tests geslaagd** (75 unit/architectuur + 59 integratie), nul
  failures/errors/skips en nul Checkstyle-overtredingen. Bestaande MQTT-,
  opslag-/replay-, packaged-restart- en sessieregressies blijven groen.
- Gerichte Maven-verificatie: 30 tests geslaagd (14 policy-/adapter-/nonce-unitcases,
  16 HTTP-/browserintegratiecases), zonder failures/errors/skips of
  Checkstyle-overtredingen.
- MockMvc rendert echte Thymeleaf-pagina's/fragmenten en test alle accountflows,
  gecombineerde rollen, passwordvrije validatie/conflicten, 303/HX-redirects,
  CSRF inclusief JSON naar UI-routes, niet-ADMIN, actuele actor, eigen-accountregels
  en eigen/andere sessie-intrekking.
- Bestaand #43-bewijs voor laatste-ADMIN-concurrency, reserveringen,
  transacties en behoud van meetgeschiedenis/gelijknamige MQTT-identiteit wordt
  hergebruikt, niet voor iedere UI-permutatie opnieuw nagebouwd.
- Headless Chromium met én zonder JavaScript tegen een aparte disposable MariaDB:
  aanmaken, UTF-8-bytevalidatie met lege passwordvelden, gecombineerde rollen,
  reset met intrekking van een andere sessie, lock/unlock, eigen reset met
  afmelden/opnieuw aanmelden, filters, verwijderen/naamreservering en logout
  geslaagd. Met HTMX ook een afgebroken passwordrequest gecontroleerd: zichtbare
  onzekere uitkomst, lege passwordvelden en geen uitgevoerde reset.
- Geen passwords/hashes in gecontroleerde HTML-responses of credentialwaarden
  in applicatielogs; geen JavaScript-pageerrors. Screenshots van overzicht en
  accountdetail bevatten alleen disposable metadata en zijn visueel bekeken.
  Op 390 pixels breed geen pagina-overflow op start, lijst, detail, rollen- of
  statusformulier. Andere browsers, volledige toegankelijkheid en garanties over
  browserinterne passwordmanagers zijn hiermee niet aangetoond.
- Lokale smokechecks gebruiken uitsluitend disposable databases/accounts.
  Geen live accountmutaties voor de verificatie van #46. De afzonderlijk
  goedgekeurde devuitrol staat hieronder. Private trusted-network-grenzen en de
  geaccepteerde brokerbeperkingen blijven ongewijzigd.

De [vaste Playwright Java/CI-smoke uit #47](admin-ui-verification.md) bouwt hierop
voort, zonder alle lifecycle-/DB-permutaties opnieuw in de browser te testen.
Lokale logs/screenshots staan buiten Git onder `/tmp/opencode/home-monitor-46-*`.

## Goedgekeurde lokale devuitrol (8 december 2026)

Op expliciet verzoek van de eigenaar draait `home-monitor-dev` nu
`localhost/home-monitor:ui46-834cd66f1fe5`. Dit is een niet-gepubliceerde
worktree-build op branche `feature/46-http-account-ui`; bronmanifest en exacte
artifactchecksums staan in het beschermde deploymentrecord.

- Image gebouwd uit de JAR van de 134-test-verificatie; alle verpakte applicatie-
  classes/resources komen overeen met de build/bronnen. De browserflows met én
  zonder JavaScript zijn vóór uitrol opnieuw uitgevoerd op exact dit artifact.
  De container-JAR heeft dezelfde checksum.
- Hostnetwerk, LAN-binding **192.168.1.92:8180**, MQTT 1883,
  keep-id/UID/GID, read-only secretmount en volledige runtimeconfiguratie
  behouden. Consumer blijft `sensors/living-room/measur`; producer blijft uit.
  Geen secrets, gebruikers, accountrechten of firewallregels gewijzigd.
- Geen migratie: migratiebestanden en `application.yml` zijn bytegelijk aan
  het vorige runtimeartifact; de database blijft V8.
- Graceful stop met bevestigde `drained=true pending=0`. Een actuele volledige
  databaseback-up is versleuteld en naar een afzonderlijke MariaDB met
  `--network=none` hersteld. Meetgeschiedenis, identiteiten, rollen/rechten,
  reserveringen, locks en migratiehistorie kwamen overeen met de gestopte bron.
- Alle **1206** bestaande meetrijen bleven exact behouden, inclusief waarden en
  tijdstippen. Identiteiten, rollen, rechten, generaties, reserveringen, locks en
  migratiehistorie onveranderd. Na herstart zijn **9** nieuwe normale
  `living-room`-metingen opgeslagen, totaal **1215** tijdens verificatie.
- Beide ADMIN-lijst-API's geven 200. Chromium tegen het bestaande LAN-adres:
  login/logout, HTTP-overzicht/detail, alle read-only beheerformulieren, mobiele
  layout en bestaand MQTT-overzicht geslaagd. Alle POSTs behalve login/logout
  waren in deze live rooktest geblokkeerd. Geen live accountmutaties, screenshots
  of traces; geen credentials in de gecontroleerde applicatielogs gevonden.
  LAN-login gaf ook na afronding HTTP 200.
- Vorige container bewaard als
  `home-monitor-dev-before-ui46-20261208T202821Z`; vorige image blijft aanwezig.
  Geen live restore, downgrade of extra post-cutover herstart uitgevoerd.
  Externe LAN-clients, andere browsers, TLS en off-host back-upbewaring zijn niet
  geverifieerd; de lokale back-up bevat geen latere metingen.

Beschermd record buiten Git:
`~/.local/state/home-monitor/backups/deployment-ui46-20261208T202821Z.json`.
Logs staan onder `/tmp/opencode/home-monitor-46-*`.
De gebruikersschermen zijn bereikbaar via **http://192.168.1.92:8180/admin/ui/users**.
De herstart heeft bestaande browsersessies beëindigd; meld opnieuw aan met het
bestaande beheerdersaccount. Rol-/statuswijzigingen en passwordresets kunnen
HTTP-meetaanlevering en browsersessies beïnvloeden; gebruik voor testen bij
voorkeur aparte testaccounts.
