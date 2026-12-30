# Passkeyaanmelding naast wachtwoorden (#115)

Vervolg: [compacte login en passkey-autofill (#164)](login-experience.md).
De hieronder beschreven expliciete knopflow blijft bestaan; conditional
mediation bereidt daarnaast één niet-modale autofillpoging voor.

## Status en grenzen

De resultaten van deze #115-stap en de V12-uitrol zijn historisch.
Zie [#122: clientacceptatie, regressies en uitrolplan](passkey-acceptance.md)
voor de latere eigenaarsacceptatie en de operationele privilege-/trustvoorwaarden.

Implementatie voor de gedeelde `/login`, volgens het
[RP-/accountcontract](passkey-contract.md). **Standaard uitgeschakeld**:
`passkeys.login.enabled=false`. Sinds [#136](passkey-settings.md) dienen deze vlag
en `passkeys.registration.enabled=false` alleen als initiële waarden voor de
duurzame beheerinstellingen. Daarna kan een ADMIN beide functies afzonderlijk
wijzigen via **Beheer → Passkeys instellen**. Login inschakelen schakelt
registratie niet in, en andersom. De hieronder beschreven V12-uitrol is historisch;
de V13-beheeroptie is afzonderlijk uitgerold op 28 december 2026.

De broncode- en teststap wijzigt geen live accounts of credentials. De daarna
afzonderlijk goedgekeurde lokale deployment staat onderaan beschreven.
Geen DNS-, CA-, proxy- of Bij-Houden-wijzigingen. Productie gebruikt uitsluitend RP ID `pai01.home` en
origin `https://pai01.home:8443`. De primaire testbeans met poort 18443 bestaan
uitsluitend in de geïsoleerde HTTPS-fixture.

Het proxyvoorbeeld begrenst ook de nieuwe annuleringsroute op 128 KiB. De live
proxy is niet gewijzigd: neem die route mee bij een afzonderlijk goedgekeurde
uitrol voordat de loginvlag live wordt ingeschakeld.

## Normale flow

1. `/login` behoudt het bestaande HTML-wachtwoordformulier, ook zonder JavaScript.
   Bij ingeschakelde login op de vaste HTTPS-origin verschijnt daarnaast
   **Aanmelden met passkey**. De browser start nooit automatisch een prompt.
2. De expliciete keuze vraagt met CSRF eenmalige options op via
   `POST /webauthn/authenticate/options`. Er wordt geen gebruikersnaam gevraagd,
   account opgezocht of accountlijst teruggestuurd. `allowCredentials` is leeg,
   UV is **required**, de library genereert een willekeurige 32-byte challenge.
3. `navigator.credentials.get` gebruikt een bestaande resident credential.
   `POST /login/webauthn` levert de assertion aan dezelfde browser-securitychain.
4. Pending state wordt atomair verbruikt **vóór** parsing en verificatie.
   De gecontroleerde credential-ID en de verplichte 32-byte user handle moeten
   bij dezelfde duurzame binding horen. Alleen een actieve credential van een
   bestaand, actief USER-/ADMIN-account mag aanmelden.
5. De gevestigde Spring Security/WebAuthn4J-operations verifiëren de assertion.
   Verificatie, huidige accountstatus/rollen/revisie en metadata-update delen de
   bestaande lifecycletransactie. De adapter slaat geen credential opnieuw op:
   alleen de begrensde usage-update met verwachte versie is toegestaan.
6. Pas na succesvolle commit ontstaat een `StoredUserDetails`-principal met de
   actuele account-ID, revisie en bestaande rol-authorities. Het wachtwoord is
   gewist; er worden geen rollen uit authenticatorgegevens afgeleid.
7. De authenticatiefilter deelt exact de `SessionAuthenticationStrategy` en
   `SecurityContextRepository` van de wachtwoordchain. Daarmee gelden dezelfde
   sessie-ID-wissel, CSRF-tokenverversing en duurzame security-contextopslag.
   De bestaande rootcookie, timeout, rolafhankelijke landing, GET-returnpolicy,
   HTMX-sessieverval en gedeelde POST-logout blijven gelden.

USER-only landt op het dashboard; ADMIN-only op beheer, niet op het dashboard.
Een gecombineerd account krijgt de toegestane `next`-bestemming of het dashboard.
SENSOR-only krijgt geen browsertoegang. De stateless Basic/JSON-/SENSOR-chain
accepteert nog steeds geen browsercookie of assertion als authenticatiemiddel.

## Ceremonies, fouten en privacy

- Server-TTL **120 seconden**, één anonieme login per sessie. Registratie en
  login delen **één proceslimiet van 256** pending ceremonies, ook bij nieuwe
  anonieme sessies. Geen afzonderlijke capaciteit van 256 per flow.
- Sessiebinding is een server-side willekeurige sleutel; doel, RP/origin en
  options worden niet uit de voltooiingsbody overgenomen. Accountselectie
  ontbreekt bewust bij discoverable login. Een nieuwe optionsaanvraag vervangt
  de vorige login. Een reeds verbruikte of verlopen challenge werkt niet opnieuw.
- Wachtwoordlogin, passkeylogin, annulering en sessievernietiging wissen oude
  loginstate. Passkeylogin creëert geen bewijs voor registratie/beheer:
  daarvoor blijft afzonderlijke recente wachtwoordbevestiging nodig.
- `POST /webauthn/authenticate/cancel` wist pending loginstate. Browserannulering,
  timeout en ontbrekende ondersteuning laten het wachtwoordformulier bruikbaar.
  Een onzekere voltooiingsresponse verwijst naar opnieuw openen van `/login`,
  zodat een eventueel al aangemaakte sessie zichtbaar wordt; geen automatische
  herhaling van een assertion.
- Alle login-POSTs houden CSRF, vaste origincontrole, HTTPS en JSON-bodybegrenzing
  vóór conversie. De geïsoleerde codec behoudt maximaal 128 KiB body, nesting 16,
  credential-ID 1023 bytes, clientDataJSON/signature elk 8 KiB, user handle exact
  32 bytes en authenticatorData maximaal 32 KiB.
- Onbekende, ingetrokken of ongeschikte accountbindingen krijgen dezelfde
  algemene aanmeldfout. Opslag-/transactiefouten leveren geen nieuwe sessie op.
  Er worden geen library-exceptiondetails, assertions, accountlookupresultaten
  of wachtwoorden naar de browser of logs geschreven.

## Librarymetadata en counters

De applicatie voegt **geen eigen counter- of signaturebeleid** toe. Zij gebruikt
de normale assertionvalidatie van de vastgelegde libraryversies. Een counter
bewijst geen apparaatidentiteit of algemene detectie van gekloonde/synchrone keys.

Spring Security 7.2.1 levert de nieuwe counter en kopieert de eerdere backupflags
naar zijn bijgewerkte record. Daarom decodeert de adapter **pas na succesvolle
verificatie van exact dezelfde bytes** de UV-/backupstate met de WebAuthn4J-parser.
De verificatie wordt niet vervangen of versoepeld. De nieuwe counter, UV,
backupstate en server-owned `lastUsedAt` worden onder dezelfde lifecyclelock
opgeslagen. Backup-eligibility en de onveranderlijke credentialbinding blijven
behouden; er is geen blinde upsert of heractivering na intrekking.

Een gewone wachtwoordreset behoudt passkeys en verhoogt de sessierevisie.
Credentialintrekking verhoogt die revisie eveneens. De bestaande
`BrowserSessionFilter` controleert actuele status, rollen en revisie op iedere
vervolgrequest, ongeacht de gebruikte inlogmethode.

## Verificatie

**Volledige lokale `clean verify` geslaagd**: **215 unit-/architectuur-/policytests
en 151 integratie-/browsertests**, nul failures/errors/skips. Totale Maven-tijd
10m20s op deze host. Dit omvat de uiteindelijke backupmetadata-fixture en
JavaScript-netwerktimeoutafhandeling zonder afhankelijkheid van `AbortSignal.timeout`.

Eerste gerichte run geslaagd:

- **215 unit-/architectuur-/policytests**, nul failures/errors/skips.
- **5 HTTPS-browsertests** op de gedeelde `PasskeyRegistrationIT`-fixture.
  Inclusief toegestane registratie, passkeylogin voor USER, ADMIN en beide
  rollen, rolgetoetste returnbestemming, rootcookie/sessie-ID, logout, login na
  gewone wachtwoordreset, annulering en wachtwoordfallback zonder JavaScript.
- Log: `/tmp/opencode/home-monitor-115-browser.log`.

Daarna toegevoegd: normale backup-stateovergang op een disposable
backup-eligible authenticator, zonder response-overrides of privésleutelexport.
De eerste volledige lokale `clean verify` vond één fout in die nieuwe fixture:
de DevTools-credential-ID was als Base64url in plaats van standaard Base64
doorgegeven. De overige **150 integratietests** en alle **215 unit-/policytests**
waren groen. De fixture is gecorrigeerd; de gerichte herhaling is geslaagd,
inclusief normale backup-stateovergang en opnieuw aanmelden na wachtwoordreset
voor de drie rolcombinaties. Log:
`/tmp/opencode/home-monitor-115-backup-state.log`.
De daaropvolgende volledige herhaling is geslaagd; gerichte herhalingen zijn
niet bij de 366 unieke tests opgeteld.

Verificatieomvang:

- Unit-/policytests voor discoverable options, gedeelde capaciteit,
  verbruik-vóór-parsing, accountbinding, mislukte opslag en principal-/sessieadapter.
- Toegestane HTTPS-browserflows met disposable MariaDB/accounts en normale
  virtuele authenticators: USER, ADMIN, beide rollen, veilige returnbestemming,
  sessie-ID-/CSRF-wissel, metadata, hergebruik na gewone wachtwoordreset,
  annulering en wachtwoordfallback zonder JavaScript.
- Bestaande HTTP-/sessie-/rolregressies en een volledige lokale `clean verify`,
  met concrete failures en omgevingsvoorwaarden gerapporteerd.

Lokaal gebruikt, met een **eigen** Podman API-helper in een afzonderlijke terminal:

```bash
podman system service --time=0 unix:/tmp/opencode/home-monitor-115-podman.sock
```

In de checkout:

```bash
mkdir -p /tmp/opencode/home-monitor-115-tests
JAVA_TOOL_OPTIONS='-Xmx384m -Djava.io.tmpdir=/tmp/opencode/home-monitor-115-tests' \
MAVEN_OPTS=-Xmx512m \
DOCKER_HOST=unix:///tmp/opencode/home-monitor-115-podman.sock \
TESTCONTAINERS_RYUK_DISABLED=true \
mvn -B -ntp clean verify
```

Dit is een ongefilterde suite, zonder overgeslagen tests, met uitsluitend
omgevingsinstellingen voor heap, tijdelijke bestanden en rootless Podman.
`TEST_DATABASE_URL` en `TEST_MIGRATION_DATABASE_URL` zijn niet ingesteld:
er worden uitsluitend disposable databases gebruikt. Chromium en de
TLS/NSS-tooling moeten vooraf aanwezig zijn, zoals in de bestaande CI-workflow.
Stop na afloop alleen de eigen helper met Ctrl+C; verwijder geen andere containers.
De eerste run staat in `/tmp/opencode/home-monitor-115-clean-verify.log`;
de uiteindelijke volledige herhaling in
`/tmp/opencode/home-monitor-115-clean-verify-final.log`.
Na deze run zijn geen Testcontainers-containers of disposable TLS-sleutels/
keystore achtergebleven; uitsluitend de eigen tijdelijke Podman API-helper is
gestopt. Andere containers en gebruikersbestanden zijn ongemoeid gelaten.

## Afzonderlijk goedgekeurde lokale deployment

Op **26 december 2026** heeft de eigenaar expliciet opdracht gegeven voor
commit/push/PR en deployment naar `home-monitor-dev`. De uitrol van codecommit
**`6b9e962103cca498a2883b280ebf4baf3b82f34b`**, image
`localhost/home-monitor:passkey115-6b9e962103cc`, is geslaagd. PR #130 is niet
automatisch gemergd. De lokale volledige suite en de hosted build-/dependencychecks
voor die codecommit zijn groen.

- De runtimebasis is dezelfde als het vorige image; alleen de applicatie-JAR
  is vervangen. Gebruiker/keep-id, hostnetwerk, mounts, environment, limieten en
  alle **12 bestaande HTTPS/proxy/cookie-instellingen** zijn behouden.
- Vooraf is een versleutelde databasebackup geïsoleerd teruggezet. De nieuwe
  binary past daar V11→**V12** toe zonder bestaande applicatietabellen of gegevens
  te wijzigen; Flyway registreert de nieuwe migratie. Ook de concrete vorige
  binary start op die V12-restore zonder schema-downgrade of wijziging van
  bestaande gegevens.
- Na een bevestigde graceful drain is van de gestopte bron een nieuwe coherente
  backup gemaakt, geïsoleerd hersteld en exact vergeleken. **152963 bestaande
  meetrijen**, account-/rol-/grant-/reserveringsgegevens en het berekenings-
  checkpoint zijn na live startup opnieuw vergeleken en behouden.
- **8 nieuwe normale sensormetingen** na omschakeling ontvangen. Geen
  testcredential, nieuwe MQTT-identiteit of kunstmatige meting op live aangemaakt.
- Normale HTTPS-wachtwoordlogin met bestaand ADMIN-account, sessie-ID-wissel,
  Secure/HttpOnly/SameSite=Lax/host-only rootcookie, read-only beheerschermen en
  POST-logout slagen. Ook Basic-GETs op HTTP/8180 en HTTPS/8443 en de MQTT-listener
  werken. TLS is met de bestaande, op fingerprint gecontroleerde publieke CA
  gevalideerd; browsertrust bestond alleen in een tijdelijk NSS-profiel.
- Beide Bij-Houden-processen en de Home Monitor-proxy zijn ongewijzigd actief;
  geen actie op die diensten, configuratie-/certificaatwijziging of CA-keytoegang.
- **Registratie en passkeylogin blijven uitgeschakeld.** De nieuwe passkeytabellen
  zijn leeg. Er is geen live passkey geregistreerd of gebruikt.

De vorige Home Monitor-container, versleutelde backups en beschermde herstelsleutel
zijn behouden. Het private deploymentrecord staat onder
`~/.local/state/home-monitor/backups/deployment-passkey115-*.json`.
De tijdelijke restorecontainers inclusief anonieme datavolume, losse tijdelijke
credentialbestanden en browsertrust zijn verwijderd. Gebruikersbestanden zijn
niet gewijzigd.

Artifactrollback laat V12 staan en vereist stoppen van de nieuwe app en
gecontroleerd herstarten van de bewaarde vorige container; **geen** Flyway-repair,
schema-downgrade of restore over live data. De restoreproef geeft geen reboot-,
stroomuitval- of off-host disaster-recoverybewijs. Reële passkeyprovideracceptatie,
activering en de kleine proxyroute-aanvulling blijven afzonderlijke vervolgstappen.

Geen cryptografische bypass-/aanvalscode of gevoelige traces. Negatieve
account-/credentialscenario's blijven policy-only. Echte hardware, gesynchroniseerde
credentialproviders, OS-/mobielcombinaties en live activering vereisen nog
afzonderlijke acceptatie en goedgekeurde uitrol.

Librarygedrag is gecontroleerd tegen de versiegebonden
[Spring-operations](https://github.com/spring-projects/spring-security/blob/7.2.1/webauthn/src/main/java/org/springframework/security/web/webauthn/management/Webauthn4JRelyingPartyOperations.java)
en [WebAuthn4J-manager](https://github.com/webauthn4j/webauthn4j/blob/0.31.11.RELEASE/webauthn4j-core/src/main/java/com/webauthn4j/WebAuthnManager.java).
De Context7-documentatie gaf geen gegarandeerde 7.2.1-match; daarom is voor deze
adapter tevens de gepubliceerde, vastgelegde broncode gebruikt.
