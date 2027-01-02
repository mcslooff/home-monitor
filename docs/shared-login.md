# Eén browserlogin en rolafhankelijke navigatie (#107)

Vervolg: [compacte login en passkey-autofill (#164)](login-experience.md).
De huidige menu-indeling staat in [linker menubalk (#190)](sidebar-navigation.md).

Home Monitor heeft één aanmeldpagina: **`/login`**, met Home Monitor-branding en
“Aanmelden”. Je kiest geen rol bij het inloggen. Het bestaande HTTP-account en
de bestaande rollen bepalen welke onderdelen beschikbaar zijn.

| Accountrollen | Standaard na aanmelden | Hoofdnavigatie |
| --- | --- | --- |
| USER, zonder ADMIN | Meetdashboard | Home, Sensors, KNMI, Remeha, Verwarmingsanalyse, Grafieken, Mijn passkeys, Afmelden |
| ADMIN, zonder USER | Beheeroverzicht | Beheer, Mijn passkeys, Afmelden |
| USER + ADMIN | Meetdashboard | USER-menu, met Beheer boven Mijn passkeys |
| Geen USER of ADMIN, bijvoorbeeld SENSOR-only | Uitleg “Geen webtoegang” met afmeldmogelijkheid | Geen meet- of beheertoegang |

Een eerder gevraagde **toegestane GET-pagina** gaat voor de standaard. Voor beide
rollen is het dashboard de eenvoudige standaard, zonder voorkeurenopslag.
Beheer heeft herkenbare subnavigatie voor het overzicht, HTTP-accounts en
MQTT-accounts. De hoofdnavigatie en identiteit blijven gelijk bij het wisselen
van onderdeel. Hoofd- en beheernavigatie hebben een passende `aria-current`.
Ook de lokale sensor-/KNMI-weergavekeuze heeft een server-rendered actieve
markering; zie [actieve locatie](dashboard-history.md#actieve-locatie-104).

## Compatibele ingangen

- GET `/admin/ui/login` en `/dashboard/login` verwijzen naar dezelfde `/login`,
  met het oorspronkelijke onderdeel als bestemmingscontext. Daardoor komt ook
  een USER via de oude beheerlogin op een toegankelijke bestemming terecht.
- De twee oude login-POST-routes blijven geldig voor bestaande formulieren.
  Een niet-toegestaan oorspronkelijk onderdeel wordt vervangen door de
  rolafhankelijke standaard; het verleent nooit extra rechten.
- De gezamenlijke login-POST is `/login`; afmelden is POST `/logout`.
  De oude POST `/admin/ui/logout` en `/dashboard/logout` blijven ondersteund.
  Alle varianten behouden CSRF en beëindigen dezelfde gedeelde sessie.
- Na een eigen wachtwoord-/rollenwijziging gaat de browser naar
  `/login?accountChanged`, met de bestaande niet-gevoelige bevestiging.

## Bestemmingscontext is geen requestcache

`BrowserNavigation` accepteert alleen bekende read-only schermroutes onder
`/dashboard` en `/admin/ui`. Queryparameters zijn per route beperkt tot de
bekende niet-geheime zoek-/tijd-/meetwaardefilters of resultaatcodes.
De totale bestemming is maximaal 2048 tekens; waarden zijn begrensd en
dubbele/ongeldige filterkeys worden niet behouden.

Er worden geen volledige requests, POST-inhoud, wachtwoorden, secrets of
formuliernonces opgeslagen. Een afgebroken mutatie wordt na login niet opnieuw
uitgevoerd. Formulieren worden via een nieuwe GET geopend en behouden hun
bestaande nonce-/bevestigingsregels. Spring gebruikt nog steeds
`NullRequestCache`; er is geen opslag van loginbestemmingen of globale
laatst-bezochte-voorkeur. Alleen de menustand uit #190 wordt binnen het
browsertabblad onthouden.

Alleen lokale, expliciet toegestane routes zijn bestemmingen. Externe URLs,
fragmenten, onbekende routes, assets en secret-/mutatie-endpoints vallen terug
op een toegankelijke standaard. De bestemming wordt **na authenticatie ook aan
de accountrollen getoetst**. Bij nieuwe UI-routes/filters moet deze beperkte
presentatiepolicy bewust worden bijgewerkt; de backendautorisatie blijft apart.

## Beveiliging en uitrolgrens

USER, ADMIN en SENSOR blijven onafhankelijke, combineerbare rollen. ADMIN krijgt
geen USER of SENSOR; een verborgen menulink is geen autorisatiecontrole.
Accountstatus, actuele rollen en sessierevisie worden nog steeds per browserrequest
gecontroleerd. CSRF, sessiefixatiebescherming, rootcookie, gedeelde logout,
CSP/no-store en de bfcache-guard blijven behouden. De canonieke login-/logoutroutes
vallen expliciet onder de browser-securitychain.

Stateless Basic/JSON-API's accepteren nog steeds geen browsercookie als
authenticatie. MQTT, Moquette, schema en accountstore veranderen niet.
Geen nieuwe accounts of ruimere rollen zijn nodig om deze UI-wijziging uit te rollen.
Dit document geeft geen toestemming voor deployment of live accountmutaties.

Een eventuele latere, afzonderlijk goedgekeurde rollback is een code-/artifact-
rollback zonder databaseschemadowngrade. Een herstart beëindigt browsersessies.
Open bij terugkeer naar de oude versie `/admin/ui` of `/dashboard` opnieuw:
die versie kent de nieuwe canonieke `/login`-bookmark nog niet.

## Verificatie

- Policy-unitchecks voor toegestane bestemmingen, begrensde filtercontext,
  rolafhankelijke fallback en het niet bewaren van POST-inhoud.
- HTTP-integratie voor de canonieke en oude ingangen met USER, ADMIN, beide en
  SENSOR-only; veilige terugkeer en bestaande autorisatie-/CSRF-/sessie-/API-matrix.
- Echte browserflows met en zonder JavaScript voor de verkeerde oude ingang,
  gecombineerde rollen, stabiele navigatie, mobiele wrapping en gedeelde logout.
- Terugkeer naar dezelfde historische selectie na intrekking van een oude
  sessierevisie, zonder mutatiereplay.

Lokale verificatie op 20 december 2026 met Java 21 en rootless Podman:
`mvn clean verify` geslaagd met **291 tests** (168 unit/architectuur en
123 integratie), nul failures/errors/skips en nul Checkstyle-overtredingen.
Ook vier CI-wijzigingsfiltertests en `git diff --check` slagen.
De numerieke Java-coverage-samenvatting is uitgevoerd: line 94,1%,
branch 82,1%, method 96,9%, instruction 95,8%; dit is geen JavaScriptdekking.

De daadwerkelijke Chromium-weergave is daarnaast bekeken op 1440 en 390 pixels:
één login, beide oude ingangen naar een toegankelijke bestemming, USER/ADMIN/
gecombineerde menu's, beheersubnavigatie, actuele KNMI-markering en de uitleg
voor SENSOR-only. Alleen disposable accounts en meetgegevens gebruikt; de
testapp en tijdelijke database zijn daarna gesloten. Screenshots bevatten geen
echte accounts of ingevulde credentialvelden en blijven buiten Git.

Hosted CI blijft afzonderlijk PR-bewijs. Geen live deployment of uitgesloten
MQTT-netwerkproeven uitgevoerd. Andere browsers, echte proxies/HTTPS en
browserinterne wachtwoordmanagers zijn hiermee niet end-to-end aangetoond.
