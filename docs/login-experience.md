# Compacte login en passkey-autofill (#164)

## Bedieningsflow

`/login` toont direct het wachtwoordformulier en, wanneer ingeschakeld, de
passkeykeuze. De titel is “Aanmelden”; de merknaam staat erboven. De knoppen
hebben dezelfde breedte en zijn door “of” gescheiden. Annuleren verschijnt
alleen tijdens een expliciete passkeypoging. Hulp bij aanmelden verwijst naar
het bestaande beheerde herstelproces, niet naar een nieuwe resetdienst.

Met JavaScript kan het wachtwoord bewust zichtbaar worden gemaakt. Het veld
blijft gemarkeerd als gevoelig, ook wanneer het type tijdelijk `text` is.
Formulierserialisatie, pagehide en de bestaande bfcache-policy voorkomen dat
de applicatie het ingevulde wachtwoord onnodig op de pagina behoudt. Zonder
JavaScript blijven wachtwoordlogin en de uitklapbare herstelhulp werken.

## Passkey-autofill is geen stille login

Alleen bij ingeschakelde login op de vertrouwde, canonieke HTTPS-origin
controleert de pagina ondersteuning voor conditional mediation. Het
gebruikersnaamveld heeft dan `autocomplete="username webauthn"`. De browser
kan passende discoverable passkeys aanbieden via autofill. De gebruiker kiest
en bevestigt; bestaande verplichte user verification en servervalidatie
blijven ongewijzigd.

De pagina vraagt geen account op en kan niet stil vaststellen of de bezoeker
een passkey heeft. Zij opent niet automatisch een modale passkeyprompt.
Ontbrekende/afgewezen ondersteuning laat beide expliciete methoden bruikbaar.
De knop “Aanmelden met passkey” blijft ook voor andere apparaatkeuzes bestaan.

Er is één passieve poging per paginalaad, geen polling of timervernieuwing.
De client stopt na **110 seconden**, gerekend vóór het opvragen van options,
dus vóór de bestaande server-TTL van **120 seconden**. Daarna start alleen
een expliciete klik nieuwe options. Een lang openstaand formulier blokkeert
wachtwoordlogin niet.

Bij omschakelen naar de passkeyknop wordt de passieve poging afgebroken en
de serverannulering afgewacht vóór nieuwe options worden gevraagd. Bij een
onbevestigde annulering wordt een nieuwe passkeypoging niet gestart; de pagina
biedt heropenen aan. De server-TTL blijft de uiteindelijke grens.
Wachtwoordsubmit breekt de browserpoging af; de server wist pending state bij
zowel succesvolle als mislukte wachtwoordauthenticatie. Tijdens voltooiing
wordt geen tweede login verstuurd.

Een onzekere voltooiingsresponse geeft **Aanmeldstatus controleren**. Dat is
een normale GET naar `/login` met de veilige oorspronkelijke bestemming. Een
eventueel reeds gevestigde sessie wordt zichtbaar via de bestaande redirect;
de assertion wordt niet opnieuw verstuurd. Netwerkproblemen worden niet
gepresenteerd alsof wachtwoordlogin de verbinding kan herstellen.
Ook een server-/proxyfout (5xx) na het versturen van de voltooiing wordt als
onzeker behandeld: die response bewijst niet dat er géén sessie is ontstaan.

## Fouten, sessieverlies en privacy

Na een mislukte wachtwoordpoging bewaart de bestaande anonieme serversessie
uitsluitend de begrensde, getrimde gebruikersnaam (maximaal 64 tekens, zonder
controltekens), onafhankelijk van het al dan niet bestaan van het account.
De eerstvolgende login-GET verbruikt die hint; alleen de foutpagina vult hem
terug. Een gewone GET, volgende verversing, geslaagde login of logout behoudt
hem niet. Er is geen username-queryparameter, cookievoorkeur, lokale
browseropslag of databasewijziging. Het wachtwoord wordt nooit teruggevuld.

Dit is een bewuste afweging voor gedeelde apparaten: de naam blijft zichtbaar
op de ene foutpagina zodat invoer niet opnieuw hoeft, maar er is geen
blijvende “onthoud mij”-keuze. De browser/wachtwoordmanager kan buiten de
applicatie eigen opslaggedrag hebben.

Een ongeldig geworden bestaande login of niet meer geldige sessiecookie
krijgt de neutrale melding “Je aanmelding is niet meer geldig”. Deze claim
veronderstelt geen specifieke timeout: accountwijziging en sessieverlies
kunnen dezelfde aanleiding hebben. Eerste bezoek en vrijwillige POST-logout
krijgen die melding niet. Alleen toegestane GET-context wordt meegenomen;
formulierinhoud en mutaties worden niet herhaald.

De foutmelding krijgt bij JavaScript focus, niet automatisch het
gebruikersnaamveld. Passkeyvoortgang gebruikt een rustige live-status zonder
steeds focus te verplaatsen.

## Behoud en herstel

Featurekeuzes, RP ID/origin, libraryvalidatie, challengecapaciteit, accounts,
rollen, sessierevisies, cookiebeleid, CSRF en stateless Basic/API-scheiding
blijven behouden. Geen migratie, activering of deployment hoort bij deze
wijziging.

Herstelhulp sluit aan op
[het operatorherstelrunbook](operations.md#7-herstel-door-een-beperkte-operator):
een andere actieve ADMIN kan toegang herstellen. Zonder bruikbare ADMIN-login
volgt alleen het bestaande, gecontroleerde proces via een bevoegde operator;
geen bootstrapreset of zelfservice-noodaccount.

## Verificatie en nog open bewijs

Gerichte checks omvatten de eenmalige username-hint, neutrale sessiefeedback,
compacte login, toon/verberg, wachtwoordfallback met/zonder JavaScript,
omschakelen van pending autofill naar een normale virtuele authenticator,
clientverloop zonder automatische vernieuwing en sessiecontrole na een
verloren succesvolle voltooiingsresponse.

De HTTPS-browserfixture gebruikt disposable accounts/database en eigen
vertrouwde CA. Voor de pending autofill-interactie wordt uitsluitend de
browser-UI gesimuleerd; expliciete authenticatie gebruikt normale virtuele
authenticators en ongewijzigde servervalidatie. Dit bewijst niet de echte
autofillselectie van Windows Hello, Android of gesynchroniseerde providers.
Die clientacceptatie op werkelijk vertrouwd HTTPS blijft afzonderlijk nodig,
evenals schermlezer- en echt mobiel toetsenbordgedrag. De eerdere acceptatie
van de knopflow is daarvoor geen vervanging.

De eerste volledige verificatie vond een null/boolean-fout in de nieuwe
Thymeleaf-conditie voor heraanmelden; de conditie vergelijkt nu expliciet met
`null`. De gerichte HTTP-/browserchecks voor gewone login, foutfeedback en
sessieterugkeer zijn daarna geslaagd. In de HTTPS-fixture zijn expliciete
login en pending autofill deterministisch gescheiden van automatische
virtuele aanwezigheid. De coveragecollector stopt callbacks vóór het
loskoppelen; herhaalde registratie wacht op de echte bevestigingsreload in
plaats van een al aanwezige kop. Dit zijn test-lifecyclecorrecties, geen
verruiming van authenticatie of libraryvalidatie.

### Definitieve verificatie en geautoriseerde devuitrol — 30 december 2026

Na de afzonderlijke opdracht van de eigenaar heeft het bestaande uitrolscript
een nieuwe volledige, geïsoleerde `mvn clean verify` uitgevoerd:

- **336 unit-/architectuur-/policytests en 231 integratie-/browsertests**:
  nul failures/errors/skips; BUILD SUCCESS in **14:23**.
- Nul Checkstyle-overtredingen; de JavaScript-lifecyclechecks en
  brongecontroleerde browsercoverage voor alle vijf applicatiescripts slagen.
- Gezamenlijke grens 150% CPU / 3 GiB / geen swap; piek **2278817792 bytes**,
  zonder MemoryHigh-, hardlimiet- of OOM-events.
- De hashgecontroleerde bronkopie bevat ook de nieuwe, nog niet gecommitte
  bestanden. Geen tests overgeslagen en geen gedeelde IDE-buildoutput gebruikt.

De uitrol naar `home-monitor-dev` is voltooid op **18:16:37 UTC**:

- Geïnstalleerde JAR SHA-256:
  `add534f5eac8ee1b8b54890659f41e32b13145e5055e0e29d892d661a42d7043`.
- Bestaande runtimeconfiguratie, secretmounts, identiteit en limieten behouden;
  passkeykeuzes, accounts, rollen, credentials en Remeha-toestemming niet gewijzigd.
- Migraties byte-identiek aan de vorige binary, geen schemawijziging.
- Graceful measurement-drain bevestigd, verse versleutelde databasebackup
  gemaakt en decryptie gecontroleerd. De vaste tabellen en reeds bestaande
  meetrijen tot en met ID **187406** zijn na startup ongewijzigd gecontroleerd.
  Dit ID is een bovengrens, geen gerapporteerd aantal meetrijen.
- Vertrouwde HTTPS-login geeft de nieuwe titel, toon/verberg-knop, verborgen
  annulering, `username webauthn` en sessiecontroleactie. Wachtwoord blijft leeg
  en gemaskeerd; de drie gewijzigde geserveerde assets komen bytegewijs overeen
  met de bron. Geen live gebruikersnaam/wachtwoord of passkey gebruikt.
- Rollbackcontainer:
  `home-monitor-dev-before-20261230t180123.246429z`.
- Beschermd bewijs/backups:
  `~/.local/state/home-monitor/dev-deploy/20261230T180123.246429Z/`.
  Containerinspectie en logs niet ongefilterd publiceren.

Tijdens deze uitrol is niet gecommit, gepusht of gemergd. De lokale
rollbackvoorziening en decryptiecheck zijn geen nieuwe volledige restore- of
off-host disaster-recoveryproef.

### Eigenaarsacceptatie

Na de uitrol heeft de eigenaar bevestigd: **“Validatie gedaan. Akkoord met het
resultaat.”** Vervolgens is expliciet opdracht gegeven voor commit, push en
een PR. Daarmee is het functionele resultaat geaccepteerd. De gebruikte
browser-/apparaatcombinaties zijn daarbij niet gespecificeerd; claim daarom
geen afzonderlijk aangetoonde Windows Hello-/Android-autofillmatrix,
schermlezer- of mobiel toetsenborddekking.
