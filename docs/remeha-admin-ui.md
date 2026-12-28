# Remeha-beheerinterface (#141)

Deze derde stap van [#140](https://github.com/mcslooff/home-monitor/issues/140)
ontsluit de [authenticatie-/opslagbasis uit #143](remeha-authentication.md)
via de bestaande ADMIN-browseromgeving. Er is geen nieuwe databaseversie,
publieke API of scheduler. De keyfile blijft buiten database en checkout.

## Routes en toegang

| Route | Gedrag |
|---|---|
| `GET /admin/ui/remeha` | Lees actuele instellingen; toon lege credentialvelden en nieuwe formuliernonces |
| `POST /admin/ui/remeha/validate` | Eén expliciete credentialvalidatie; alleen na succes versleuteld opslaan en uitlezen uitzetten |
| `POST /admin/ui/remeha/enable` | Afzonderlijk toestemming voor uitlezen opslaan, alleen met gevalideerde/niet-geblokkeerde credentials |
| `POST /admin/ui/remeha/disable` | Toestemming uitschakelen en lopende validatie/refresh via revisie ongeldig maken |

Alle routes vallen onder de bestaande actieve **ADMIN**-sessie en CSRF-policy.
USER of SENSOR alleen is onvoldoende; Basic-authenticatie is geen
browserlogin. Bestaande account-/rol-/sessierevisiecontrole, gedeelde logout,
CSP en no-store blijven gelden. Geen wijzigingen aan de securityfilterchain
of roltoekenning. Gebruik de bestaande vertrouwde private HTTPS-ingang; deze
pagina introduceert geen eigen TLS- of proxyconfiguratie.

De pagina is bereikbaar vanuit het beheeroverzicht en de beheernavigatie.
De veilige login-terugkeerpolicy kent alleen de read-only Remeha-pagina,
niet de drie mutatieroutes of credentialparameters.

## Bedieningsflow

1. Richt vooraf `REMEHA_KEY_FILE` in volgens het
   [sleutelrunbook](remeha-authentication.md#sleutel-buiten-database-en-broncode).
   Een GET leest alleen de status en verricht geen keyfile-read of login.
2. Vul op **Remeha instellen** het Remeha Home-account en -wachtwoord in.
   De velden worden nooit vooraf ingevuld.
3. Kies **Valideren en opslaan**. De backend doet één begrensde loginflow;
   een ongeldig/verlopen formulier, conflict of cooldown triggert geen
   extra login. Er is geen automatische retry of verborgen hervalidatie.
4. Bij mislukking verschijnt een veilige melding op een nieuwe GET-pagina,
   met lege velden. Ingevoerde credentials worden niet opgeslagen.
   Eerder gevalideerde credentials en eventuele toestemming blijven behouden.
   Bij een onzekere opslaguitkomst moet je eerst de actuele status controleren.
5. Bij succes worden credentials/tokens versleuteld opgeslagen.
   **Toestemming voor periodiek uitlezen staat dan uit.**
6. Kies daarna afzonderlijk **Uitlezen inschakelen**. Die actie doet geen login.
   Een authenticatieblokkade kan niet via uit-/inschakelen worden gewist;
   daar is expliciete succesvolle hervalidatie voor nodig.

**Periodieke uitlezing is nog niet gerealiseerd (#149).** Inschakelen bewaart
in deze versie alleen toestemming; het doet geen dashboard-/energieverzoek
en betekent niet dat meetgegevens binnenkomen. De pagina vermeldt dit
uitdrukkelijk.

## Status is niet hetzelfde als een meting

De pagina toont:

- wel/geen gevalideerde credentials, zonder account, wachtwoord of tokens;
- de afzonderlijk opgeslagen toestemming voor periodiek uitlezen;
- een lopende validatie/refresh, of een duurzame authenticatieblokkade;
- laatste geslaagde **credentialvalidatie**, volgende authenticatiepoging en
  veilige laatste authenticatiefout;
- laatste geslaagde **gegevenscollectie** expliciet als nog niet beschikbaar,
  met verwijzing naar #149. Er wordt geen validatietijd als collectietijd getoond.

Tijden worden in Europe/Amsterdam met UTC-offset gepresenteerd. De laatste
fout is historische authenticatiemetadata, geen bewijs dat bestaande eerder
gevalideerde credentials of een apparaat momenteel onbruikbaar zijn.

Voor correcte statusweergave geeft de backend nu de reeds opgeslagen
leasevervaltijd door aan `Status.operationInProgress`. Zo wordt de
pessimistische refreshblokkade uit #143 tijdens een lopende request niet
onterecht als een reeds afgewezen login gepresenteerd. Na het verlopen van
een achtergelaten refreshlease blijft de duurzame blokkade zichtbaar en is
hervalidatie nodig. Geen nieuwe tabel of extra providerrequest.

## Herhaalde acties en gelijktijdigheid

- Validatie, enable en disable hebben ieder een eigen nonce, gebonden aan actie
  **en** configuratierevisie. De bestaande noncevoorziening bewaart alleen
  maximaal 32 korte tokens/bindings per sessie, met tien minuten geldigheid.
- Een nonce wordt vóór de serviceaanroep verbruikt. Een dubbele POST kan
  dezelfde login niet opnieuw uitvoeren.
- `data-once` voorkomt daarnaast dubbele buttonclicks met JavaScript.
  Correctheid berust niet op JavaScript: databaselease, revisie en cooldown
  uit #143 beschermen ook verse formulieren, meerdere tabs/beheerders/processen.
- De wachttijd en status worden niet automatisch gepolld. Gebruik
  **Status vernieuwen** en kies daarna bewust een nieuwe actie.
- Disable maakt een lopende validatie/refresh ongeldig. Een late reactie
  kan niet meer opslaan of toestemming opnieuw inschakelen.
  Een oud formulier kan eerst een conflict geven; vernieuw de status om een
  actuele disable-aanvraag te doen.

## Credentialhygiëne en browserhistorie

De controller gebruikt uitsluitend scalar POST-parameters, geen
`@ModelAttribute`, `BindingResult`, credential-DTO in het model, flash
attributes of sessieopslag. Mutaties accepteren alleen form-urlencoded;
querystrings bij mutaties worden geweigerd. Revisie/foutwaarden worden niet
als ruwe invoer in foutmeldingen opgenomen.

Alle afgehandelde POST-uitkomsten gaan via **303 → vaste GET** met uitsluitend
een vaste resultaatcode. Bij een HTMX-aanvraag wordt een volledige navigatie
via `HX-Redirect` gevraagd, geen credentials bevattend fragment geswapt.
Ook onverwachte POST-fouten verwijzen alleen naar een veilige opslagmelding.
Een onleesbare GET-status geeft een veilige 503, zonder exceptiondetails.
CSRF-/autorisatiefouten blijven onder de bestaande browsersecurity vallen.

De nieuwe GET bevat alleen veilige statusmetadata en lege credentialvelden,
nooit ingediende waarden, oorspronkelijke providerfouten of ciphertext.
De pagina en redirects zijn no-store. Het bestaande HTMX-`history: reload`
blijft van toepassing; de credentialformulieren zijn gewone formulieren,
geen HTMX-mutations.

Het bestaande `admin.js` wist nu ook expliciet gemarkeerde accountvelden:

- op het native `formdata`-event, **nadat** de submitdata is samengesteld;
  het serververzoek houdt zijn gegevens, maar de live DOM niet;
- bij pagehide, vóór mogelijke documenthergebruik;
- de bestaande pageshow-policy herlaadt een teruggehaald document.

`autocomplete` vraagt om geen formulierherstel en niet om het lokale
beheerderswachtwoord te gebruiken. Zonder JavaScript werkt de
post/redirect/get-flow met lege nieuwe responses nog steeds.
Een eigen browser/passwordmanager kan gebruikersgestuurde opslag of
formulierherstel buiten de applicatie uitvoeren; er wordt geen absolute
garantie over intern browsergeheugen of passwordmanagers geclaimd.

## Verificatie en vervolgstap

- `RemehaAdminControllerTest`: actie-/revisiegebonden nonces, eenmalige
  validatie, veilige redirects, aparte enable/disable, vreemde invoer en HTMX.
- `RemehaAdminUiIT`: echte ADMIN-/USER-/SENSOR-sessies, CSRF, controller,
  templates, versleutelde opslag en concurrency, met een lokale providerstub.
  Deze klasse gebruikt een eigen disposable database `remehaadminuiit`.
- De bestaande `RemehaAuthenticationIT` bewaakt onderliggende pause-/lease-,
  sleutel- en opslaginvarianten.
- `AdminBrowserIT`: echte browserflows met/zonder JavaScript, lege velden na
  PRG, DOM-scrubbing ná serialisatie, terugnavigatie en geen credentialwaarden
  in HTML/localStorage. Een bewust ontbrekende sleutel stopt validatie vóór
  de provider; de browser roept de Remeha-cloud niet aan.

Geen echte accountgegevens, live cloudlogin, deployment of activering horen
bij deze implementatie. #149 moet de laatste collectietijd en actuele
collectiefouten aan de status toevoegen zodra de collector bestaat.

### Uitgevoerde lokale verificatie — 28 december 2026

1. Gerichte controller-/navigatie-/architectuurselectie: **13 tests geslaagd**.
2. Schone build met alle unittests en geselecteerde integratieklassen:

   ```sh
   DOCKER_HOST="unix://${XDG_RUNTIME_DIR}/podman/podman.sock" \
   TESTCONTAINERS_RYUK_DISABLED=true \
   mvn -B -Dit.test=RemehaAdminUiIT,RemehaAuthenticationIT,AdminBrowserIT clean verify
   ```

   **276 unittests en 35 integratie-/browsertests geslaagd**, geen
   failures/errors/skips. De build stopte daarna uitsluitend op de
   JavaScript-rapportage: deze selectie miste de passkey-browserflows en
   daardoor ontbrak een van de vijf vereiste scripts in de coverage.
3. Zonder bronwijziging of versoepeling van de coveragecontrole zijn de
   aanvullende browserflows en rapportage uitgevoerd:

   ```sh
   DOCKER_HOST="unix://${XDG_RUNTIME_DIR}/podman/podman.sock" \
   TESTCONTAINERS_RYUK_DISABLED=true \
   mvn -B -Dit.test=PasskeyRegistrationIT \
     failsafe:integration-test exec:exec@browser-javascript-coverage \
     failsafe:verify jacoco:report
   ```

   **11 aanvullende integratie-/browsertests geslaagd; BUILD SUCCESS**.
   JavaScript-rapportage bevestigt alle vijf scripts, bronhashcontrole en LCOV.
   In totaal zijn dus 46 geselecteerde integratie-/browsertests geslaagd over
   deze twee runs. Dit is geen volledige projectintegratiesuite of tweede
   volledige groene `clean verify`.
4. Checkstyle: nul overtredingen; `git diff --check` geslaagd.
   Geen CI-/Sonar-resultaat voor deze nog lokale wijzigingen.

Logs: `/tmp/opencode/home-monitor-141-{unit-tests,verify,coverage-recheck}.log`.
