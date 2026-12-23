# MQTT-beheerinterface (#45)

De ADMIN-interface onder `/admin/ui/mqtt-identities` gebruikt dezelfde
frameworkvrije `MqttAdministrationService` als de bestaande Basic/JSON-API.
Browserrequests blijven onder de bestaande actuele-accountcontrole en CSRF-
beveiliging vallen. Er zijn geen nieuwe migraties of Moquette-wijzigingen.

## Bedieningsflows

- Het doorzoekbare overzicht toont naam, type, stabiele apparaat-ID en accountstatus.
  Filters op type/status zijn combineerbaar en werken zonder JavaScript.
  Detail toont daarnaast de verbindingsversie, aanbevolen client-ID's en exacte
  toegangsrechten. Geen bestaande secrets of hashes.
  Een overzicht bewijst alleen DB-toestand, niet brokerbeschikbaarheid.
- DEVICE/SERVICE toevoegen: invoer → preview van actuele provisioningdefaults →
  expliciete bevestiging → gewone POST met eenmalige secretresponse.
  Nieuwe DEVICE-topics worden ook aan bestaande disabled SERVICE-accounts
  toegekend; eerdere handmatige intrekkingen worden niet hersteld.
  SERVICE-defaults zijn geen opt-out voor toekomstige DEVICE-topics.
- Enable/disable en grant/revoke hebben een verplichte gevolgenbevestiging.
  Zonder overzichtscontext navigeert HTMX na succes naar de actuele detailpagina;
  met context naar dezelfde gefilterde resultaten met resultaatmelding. Zonder
  JavaScript werkt hetzelfde formulier met een 303-redirect.
- Rotatie gebruikt een gewone bevestigingspagina en POST; status/grants blijven
  behouden. Werk de nieuwe secret en aanbevolen client-ID's handmatig bij.
- Delete vereist de exacte actuele accountnaam en expliciete bevestiging.
  Namen/device-ID's blijven gereserveerd; meetgeschiedenis blijft behouden.
  Bij DEVICE-delete toont de bevestiging de huidig getroffen SERVICE-accounts.
  Controleer na succes via de detailpagina's van de getroffen serviceaccounts
  hun actuele client-ID's en verbindingsversies; deze staan niet in de overzichtstabel.

Previews zijn momentopnames, geen transactiebrede reservering van defaults.
Gelijktijdige provisioning/grantmutaties kunnen de impact wijzigen. Backend-
mutaties blijven de actuele toestand transactioneel controleren volgens #44.
Er is geen vrije topiceditor, wildcardkeuze, DEVICE-subscription of UI-optie om
de producer te activeren. Alleen exacte backendkeuzes worden aangeboden.

## Geheimen en herhaling

Iedere mutatie gebruikt naast CSRF een afzonderlijke, actie-/doelgebonden nonce.
Deze wordt vóór uitvoering atomair geconsumeerd, ook als bevestiging/validatie,
opslag of brokerherstart mislukt. Een sessie bevat hoogstens 32 zulke tokens met
een levensduur van tien minuten; geen credentials. Een verlopen/gebruikt
formulier geeft 409 en vereist actuele inspectie en een bewust nieuw formulier.
Dit voorkomt herhaling van dezelfde POST, niet twee afzonderlijk bevestigde
acties in verschillende tabbladen.

Secrets verschijnen uitsluitend in de succesvolle create/rotate-POST-response:
een volledige `no-store`-pagina met `hx-ignore` en HTMX uitgeschakeld.
Geen secret-GET, flash/session-opslag, download, URL, local/session storage of
automatische retry. Alle invoer/metadata wordt door Thymeleaf ge-escaped.

Met JavaScript vervangt de secretpagina de huidige history-URL door het read-only
accountdetail, of bij overzichtscontext door de gefilterde resultaten met
resultaatmelding, zodat refresh een GET is. `pagehide` wist de secret uit het DOM;
een bfcache-restore navigeert naar diezelfde veilige GET. Een gewone eenmalige submitknop
wordt na indienen uitgeschakeld. Zonder JavaScript blijft de servernonce de
uitvoering bij resubmit blokkeren; annuleer een browservoorstel tot opnieuw
verzenden en gebruik de expliciete exit-link. Browserinterne geheugencaches, screenshots,
clipboard en externe credentialopslag zijn geen servergarantie.

De knop **Kopieer geheim** gebruikt uitsluitend na een bewuste klik de browser-
Clipboard API. De knop verschijnt alleen met JavaScript in een secure context
met Clipboard API (zoals HTTPS of loopback); anders blijft handmatig selecteren
en kopiëren mogelijk. Bij een geweigerde kopieeractie verschijnt uitleg. Het
klembord valt buiten DOM-/history-opruiming; wis het na veilige opslag zelf.

## Zoekresultaten behouden (#105)

De `overview`-navigatiehint bewaart alleen zoekterm (maximaal 64 tekens), type
DEVICE/SERVICE en enabled/disabled-filter. De lokale overzichtsroute staat vast;
geen vrije return-URL, accountgegevens, secrets, nonces of andere POST-inhoud
worden erin opgenomen. Ongeldige, dubbele, onbekende of te grote context valt
terug op het normale overzicht. De hint verandert geen autorisatie of noncebinding.

Detail, **Terug naar resultaten**, breadcrumbs en annuleren bewaren de selectie,
ook zonder JavaScript en in afzonderlijke tabbladen. Geslaagde wijzigingen keren
bij aanwezige context terug naar de actuele gefilterde lijst, ook als het account
door de wijziging buiten de filters valt. De eenmalige secretresponse blijft eerst
zichtbaar; haar exit-link en veilige history-URL gebruiken daarna dezelfde lijst.
Zonder context blijven detail-/terug-/secret-exitlinks werken zoals voorheen.
Er zijn geen gedeelde sessievoorkeuren of local/session storage.

## Indeling en gebruiksgemak

- Vaste navigatie naar het beheeroverzicht en MQTT-accounts, de ingelogde naam,
  het label Beheerder en POST-afmelden. Gewone GET-navigatie houdt de browser-URL,
  paginatitel en terugknop in lijn met de zichtbare pagina; mutaties behouden HTMX.
- Nederlandse labels met technische protocoltermen waar nodig. Accountstatus
  is nadrukkelijk geen verbindingsstatus of broker-healthcheck.
- Accountdetails zijn verdeeld in accountgegevens, verbindingsgegevens,
  toegangsrechten en beheeracties. Verwijderen staat in een afzonderlijke
  gevarenzone. Algemene technische uitleg is uitklapbaar; gevolgen van een
  onderbrekende actie blijven zichtbaar vóór bevestigen.
- Aanmaken verloopt via gegevens invullen, controleren en eenmalige uitgifte.
  Ongeldige naam-/ID-invoer blijft bij de velden staan, met veldspecifieke
  foutmeldingen; deze voorbereidende validatie maakt geen account of nonce aan.
  Een fout tijdens de daadwerkelijke uitvoering blijft een veilige foutpagina:
  een onzekere mutatie wordt nooit automatisch opnieuw aangeboden.
- Succesvolle status-/rechtenwijzigingen en verwijderen sturen door naar een
  actuele GET met een vaste resultaatmelding. Het resultaat is geen
  beschikbaarheidsmeting; externe clientconfiguratie blijft handwerk.
- Responsieve lichte vormgeving, toetsenbordfocus, skip-link, gelabelde velden
  en tekst bij statuskleuren. Brede tabellen scrollen binnen hun eigen vlak.
  [Gebruikersbeheer](http-user-admin-ui.md) is afzonderlijk gerealiseerd;
  het meetdashboard blijft vervolgwerk.

## Onderbreking en fouten

Rotatie/disable/revoke/delete waarschuwen vóór bevestiging voor brokerbrede
stop/commit/start, reconnects en mogelijk verlies van nog niet gecommitte data.
Deze acties veranderen Camel-topiclijsten en externe credentialbestanden niet.
Enable/add herstelt geen andere grants. Zie ook
[MQTT-lifecycle en grants](mqtt-lifecycle-grants.md).

400/404/409 worden veilige HTML-foutpagina's of HTMX-fragmenten, zonder
automatische herhaling. 503 en onbekende fouten betekenen **toestand te
onderzoeken**, niet automatisch rollback of succes. De wijziging kan gecommit
zijn terwijl de broker gestopt blijft. Inspecteer de actuele accounts, herstel
de broker volgens het runbook en roteer daarna bewust opnieuw als de secret
verloren is. De UI bewaart geen plaintext om een verloren response te herhalen.

Private trusted-network-scope en geaccepteerde Moquette-beperkingen blijven
ongewijzigd: geen volledige topicisolatie of verliesvrije levering.

## Verificatie gebruiksverbeteringen (8 december 2026)

- Volledige `mvn -B verify` via de bestaande rootless-Podman-socket:
  **124 tests geslaagd** (69 unit/architectuur + 55 integratie), nul
  failures/errors/skips en nul Checkstyle-overtredingen.
- Gerichte eindverificatie van de laatste resources:
  `mvn -B -Dtest=MqttUiControllerTest -Dit.test=HttpUserSecurityIT verify`,
  **16 tests geslaagd** (4 unit + 12 integratie), zonder fouten of skips.
- Regressies voor gecombineerd zoeken/filteren, veldfouten met behoud van
  niet-geheime invoer, navigatie, actuele accountnaam en resultaatmeldingen.
  De bestaande CSRF-, sessie-, nonce-, uitgifte- en lifecyclecontroles blijven actief.
- Headless Chromium tegen een aparte disposable MariaDB en loopback-app:
  login/logout, apparaat- en serviceaccount aanmaken, bewuste klembordactie,
  geen geheim op latere GET, HTMX-statuswijziging, filters en formulieren zonder
  JavaScript geslaagd. Geen JavaScript-pageerrors.
- Screenshots van overzicht, accountdetails en beheeroverzicht visueel bekeken.
  Op 390 pixels breed geen pagina-overflow op start, lijst, aanmaakformulier of
  accountdetail. Dit is geen volledige toegankelijkheidsaudit of bewijs voor
  andere browsers. Deze lokale smoke staat los van de later toegevoegde
  [vaste CI-smoke uit #47](admin-ui-verification.md).

Logs en screenshots staan buiten Git onder `/tmp/opencode/admin-ui-usability-*`.
De browsersmoke heeft geen live accounts, brokerconfiguratie of meetgegevens gewijzigd.

## Verificatie oorspronkelijke MQTT-interface / #45 (8 december 2026)

- Volledige `mvn -B clean verify` met de gedocumenteerde rootless-Podman-
  configuratie: **121 tests geslaagd** (67 unit/architectuur + 54 integratie),
  nul failures/errors/skips en nul Checkstyle-overtredingen. Bestaande
  opslag-/replay-, packaged-restart-, HTTP- en MQTT-regressies blijven groen.
- Gerichte Maven-verificatie: 27 tests geslaagd (16 policy-/nonce-/adaptercases,
  11 HTTP-/browserintegratiecases), zonder failures/errors/skips of
  Checkstyle-overtredingen. De bestaande gedeelde disposable-MariaDB-fixture
  is hergebruikt.
- Echte Thymeleaf-rendering via MockMvc: overview/detail/fragments,
  DEVICE/SERVICE-preview en uitgifte, rotatie, disable/enable, grant/revoke,
  DEVICE-delete met SERVICE-generatie/client-ID-handoff, 404/CSRF/nonce-uitkomsten.
  Eenmalige secrets ontbreken bij herhaalde POSTs en op latere GETs.
- Policy-/adaptertests: noncebegrenzing, sessie-/actiebinding, gelijktijdige
  consumptie, exacte backendkeuzes/defaults, verbruikte nonce na onzekere fout
  en veilige 503-/onbekende-foutboodschappen zonder automatische retry.
- Minimale headless-Chromium-flows met en zonder JavaScript tegen een aparte
  disposable MariaDB en loopback-applicatie: login, DEVICE-provisioning,
  secretuitgifte en disable; met JS ook rotatie, refresh en terugnavigatie
  zonder secretterugkeer of nieuwe POST. Zonder JS geeft POST-refresh 409 in
  plaats van heruitgifte. Gecontroleerde applicatielogs bevatten geen uitgegeven
  secrets of bootstrap-/databasecredentialwaarden.
- De browsercheck gebruikt lokaal geïnstalleerde Chromium/Playwright-tools
  buiten Git, geen nieuwe frontend-build of CI-dependency. De tijdelijke
  applicatie en database zijn na afloop gestopt/verwijderd; er waren geen
  MQTT-netwerkprobes of mutaties op de live installatie.

Markdownlinks en `git diff --check` zijn geslaagd.
De eigenaar heeft afzonderlijk de onderstaande lokale uitrol opgedragen.
Deze vond plaats vóór publicatie van de implementatie, vanuit de geverifieerde
werkmap.

## Afzonderlijk goedgekeurde lokale uitrol (8 december 2026)

`home-monitor-dev` draait `localhost/home-monitor:ui45-43ea8306f637`.
Dit is een niet-gepubliceerde worktree-build op baseline `9295c60`, met
artifact-/bronchecksums in het beschermde deploymentrecord. De image-JAR kwam
overeen met het artifact uit de 121-test-clean-verificatie; resources zijn ook
tegen de bron vergeleken. De minimale buildcontext bevatte alleen runtime-
Dockerfile en JAR, geen credentials.

- Actuele volledige pre-V8-backup versleuteld gemaakt na graceful stop.
  Decryptie en restore op aparte MariaDB 11.8 met `--network=none` geslaagd.
  Meetrijen, identities/rollen/grants/revisies, MQTT-reserveringen, locks en
  eerdere migratiehistorie kwamen exact overeen met de gestopte bron.
- **De pre-migratiesnapshot bevatte 1 meetrij (maximum-ID 1).** Dit wijkt af
  van de 1748 rijen in de eerdere #44-handoff. De oorzaak vóór deze cutover is
  niet onderzocht; er is geen historie opgeruimd of live restore uitgevoerd.
  De ene aanwezige rij is aantoonbaar behouden; normale ingestie bracht het
  aantal tijdens verificatie naar **10**. Dit is geen bewijs dat alle historie
  uit de eerdere handoff nog in deze database aanwezig was.
- V7→V8 voor de gemergde #43-backend geslaagd. Bestaande accountgegevens,
  MQTT-reserveringen, locks en eerdere migraties onveranderd; nieuwe
  HTTP-reserveringstabel leeg. Schema-level SELECT/INSERT/DELETE gecontroleerd;
  geen databaseprivileges of credentialwaarden veranderd.
- Beide ADMIN-lijst-API's gaven 200. Chromium: bestaande ADMIN-login,
  MQTT-overzicht/detail, read-only create/rotate/delete-formulieren, lokale
  HTMX en logout geslaagd. De live browsercheck blokkeerde mutaties behalve
  login/logout; er zijn geen live accounts/grants uitgegeven of gewijzigd
  voor de rooktest. Mutatiebewijs blijft afkomstig van disposable fixtures.
- LAN-binding `192.168.1.92:8180`, MQTT 1883, hostnetwerk, keep-id/UID/GID,
  read-only secrets, producer uit en exact consumer-topic
  `sensors/living-room/measur` behouden. Geen credentialwaarden in gecontroleerde
  applicatielogs gevonden.
- Vorige container/image bewaard. Geen live restore/downgrade of extra
  post-cutover herstart getest. Geen off-host backup/key-retentie uitgevoerd;
  de lokale snapshot bevat geen latere metingen.

Beschermd record buiten Git:
`~/.local/state/home-monitor/backups/deployment-ui45-20261208T170729Z.json`.
Archief, sleutel en credentials blijven buiten repository en imagecontext.
De UI is bereikbaar via `http://192.168.1.92:8180/admin/ui/mqtt-identities`.
Gebruik bij voorkeur aparte testaccounts: rotatie/disable/revoke/delete
onderbreken alle MQTT-clients en verwijderde namen/device-ID's blijven
permanent gereserveerd.

## Goedgekeurde lokale uitrol gebruiksverbeteringen (8 december 2026)

Op expliciet verzoek van de eigenaar draait `home-monitor-dev` nu
`localhost/home-monitor:usability-63dd76944905`, gebouwd vanuit lokale branche
`feat/admin-ui-usability`. Dit is een worktree-build, geen gepubliceerd commit
of release. De beschermde bronmanifest-/JAR-checksums identificeren het artifact.
Alle verpakte resources komen overeen met de actuele bron; de container-JAR is
gelijk aan de JAR uit de gerichte eindverificatie en de laatste disposable
Chromium-smoke.

- Bestaande hostnetwerkconfiguratie en LAN-binding **192.168.1.92:8180** behouden,
  evenals keep-id/UID/GID, read-only secretmount en volledige runtimeconfiguratie.
  MQTT 1883, producer uit en consumer op `sensors/living-room/measur` onveranderd.
  Geen secrets, gebruikers, accountrechten of firewallregels gewijzigd.
- Geen migratie: alle migratiebestanden en `application.yml` zijn bytegelijk
  aan die in het vorige runtimeartifact; de database blijft op V8.
- Graceful stop met bevestigde `drained=true pending=0`. Een actuele volledige
  databaseback-up is vóór vervanging versleuteld en naar een afzonderlijke
  MariaDB met `--network=none` hersteld. Alle meetgegevens, identiteiten,
  reserveringen, locks en migratiehistorie kwamen overeen met de gestopte bron.
- Alle **319** bestaande meetrijen bleven exact behouden, inclusief waarden en
  tijdstippen. Identiteiten, rollen, rechten, generaties, reserveringen, locks
  en migratiehistorie onveranderd. Normale `living-room`-ingestie leverde na
  herstart **8 nieuwe rijen** op, totaal **327** tijdens verificatie.
- Beide ADMIN-lijst-API's geven 200. Chromium tegen het bestaande LAN-adres:
  login/logout, navigatie, filters, accountdetail, mobiele layout en read-only
  aanmaak-/vervang-/verwijderformulieren geslaagd. Alle mutaties behalve
  login/logout waren in deze live rooktest geblokkeerd. Geen screenshots,
  traces of credentialwaarden vastgelegd; geen credentials in de gecontroleerde
  applicatielogs gevonden. LAN-login gaf ook na afronding HTTP 200.
- Vorige container bewaard als
  `home-monitor-dev-before-usability-20261208T180025Z`; vorige image blijft aanwezig.
  Geen live restore, downgrade of extra post-cutover herstart uitgevoerd.
  Externe LAN-clients, andere browsers, TLS en off-host back-upbewaring zijn niet
  geverifieerd; de lokale back-up bevat geen latere metingen.

Beschermd deploymentrecord buiten Git:
`~/.local/state/home-monitor/backups/deployment-usability-20261208T180025Z.json`.
Logs staan onder `/tmp/opencode/admin-ui-usability-*`.
De beheeromgeving blijft bereikbaar via **http://192.168.1.92:8180/admin/ui**.
De herstart heeft bestaande browsersessies beëindigd; meld opnieuw aan met het
bestaande beheerdersaccount.
