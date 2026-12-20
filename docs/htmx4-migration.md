# HTMX 4 UI-migratie (#97)

De beheerinterface en het dashboard gebruiken de lokaal geleverde WebJar
**HTMX 4.0.2**, zonder compatibility-extension, CDN of frontend-buildstraat.
De database, server-side autorisatie, MQTT en Moquette veranderen niet.
Oudere handoff-/verificatiedocumenten noemen de toen gebruikte HTMX 2-baseline;
dat historische bewijs is geen verificatie van HTMX 4.

## Behouden gedrag en bewuste keuzes

- De resourcehandler wijst naar de bij de dependency behorende WebJar-directory.
  Publieke asset-URLs onder `/admin/ui/assets/` en `/dashboard/assets/` blijven gelijk.
- Eventnamen zijn gemigreerd naar `htmx:config:request`, `htmx:before:request`,
  `htmx:before:swap` en `htmx:after:swap`. Requestidentiteit en responsstatus komen
  uit `event.detail.ctx`, niet meer uit een XHR-object.
- CSRF-headers worden toegevoegd aan `ctx.request.headers`. De backend blijft
  `HX-Request` en `HX-Redirect` gebruiken; beide headers blijven ondersteund.
  Er is geen afhankelijkheid van het gewijzigde `HX-Target`-/`HX-Source`-formaat.
- Dashboardafronding gebruikt `htmx:finally:request`: dit event komt na de swap,
  óók bij netwerkfouten/timeouts. `htmx:after:request` is hiervoor niet geschikt:
  het komt vóór de swap en ontbreekt bij transportfouten.
- Het dashboard bewaart één actieve requestcontext, weigert verborgen/verouderde
  responses en bewaart de laatste goede waarden bij tijdelijke fouten.
  `hx-config` behoudt de timeout van 15 seconden; de back-off blijft
  20/40/80 seconden, terug naar 10 seconden na succes.
- De gedeelde swap-handler laat, naast succesvolle responses, alleen de
  bestaande HTML-foutstatussen 400/403/404/409/503 door. Het dashboard weigert
  alle niet-200-swaps afzonderlijk. Historiefilters behouden `hx-sync="...:replace"`
  en bewaken daarnaast de actieve requestcontext.
- HTMX 4 heeft geen ingebouwde localStorage-historycache. `history: "reload"`
  zorgt bij terug/vooruit voor een volledige, opnieuw geautoriseerde pagina
  met correct geïnitialiseerde scripts, in plaats van alleen een body-swap.
  Er wordt geen history-cache-extension geladen. `Cache-Control: no-store`,
  de bfcache-`pageshow`-herlaadactie en het wissen van secrets blijven behouden.
- Het verwijderde `hx-history` is uit templates gehaald; de secretpagina gebruikt
  `hx-ignore` in plaats van het hernoemde `hx-disable`. Uitgifte blijft een gewone
  eenmalige POST, nooit een HTMX-verzoek.
- `includeIndicatorCSS: false` vervangt `includeIndicatorStyles`. Verwijderde
  `allowEval`/`allowScriptTags`-instellingen worden niet als werkende beveiliging
  gepresenteerd: de ongewijzigde CSP verbiedt inline scripts en dynamic eval;
  de gedeelde `before:swap`-handler verwijdert scriptnodes uit swapfragmenten.
  Scripts worden uitsluitend via volledige pagina's geladen. Geen versoepeling
  naar `unsafe-inline`, `unsafe-eval`, nonces of nieuwe extensions.
- Gebruikte requestattributen staan op het element dat het verzoek doet.
  Er is geen generieke `implicitInheritance`-compatibiliteitsinstelling nodig.
- Alleen de tijdelijke HTMX-major-ignore is uit Dependabot verwijderd.
  De Bugsnag-major-ignore voor Moquette blijft behouden.

## Verificatie

De bestaande browser- en HTTP-integratiesuites controleren formulieren/CSRF,
foutfragmenten/focus, redirects, logout/sessies, eenmalige secretuitgifte en
fallback zonder JavaScript. De historybrowsercase controleert ook echte
back/forward-navigatie met volledige paginaherinitialisatie.

Naast de bijgewerkte, credentialvrije polling-policyfixture controleert de
echte HTMX-browserflow HTTP 503, netwerkfalen, de 15-secondentimeout,
verworpen late/verborgen responses, zichtbaarheidspauze en succesvolle hervatting.
De exacte timeout-/back-off-case zet de virtuele klok stil en schakelt uitsluitend
de CSS-settledelay in die case uit. De bestaande focus-/swapcase controleert ook
het standaard settle-gedrag. Deze tests gebruiken disposable data en geen echte
accounts of MQTT-netwerkprobes.

Voer uit met de vastgezette Playwright-browser en een disposable testdatabase:

```sh
mvn -B exec:java -Dexec.args="install --only-shell chromium"
mvn -B -Dtest=BrowserSmokeChecksTest -Dit.test=AdminBrowserIT,HttpUserSecurityIT verify
mvn -B clean verify
python3 .github/scripts/coverage-summary.py
```

Lokale verificatie op 20 december 2026 met Java 21, rootless Podman en de
vastgezette Playwright-browser: `mvn clean verify` geslaagd, **282 tests**
(164 unit/architectuur + 118 integratie), nul failures/errors/skips en nul
Checkstyle-overtredingen. Ook de gerichte echte-HTMX-pollingcase, vier
CI-wijzigingsfiltertests, JavaScript-syntaxchecks en `git diff --check` slagen.
De numerieke Java-coverage-samenvatting is uitgevoerd: line 94,1%,
branch 81,9%, method 96,9%, instruction 95,8%. Dit meet geen JavaScriptdekking.
Hosted CI blijft afzonderlijk PR-bewijs.

Andere browsers, browserinterne caches/
wachtwoordmanagers en echte HTTPS/proxyconfiguraties zijn niet daarmee bewezen.
Geen attack-style tests of broker-bypass-tests. Geen uitrol of live mutaties
als onderdeel van deze migratie.
