# Dashboardbasis en gedeelde browserbeveiliging (#63)

De beveiligde basis onder `/dashboard` implementeert D1/D2 uit het
[goedgekeurde dashboardcontract](dashboard-contract.md). Alleen actieve
HTTP-accounts met **USER** krijgen toegang. ADMIN-only niet; USER+ADMIN wel.
Er wordt geen USER-rol automatisch toegevoegd aan beheerders of bootstrap.

Dit is nog geen meetdashboard: de startpagina toont geen meetwaarden, bronnen
of verbindingsstatus. Live en historische schermen volgen in #64/#65.
Dit beschrijft de #63-baseline; de latere
[live bronwaarden uit #64](dashboard-live.md) voegen meetinhoud en begrensde
polling toe, maar geen verbindingsstatus of verdere toegangsrechten.
De [historische schermen uit #65](dashboard-history.md) gebruiken dezelfde
USER-bevoegdheid/sessie; hun filters en tabelpaginering zijn uitsluitend GET.
Geen nieuwe API, schema-/account-/grant-/brokerwijziging. De afzonderlijk
goedgekeurde lokale uitrol staat hieronder vermeld.

## Routes en bediening

**Actuele ingang:** #107 voegt [één login `/login` en een consistente
rolafhankelijke navigatie](shared-login.md) toe. De onderstaande tabel beschrijft
de oorspronkelijke #63-routes; de oude loginadressen zijn nu redirects naar de
gedeelde pagina en oude login-/logout-POSTs blijven compatibel. De afzonderlijke
USER-/ADMIN-rechten en gedeelde sessie blijven gelijk.

| Route | Gedrag |
| --- | --- |
| GET `/dashboard/login` | Openbaar formulier met CSRF; bestaande HTTP-credentials, geen zelfregistratie |
| POST `/dashboard/login` | CSRF-beveiligd; succes altijd naar `/dashboard`, fout naar `/dashboard/login?error` |
| GET `/dashboard` of `/dashboard/` | USER vereist; volledige startpagina of hetzelfde `content`-fragment bij HX |
| POST `/dashboard/logout` | CSRF; gedeelde sessie ongeldig, naar dashboardlogin |
| GET `/dashboard/assets/**` | Alleen bestaande lokale CSS/JS en vastgezette HTMX 4.0.2 |

`/admin/ui/login` en POST-login/-logout blijven bestaan met hun vaste
beheerbestemming. Slechts de twee expliciete login-/logout-POST-paden worden
als zulke acties behandeld; geen wildcard-login of vrij return-URL.
Dashboard-GET/HEAD vereist USER; andere dashboardmethoden zijn standaard
geweigerd, behalve de twee door de securityfilters verwerkte POST-acties.
Niet-geïmplementeerde dashboardpaden geven een bevoegde USER 404, geen data;
andere rollen komen niet voorbij de toegangscontrole.

Beide interfaces gebruiken dezelfde headfragmenten, CSRF-/HTMX-configuratie en
lokale assets, zonder CDN/frontend-build of nieuwe dependency. Navigatie toont
de ingelogde naam veilig ge-escaped. Alleen USER+ADMIN ziet de oversteeklinks
tussen dashboard en beheer. USER-only krijgt geen beheerknoppen; ADMIN-only
geen meetdashboardlink. De backend blijft leidend, ook bij directe requests.
Formulieren/navigatie/logout werken zonder JavaScript.

## Eén sessie, twee afzonderlijke rechten

- Eén in-memory servletsession/securitycontext; login via één interface kan de
  andere gebruiken **uitsluitend met de betreffende rol**. USER geeft geen
  ADMIN of SENSOR; ADMIN geeft geen USER of SENSOR.
- Iedere beschermde pagina/fragmentrequest controleert account-ID, naam,
  enabled, actuele rollen en persistente sessierevisie. Geen HX-headervertrouwen.
  Lock→unlock, rolwijziging en elke passwordreset maken oude logins ongeldig;
  delete trekt toegang in. Lopende requests worden niet teruggedraaid.
- USER intrekken terwijl ADMIN behouden blijft trekt ook de oude gedeelde
  sessie in; na nieuwe login werkt beheer maar geen dashboard.
- POST-logout op één plek beëindigt beide interfaces. GET-logout muteert niet.
  Restart beëindigt alle logins. Geen remember-me of gedeelde sessiedatabase.
- Bij ontbrekende/verouderde login: passende loginredirect. HX krijgt 401 met
  `HX-Redirect`, geen geneste loginpagina of automatische POST-replay.
  Ontbrekende rol: veilige 403; ongeldige CSRF: veilige formuliermelding.
- Bij DB-fout volgt 503 zonder gecachte rechten, naam-/accountgegevens,
  SQL-diagnostiek of meetinhoud in de foutpagina. Na herstel opnieuw controleren.

Idle 30 minuten betekent geen sessieverzoeken, niet geen menselijke invoer.
Toekomstige dashboardpolling houdt een gedeelde ADMIN-sessie actief zolang
er verzoeken blijven komen; dit is expliciet goedgekeurd bij D2. Meld af op
een onbeheerde werkplek. #63 voegt zelf geen polling toe.

## Rootcookie en overgang vanaf `/admin/ui`

De cookie blijft `JSESSIONID`, HttpOnly en SameSite=Lax, zonder Domain.
Het standaardpad is nu **`/`** zodat dashboard en beheer dezelfde sessie delen.
Secure volgt directe HTTPS of expliciete vertrouwde proxy-/cookieconfiguratie;
LAN-HTTP versleutelt login/session-ID niet.

Een vroeg UI-filter stuurt bij ieder UI-verzoek een expliciete expiry voor het
oude beheerpad. Ook een eerste dashboardverzoek zonder die oude cookie wist
het legacy pad: de browser zou de `/admin/ui`-cookie daar immers niet meesturen.
Logout wist de rootcookie en het oude pad. De echte Chromium-test controleert
dat slechts de rootcookie overblijft en afmelden ook beheer afsluit.
De uitrolherstart verwijdert oude in-memory sessies; opnieuw aanmelden is nodig.

Controleer bij een **afzonderlijk goedgekeurde** uitrol eventuele overrides van
`SERVER_SERVLET_SESSION_COOKIE_PATH`: een oude beperking tot `/admin/ui`
belemmert het gedeelde contract. Bewaar UID/GID/secrets/listeners zoals in het
[runbook](operations.md). Deze codewijziging wijzigt de bestaande devcontainer niet.

Cookies zijn host-/padgebonden, **niet poortgebonden**. Een andere app op dezelfde
host met eveneens een root-`JSESSIONID` kan botsen. Beoordeel dit vóór uitrol;
gebruik een afzonderlijke hostnaam of laat een afwijkende cookie-inrichting
expliciet beoordelen. Geen publieke blootstelling of TLS-inrichting als neveneffect.

Rollback naar de oude `/admin/ui`-cookie-inrichting vraagt een expliciet besluit:
stop de app, beoordeel volledige code-/schema-/schrijvercompatibiliteit en wis
de beide `JSESSIONID`-paden in de gebruikte browser vóór opnieuw aanmelden.
Een oud image verwijdert de nieuwe rootcookie niet vanzelf. Geen schema-downgrade,
restore of live account-/rolwijziging om een cookieprobleem te omzeilen.
Er is geen live rollback of TLS-/proxycutover uitgevoerd voor #63.

## Machine-API's blijven Basic

De rootcookie wordt ook bij API-paden verstuurd, maar de API-chain gebruikt
expliciet `NullSecurityContextRepository`, geen session-auth of requestcache.
Cookie-only en ongeldige Basic naast een geldige browserlogin geven 401,
niet een browserfallback of HTML-loginredirect. Geldige Basic gebruikt alleen
de Basic-gebruiker, zonder diens rollen met de browsersessie te mengen of
de opgeslagen browserprincipal te vervangen.

USER-browserlogin + geldige ADMIN-Basic mag de beheer-API gebruiken, maar maakt
die browsersessie geen beheerder. Omgekeerd mag een ADMIN/USER/SENSOR-cookie
een ADMIN-only Basic-aanvraag geen SENSOR-ingestierecht geven. De bestaande
JSON-contenttype-/CSRF-uitzonderingen en SENSOR-ingestie blijven intact;
ze zijn niet van toepassing op UI-login/logout. Geen CORS.

## Lokale verificatie — 12 december 2026

- **`mvn -B clean verify`: 173 tests geslaagd** (92 unit/architectuur + 81
  integratie), nul failures/errors/skips en nul Checkstyle-overtredingen.
  Maven-tijd **9:32 min.**; HTTP-securitysuite 22 cases, 59,42 sec.;
  vaste browsersuite 3 cases, 25,44 sec. Individuele lokale waarneming,
  geen CI-/snelheidsgarantie.
- MockMvc: zes rolcombinaties, full/HX en directe niet-geïmplementeerde datapaden,
  publieke assets, login/logout-CSRF inclusief JSON, sessiefixatie, gedeelde
  logout, legacy/root-expiry, cookie-only/Basic-/SENSOR-scheiding, revocatie,
  reset/delete en echte poolfout met veilige pagina/fragment.
- Unitcases: expiry zonder legacycookie, root-/Secure-configuratie, contextpad/
  UI-prefix en fail-closed accountcontrole voor USER naast bestaande ADMIN-cases.
- Chromium met én zonder JavaScript: legacycookie vooraf aanwezig, dashboard-
  login wist die, rootcookie heeft HttpOnly/SameSite=Lax/pad `/`, beheer en
  dashboard delen login, cookie-only API blijft 401 en logout beëindigt beide.
  Geen screenshots/traces/HAR/video/storage-state of credentialdiagnostiek.
- De testaccounts zijn uitsluitend disposable. Nieuwe testbeheerders worden
  per test uitgeschakeld, zodat de bestaande laatste-ADMIN-concurrencycase zijn
  onafhankelijke beginsituatie behoudt. Geen live account-/credentialmutaties.
- Coverage-samenvatting: regels **94,4%** (1562/1654), branches **84,0%**
  (712/848), methoden **96,7%** (465/481), instructies **95,5%** (8843/9258).
  Geen nieuwe drempel; packaged child-JVM's blijven niet geïnstrumenteerd.
- Alle bestaande Basic-/ingestie-/replay-/revocatie-/opslag-/restartregressies
  groen. Geen Testcontainers-containers achtergebleven, ook niet gestopt.
- Vier CI-wijzigingsfiltertests, 106 lokale Markdown-links/ankers en
  `git diff --check` geslaagd. Geen `System.out`/`System.err` in `src`.

Log buiten Git: `/tmp/opencode/home-monitor-63-full-verify.log`.
Hosted CI voor deze code, echte HTTPS/proxycookies, echte 30-minuten-idle,
andere browsers, volledige toegankelijkheid, custom-contextbrowseruitvoering
en live rollback zijn niet aangetoond. De unit-contextpadcheck is geen
end-to-end bewijs voor iedere servlet-/proxyconfiguratie.
Private-LAN-/Moquettegrenzen blijven ongewijzigd: geen volledige topicisolatie
of verliesvrije levering; geen uitgesloten MQTT-netwerktests.

## Afzonderlijk goedgekeurde lokale uitrol

Op 12 december 2026 is deze werkversie op verzoek van de eigenaar uitgerold
naar `home-monitor-dev`, image `localhost/home-monitor:ui63-e752d9f9af59`.
LAN-binding, UID/GID, secrets, MQTT-configuratie en schema V8 zijn behouden.
Een versleutelde backup is op een geïsoleerde database hersteld en op inhoud
geverifieerd. De oude applicatie sloot af met `drained=true pending=0`;
alle bestaande meetgegevens en identity-/grant-/migratiegegevens bleven gelijk.
Acht nieuwe normale `living-room`-metingen zijn na de herstart opgeslagen.

De read-only Chromium-check bevestigde beheerformulieren, rootcookie,
legacycookie-expiry, cookie-only API 401 en gedeelde logout. Het bestaande
ADMIN-only account kreeg conform contract 403 op `/dashboard`; geen account,
rol of credential is gewijzigd. USER-toegang blijft lokaal in de disposable
integratie-/browserfixtures bewezen, niet met een nieuw live account.

Privé-uitrolrecord buiten Git:
`/home/pixy/.local/state/home-monitor/backups/deployment-ui63-20261212T201532Z.json`.
De vorige container is gestopt bewaard voor herstel. Geen database-restore
of downgrade op de live database uitgevoerd.
