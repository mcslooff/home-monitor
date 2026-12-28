# Passkeys: RP-, account- en integratiecontract (#113)

**Status:** contract uit #113, bijgewerkt na eigenaarsbesluit op 24 december 2026;
basis van het oorspronkelijke onderzoek: `origin/main` op
`afded0e` (merge van #124). Dit is de eerste stap van [#112][parent].
Geen passkeyfunctie, dependency, configuratie of databaseschema wordt hiermee
ingeschakeld. Geen live registratie, DNS-/CA-wijziging of deployment toegestaan.
De onderstaande keuzes zijn het implementatiecontract na goedkeuring van deze
wijziging; werkelijk client-/HTTPS-bewijs volgt bij #114 en #122.
De implementatie-/clientresultaten zijn inmiddels gebundeld bij
[#122](passkey-acceptance.md). De oorspronkelijke contractgrenzen hieronder
blijven gelden; deze stap verruimt geen RP/origin of verificatiebeleid.

## 1. Keuzes in het kort

| Onderwerp | Besluit |
| --- | --- |
| Integratie | Spring Security WebAuthn **7.2.1**, door Boot **4.2.1** beheerd; standaard WebAuthn4J-verificatie, eigen account-/sessieadapters |
| RP ID / naam | Exact **`pai01.home`** / **Home Monitor** |
| LAN-browserorigin | Alleen **`https://pai01.home:8443`**, applicatie op `/`; Bij-Houden behoudt **443** |
| Aanmelden | Expliciete knop **Aanmelden met passkey**, discoverable credentials, zonder vooraf ingevoerde gebruikersnaam |
| Authenticator | Resident/discoverable credential **required**, user verification **required**, user presence vereist; attestation **none** |
| Account | Alleen bestaand, actief HTTP-account met USER en/of ADMIN; nooit automatisch accounts of rollen aanmaken |
| Registratie/beheer | Eigen account uit de gecontroleerde sessie; herauthenticatie maximaal **5 minuten** oud |
| Challenge | **120 seconden**, server-side, account-/sessie-/doelgebonden waar van toepassing, eenmalig |
| Intrekken / volledig herstel | Transactioneel credentials intrekken en `session_revision` verhogen; alle oude browsersessies vervallen |
| Gewone wachtwoordreset | Wachtwoord vervangen en revisie verhogen; bestaande passkeys **blijven bestaan** |
| Terugval | Wachtwoordlogin blijft; passkeys vervangen Basic/JSON of MQTT niet |

Passkey en wachtwoord zijn **alternatieve** browserinlogmethoden, geen verplicht
combinatie-MFA-beleid. Een passkey zonder vereiste user verification wordt niet
als stille terugval geaccepteerd; de gebruiker kan met wachtwoord aanmelden.

## 2. Bestaande basis en librarykeuze

Op deze main resolveert Maven:

- Java 21; `spring-boot-starter-parent:4.2.1`;
- Spring Framework **7.1.1**, Spring Security **7.2.1**;
- bestaande servlet-/Thymeleaf-login, Jackson 3 en JPA/Flyway/MariaDB.

Kies `org.springframework.security:spring-security-webauthn`, **zonder losse
versie in de applicatie-POM**: gebruik dezelfde Boot-BOM als de overige
Security-modules. Het gepubliceerde 7.2.1-module-POM gebruikt
`com.webauthn4j:webauthn4j-core:0.31.11.RELEASE`. Dit is de vastgestelde
baseline, niet een instructie om transitieve versies onafhankelijk te wijzigen.
Een latere BOM-/librarywijziging vereist opnieuw de compatibiliteitschecks.

Onderhoudsbewijs op de onderzoeksdatum: Spring Security 7.2.1 is uitgebracht op
18 december 2026; WebAuthn4J 0.31.11.RELEASE op 2 oktober 2026. Beide hebben
officiële releases en onderhouds-/dependencyupdates. Dit bewijst geen
afwezigheid van toekomstige problemen; bestaande dependencyreview blijft nodig.
Zie de versiegebonden [Spring-release][spring-release], [WebAuthn4J-release][wa4j-release]
en [module-POM][module-pom].

De [Spring-integratie][spring-doc] biedt passende
`WebAuthnRelyingPartyOperations`/`Webauthn4JRelyingPartyOperations` en
repositoryinterfaces voor user entities en credentials. Daarom geen tweede
losse WebAuthn-stack, eigen handtekening-/CBOR-/COSE-verificatie, protocolvariant
of platformupgrade toevoegen.

### Integreren is meer dan `.webAuthn(...)` aanzetten

De [standaard provider][provider-source] levert een WebAuthn-userentity als
principal en voegt een factor-authority toe. Onze `BrowserSessionFilter`
controleert account-ID, enabled-status, actuele rollen en revisie alleen voor
`StoredUserDetails`. Blind gebruik van de standaardprincipal past dus niet bij
het bestaande sessiecontract.

Implementatiekeuze voor #119/#120/#115:

1. Gebruik de gevestigde RP-operations voor options en volledige WebAuthn-
   registratie/assertionverificatie. Configureer UV/resident-key-beleid expliciet;
   de standaard `preferred`-UV is niet ons beleid.
2. Lever duurzame repositoryadapters op onze bestaande account-ID en
   transacties. Geen standaard in-memory credentials of automatische,
   gebruikersnaamgestuurde accountprovisioning. Een WebAuthn-userentity mag
   alleen als metadata bij een reeds gecontroleerd account ontstaan.
3. Gebruik kleine browsercontrollers/applicatieservices voor begrensde ceremonies,
   herauthenticatie en accountlifecycle; maak zelf geen protocolverifier.
   De standaard registratie-/beheerpagina's en filters niet daarnaast automatisch
   publiceren. Hun defaults vervangen ons TTL-/intrekkingsbeleid niet.
4. Zet een geslaagde assertion via een expliciete authenticatieadapter om naar
   een authenticatie met **`StoredUserDetails`**, actuele rol-authorities en
   gewiste credentials. Controleer enabled-status en USER/ADMIN expliciet.
   Een factor-authority is nooit een accountrol of bron van extra rechten.
5. Gebruik dezelfde session-fixationstrategie, security-contextopslag,
   `BrowserNavigation`-bestemmingspolicy, rootcookie en POST-logout als
   wachtwoordlogin. Ook een JSON-succesresponse moet die sessiestappen uitvoeren;
   alleen een token in `SecurityContextHolder` zetten is onvoldoende.

Dit zijn gerichte adapters op bestaande libraries en applicatiepolicy, geen
wijziging aan WebAuthn-validatieregels. De compile-/dependencyproef hieronder
is nog geen bewijs dat deze volledige runtime-integratie is gerealiseerd.

## 3. Origin, poort, TLS en proxyvertrouwen

De RP ID bevat **geen** scheme, poort of pad. De Home Monitor-origin wel:
**`https://pai01.home:8443`**. De oorspronkelijke 443-keuze is vervallen:
de eigenaar reserveert die poort voor Bij-Houden. Geen `https://pai01.home`
(Bij-Houden), `http://pai01.home`, IP-origin,
`https://home`, subdomeinwildcard, alternatieve poort of automatisch uit
`Host`/`Forwarded` afgeleide origin toevoegen.

| Omgeving | Passkeys | RP ID | Toegestane origin | Headervertrouwen |
| --- | --- | --- | --- | --- |
| Bestaande HTTP-dev op LAN, poort 8180 | Uit | Niet gebruiken | Geen | Geen nieuwe forwarded-headerondersteuning |
| Beoogde private HTTPS-dev, na #114 | Aan na aparte uitrol | `pai01.home` | Alleen `https://pai01.home:8443` | Alleen de hieronder gekozen on-host TLS-proxy |
| Geïsoleerde HTTPS-browserfixture | Alleen disposable testdata | `pai01.home` | Alleen `https://pai01.home:18443` | Geen proxy; TLS rechtstreeks in fixture |
| Overige lokale/unit-/compatibiliteitschecks | Uit, of alleen gemockte policy | Niet live gebruiken | Geen live origin | Geen proxy |

De testorigin wordt **nooit** aan de LAN-allowlist toegevoegd. Testcredentials
en test-CA blijven gescheiden van echte accounts/CA; geen live DNS-aanpassing
om een browserfixture te laten werken. Mock-originchecks bewijzen geen browser-
of CA-compatibiliteit.

### Beoogd netwerkcontract voor #114

- Private DNS laat `pai01.home` naar de LAN-host wijzen. Een SAN-certificaat
  voor exact die naam komt van een interne CA die op de gebruikte clients en
  waar nodig in hun browsertruststore wordt vertrouwd.
- Kies een afzonderlijke on-host reverse proxy op **LAN-HTTPS 8443**; Bij-Houden
  behoudt zijn eigen proxy op 443. Geen gedeelde Nginx-config, unit, PID of
  privésleutel. Hergebruik de bestaande Bij-Houden-CA met een **nieuwe eigen
  Home Monitor-leaf en sleutel**, SAN `pai01.home`. Geen nieuwe root-CA maken.
  Het bestaande geaccepteerde CA-beheer blijft gelden: de versleutelde CA-key
  blijft op de Pi, wordt niet geëxporteerd en wordt niet naar Home Monitor
  gekopieerd. Geen publiek listener/
  router-forwarding/cloudtunnel. De bestaande HTTP/Basic-/SENSOR-toegang op
  LAN-poort 8180 blijft beschikbaar; niet zonder clientmigratie naar een
  onbereikbare loopback-only upstream omzetten.
- Voor de huidige dev-host is het beoogde upstreamadres
  `http://192.168.1.92:8180`. De proxy gebruikt als upstreambron dezelfde
  on-host LAN-IP **192.168.1.92**. #114 moet deze daadwerkelijke peer bevestigen
  vóór activering, inclusief container-/netwerkmodus. Bij een andere peer:
  deze contractinstelling expliciet herzien, niet een LAN-subnet vertrouwen.
- Beoogde Boot-configuratie: `server.forward-headers-strategy=native`;
  Tomcat `remoteip.internal-proxies` exact `192\.168\.1\.92`,
  geen aanvullende trusted proxies, `protocol-header=X-Forwarded-Proto`,
  `host-header=X-Forwarded-Host`, `port-header=X-Forwarded-Port`.
  Vertrouw geen standaardbreed intern-IP-patroon of clientaangeleverde
  proxyketen. Dit is een voorstel voor #114, geen nu toegevoegde configuratie.
- De proxy verwijdert inkomende `Forwarded` en `X-Forwarded-*` en zet zelf
  vaste waarden voor HTTPS, `pai01.home` en 8443; clientadreslogging gebruikt
  uitsluitend de echte clientverbinding. Een ander Host/SNI wordt niet naar
  Home Monitor gerouteerd. De applicatie valideert WebAuthn tegen de vaste
  configuratie, onafhankelijk van headerafleiding.
- Passkeyroutes werken alleen op de bedoelde secure browserorigin. Headers
  van andere backendpeers leveren geen HTTPS-/originvertrouwen op.
  Een vertrouwde proxy is geen reden om WebAuthn-originvalidatie uit te zetten.
- Nieuwe HTTPS-browsersessies gebruiken `Secure`, `HttpOnly`, `SameSite=Lax`,
  pad `/`, **geen Domain-attribuut**. Voor passkeyactivering is een expliciete
  migratie van bestaande HTTP-browsersessies nodig: oude sessies beëindigen,
  gebruikers opnieuw laten aanmelden via HTTPS. De stateless Basic-/SENSOR-
  clients gebruiken deze cookie niet en houden hun bestaande contract.

Geen waarschuwingen wegklikken, `ignoreHTTPSErrors`, uitgeschakelde TLS-validatie
of verruimde browser-securityflags als acceptatiebewijs. De interne CA,
vernieuwing en werkelijke proxy-/clientwerking vallen onder #114/#122.
Een IP-/serverwisseling met behoud van naam, RP ID, data en vertrouwde TLS
vereist normaal geen nieuwe passkeys. Een incompatibele RP-ID-wijziging wel:
geen automatische overdracht naar een ander domein; apart migratieplan met
wachtwoordterugval en herregistratie. Een andere HTTPS-poort verandert de
origin, ook als de RP ID gelijk blijft, en vereist expliciete contractreview.

## 4. Minimale gebruikersflow en binding

### Aanmelden

De gedeelde `/login` behoudt het werkende wachtwoordformulier. Daarnaast staat
een expliciete passkeyknop, alleen bij geschikte secure-context-/WebAuthn-
ondersteuning. Geen conditional mediation, autofillverplichting of automatisch
gestarte authenticatorprompt.

Een anonieme, CSRF-beschermde POST vraagt assertionoptions op:
`allowCredentials` leeg voor discoverable credentials, `userVerification`
**required**, RP ID exact geconfigureerd. Er is geen username-first lookup,
accountlijst of accountafhankelijke melding in deze stap.

Na de browserassertion verifieert de library het standaard WebAuthn-bewijs.
De applicatie bindt de bekende credential-ID en de verplichte teruggestuurde
user handle aan **dezelfde bestaande account-ID**. Vervolgens worden actieve
credential, actief account, actuele revisie en USER/ADMIN gecontroleerd.
Een user handle uit clientdata maakt zelf nooit een accountkoppeling aan.
Onbekende/inactieve accounts of credentials geven dezelfde algemene
aanmeldfout; interne opslaguitval wordt geen succesvolle of gedeeltelijke login.

### Registreren en beheren

- Eerste passkey: bestaande wachtwoordlogin plus verse wachtwoordbevestiging.
  Latere registratie/beheer mag na verse wachtwoordbevestiging of een nieuwe
  UV-geverifieerde assertion van een nog actieve eigen passkey. Een oude
  browsersessie of alleen een recent geopende pagina is geen herauthenticatie.
- De sessie bevat account-ID, revisie, tijdstip en methode van die verse
  controle; maximaal **5 minuten** geldig, niet verlengbaar door gewoon verkeer.
  Geen bewijs in browserstorage; accountwissel/logout/revisiewijziging wist het.
- De registratiechallenge bewaart de **servergekozen eigen account-ID en revisie**.
  Bij voltooiing opnieuw sessie, eigenaar, revisie en verse controle toetsen.
  Geen vrij gebruikersnaam-/e-mailveld, gekozen account-ID of ADMIN-inschrijving
  namens een ander. USER en ADMIN kunnen hun **eigen** credentials beheren.
- Maak bij het bestaande account eenmaal een **32-byte willekeurige opaque
  user handle** via de library/standaard veilige randomgenerator en bewaar die
  duurzaam, uniek en onveranderlijk. Geen username, e-mail of database-ID als
  WebAuthn-userhandle. Alle credentials van dat account delen die handle.
- Credential-ID wereldwijd uniek binnen de store; bestaande records niet
  overschrijven of aan een ander account overdragen. Gebruik `excludeCredentials`
  voor de bestaande eigen credentials. Credentiallimiet ook transactioneel
  bij gelijktijdige registraties bewaken.
- `residentKey=required`, `userVerification=required`, user presence vereist,
  `attestation=none`, geen verplichte platform-/cross-platformattachment.
  Geen attestationtrust-/metadata-cloudservice of AAGUID-toelatingslijst nodig.
  Gebruik de standaard ondersteunde algoritmen van de gekozen library;
  unsupported authenticators vallen terug op wachtwoord, niet op eigen crypto.

## 5. Ceremonies, grenzen en opslag

Alle getallen hieronder zijn applicatiegrenzen, geen claims over universele
clientondersteuning. Ze moeten bij normale clientchecks in #122 worden bevestigd.

| Onderdeel | Grens / gedrag |
| --- | --- |
| Challenge | 32 willekeurige bytes via de gevestigde generator; TTL **120 s** server-side; clienttimeout eveneens 120 s |
| Pending state | Hoogstens één registratie- en één authenticatie/reauthenticatieceremonie per sessie; nieuwe opties vervangen dezelfde soort |
| Totale pending capaciteit | **256** ceremonies per applicatieproces; verlopen entries opruimen, bij capaciteit geen nieuwe ceremony maar nette tijdelijke fout |
| Accountcredentials | Maximaal **10 actieve** passkeys per account; options bevatten maximaal die eigen lijst |
| Credential-ID | Maximaal **1023 bytes** gedecodeerd; user handle exact **32 bytes** |
| Naam | **1–64 Unicode-codepoints**, geen controltekens; als tekst escapen, nooit als HTML |
| HTTP-body | Maximaal **128 KiB**, vóór JSON-/WebAuthn-conversie, zowel applicatie als proxy |
| Binaire velden | clientDataJSON ≤ **8 KiB**, attestationObject ≤ **32 KiB**, COSE public key ≤ **4 KiB**, signature ≤ **8 KiB** |
| JSON | Maximale nesting **16**; geen onbegrensde strings/collecties of onbekende transportpayloads bewaren |

Het serverrecord bevat doel (registratie/login/herauthenticatie), challenge,
issued/expiry, sessiebinding, verwachte RP/originconfiguratie en waar van
toepassing account-ID/revisie. De browser ontvangt alleen de noodzakelijke
WebAuthn-options en niet het herauthenticatiebewijs. Challengegegevens,
assertions en wachtwoorden niet in URLs, accesslogs of browserstorage stoppen;
responses `Cache-Control: no-store`.

De server neemt pending state **atomair eenmalig** weg vóór verificatie van
de aangeboden voltooiing. Ook een mislukte of verlopen voltooiing levert geen
herbruikbare challenge op. Twee gelijktijdige voltooiingen kunnen niet beide
slagen. Pending state is server-side en verdwijnt bij logout, account-/revisie-
wisseling of herstart. Een procescap moet óók gelden als nieuwe anonieme
sessies worden aangemaakt; alleen een limiet per sessie is niet voldoende.

Een browser-`timeout` is geen server-TTL. Opslag-/intrekkingscontrole en updates
aan credentialstatus, counter/last-used en accountrevisie delen het
transactionele/lockingcontract van #119. Een gelijktijdige intrekking mag niet
door een blinde credential-upsert worden teruggedraaid. Geen authenticatie op
basis van alleen een oude in-memory account-/credentialcache.

Bewaar publieke credentialgegevens, accountkoppeling, librarybenodigde
registratiegegevens, transports, backupflags, counter, naam en lifecycle-
tijden/status duurzaam. De gekozen RP-operations gebruiken ook opgeslagen
attestationObject bij latere assertions; #119 moet die adaptervereisten meenemen,
niet uitsluitend de public key bewaren. Geen privésleutels, vingerafdrukken,
gezichtsscans of authenticator-PINs ontvangen of opslaan. Alleen de normale
libraryvalidatie en standaard WebAuthn-bindingschecks; geen eigen counter-,
signature- of originvariant.

## 6. Accountlifecycle, herauthenticatie en herstel

| Gebeurtenis | Passkeys | Sessies en overige gevolgen |
| --- | --- | --- |
| Gewone wachtwoordreset, UI **of JSON** | Blijven actief | Bestaande reset blijft `session_revision` verhogen; oude sessies en reauthbewijs ongeldig; Basic-clients moeten nieuw wachtwoord gebruiken |
| Actuele rollen wijzigen / lock of unlock | Blijven opgeslagen; locked account kan niet aanmelden | Bestaande revisieverhoging behouden; USER/ADMIN/SENSOR nooit afleiden uit credential |
| Nieuwe eigen credential | Actieve credential toevoegen | Verse eigen controle vereist; geen rolwijziging, bestaande sessies niet onnodig beëindigen |
| Alleen eigen label wijzigen | Materiaal/status blijft gelijk | Verse eigen controle vereist; geen revisieverhoging nodig |
| Eén eigen credential intrekken | Direct niet meer aanvaardbaar | Intrekken + revisieverhoging in één transactie; **alle** oude browsersessies, ook huidige, vervallen |
| Laatste passkey zelf intrekken | Toegestaan met vers bevestigd wachtwoord | Wachtwoordterugval aantoonbaar beschikbaar; daarna opnieuw aanmelden |
| Expliciet volledig credentialherstel | Alle passkeys intrekken **en** wachtwoord vervangen | Eén transactie met revisieverhoging; alle sessies/reauth/pending state ongeldig; duidelijke bevestiging en herregistratie nodig |
| Account verwijderen | Credentials/handle verwijderen of blijvend onbruikbaar maken in dezelfde lifecycletransactie | Bestaande self-/laatste-ADMIN- en username-reserveringsregels behouden; account/handle/credential nooit hergebruiken |

**Een gewone wachtwoordreset is geen volledig credentialherstel.** De UI,
JSON-documentatie en het runbook moeten dat benoemen voordat passkeys aan gaan.
Maak geen verborgen cascade in de huidige `resetPassword`-methode.

Volledig herstel in #121 is een aparte, expliciete beheeroperatie met verse
ADMIN-herauthenticatie en de bestaande gecontroleerde accountselectie. De
beheerder verifieert de eigenaar langs een passende, onafhankelijke weg; een
vrije e-mail, bezitsclaim of ingelogde maar niet vers geverifieerde sessie is
geen herstelbewijs. Geen nieuwe rollen of automatische vervangende ADMIN.
Als geen bevoegde ADMIN meer kan aanmelden: stop, gebruik het afzonderlijk
goedgekeurde operationele herstelproces; geen onbeveiligde herstelroute of
SQL-workaround als onderdeel van #113.

Backup/herstel moet ingetrokken credentials niet stil heractiveren:
#122 beschrijft revocatie-reconciliatie of intrekking/herregistratie van
teruggezette credentials vóór passkeys weer worden ingeschakeld. Een
applicatierestart wist sessies, maar is op zichzelf geen credentialintrekking.

## 7. Browserroutes, rollen en bestaande clients

Beoogde routes (nog niet gerealiseerd):

| Route | Gebruik / toegang |
| --- | --- |
| GET `/login`, POST `/login` en bestaande legacy-ingangen | Bestaande wachtwoordflow ongewijzigd |
| POST `/webauthn/authenticate/options`, POST `/login/webauthn` | Anonieme passkeyflow, eigen CSRF-beschermde browsersessie |
| GET `/account/passkeys` | Eigen overzicht, actief USER en/of ADMIN |
| POST `/account/passkeys/reauthenticate` | Verse eigen controle; geen algemene accountlogin namens een ander |
| POST `/webauthn/register/options`, POST `/webauthn/register` | Eigen registratie, actief USER en/of ADMIN én verse controle |
| POST `/account/passkeys/{id}/label`, POST `/account/passkeys/{id}/revoke` | Alleen eigen credential; verse controle |
| POST `/admin/ui/users/{id}/credential-recovery` | Expliciet volledig herstel door bevoegd, vers geverifieerd ADMIN |

Alle nieuwe routes moeten expliciet in de **browser-securitychain** vallen.
Huidige `securityMatcher` omvat `/webauthn` en `/account` nog niet: alleen
een controller toevoegen is dus onvoldoende. Nieuwe JSON-WebAuthn-POSTs
houden **CSRF**, ook options-aanvragen; ze vallen niet onder de uitzonderingen
voor bestaande stateless JSON-mutaties. Geen CORS-verruiming nodig.

Registratie/beheer controleert account en verse controle **vóór** het afgeven
van opties en opnieuw vóór mutatie. Alle credential-ID-routeparameters worden
aan de serverzijde aan de eigen account-ID getoetst. Geen mutatie door GET.
`next` blijft uitsluitend de bestaande begrensde, rolgetoetste GET-bestemming;
nooit eerder afgebroken POSTs herhalen. Nieuwe eigen-accountpagina's mogen
na bewuste allowlistuitbreiding een bestemming worden.

USER-only houdt dashboardtoegang; ADMIN-only houdt uitsluitend beheer; beide
rollen mogen hun eigen credentialpagina gebruiken. SENSOR-only krijgt geen
passkeyregistratie of browsertoegang; een account dat later die webrollen
verliest kan niet via een oude credential terug naar het dashboard.
Afmelden beëindigt beide inlogmethoden en wist pending-/reauthstate.

De fallback-securitychain blijft stateless HTTP Basic voor bestaande
`/bme680`, `/admin/users` en MQTT-beheer-JSON. Een browsercookie of WebAuthn-
assertion is daar geen nieuw authenticatiemiddel. Geen passwordless accounts
aanmaken, bestaande wachtwoorden verwijderen of Basic-passwordchecks aanpassen.
MQTT/Moquette, poort 1883, grants en brokerbeperkingen blijven volledig buiten
dit contract.

## 8. Authenticators en clientafhankelijkheden

- Platformauthenticators zoals Windows Hello en ondersteunde Apple-/Android-
  authenticators kunnen user verification leveren via lokale PIN/biometrie.
  Welke clients een interne CA en deze RP ondersteunen moet echt worden getest.
- FIDO2-beveiligingssleutels zijn toegestaan als zij resident credentials én UV
  (bijvoorbeeld PIN) ondersteunen. Een oudere sleutel zonder deze mogelijkheden
  is geen reden het beleid naar `preferred` te verlagen.
- Gesynchroniseerde passkeys zijn toegestaan; backup-eligible/-state worden
  volgens de library verwerkt. Geen eigen eis dat elke signcounter altijd
  strikt oploopt; volg de standaardvalidatie voor deze credentialtypen.
- Apple-, Google-, Microsoft- of andere credentialproviders kunnen voor
  synchronisatie, apparaatinstelling, herstel of hybrid/cross-devicegebruik
  een extern clientaccount, internet, Bluetooth of clientdiensten vereisen.
  Dat betekent **niet** dat Home Monitor publiek bereikbaar moet worden.
  Cross-devicefunctionaliteit is niet verplicht voor deze minimale flow.
- De server gebruikt geen cloudpasskeydienst, remote metadatafetch of externe
  gebruikersdirectory. Een al ingerichte, lokale platformauthenticator of
  geschikte lokale beveiligingssleutel blijft een mogelijke keuze; bewijs
  van offlinewerking is client-/testafhankelijk, geen algemene belofte.
- Zonder JavaScript, WebAuthn, vertrouwde HTTPS of geschikte authenticator:
  duidelijke uitleg en het normale wachtwoordformulier. Geen verborgen
  authenticatiepoging en geen wijziging aan bestaande wachtwoordtoegang.

## 9. Verificatie, overdracht en reviewbesluiten

Uitgevoerd voor #113:

1. `mvn -B -ntp dependency:tree` op ongewijzigde main-POM: hierboven genoemde
   Boot-/Framework-/Security-versies bevestigd.
2. Officiële versiegebonden module-POM, Spring-documentatie en broncode van
   configurer, provider en RP-operations bekeken op **integratie- en APIgedrag**.
   Geen cryptografisch onderzoek of eigen verificatie-implementatie.
3. Een **afzonderlijk tijdelijk Maven-project**, met dezelfde Boot 4.2.1-parent,
   Java 21 en starters web/security plus de BOM-beheerde WebAuthn-dependency:
   dependencyresolutie en compilatie van de gebruikte repository-/RP-/options-
   types en REQUIRED-UV/resident-key-builder. Geen application-POM-wijziging,
   server, database, challenge-uitwisseling of authenticator nodig.
4. Diezelfde proef ook gecompileerd met een tijdelijke kopie van de
   **volledige applicatie-POM**, inclusief Camel-BOM en bestaande dependency-
   managementkeuzes, met uitsluitend de WebAuthn-dependency toegevoegd.
   Resolutie bevestigt WebAuthn 7.2.1 en WebAuthn4J 0.31.11.RELEASE.
   Libraryconstructie en policy-builder op die classpath uitgevoerd:
   **geslaagd**, zonder credentialoperaties. Checkstyle uitsluitend in deze
   externe proef overgeslagen wegens het ontbreken van de projectconfiguratie;
   geen applicatietests of frameworkconfiguratie uitgevoerd.

Dit bewijst dependency-/compilecompatibiliteit, niet registratie/login,
transacties, session-fixation, CA-trust, proxywerking of echte apparaten.
Die checks horen bij hun implementaties; een complete runtime-regressiesuite
nu draaien zou geen bewijs voor nog niet geschreven passkeycode opleveren.

| Vervolgissue | Contract en gericht te leveren bewijs |
| --- | --- |
| #114 | LAN-DNS, bestaande CA met eigen leaf/key, exact HTTPS-origin/8443, Bij-Houden/443 intact, bevestigde proxy-peer/configuratie, Secure-cookie-/HTTP-browsermigratie en behoud Basic-/SENSOR-bereikbaarheid |
| #119 | Stabiele account/handle-koppeling, duurzame librarydata, unieke credential, limieten, transacties/lockvolgorde en geen heractivering na intrekken |
| #120 | Normale eigen registratie, verse controle, vereiste UV/discoverability en begrensde eenmalige ceremonies; policy-unitchecks voor TTL/eigendom/concurrentie |
| #115 | Beide loginmethoden; StoredUserDetails/revisie, actuele accountstatus/rollen, sessiefixatie/contextopslag, CSRF en GET-bestemming; Basic/JSON blijft apart |
| #121 | Eigen naam/intrekken, last-key-wachtwoordbevestiging, duidelijke gewone reset versus volledig herstel, herauthenticatie/revisies en self-/laatste-ADMIN-regels |
| #122 | Normale browserflows met platform/sleutel/sync waar beschikbaar, private CA/proxy en ontbrekende clients benoemen; backup-/revocatieherstel en afzonderlijk goedgekeurde uitrol |

Gebruik toegestane normale integratieflows en policy-unitchecks. Geen
uitgesloten aanvalsstijl-/brokerproeven toevoegen. Review van #113 bevestigt
met name **discoverable + UV required**, **8443 met exact proxyvertrouwen**,
**behoud passkeys bij gewone reset** en **accountbrede sessie-intrekking bij
credentialrevocatie**. Onbevestigde echte client-/proxywerking blijft expliciet
een implementatie-/uitrolvoorwaarde, geen stilzwijgende versoepeling.

## Bronnen

- [Spring Security passkeyreferentie][spring-doc]
- [Spring Security 7.2.1 module-POM][module-pom]
- [Spring Security 7.2.1 release][spring-release]
- [WebAuthn4J 0.31.11.RELEASE][wa4j-release]
- [Spring WebAuthnConfigurer 7.2.1][configurer-source]
- [Spring WebAuthnAuthenticationProvider 7.2.1][provider-source]
- [Spring Webauthn4JRelyingPartyOperations 7.2.1][operations-source]
- [W3C WebAuthn: RP-registratie en assertionvalidatie][webauthn]
- Bestaande code: `security/BrowserSecurity.java`, `BrowserSessionFilter.java`,
  `StoredUserDetails.java`, `WebSecurity.java` en
  `identity/application/UserAdministrationService.java` onder
  `src/main/java/nl/tufa/poc/bme680/`.
- Bestaand [gedeeld logincontract](shared-login.md) en
  [browser-/sessierunbook](operations.md#browserbeheer-en-sessies).

[parent]: https://github.com/mcslooff/home-monitor/issues/112
[spring-doc]: https://docs.spring.io/spring-security/reference/7.2/servlet/authentication/passkeys.html
[module-pom]: https://repo.maven.apache.org/maven2/org/springframework/security/spring-security-webauthn/7.2.1/spring-security-webauthn-7.2.1.pom
[spring-release]: https://github.com/spring-projects/spring-security/releases/tag/7.2.1
[wa4j-release]: https://github.com/webauthn4j/webauthn4j/releases/tag/0.31.11.RELEASE
[configurer-source]: https://github.com/spring-projects/spring-security/blob/7.2.1/config/src/main/java/org/springframework/security/config/annotation/web/configurers/WebAuthnConfigurer.java
[provider-source]: https://github.com/spring-projects/spring-security/blob/7.2.1/webauthn/src/main/java/org/springframework/security/web/webauthn/authentication/WebAuthnAuthenticationProvider.java
[operations-source]: https://github.com/spring-projects/spring-security/blob/7.2.1/webauthn/src/main/java/org/springframework/security/web/webauthn/management/Webauthn4JRelyingPartyOperations.java
[webauthn]: https://www.w3.org/TR/webauthn-3/
