# Remeha-beheerinterface (#141)

Vervolg: [taakgerichte ordening van koppelen, uitlezen en herstellen (#168)](remeha-admin-flow.md).
De onderstaande basiscontracten blijven gelden; de schermindeling en
actielabels zijn in die vervolgstap vereenvoudigd.

Vervolg: [opgeslagen Remeha-waarden en historie (#151)](remeha-presentation.md)
zijn een afzonderlijke USER-weergave. Beheer en uitleestoestemming blijven
ADMIN-only; de leesweergave start geen providerrequests.

Deze derde stap van [#140](https://github.com/mcslooff/home-monitor/issues/140)
ontsluit de [authenticatie-/opslagbasis uit #143](remeha-authentication.md)
via de bestaande ADMIN-browseromgeving. Er is geen nieuwe databaseversie,
publieke API of scheduler. De keyfile blijft buiten database en checkout.

## Routes en toegang

| Route | Gedrag |
|---|---|
| `GET /admin/ui/remeha` | Lees actuele instellingen; toon het sessiegebonden e-mailadres, een leeg wachtwoordveld en nieuwe formuliernonces |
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
   Het e-mailadres wordt binnen dezelfde aangemelde beheersessie onthouden.
   Het wachtwoordveld is altijd leeg op een nieuwe pagina.
3. Kies **Valideren en opslaan**. De backend doet één begrensde loginflow;
   een ongeldig/verlopen formulier, conflict of cooldown triggert geen
   extra login. Er is geen automatische retry of verborgen hervalidatie.
4. Bij mislukking verschijnt een veilige melding op een nieuwe GET-pagina,
   met hetzelfde e-mailadres en een leeg wachtwoordveld. Er worden geen nieuwe
   credentials in de database opgeslagen; alleen het e-mailadres blijft als
   geheugensteuntje in de beheersessie staan, tot uitloggen/sessieverval.
   Eerder gevalideerde credentials en eventuele toestemming blijven behouden.
   Bij een onzekere opslaguitkomst moet je eerst de actuele status controleren.
5. Bij succes worden credentials/tokens versleuteld opgeslagen.
   **Toestemming voor periodiek uitlezen staat dan uit.**
6. Kies daarna afzonderlijk **Uitlezen inschakelen**. Die actie doet geen login.
   Een authenticatieblokkade kan niet via uit-/inschakelen worden gewist;
   daar is expliciete succesvolle hervalidatie voor nodig.

De oorspronkelijke #141-versie bewaarde alleen toestemming. De
[collector uit #149](remeha-collection.md) gebruikt die toestemming pas samen
met `REMEHA_COLLECTION_ENABLED=true` (standaard true). Expliciet false blokkeert
alle collectie, ook met opgeslagen beheerderstoestemming. De pagina toont nu ook
de procesbeschikbaarheid en veilige collectiestatus/ophaaltijden, los van
authenticatie- en apparaatstatus. Inschakelen zelf doet nog steeds geen login,
dashboard- of energieverzoek.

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
attributes of geheime sessieopslag. Mutaties accepteren alleen form-urlencoded;
querystrings bij mutaties worden geweigerd. Revisie/foutwaarden worden niet
als ruwe invoer in foutmeldingen opgenomen.

Alle afgehandelde POST-uitkomsten gaan via **303 → vaste GET** met uitsluitend
een vaste resultaatcode. Bij een HTMX-aanvraag wordt een volledige navigatie
via `HX-Redirect` gevraagd, geen credentials bevattend fragment geswapt.
Ook onverwachte POST-fouten verwijzen alleen naar een veilige opslagmelding.
Een onleesbare GET-status geeft een veilige 503, zonder exceptiondetails.
CSRF-/autorisatiefouten blijven onder de bestaande browsersecurity vallen.

De enige uitzondering is het expliciet gevraagde geheugensteuntje voor het
e-mailadres: maximaal 254 tekens, zonder controltekens, alleen na een geldige
eenmalige formuliernonce. Dit blijft in de huidige server-side beheersessie
en wordt escaped in het accountveld teruggetoond. Geen queryparameter, flash,
cookie, localStorage of databasekolom voor dit geheugensteuntje; andere
beheersessies zien het niet. Er wordt geen opgeslagen secret ontsleuteld voor
een GET. De gewone logout invalideert de sessie en wist daarmee dit adres.

De nieuwe GET bevat statusmetadata, het sessiegebonden e-mailadres en een leeg
wachtwoordveld, nooit wachtwoorden, tokens, oorspronkelijke providerfouten of ciphertext.
De pagina en redirects zijn no-store. Het bestaande HTMX-`history: reload`
blijft van toepassing; de credentialformulieren zijn gewone formulieren,
geen HTMX-mutations.

Het bestaande `admin.js` wist wachtwoorden en expliciet gemarkeerde geheime velden:

- op het native `formdata`-event, **nadat** de submitdata is samengesteld;
  het serververzoek houdt zijn gegevens, maar de live DOM niet;
- bij pagehide, vóór mogelijke documenthergebruik;
- de bestaande pageshow-policy herlaadt een teruggehaald document.

Het Remeha-e-mailadres heeft die geheime-veldmarkering niet meer.
`autocomplete` vraagt om geen formulierherstel en niet om het lokale
beheerderswachtwoord te gebruiken. Zonder JavaScript werkt de
post/redirect/get-flow met een leeg wachtwoordveld en hetzelfde sessieadres nog steeds.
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
- `AdminBrowserIT`: echte browserflows met/zonder JavaScript, onthouden
  e-mailadres na PRG/verversen, lege wachtwoorden, DOM-scrubbing ná serialisatie,
  terugnavigatie, wissen van het adres na logout en geen geheimen in HTML/localStorage.
  Een bewust ontbrekende sleutel stopt validatie vóór
  de provider; de browser roept de Remeha-cloud niet aan.

Geen echte accountgegevens, live cloudlogin, deployment of activering horen
bij deze implementatie. #149 moet de laatste collectietijd en actuele
collectiefouten aan de status toevoegen zodra de collector bestaat.

## Diagnostische authenticatielogging

De providerclient logt op INFO iedere requeststap, ontvangen headers en afgeronde
response. Een fout geeft één WARN met dezelfde willekeurige `attempt`-referentie:

```text
Remeha auth attempt=<referentie> operation=LOGIN step=CREDENTIALS event=failed http_status=200 reason=RESPONSE detail=INVALID_JSON elapsed_ms=...
```

`operation` is LOGIN of REFRESH; `step` is AUTHORIZE, CREDENTIALS, CONFIRMATION
of TOKEN. `http_status=0` betekent dat nog geen responseheaders waren ontvangen.
De headersregel bevat uitsluitend een contentcategorie JSON/HTML/MISSING/OTHER;
de responseregel het aantal ontvangen bytes. Header-only antwoorden hebben
`body_bytes=0`: hun HTML/foutbody wordt niet ingelezen. Headerontvangst wordt
apart gelogd zodat ook bij een bodytimeout de HTTP-status bekend blijft.

Vaste `detail`-codes onderscheiden onder meer ontbrekende request-ID/CSRF-cookie,
ongeldige JSON/loginstatus, afgewezen credentials, ontbrekende callback,
state-mismatch, ontbrekende tokenvelden, ongeldige vervaltijd, timeouts,
I/O-fouten en overschrijding van de bodylimiet. Gebruik `attempt` om de stappen
van één poging te volgen; de referentie is geen OAuth-state, nonce of token.
De beheercontroller logt daarnaast alleen actie, uitkomst en waar beschikbaar
de numerieke configuratierevisie, ook bij fouten vóór een providerrequest.

Nooit gelogd: e-mailadressen, wachtwoorden, tokens/codes, cookies/CSRF,
OAuth-state/verifier/challenge, volledige URLs/redirects, providerteksten of
exceptionmessages/stacktraces. Zet ook voor diagnose geen HTTP-wire-/body-,
JDBC-bind- of cookie-debuglogging aan. De bestaande databasefoutenum blijft
compatibel; raadpleeg voor de concrete technische reden de containerlog.
Geen retries, extra loginpogingen of aanpassingen aan cooldown/enablement.

### Callbackcontrole na live foutmelding — 29 december 2026

De eigenaar meldde `step=CONFIRMATION http_status=302 detail=INVALID_CALLBACK_TARGET`.
Hiermee is vastgesteld dat de flow de bevestigingsredirect bereikte, niet dat
het wachtwoord werd afgewezen. De oude targetcontrole combineerde scheme,
authority, leeg pad en afwezigheid van een fragment in één foutreden.
De concrete live callback is bewust niet gelogd of opgevraagd: die kan een
autorisatiecode bevatten. De precieze live afwijking is daarmee nog niet bewezen.

Een lokale providerfixture met een letterlijke root-slash
(`com.b2c.remehaapp://login-callback/` plus de gebruikelijke query) reproduceerde
**dezelfde** fout vóór de aanpassing. De parser accepteert nu alleen een leeg
pad of letterlijk `/`; er is geen algemene URI-normalisatie of decode-/prefix-
vergelijking toegevoegd. Exact scheme/authority, afwezig fragment, eenmalige
login, statecontrole en codevalidatie blijven vereist. De aangevraagde
`redirect_uri` in zowel authorize als tokenexchange blijft ongewijzigd.

Nieuwe logging toont uitsluitend `scheme_matches`, `authority_matches`,
`path_kind=EMPTY|ROOT|OTHER` en `fragment_present`. Afwijzingen hebben nu aparte
redenen: `CALLBACK_SCHEME_MISMATCH`, `CALLBACK_AUTHORITY_MISMATCH`,
`CALLBACK_PATH_NOT_EMPTY_OR_ROOT` of `CALLBACK_FRAGMENT_PRESENT`. Geen werkelijke
callbackdelen/query/fragmentwaarden in de log. Als de live afwijking niet de
root-slash is, kan de volgende expliciete poging dit nu veilig onderscheiden.

Gerichte verificatie: **21 unittests geslaagd**, nul Checkstyle-overtredingen.
Inclusief een succesvolle lokale loginflow met root-slash en ongewijzigde
authorize-/token-redirect-URI; targetafwijzingen worden uitsluitend policy-only,
zonder netwerkverzoeken, getest. Geen echte cloudlogin of nieuwe deployment
uitgevoerd voor deze aanpassing. Logs:
`/tmp/opencode/remeha-callback-{regression-before,fix-tests}.log`.

### Geslaagde devuitrol en eigenaarsacceptatie — 29 december 2026 (#156)

De eigenaar heeft uitrol vóór commit/push goedgekeurd en daarna bevestigd dat
de credentials zijn opgeslagen. De nieuwe veilige logging bevestigt voor die
expliciete gebruikerspoging: verwacht scheme/authority, `path_kind=ROOT`,
geen fragment, tokenexchange **HTTP 200**, login `event=completed` binnen
**2213 ms** en daarna `action=validate event=completed`.
Daarmee is het live rootpad `/` nu wél vastgesteld en werkt de gerichte fix.
Er zijn geen accountwaarden, wachtwoorden, callback-URL's of tokens bekeken
of gepubliceerd. De agent heeft geen cloudlogin of uitleesactie uitgevoerd.

Het [herbruikbare uitrolscript](dev-deployment.md) heeft een nieuwe volledige,
geïsoleerde en begrensde `clean verify` uitgevoerd:

- **284 unittests en 179 integratie-/browsertests geslaagd**, geen
  failures/errors/skips; Checkstyle en de JavaScript-coveragegate zijn groen.
- **18 offline scriptcontroles geslaagd**, inclusief fail-closed budgetcontrole.
- Maven-build **14:03**, volledige backup/build/uitrol circa **14:57**.
- Gezamenlijke geheugenspiek **2417688576 bytes** (circa **2,25 GiB**),
  onder de harde 3-GiB-grens; geen OOM of OOM-kill. De zachte MemoryHigh-grens
  heeft wel begrensd. CPU-quota 150%, geen swap voor de build.
- Vertrouwde HTTPS na omschakeling **200**, geïnstalleerde JAR-checksum,
  vaste tabellen/instellingen en bestaande meetrijen gecontroleerd.
- Versleutelde databasebackup inclusief decryptiecontrole en de vorige
  container `home-monitor-dev-before-20261229t101049.702762z` zijn behouden.
  Geen schemamigratie of automatische wijziging van Remeha-enablements.

Devimage: `localhost/home-monitor:dev-20261229t101049.702762z-1ff10bf213dd`.
Geteste/geïnstalleerde JAR-SHA-256:
`1ff10bf213ddfbcce2a74f462687c65ca66902a1967762b908e39027493ef7b4`.
Dit artifact is vóór de commit uit de expliciet toegestane dirty bronboom gebouwd,
op basis van `e82c1a98564daedf895593b47870c79f6f7b50a7`.
Alle **422** vastgelegde bron-/configuratie-/toolbestanden komen bij voorbereiding
van de commit nog exact overeen met de succesvol geverifieerde uitrol.
Het latere documentatiebewijs vereist geen tweede deployment.

Het beschermde uitrolrecord met rapporten/backups staat onder
`~/.local/state/home-monitor/dev-deploy/20261229T101049.702762Z/`.
De publieke CA staat nu duurzaam buiten `/tmp`; de fingerprint is gecontroleerd.
De eerste buildpoging faalde veilig vóór downtime op ontbrekende gedeelde
classfiles; een geïsoleerde bronkopie vermijdt voortaan het vermoedelijke
IDE-autobuildconflict. Een volgende poging werd door een volledige Pi-vastloper/
herstart onderbroken. De oorzaak daarvan is niet bewezen; effectieve
resourcebudgetten zijn een veiligheidsmaatregel, geen achteraf vastgestelde
OOM-diagnose. De scriptguard weigerde vervolgens terecht een build bij te
weinig beschikbaar geheugen; de eigenaar maakte ruimte voor de geslaagde run.

### Verificatie diagnostiek en accountgeheugen — 29 december 2026

Gerichte verificatie: **22 unittests en 15 integratie-/browsertests geslaagd**,
geen failures/errors/skips. Checkstyle en `git diff --check` slagen.

```sh
DOCKER_HOST="unix://${XDG_RUNTIME_DIR}/podman/podman.sock" \
TESTCONTAINERS_RYUK_DISABLED=true \
mvn -B -Dtest=RemehaOAuthClientTest,FileRemehaSecretVaultTest,RemehaAdminControllerTest,RemehaArchitectureTest \
  '-Dit.test=RemehaAdminUiIT,RemehaAuthenticationIT,AdminBrowserIT#testRemehaFormUsesPrgAndScrubsSensitiveFieldsWithoutCloudAuthentication' \
  package failsafe:integration-test failsafe:verify
```

Dit dekt logredenen per loginfase, correlatie per poging, timeoutstatus,
afwezigheid van geheimen/exceptiondetails in logs, ongewijzigde opslag- en
enablementregels, accountbehoud na mislukking/verversen met en zonder JavaScript,
scheiding tussen sessies en wissen na logout. Alleen lokale providerfixtures en
disposable testdatabases; geen echte Remeha-login of wijziging van de devcontainer.
Geen volledige projectsuite, JavaScript-coveragegate of hosted CI uitgevoerd.
Bewijs: `/tmp/opencode/remeha-auth-diagnostics-{unit,integration}.log`.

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

## Afzonderlijk goedgekeurde deployment — 29 december 2026

De eigenaar heeft commit, push, PR en deployment naar `home-monitor-dev`
uitdrukkelijk goedgekeurd. [PR #154](https://github.com/mcslooff/home-monitor/pull/154)
bevat codecommit **`3b5e0d056d08e5faee0116d20daecf4b9aebcca9`**.
Beide hosted builds en dependencyreview op die codecommit zijn groen.
Geen automatische merge uitgevoerd.

De devcontainer draait **`localhost/home-monitor:ui141-3b5e0d056d08`** met
schema **V14**. Exacte geteste/geïnstalleerde JAR-SHA-256:
`af25b0ab9e02d3afc881086e7c18b46f25d696e2721f908ce8ddedc5d2b1844a`.

- De eigenaar heeft vooraf het beperkte CREATE/UPDATE-recht op
  `homemonitor.remeha_authentication` toegevoegd; dit is read-only bevestigd.
  Geen andere grants zijn tijdens de uitrol gewijzigd.
- Een versleutelde preflightbackup is netwerkgeïsoleerd hersteld.
  V13→V14 behield de inhoud van alle zeventien bestaande tabellen; de concrete
  vorige binary startte eveneens op V14 zonder inhoudswijziging.
- Een eerste omschakeling stopte vóór kandidaatstart op een afwijkende
  containergebruiker. De oude app is automatisch herstart. Een aanvullende
  configuratieproef ontdekte dat Podman-clone ook host networking niet behield.
  De definitieve kandidaat is daarom vooraf aangemaakt met de oorspronkelijke
  expliciete opties, daarna vergeleken op environment, gebruiker/ID-mapping,
  netwerk, mounts, command en relevante limieten.
- Bij de definitieve omschakeling is de oude writer graceful gestopt met
  `drained=true pending=0`. Een **verse** versleutelde cutoverbackup is geïsoleerd
  hersteld, exact vergeleken en opnieuw met de kandidaat gestart vóór live start.
  De dertien oude migratiebestanden zijn byte-identiek; geen Flyway-repair,
  schema-downgrade of restore over de live database.
- **175153 bestaande meetrijen** zijn inhoudelijk behouden. Ook vaste identity-,
  credential-, reserverings-, configuratie- en checkpointgegevens zijn
  vergeleken. De geïsoleerde proef dekt behoud van weatherhistorie; de bestaande
  live KNMI-worker blijft zijn normale voortgang/toevoegingen uitvoeren.
  Tijdens de eindcontrole kwamen **20 normale nieuwe metingen** binnen,
  zonder kunstmatige HTTP-/MQTT-meetpublicaties.
- Vertrouwde HTTPS-wachtwoordlogin/logout, sessie-ID-wissel,
  Secure/HttpOnly/SameSite=Lax-rootcookie, read-only Remeha-beheer,
  het beheeroverzicht, de exacte JS-asset en HTTPS-Basic-GET zijn gecontroleerd.
  De publieke CA is aan de bekende fingerprint getoetst. Geen private sleutel
  gelezen, certificaatcontrole uitgeschakeld of globale trust gewijzigd.
- Home Monitor-proxy en beide Bij-Houden-diensten behielden hun PID/starttijd.
  Passkeyregistratie en -login bleven beide `true`, configuratierevisie `1`.
- **Remeha blijft ongeconfigureerd en uit:** geen account/wachtwoord/tokens,
  revisie `0`, geen authenticatieblokkade. Er is geen Remeha-login uitgevoerd.
  De externe Remeha-keyfile is niet geprovisioneerd; die moet volgens het
  sleutelrunbook worden ingericht voordat credentialvalidatie kan slagen.
  Periodieke uitlezing is nog geen onderdeel van deze versie.

De vorige container
`home-monitor-dev-before-ui141-20261228t143435z`, drie geldige versleutelde
backups en de beschermde herstelsleutel blijven behouden. De actieve
cutoverbackup staat als `cutover-try2` in het private record
`~/.local/state/home-monitor/backups/deployment-ui141-20261228T143435Z.json`.
De eigen tijdelijke restorecontainers/pod/datavolume, losse JAR-/credential-
en sessiebestanden zijn verwijderd. De door de eigenaar aangeleverde publieke
CA-kopie blijft beschikbaar; er is geen nieuwe clienttrust geïnstalleerd.
