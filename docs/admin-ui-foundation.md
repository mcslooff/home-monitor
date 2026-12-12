# Admin UI-basis — #42

De basis implementeert de login-/sessiegrens uit het
[goedgekeurde beheercontract](admin-ui-contract.md). Ze biedt Thymeleaf-pagina's,
lokaal vastgezette HTMX 2.0.8-assets, een ADMIN-startpagina en POST-logout onder
`/admin/ui`. De [MQTT-beheerschermen uit #45](mqtt-admin-ui.md) bouwen hierop
voort; gebruikers-/HTTP-schermen volgen afzonderlijk in #46.
Na de bouw-/testverificatie is de hieronder afzonderlijk goedgekeurde lokale
testuitrol uitgevoerd; er zijn geen beheeraccounts of credentials gewijzigd.

## Verificatie op 6 december 2026

| Controle | Resultaat |
| --- | --- |
| `mvn -B clean verify` | 93 tests: 52 unit/architectuur + 41 integratie; nul failures/errors/skips |
| Checkstyle | Nul overtredingen |
| Legacy migratie | V4-identiteiten/rollen/grants blijven behouden na V5/V6; huidige schema valideert |
| Bestaande HTTP/MQTT-/opslagsuites | Geslaagd, inclusief packaged-JVM-restart/replay |
| Browsergrens via MockMvc | ADMIN, volledige pagina/fragment, login/logout-CSRF inclusief JSON naar UI-routes, sessiefixatie, API-scheiding |
| Sessiestatus | Lock, lock→unlock zonder tussenrequest, rolintrekking, passwordreset en ontbrekend account blokkeren oude login |
| DB-uitvalbeleid | Filter-unit-test bewijst dat gecachte ADMIN-rechten geen doorgang geven |
| Chromium tegen packaged JAR | Login/logout, vernieuwd sessie-ID, HttpOnly/SameSite=Lax/path-cookie, HTMX-fragment, sessieverval en back/forward-hercontrole |
| Chromium zonder JavaScript | Gewone login/logout-formulieren werken |
| Browserassets/CSP | Lokale HTMX-versie gecontroleerd, geen JavaScript-pageerrors in normale flow |

De browsersmoke gebruikte Playwright Core 1.57.0 met de aanwezige Chromium,
uitsluitend wegwerpcredentials, een aparte MariaDB 11.8-container en een tijdelijke
applicatie op loopbackpoorten. App en DB zijn daarna opgeruimd. Geen screenshots,
traces, credentialwaarden of live-accountdata zijn vastgelegd.
Deze oorspronkelijke lokale smoke staat los van de later toegevoegde
[reproduceerbare Java-browser-/CI-smoke uit #47](admin-ui-verification.md).

Lokale logs (geen repository-artifacts):

- `/tmp/opencode/home-monitor-42-full-verify.log`
- `/tmp/opencode/home-monitor-42-browser-smoke.log`

JaCoCo uit deze clean run: **93,0% regels** (813/874), **80,1% branches**
(330/412), **95,1% methoden** (269/283), **94,0% instructies** (4392/4672).
De packaged child-JVM's en lokale browserrun zijn niet geïnstrumenteerd.

## Afzonderlijk goedgekeurde lokale testuitrol

Op 6 december 2026 is runtimecommit `a6c2dcf` op verzoek van de eigenaar uitgerold
als `localhost/home-monitor:ui42-a6c2dcf` in `home-monitor-dev`, voor UI-feedback.
De eigenaar heeft de beschikbare basisinterface bekeken en geaccepteerd;
uitgebreidere kleuren/styling blijven vervolgwerk, niet onderdeel van #42.

- Image gebouwd uit uitsluitend de reeds geverifieerde JAR en een runtime-
  Dockerfile; geen secrets in de buildcontext. JAR-checksum in het image gelijk
  aan die van het geverifieerde artifact.
- Na graceful stop van de oude app een actuele, volledige pre-V6-backup gemaakt
  en versleuteld. Decryptie en restore op een afzonderlijke MariaDB 11.8 met
  `--network=none` geverifieerd: alle 1215 meetrijen en identiteiten kwamen overeen.
- Eerste start bereikte de DB niet: de container miste de bestaande rootless
  `--userns=keep-id`-mapping en kon de read-only secrets niet lezen. De oorspronkelijke
  mapping is hersteld zonder ruimere secretrechten; daarna is V5→V6 geslaagd.
- Bestaande meetrijen (alle waarden/tijden), accounts, rollen en MQTT-grants
  onveranderd bevestigd. Beide ADMIN-API's gaven 200. Chromium-login,
  ADMIN-startpagina, lokale HTMX en logout werkten met het bestaande account.
- Normale fysieke-sensoringestie hervatte; aantal meetrijen van 1215 naar 1247
  tijdens de verificatie. Geen synthetische live metingen of accountmutaties.
- HTTP blijft loopback `127.0.0.1:8180`; MQTT-/Camel-configuratie, hostnetwerk,
  UID/GID 1000 en read-only secretmount behouden. Geen wachtwoorden in de
  gecontroleerde applicatielogs gevonden. `open-webui` ongemoeid gelaten.
- Oude container/image bewaard; geen live restore, downgrade of rollback uitgevoerd.
  Een extra live herstart na cutover is niet getest. De lokale sleutels/archieven
  vormen geen off-host disaster-recoverygarantie.

Het beschermde deploymentrecord staat buiten Git onder
`~/.local/state/home-monitor/backups/deployment-ui42-20261206T144021Z.json`.
Het verwijst naar backup, beschermde sleutel, checksums en verificatie; geen dumps,
credentials of privésleutels zijn in deze repository opgenomen.
Deze verificatie geldt voor de runtimecommit hierboven; de handoff-update wijzigt
alleen documentatie, niet de uitgerolde code.

## Grenzen en vervolg

- Echte HTTPS-/proxycookieconfiguratie, andere browsers en de idle-timeout na
  30 minuten zijn niet end-to-end geverifieerd; sessieverval is gesimuleerd door
  de browsercookie te verwijderen. Zie het [runbook](operations.md#browserbeheer-en-sessies).
- De databasefoutcontrole is een filter-unit-test; geen live DB-uitval geïnjecteerd.
- De #42-basis bevat V6 en sessierevisies. Het latere MQTT-backendwerk voor
  delete/reserveringen en exact grantbeheer staat in de
  [#44-handoff](mqtt-lifecycle-grants.md); HTTP-lifecycle en de beheerformulieren
  blijven afzonderlijke vervolgtaken.
- Geen wijziging aan Moquette of claim van volledige topicisolatie/publieke
  geschiktheid. Geen uitgesloten MQTT-tests toegevoegd.
- Alleen de hierboven goedgekeurde lokale testuitrol en V6-migratie zijn uitgevoerd;
  geen productie-uitrol of herstel over waardevolle live data.
