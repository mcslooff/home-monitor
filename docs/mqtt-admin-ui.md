# MQTT-beheerinterface (#45)

De ADMIN-interface onder `/admin/ui/mqtt-identities` gebruikt dezelfde
frameworkvrije `MqttAdministrationService` als de bestaande Basic/JSON-API.
Browserrequests blijven onder de bestaande actuele-accountcontrole en CSRF-
beveiliging vallen. Er zijn geen nieuwe migraties of Moquette-wijzigingen.

## Bedieningsflows

- Overzicht en detail tonen type, stabiele device-ID, status, generatie,
  aanbevolen client-ID's en exacte grants. Geen bestaande secrets of hashes.
  Een overzicht bewijst alleen DB-toestand, niet brokerbeschikbaarheid.
- DEVICE/SERVICE toevoegen: invoer → preview van actuele provisioningdefaults →
  expliciete bevestiging → gewone POST met eenmalige secretresponse.
  Nieuwe DEVICE-topics worden ook aan bestaande disabled SERVICE-accounts
  toegekend; eerdere handmatige intrekkingen worden niet hersteld.
  SERVICE-defaults zijn geen opt-out voor toekomstige DEVICE-topics.
- Enable/disable en grant/revoke hebben een verplichte gevolgenbevestiging.
  HTMX navigeert na succes expliciet naar de actuele detailpagina; zonder
  JavaScript werkt hetzelfde formulier met een 303-redirect.
- Rotatie gebruikt een gewone bevestigingspagina en POST; status/grants blijven
  behouden. Werk de nieuwe secret en aanbevolen client-ID's handmatig bij.
- Delete vereist de exacte actuele accountnaam en expliciete bevestiging.
  Namen/device-ID's blijven gereserveerd; meetgeschiedenis blijft behouden.
  Bij DEVICE-delete toont de bevestiging de huidig getroffen SERVICE-accounts.
  Na succes toont het overzicht de actuele client-ID's/generaties van SERVICES.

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
een volledige `no-store`-pagina met `hx-history=false` en HTMX uitgeschakeld.
Geen secret-GET, flash/session-opslag, download, URL, local/session storage of
automatische retry. Alle invoer/metadata wordt door Thymeleaf ge-escaped.

Met JavaScript vervangt de secretpagina de huidige history-URL door het read-only
accountdetail, zodat refresh een GET is. `pagehide` wist de secret uit het DOM;
een bfcache-restore navigeert naar het detail. Een gewone eenmalige submitknop
wordt na indienen uitgeschakeld. Zonder JavaScript blijft de servernonce de
uitvoering bij resubmit blokkeren; annuleer een browservoorstel tot opnieuw
verzenden en gebruik de detail-link. Browserinterne geheugencaches, screenshots,
clipboard en externe credentialopslag zijn geen servergarantie.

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

## Verificatie (8 december 2026)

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
