# Admin UI-basis — #42

De basis implementeert de login-/sessiegrens uit het
[goedgekeurde beheercontract](admin-ui-contract.md). Ze biedt Thymeleaf-pagina's,
lokaal vastgezette HTMX 2.0.8-assets, een ADMIN-startpagina en POST-logout onder
`/admin/ui`. Gebruikers-/HTTP- en MQTT-beheeroperaties/-schermen volgen apart;
geen live deployment of accountmutatie hoort bij deze wijziging.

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
Deze lokale smoke staat nog niet in Maven/CI; de reproduceerbare permanente
browser-/CI-suite blijft werk voor #47.

Lokale logs (geen repository-artifacts):

- `/tmp/opencode/home-monitor-42-full-verify.log`
- `/tmp/opencode/home-monitor-42-browser-smoke.log`

JaCoCo uit deze clean run: **93,0% regels** (813/874), **80,1% branches**
(330/412), **95,1% methoden** (269/283), **94,0% instructies** (4392/4672).
De packaged child-JVM's en lokale browserrun zijn niet geïnstrumenteerd.

## Grenzen en vervolg

- Echte HTTPS-/proxycookieconfiguratie, andere browsers en de idle-timeout na
  30 minuten zijn niet end-to-end geverifieerd; sessieverval is gesimuleerd door
  de browsercookie te verwijderen. Zie het [runbook](operations.md#browserbeheer-en-sessies).
- De databasefoutcontrole is een filter-unit-test; geen live DB-uitval geïnjecteerd.
- V6 en sessierevisies zijn wel geïmplementeerd; actorbewuste eigen-account-
  bescherming, accountdelete/reserveringen en handmatig grantbeheer nog niet.
- Geen wijziging aan Moquette of claim van volledige topicisolatie/publieke
  geschiktheid. Geen uitgesloten MQTT-tests toegevoegd.
- Er is geen dev-/productie-uitrol, live migratie of herstelactie uitgevoerd.
