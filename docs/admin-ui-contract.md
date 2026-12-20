# Admin UI — beheercontract en schermflows

Beheercontract voor [#41](https://github.com/mcslooff/home-monitor/issues/41),
onderdeel van [roadmap 3 / #40](https://github.com/mcslooff/home-monitor/issues/40).

**Status: uitgangspunten R1–R5 goedgekeurd door de eigenaar op 6 december 2026;
nog niet geïmplementeerd.**
De inventarisatie is getoetst aan `main` na storage-PR #39 (`88521cc`).
De eigenaar heeft in deze conversatie expliciet ingestemd met de vijf
voorgestelde uitgangspunten R1–R5. De bijbehorende reviewblokkades zijn opgeheven;
dit akkoord is geen opdracht om de vervolgtaken te implementeren of uit te rollen.
Dit document verandert geen accounts, runtimeconfiguratie, broker of database.

## 1. Scope en architectuur

- Server-rendered Thymeleaf met lokaal vastgezette HTMX-assets; geen SPA.
- Alleen actuele, actieve HTTP-accounts met `ADMIN` mogen beheren. `USER` krijgt
  hiermee geen dashboard of andere nieuwe bevoegdheden; `SENSOR` blijft de rol
  voor `POST /bme680`. Rollen zijn combineerbaar, niet hiërarchisch.
- Gebruikers en HTTP-clients delen `HttpUser`, hun wachtwoord en rollen.
  Een filter “met SENSOR-rol” is een presentatiekeuze, geen apart accounttype.
  Deze UI introduceert geen per-device HTTP-binding. MQTT heeft afzonderlijke
  `DEVICE`-/`SERVICE`-identiteiten en secrets.
- UI-adapters roepen dezelfde frameworkvrije applicatieservices aan als JSON-
  adapters. Geen repositories/SQL, transacties of beleidsregels in templates.
  Browserauthenticatie/sessies blijven infrastructuurverantwoordelijkheid.
- Nieuwe schemaondersteuning alleen via nieuwe Flyway-migraties; maatwerk-SQL
  in Java alleen als repository-`@Query`. Toegepaste migraties blijven ongewijzigd.
- Geen meetdashboard, historie-API/-delete, firmwarewijziging, Moquette-wijziging
  of publieke uitrol. Private trusted-network-grenzen blijven gelden; geen
  volledige topicisolatie of lossless MQTT-garantie.

## 2. Bestaande operaties en gaten

Alle onderstaande bestaande routes vereisen ADMIN en stateless HTTP Basic;
mutaties gebruiken JSON. UI-routes komen **naast**, niet in plaats van deze routes.
Detailpagina's bestaan nog niet; summaries bevatten geen hashes/secrets.

| Onderwerp | Bestaande JSON-route / applicatieoperatie | Ontbrekend voor UI |
| --- | --- | --- |
| HTTP-overzicht | `GET /admin/users` → `list` | Detailweergave en formulieren |
| HTTP-aanmaken | `POST /admin/users` → `create` | Formulier; rollen/status expliciet |
| Rollen | `PUT /admin/users/{id}/roles` → `changeRoles` | Formulier en sessie-effect R1 |
| Wachtwoord | `PUT /admin/users/{id}/password` → `resetPassword` | Formulier en sessie-effect R1 |
| Lock/unlock | `PUT /admin/users/{id}/enabled` → `setEnabled` | UI-labels en sessie-effect R1 |
| HTTP-verwijderen | Geen | Use-case/port/adapter, bescherming en bevestiging R2/R3 |
| MQTT-overzicht | `GET /admin/mqtt-identities` → `list` | Detail/formulieren, actuele grants/client-ID's |
| DEVICE-aanmaken | `POST /admin/mqtt-identities/devices` → `createDevice` | Formulier en eenmalige secretflow |
| SERVICE-aanmaken | `POST /admin/mqtt-identities/services` → `createService` | Formulier; automatische grants zichtbaar maken R4 |
| MQTT-rotatie | `POST /admin/mqtt-identities/{id}/credentials` → `rotate` | Bevestiging, eenmalige secretflow |
| MQTT-status | `PUT /admin/mqtt-identities/{id}/enabled` → `setEnabled` | Bevestiging en reconnectuitleg |
| MQTT-verwijderen | Geen | Use-case/port/adapter en grantopruiming R3/R5 |
| Exact grant/revoke | Alleen interne `addGrant` tijdens provisioning | Begrensde beheer-use-cases en revoke-persistentie R4/R5 |

Bronnen: `UserAdministrationService`, `MqttAdministrationService`, beide
`*AdministrationController`- en `*AdministrationErrors`-klassen onder
`src/main/java/nl/tufa/poc/bme680/identity/`, en
[`WebSecurity`](../src/main/java/nl/tufa/poc/bme680/security/WebSecurity.java).

Huidige relevante invarianten:

- `UserAdministrationService` beschermt de laatste enabled ADMIN bij disable/
  demote. `JpaUserAdministrationTransaction` serialiseert beheer via de bestaande
  lockrij in een nieuwe transactie. Delete moet dezelfde bescherming krijgen.
- Passwordreset behoudt enabled/rollen. MQTT-rotatie behoudt enabled/grants;
  rotatie en disable verhogen de credentialgeneratie; enable verhoogt die niet.
- `createService` geeft SUBSCRIBE op alle bestaande DEVICE-topics en optioneel
  PUBLISH op het expliciet geconfigureerde producer-topic. `createDevice` voegt
  SUBSCRIBE op het nieuwe topic toe aan alle bestaande SERVICE-identiteiten.
- MQTT-rotatie en disable gebruiken `ManagedMqttBroker.withDisconnectedSessions`:
  broker stoppen, wijziging committen, broker starten. Bij een mislukte/onzekere
  transactie of mislukte herstart blijft admission gesloten. Een herstartfout
  betekent niet dat de DB-wijziging is teruggedraaid.
- V1 heeft foreign keys van rollen/grants naar accounts, zonder deletecascade.
  V5 `measurement` heeft **geen credential-foreign-key**; historie is onafhankelijk.
  De sleutel `(device_id, measured_at)` is hoofdlettergevoelig en blijft behouden.

## 3. Schermen, routes en responses

Voorgestelde UI-prefix: `/admin/ui`; login en assets vallen binnen die prefix.
Alle GET's zijn read-only. Alle acties zijn POST met CSRF, ook wanneer dezelfde
use-case voor JSON een PUT gebruikt. HTML-formulieren werken zonder JavaScript.

| GET-scherm | POST-acties onder dezelfde UI-prefix |
| --- | --- |
| `/admin/ui/login` | `/login`; succes naar `/admin/ui`, nooit een externe return-URL |
| `/admin/ui` | `/logout` |
| `/admin/ui/users` | Geen |
| `/admin/ui/users/new` | `/users` |
| `/admin/ui/users/{id}` | `/users/{id}/roles`, `/users/{id}/password`, `/users/{id}/enabled` |
| `/admin/ui/users/{id}/delete` | `/users/{id}/delete` |
| `/admin/ui/mqtt-identities` | Geen |
| `/admin/ui/mqtt-identities/new-device` | `/mqtt-identities/devices` |
| `/admin/ui/mqtt-identities/new-service` | `/mqtt-identities/services` |
| `/admin/ui/mqtt-identities/{id}` | `/mqtt-identities/{id}/enabled`, `/mqtt-identities/{id}/grants/add`, `/mqtt-identities/{id}/grants/revoke` |
| `/admin/ui/mqtt-identities/{id}/rotate` | `/mqtt-identities/{id}/credentials` |
| `/admin/ui/mqtt-identities/{id}/delete` | `/mqtt-identities/{id}/delete` |

In de actiekolom wordt steeds `/admin/ui` vóór het getoonde pad gezet,
onafhankelijk van de huidige browser-URL.
Navigatie: start → gebruikers/HTTP-accounts of MQTT-identiteiten → detail →
formulier/bevestiging → resultaat. Geen secret in een GET-, query- of redirect-URL.

Volledige pagina en HTMX gebruiken dezelfde viewmodellen, validatie en
autorisatie. HTMX vervangt alleen het bedoelde content-/formulierfragment;
`HX-Request` levert geen rechten op. Gebruik `Vary: HX-Request` waar één GET
beide representaties levert. Na normale succesvolle mutaties: `303` naar detail/
overzicht; HTMX krijgt een actueel fragment of een expliciete navigatieresponse.
Geen POST opnieuw uitvoeren door een history-restore.

Mutaties met impact hebben een bevestiging met doelnaam, actie en gevolgen.
Delete vereist opnieuw invoeren van de accountnaam; de server valideert dit
tegen het actuele doel-ID. Rolverlies, lock en rotatie tonen hun sessie-/client-
effect; MQTT toont vooraf brokerbrede reconnect en mogelijk verlies vóór commit.
Verouderde bevestigingen mogen laatste-ADMIN-/grantregels niet omzeilen.

## 4. Goedgekeurde uitgangspunten R1–R5

### R1 — lock, rollen, wachtwoorden en browsersessies (#42/#43)

**Besluit:** lock is exact `enabled=false`, unlock `enabled=true`; geen aparte
lockoutkolom, mislukte-login-teller of tijdslot. Reset/rolwijziging ontgrendelt niet.

Iedere beschermde browserrequest herleest ID, enabled-status, actuele rollen en
een persistente sessierevisie. Een ontbrekend/disabled account, gewijzigde rollen
of passwordreset maakt bestaande logins ongeldig; opnieuw aanmelden is nodig.
Gebruik een monotone, transactioneel verhoogde revisie bij werkelijke status-/
rolwijziging en iedere passwordreset. Zo kan lock→unlock of remove→restore ADMIN
geen oude sessie doen herleven, ook als die tussentijds geen request deed.
Principal bevat het stabiele account-ID en de revisie, niet alleen de username.
Alle sessies vervallen ook bij applicatierestart; geen remember-me of sessie-DB.

Dit is browsertoegangscontrole, geen garantie dat al lopende requests worden
afgebroken. Basic-auth wordt per nieuw verzoek tegen actuele credentials/status/
rollen gecontroleerd; geen browsercookie-auth op machine-API's. DB-fout geeft
fail-closed `503`, nooit een gecachte ADMIN-fallback.

### R2 — eigen account en laatste ADMIN (#43/#46)

**Besluit:** eigen passwordreset mag, maar beëindigt ook de eigen sessies.
Eigen delete, lock en verwijderen van de eigen ADMIN-rol worden geweigerd;
gebruik een tweede ADMIN. Deze goedgekeurde beperking is strenger dan de huidige API.
Actor-ID wordt door de vertrouwde adapter aangeleverd, niet uit formulierdata.
De actorbewuste use-case geldt ook voor de JSON-adapter; geen UI-only bescherming.

Minstens één enabled ADMIN blijft onder gelijktijdige delete/lock/demote bestaan;
controle en mutatie onder dezelfde bestaande administration-locktransactie.
Een disabled ADMIN telt niet mee. De UI voorkomt geen concurrency op zichzelf.
Geen verborgen herstelaccount; bij ontbrekende toegang geldt beperkt operatorherstel.

### R3 — verwijderen, namen en device-ID's (#43/#44)

**Besluit:** verwijder credentials en afhankelijke rollen/grants transactioneel;
bewaar een minimale reservering zonder hash/secret voor verwijderde HTTP-/MQTT-
usernames en DEVICE-ID's. Namen zijn per bestaande HTTP-/MQTT-namespace
hoofdlettergevoelig, niet globaal. Nieuwe accounts mogen zulke namen/ID's niet
hergebruiken; beheer biedt geen rename, restore of reset van deze reserveringen.
Een fysieke sensor met dezelfde identiteit onderhoud je via disable/rotate/enable,
niet delete/recreate. Een vervangend apparaat krijgt een nieuwe device-ID.

Weiger ook nieuwe MQTT-DEVICE-provisioning wanneer die ID al meetgeschiedenis
zonder bestaande DEVICE-identiteit heeft, bijvoorbeeld uit HTTP-ingestie.
Reserveer verwijderde DEVICE-ID's ook als ze nog geen meetrijen hebben.
Dit vereist additive opslag-/queryondersteuning, niet alleen een UI-controle.

Delete van een DEVICE verwijdert ook SERVICE-grants op zijn concrete topic,
onder dezelfde MQTT-beheertransactie en brokerbarrière. Geen credentialoperatie
schrijft naar of verwijdert `measurement`; geen cascade naar historie.
De onveranderde HTTP SENSOR-API kan nog bron-ID's aanleveren: deze reserveringen
zijn geen nieuwe per-device HTTP-autorisatie of volledige bronidentiteitsgarantie.
De bestaande source-ID-/replayregels blijven gelden.

### R4 — handmatige grants versus provisioning (#44/#45)

**Besluit:** behoud provisioningdefaults, maar maak ze eenmalig:

- Nieuwe SERVICE: SUBSCRIBE op alle op dat moment bestaande DEVICE-topics,
  plus alleen de toegestane geconfigureerde producer-PUBLISH-grant.
- Nieuw DEVICE: eigen PUBLISH plus SUBSCRIBE op uitsluitend dit **nieuwe**
  topic voor bestaande SERVICE-accounts, ook disabled accounts.
- Handmatig ingetrokken bestaande grants blijven weg bij andere provisioning,
  enable, rotatie of restart. Geen “herstel alle defaults”-lus. Door R3 bestaat
  geen delete/recreate-pad dat oude topics/grants ongemerkt opnieuw introduceert.
- Een nieuwe SERVICE is een nieuwe expliciete uitgifte met de getoonde defaults,
  geen voortzetting van een oude SERVICE. Toon grants vóór bevestiging.

Dit is geen opt-out voor toekomstige topics: een bestaande SERVICE krijgt volgens
deze defaults ook nieuwe DEVICE-topics. Wie dat niet wil, moet een ander expliciet
provisioningbeleid laten goedkeuren vóór #44; de UI mag dit niet suggereren.

### R5 — begrensde grantmatrix en brokerbarrière (#44/#45)

**Besluit:** de beheerlaag staat alleen onderstaande combinaties toe en valideert
actuele identiteit/topic/configuratie transactioneel. De bestaande autorisatie-
en brokerbeperkingen worden hiermee niet achteraf tot volledige isolatie verklaard.

| Identiteit | PUBLISH | SUBSCRIBE |
| --- | --- | --- |
| DEVICE | Alleen eigen `sensors/{deviceId}/measur` | Nooit |
| SERVICE | Alleen exact expliciet geconfigureerd producer-topic van bestaand DEVICE; producer uit = geen nieuwe PUBLISH-grant | Concrete meettopics van bestaande DEVICE-identiteiten |

Een disabled DEVICE blijft geprovisioneerd; enabled-status geeft nooit extra
grants. Add van een bestaande grant en revoke van een ontbrekende toegestane
grant mogen idempotent zijn. Geen vrije topictekst/wildcards/systeemtopics.
DEVICE-eigen-PUBLISH mag worden ingetrokken en expliciet hersteld.

Revoke en delete gebruiken dezelfde brokerbrede stop/commit/start-barrière als
disable/rotatie; ook DEVICE-delete bij het opruimen van SERVICE-subscriptions.
Add/enable vereist geen disconnect en herstelt geen andere grants. Een revoke-
no-op mag de barrière behouden voor een voorspelbaar herstelpad.
Bij een werkelijke revoke verhoogt de getroffen identiteit haar generatie;
bij DEVICE-delete verhogen ook SERVICE-identiteiten met verwijderde topicgrants
hun generatie. Bij een revoke-no-op hoeft die niet te verhogen. Dit hek is
aanvullend op de brokerbarrière, niet een vervanging ervan. Toon de nieuwe
client-ID's en de noodzakelijke externe clientconfiguratie; #44 test dit expliciet.
Camel-topiclijst en externe SERVICE-secretconfiguratie worden nooit automatisch
door een formulier aangepast. Producer-activering blijft aparte configuratie.

## 5. Browser- en secretcontract

Voor #42/#45, samen met de sessiekeuze R1:

- Eigen browser-securitychain voor `/admin/ui` en `/admin/ui/**`; assets/login
  mogen bereikbaar zijn zonder ADMIN, maar geven geen accountdata. API-chain
  blijft stateless Basic met bestaande JSON-responses, nooit HTML-loginredirects.
- CSRF op **iedere** browsermutatie, ook login/logout, HTMX en JSON naar UI-routes.
  De huidige JSON-CSRF-uitzondering mag niet via brede `/admin/users/*`-achtige
  padregels naar nieuwe UI-routes doorlekken. Controleer expliciete routematchers.
- Sessiefixatiebescherming; cookie HttpOnly, SameSite=Lax, zonder Domain, beperkt
  tot UI-pad; Secure bij HTTPS. Voor lokale HTTP-smokechecks expliciete HTTP-
  configuratie, geen claim dat LAN-HTTP wachtwoorden tegen meelezen beschermt.
  Voorstel idle-timeout 30 minuten; POST-logout invalideert sessie/cookie.
- Bij verlopen/ongeldige login: normale GET naar login; HTMX krijgt expliciete
  login-navigatie, geen ingesloten loginfragment. Geen replay van mutatie na login.
  Authenticated niet-ADMIN krijgt `403`; ontbrekende CSRF eveneens `403`.
- Alle beheer-/loginresponses `Cache-Control: no-store`; geen HTMX-history-
  snapshots (HTMX 4 met `history: "reload"`), geen local/session storage of serviceworkercache
  voor beheerdata. Escape tekst; geen secrets in URLs, logs, foutmodellen of traces.
- HTTP-wachtwoorden worden door ADMIN ingevoerd, niet teruggevuld of na opslag
  getoond. Behoud bestaande validatie (12 tekens, maximaal 72 UTF-8 bytes).
- MQTT-secrets blijven servergegenereerd en alleen in de succesvolle create/
  rotate-POST-response zichtbaar. Secretresponse is een volledige no-store-pagina
  zonder HTMX-snapshot; geen secret-GET, flash/session-opslag of downloadcache.
  Deze acties gebruiken gewone formulieren, niet automatisch herhaalde HTMX-posts.
- Na uitgifte: toon username, actuele client-ID's, exacte topics en de waarschuwing
  veilig extern te bewaren; verlaten wist de weergave. Navigatie terug mag de
  secretpagina niet herstellen; gebruik daarvoor een reload-guard zonder POST-
  replay. Refresh/resubmit kan de browser alsnog voorstellen: consumeer een
  afzonderlijke eenmalige formuliernonce vóór uitvoering om dezelfde POST niet
  opnieuw uit te voeren. CSRF-token alleen is geen replaybescherming.
  Geen plaintextsecret bewaren om een verloren response opnieuw te tonen.
  Bij verloren secret: overzicht inspecteren, daarna bewust opnieuw roteren.

## 6. Uitkomsten en herstel

| Uitkomst | Pagina/fragment en vervolg |
| --- | --- |
| Bevestigde commit | Actuele summary/succesmelding; geen gevoelige velden in redirect/flash |
| Ongeldige invoer `400` | Formulier met veilige veldfouten; passwordvelden leeg |
| Ontbrekend doel `404` | Veilige melding en terug naar overzicht; geen oude mutatie herhalen |
| Beleids-/uniciteitsconflict `409` | Toon actuele toestand/reden; laatste ADMIN blijft beschermd |
| CSRF/rechten `403` | Geen mutatie; veilige foutpagina, geen fragment met beschermde data |
| Opslag-/barrièrefout of onzekere commit `503` | Geen succes en geen automatische retry; actuele toestand na herstel opnieuw laden |

HTMX moet foutstatussen bewust naar het fout-/formuliergebied renderen; een
standaard niet-geswapte 4xx-response is geen volwaardige foutafhandeling.
Bij een mislukte MQTT-herstart kan de wijziging al gecommit zijn en de secret
verloren. Een overzicht bewijst alleen DB-toestand, niet brokerbeschikbaarheid.
Operator herstelt de broker volgens het runbook; daarna expliciete nieuwe rotatie
indien een secret verloren is. Geen UI-aanname “fout = rollback”, blinde delete-
retry of automatische service-reconfiguratie. Onbekende fouten blijven veilig
zonder DTO, SQL, stacktrace of credentialdetails in de browser.

## 7. Verificatie en reviewgate

Geen nieuwe browsertest nodig voor dit document. Vervolgwerk verdeelt bewijs:

- #42: MockMvc/securitytests voor pagina én fragment, CSRF inclusief JSON naar
  UI-routes, actuele status/rollen, lock→unlock zonder tussenrequest, password-
  revisie, logout en API-cookie/Basic-scheiding. DB-uitval geeft geen oude rechten.
- #43: policy-/disposable-MariaDB-tests voor laatste-ADMIN-concurrency, actorregels,
  reserveringen, rollback en ongewijzigde measurement-rijen.
- #44: grantmatrix policy-only; transacties en provisioningvolgorde, ingetrokken
  grants na nieuw DEVICE, deleteopruiming en falende brokerbarrière. Alleen
  toegestane normale MQTT-lifecycle/reconnect-integratietests.
- #47: minimale Playwright Java-browser-smoke met vastgezette versie/browser:
  normale login, één HTTP-accountflow, één MQTT-create/rotate-flow, HTMX-validatie,
  logout, terug/refresh zonder secretherstel of tweede uitgifte. Gevoelige stappen
  zonder screenshots/traces/artifacts met secrets. Browserinstallatie expliciet
  in CI; Java/Maven blijft de bestaande buildketen, geen aparte SPA-toolchain.
- Hergebruik gedeelde DB-fixtures, serialiteit en aparte outage-server.
  JUnit-methoden beginnen met `test`; Maven/Checkstyle/coverage blijven behouden.
  Geen live accounts of ontwikkel-DB gebruiken.
- Geen cross-device publicatie, wildcard subscription, ongeautoriseerde retained
  write of broker-bypass-tests. Documenteer broker-/browsergaranties die niet zijn
  aangetoond; normale smokechecks bewijzen geen publieke geschiktheid.

**Eigenaarreview afgerond:** R1 (sessie-invalidation), R2 (eigen-accountregels),
R3 (permanente reserveringen), R4 (provisioningdefaults) en R5 (grant-/
revocatiesemantiek) zijn expliciet goedgekeurd. Vervolgimplementaties moeten deze
uitgangspunten volgen; afwijkingen vragen nieuwe review. #41 is hiermee inhoudelijk
gereed voor publicatie en afronding, maar is niet automatisch gesloten.
Deployment/live herstel vereist aparte toestemming.
