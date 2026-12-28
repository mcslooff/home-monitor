# Passkeys: acceptatie, regressies en private uitrol (#122)

## Status en bewijskwaliteit

Dit is het afsluitende bewijs-/bedieningsdocument voor [#112][parent].
Registratie, wachtwoord- en passkeylogin, eigen beheer, gecontroleerd herstel
en de onafhankelijke beheerinstellingen zijn geïmplementeerd. Wachtwoordlogin
blijft bestaan; Basic/JSON-/SENSOR en MQTT gebruiken geen passkeys.

Op **28 december 2026** bevestigt de eigenaar dat de functionaliteit werkt in
**Chrome op Windows met Windows Hello** en **Chrome op Android**. Dit is
eigenaarsacceptatie op echte clients, niet een door de agent uitgevoerde
apparaatproef. Exacte OS-/Chromeversies, het Androidmodel en de Androidprovider
zijn niet aangeleverd. De matrix hieronder claimt daarom geen algemene
compatibiliteit van alle versies, apparaten of providers.
De bevestiging betreft de bestaande private devbaseline
`localhost/home-monitor:settings136-771bed173302`, broncode
`771bed173302cf9289a4c6925c3b740cd2418dd8`; de aanvullende #122-feedback is
later afzonderlijk uitgerold, maar niet door de agent op die fysieke clients herhaald.

Deze stap verbetert alleen browserfeedback en regressiedekking. Geen nieuwe
cryptografische verifier, algoritmenkeuze, origin, RP ID, migratie of
automatische live activering. #122 autoriseert **geen** deployment, DNS-/CA-/
truststorewijziging of echte account-/credentialmutatie. Het plan hieronder
vereist een afzonderlijk uitvoeringsbesluit.

De documenten bij #113/#114/#119/#120/#115/#121/#136 bevatten ook historische
stap- en uitrolresultaten. “Uitgeschakeld” in zo'n uitrolverslag beschrijft die
uitrol, niet de latere keuze van de eigenaar in **Beheer → Passkeys instellen**.
Sinds V13 zijn de duurzame beheerkeuzes leidend; opstartflags initialiseren
alleen een ontbrekende rij en mogen opgeslagen keuzes niet overschrijven.

## Werkelijke clientmatrix

| Client / provider | Bewijs | Grenzen |
| --- | --- | --- |
| Windows / Chrome / Windows Hello | Door eigenaar als werkend gevalideerd op 28-12-2026 | Geen claim over Google Wachtwoordmanager op Windows, andere browsers of synchronisatie van de Hello-passkey |
| Android / Chrome | Door eigenaar als werkend gevalideerd op 28-12-2026 | Androidversie/model/provider onbekend; geen claim voor andere Androidbrowsers of alle OEM-toestellen |
| Desktop/mobiel met niet-vertrouwd certificaat | Eerdere Androidpoging gaf direct de algemene melding “geannuleerd of verlopen” nadat de TLS-waarschuwing was genegeerd | **Geen geldig acceptatiepad**. Eerst werkelijke CA-/browsertrust herstellen; waarschuwingen negeren is geen passkeyondersteuning |
| Geïsoleerde Chromium / virtuele authenticators | Herhaalbare disposable TLS-/MariaDB-browserfixture | Geen fysieke biometrie, werkelijk apparaat, providersynchronisatie of clienttrustdistributie bewezen |
| Safari/iOS, macOS, Firefox, Linux, fysieke beveiligingssleutels | Niet werkelijk geaccepteerd | Niet als ondersteund/gevalideerd presenteren |
| Synchronisatie en cross-device/QR-login | Niet afzonderlijk beproefd | Beschikbaarheid hangt af van provider en apparaten; Windows Hello is geen bewijs van synchronisatie naar Android |

Een gesynchroniseerde passkey is één credential die op meerdere apparaten
bruikbaar kan zijn; de server telt geen fysieke apparaten. Maximaal **tien
actieve credentials per account**. Een ingetrokken credential telt niet meer
mee, maar ID/handletombstones blijven bewaard. Geen bestaande werkende
credential verwijderen om een onzekere registratie te “repareren”.

Voor een toekomstige clientacceptatie: noteer datum, bron-/artifactversie,
OS/browser/provider, gebruikte origin, CA-fingerprint en de uitkomsten van
registratie, passkeylogin, wachtwoordfallback en annuleren. Bewaar geen
credentialmateriaal, biometrie/PIN, authenticatortraces of gevoelige screenshots.

## Netwerk, RP, HTTPS en CA

- RP ID exact **`pai01.home`**; productieorigin exact
  **`https://pai01.home:8443`**. Gebruik niet het IP-adres, HTTP, een andere poort
  of de Bij-Houden-site op 443 als passkeyorigin.
- Host `192.168.1.92`: ongewijzigde private HTTPS-proxy op 8443, bestaande
  HTTP/Basic-/SENSOR-ingress op 8180 en MQTT op 1883 binnen de geaccepteerde
  trusted-LAN-grens. Geen WAN-openstelling, forwarding, cloudtunnel of nieuwe
  publieke listeners. Moquette blijft ongewijzigd; geen claim van volledige
  topicisolatie of geschiktheid voor publieke blootstelling.
- Alleen de vaste proxy-peer wordt vertrouwd voor forwarded headers. Cookie:
  Secure, HttpOnly, SameSite=Lax, host-only, pad `/`. Poorten scheiden geen
  cookies; Bij-Houden en Home Monitor houden verschillende cookienamen.
- De fixture gebruikt alleen loopback **18443**, disposable data en eigen
  tijdelijke NSS-trust. Die poort/CA komen niet in de productieallowlist.
- Distribueer alleen de **publieke** `Bijhouden pai01.home Local CA` langs een
  gecontroleerd kanaal. Verwachte SHA-256:
  `2A:FF:89:3C:D5:CE:1F:99:C7:E7:9C:22:67:CD:BD:A1:F5:E4:76:A6:C7:46:7C:3E:5F:89:98:2C:B4:42:59:FA`.
  Controleer per daadwerkelijk gebruikte browser/provider dat de exacte
  HTTPS-origin zonder waarschuwing opent. Een user-CA hoeft niet door iedere
  Androidapp/provider vertrouwd te worden.
- CA-/trustwijzigingen vragen apart akkoord. Geen private CA-/leafsleutel
  distribueren of lezen voor een rooktest. Geen TLS-bypass, browser-securityflags
  of uitgeschakelde verificatie gebruiken als bewijs.
- Het bestaande onderhoudsdoel is een leaf van 90 dagen en vernieuwing uiterlijk
  30 dagen vóór afloop; verifieer SAN, keten, geldigheid en gebruikte clients.
  Vernieuwen onder dezelfde vertrouwde CA/naam vereist geen herregistratie.
  CA-rotatie vraagt afzonderlijke distributie, acceptatie en gerichte verwijdering
  van de oude trustanchor. Het bestaande besluit om de CA-key op de Pi te houden
  blijft gelden; geen off-host-DR-claim.

Zie [private HTTPS](private-https.md) en het
[RP-/accountcontract](passkey-contract.md).

## Feedback, grenzen en diagnose

| Situatie | Verwacht gedrag |
| --- | --- |
| Geen JavaScript of WebAuthn | Uitleg en werkend wachtwoordformulier; native eigen beheer blijft mogelijk |
| Bewust annuleren | Pending verzoek beëindigen; geen credentialmutatie, geen automatische herhaling |
| Browser geeft `NotAllowedError` | Niet beweren dat de gebruiker annuleerde: de browser kan ook weigeren of laten verlopen. Verwijs naar vertrouwde HTTPS en beschikbare passkeyprovider |
| `SecurityError` / `NotSupportedError` | Browser/authenticator/HTTPS controleren; geen protocolvereisten versoepelen |
| Geen netwerkantwoord vóór voltooiing | Duidelijke verbindings-/timeoutmelding en wachtwoordfallback; HTTP-requestgrens 15 seconden |
| Ceremony afgebroken/verlopen | Nieuw bewust verzoek nodig; server-TTL blijft 120 seconden |
| Antwoord verloren tijdens opslaan/aanmelden | Uitkomst onzeker. Eerst overzicht of bestaande sessie controleren; niet automatisch opnieuw registreren/aanmelden |
| Opslag-/transactiefout | Geen bevestigde login of gedeeltelijke herstelclaim; alleen veilige algemene feedback |

Een `NotAllowedError` maakt de precieze browseroorzaak niet kenbaar: de UI mag
certificaatproblemen, providerweigering en annulering niet als bewezen oorzaak
uitroepen. De browserstatus bevat geen ruwe exceptiontekst. Bij diagnose alleen
veilige foutcategorieën, tijdstip, browser/provider en de getoonde status vragen.
Containerlogs zonder request-accesslogging bewijzen niet of een Androidklik de
optionsroute bereikte. Geen assertions, keys, wachtwoorden of credential-ID's
naar logs, issues of browserconsole kopiëren.

### Expliciete databasevoorwaarde

De werkelijke devacceptatie vond aanvullende ontbrekende runtimegrants:
`UPDATE` op `passkey_credential` blokkeerde het vastleggen van gebruik en daarmee
passkeylogin; `UPDATE` op `http_user` blokkeerde een accountbeheeractie. De eigenaar
heeft deze tabelrechten toegevoegd; daarna waren opgeslagen passkeys succesvol
gebruikt. Een groene test met een ruim geprivilegieerde disposable database
bewijst dus **niet** de privileges van een specifieke runtime-installatie.

Controleer vooraf via de runtimeverbinding read-only `CURRENT_USER()` en
`SHOW GRANTS`, zonder authenticatiemateriaal te publiceren:

| Operatie | Benodigde bestaande rechten |
| --- | --- |
| Migraties / bootstrap | De goedgekeurde Flyway-/database-DDL-rechten; SELECT/INSERT en bestaande lifecyclelocktoegang |
| Registratie | SELECT/INSERT op `passkey_user` en `passkey_credential` |
| Passkeylogin, hernoemen/intrekken/herstel | SELECT en UPDATE op `passkey_credential`; gebruiksmetadata-updates moeten echt kunnen committen |
| Wachtwoord-/rollen-/statusbeheer, intrekking en volledig herstel | Bestaande rechten op `http_user`, inclusief UPDATE voor wachtwoord/status/sessierevisie; rollenstore volgens bestaand beheercontract |
| Beschikbaarheid instellen | SELECT/INSERT/UPDATE op `passkey_feature_control` |

Geen `UPDATE ON homemonitor.*`, `GRANT OPTION`, automatische privilegeverruiming
bij startup of handmatige account-/hashaanpassing. Ontbrekende beperkte rechten
door een afzonderlijk bevoegde DBA laten beoordelen/toekennen; zie de
[V13-grantvoorwaarde](passkey-settings.md#uitrol-en-herstelgrenzen).

## Herhaalbare regressies en bewijsmatrix

Alle onderstaande checks gebruiken disposable data, functionele/policytests en
gevestigde libraryverificatie. Geen eigen cryptoanalyse, signature-/protocolbypass,
wildcardsubscriptions, cross-devicepublicaties of ongeautoriseerde retained writes.

| Acceptatiepunt | Concrete bestaande of aangevulde tests |
| --- | --- |
| Normale registratie en beide loginmethoden | `PasskeyRegistrationIT`: twee resident credentials, USER/ADMIN/beide rollen, gewone wachtwoordreset met daarna passkeylogin, shared cookie/CSRF/sessie-ID en logout |
| Eigen hernoemen/intrekken, herstel | `PasskeyRegistrationIT`, `PasskeyStoreIT`, `HttpUserSecurityIT`, `CredentialRecoveryServiceTest`: eigen beheer met/zonder JS, tombstones, atomiciteit/rollback, behoud rollen/status, volledige recovery versus gewone reset |
| TTL, eenmaligheid, binding, RP/origin/UV | `PasskeyCeremonyStoreTest`, `PasskeyLoginPolicyTest`, `PasskeyFeatureCeremonyTest`, `PasskeyRegistrationLibraryTest`, `PasskeyWebPolicyTest`, `PasskeyStorageServiceTest` |
| Huidige account-/sessiestatus en veilige browsergrenzen | `HttpUserSecurityIT`, `PasskeyManagementPolicyTest`, `PasskeyControllerPolicyTest`, `PasskeyLoginFilterTest`, `AdminBrowserIT`: CSRF, rol/lock/delete/revisies, zelf-/laatste-ADMIN-regel, veilige GET-return, gedeelde logout, CSP/no-store, Basic-/SENSOR-scheiding |
| Provider-/netwerkfout en ontbrekende ondersteuning | Vier aanvullende `PasskeyRegistrationIT`-cases: UI-only browserweigering voor create/get, afgebroken optionsrequest, onzekere opslagresponse met normale virtuele authenticator en ontbrekende WebAuthn-capability |
| Geen JS / annuleren / opslaguitval | Bestaande browserfallback-/annuleringscases plus policy-/transactietests; geen bevestigde successtatus na opslagfout |
| Duurzame beschikbaarheid / herstart | `PasskeyFeatureServiceTest`, `PasskeyFeatureControllerTest`, `PasskeyStoreIT`, `HttpUserSecurityIT` en de HTTPS-beheerfixture |
| MQTT-/meetregressies | Bestaande volledige suite; uitsluitend toegestane brokeroperaties en policy-only checks binnen de afgesproken grenzen |

De UI-only foutfixtures geven nooit geconstrueerde signatures of gewijzigde
protocolresponses aan de server. Zij simuleren een browserweigering of een
netwerk-/serverresponse voor de interface. De normale library-interoperabiliteit
wordt afzonderlijk door virtuele authenticators getoetst, zonder private-keyexport.
Een gemockte 503 bewijst UI-feedback, niet een werkelijke productie-DB-outage.

### Versies en uitvoeringsrecord

Baseline voor deze stap: main `9a27b5e` (merge van #137), productie-/testcode
`771bed173302cf9289a4c6925c3b740cd2418dd8`, met de nog niet in main opgenomen
uitroldocumentatie `f721c61` overgenomen op de #122-branch.

Vastgelegde stack: Java 21, Boot 4.2.1 / Spring Security 7.2.1,
WebAuthn4J 0.31.11.RELEASE, MariaDB 11.8 en Playwright 1.66.1. Geen versie-upgrade
in #122. De eerdere volledige baseline heeft **408 tests groen** (248 unit/policy,
160 integratie/browser); hosted codebuilds/dependencyreview voor #137 waren groen.
Dat is geen nieuwe CI-run van #122.

Voor nieuwe lokale verificatie, met de bestaande rootless-Podman-socket en zonder
`TEST_DATABASE_URL` / `TEST_MIGRATION_DATABASE_URL` naar een externe database:

```sh
DOCKER_HOST=unix:///run/user/1000/podman/podman.sock \
TESTCONTAINERS_RYUK_DISABLED=true MAVEN_OPTS=-Xmx512m \
mvn -B -ntp clean verify
```

De CI installeert de gepinde Chromium-binary en de bestaande OpenSSL/NSS-tooling.
Geen browser-/TLS-checks overslaan als tooling ontbreekt. Maven/Checkstyle,
JS-regressies en JaCoCo/LCOV blijven ongewijzigde gates.
**Afsluitende ongefilterde `clean verify` geslaagd op 28-12-2026: 248 unit-/
policytests + 164 integratie-/browsertests = 412 tests**, zonder failures, errors
of skips, in **11:46**. Checkstyle, de bestaande JS-checks, JaCoCo en LCOV slagen.
Ook de zes Python CI-contracttests en de gecontroleerde lokale documentlinks
slagen.

De gerichte run had 14 groene policytests en alle 11 groene HTTPS-browsercases.
Daarna weigerde de coveragegate oude captures uit een eerdere build die niet
meer bij de gewijzigde JS-bronnen pasten. De volledige schone run hierboven
lost dat op zonder controles over te slaan of gates te versoepelen. Logs:
`/tmp/opencode/122-focused-verify.log` en `/tmp/opencode/122-clean-verify.log`.
Deze tijdelijke lokale logs zijn na de latere hostherstart verdwenen; het
gepubliceerde CI-rapport en het beschermde deploymentrecord blijven bewaard.

Geteste werkboom op `feature/122-passkey-acceptance-runbook`, tegen main `9a27b5e`;
na verificatie ongewijzigd vastgelegd als codecommit
`81e4786fce16be8febbb93dec5e766f65750adbf`:

- SHA-256 van `git diff --binary 9a27b5e -- src/main src/test pom.xml`:
  `0a5932cd7bf0cfb126cb85b2920a9611c3f9a91acb9c3750bc59452ffd8fd65c`.
- Geteste `target/bme680-0.0.1-SNAPSHOT.jar`, SHA-256:
  `a6388214eeb66575dae51cf3d2d95e11ff6b93e9ed74a6207f5d5830fdef78d0`.

De eigenaar heeft daarna commit, push, PR en lokale deployment afzonderlijk
goedgekeurd. [PR #138][pr] is aangemaakt met `Closes #122`; geen automatische merge.
De eigenaar heeft PR #138 daarna gemergd.
De 412 lokale tests zijn geen vervanging van hosted CI/review. Een nieuwe
fysieke Windows-/Androidceremonie is niet door de agent uitgevoerd.
Beide hosted builds en dependencyreview op codecommit `81e4786` zijn groen.
De afzonderlijke coverageworkflow heeft het [CI-rapport][coverage] gepubliceerd:
gecombineerde JVM-linecoverage **93,2%**, branchcoverage **79,6%**.
Uitvoerbare-JAR-subprocessen zijn daarin niet geïnstrumenteerd; er is geen
nieuwe coverage-minimumdrempel toegevoegd.

## Afzonderlijk goed te keuren private uitrol-/smokeplan

**Dit is een plan, geen uitvoeringsopdracht.** Goedkeuring moet target, exacte
bron/artifactversie, onderhoudsvenster, bestaande testaccount/passkey en toegestane
rooktestmutaties benoemen. Nieuwe echte credentials, intrekken/herstel, toggles,
DNS-/CA-/trustwijzigingen en publieke blootstelling zijn geen impliciet onderdeel.

1. **Vooraf vastleggen:** huidig container-/image-ID, JAR-checksum, runtimeconfig,
   V13/Flyway-bestanden, effectieve DBA-grants, beide duurzame beschikbaarheidskeuzes
   en configuratierevisie. Bewaar bestaande enabled-keuzes; zet ze niet stil terug
   naar de historische deploydefaults. Noteer andere service-PID's/starttijden.
2. **Toegang en clienttrust:** exact `https://pai01.home:8443`, geldige vertrouwde
   certificaatketen en ongewijzigde proxy-/cookiegrenzen. Bevestig de gekozen echte
   Windows-/Androidclients zonder waarschuwing. Wachtwoordfallback blijft nodig.
3. **Backup/proef:** coherent versleuteld volledig databasearchief plus beschermde
   sleutel/configuratie. Isoleer een restore zonder live ingress/externe writers;
   MQTT-consumer/producer en KNMI uit op die kopie. Neem V12-credentials/tombstones
   én V13-featurecontrol/revisie mee. Start kandidaat en concrete vorige binary
   op de geïsoleerde kopie; vergelijk bestaande data en migratiechecksums. Gebruik
   geen gekopieerde echte credentials voor automatische registratie-/recoverytests.
4. **Omschakeling:** graceful stoppen/drain van de oude app, coherente backup na
   stoppen, geïsoleerde restorevergelijking, vorige container bewaren en één nieuwe
   writer starten met identieke runtimeconfig. #122 voegt geen schemawijziging toe;
   geen Flyway-repair of stilzwijgende privilege-/configcorrectie.
5. **Toegestane smoke:** bestaande wachtwoordlogin/logout, expliciete passkeylogin
   met door de eigenaar gekozen bestaande credential, veilige landing en
   sessie-ID-/cookie/CSRF; read-only eigen beheer en ADMIN-instellingen. Geen
   automatische registratie, intrekking, herstel of rol-/flagwijziging.
   Een geslaagde passkeylogin wijzigt normaal gebruikstijd/versie en
   librarymetadata; verwacht daarvoor niet ten onrechte byte-identieke usage.
6. **Behoud/ingestie:** oorspronkelijke account-/credentialbindingen, tombstones,
   rollen, revisies en historische meetrijen blijven intact. Observeer normale
   sensormetingen zonder kunstmatige MQTT-publicaties. Scheid normale KNMI-
   voortgang/toevoeging van historische databewaring; verklaar verschillen per
   tabel/veld in plaats van ze te negeren of live data terug te zetten.
7. **Stopcriteria:** startup-/Flyway-/privilegefout, ontbrekende gebruikscommit,
   onverwachte identity-/historiewijziging, kapotte wachtwoordfallback of ongeldige
   TLS/origin. Bij onzekere uitkomst eerst toestand vaststellen; geen automatische
   retries of succesclaim. Voor compatibele artifactrollback eerst de nieuwe
   writer stoppen; bewaarde vorige V13-binary gebruiken, schema/credentials/
   intrekkingen/revisies behouden. Geen twee identity-/measurementwriters.
8. **Afronden:** noteer artefact, beide loginresultaten, behoud/nieuwe normale
   ingestie, werkelijke clientmatrix en hiaten. Verwijder alleen eigen tijdelijke
   restore-/trust-/credentialresources; behoud vorige container, versleutelde
   backups en herstelbare sleutel. CI/review/merge zijn afzonderlijke stappen.

De huidige eerdere uitrol is [#136 / V13](passkey-settings.md). Een oudere
V12-binary is niet automatisch het juiste rollbackdoel: die kent de duurzame
schakelaars niet. Een artifactrollback herstelt geen verloren data of fout
teruggezette intrekkingen.

### Afzonderlijk goedgekeurde #122-uitrol — 28 december 2026

De eigenaar heeft het bovenstaande plan voor de lokale uitrol afzonderlijk
goedgekeurd. `home-monitor-dev` draait
**`localhost/home-monitor:accept122-81e4786fce16`**, exact codecommit
**`81e4786fce16be8febbb93dec5e766f65750adbf`**, met de hierboven vastgelegde
geteste JAR-checksum. Geen automatische merge.

- Alle **dertien migratiebestanden zijn ongewijzigd**; schema blijft V13. Geen
  nieuwe migratie, schema-/grantcorrectie of Flyway-repair.
- Vooraf zijn de benodigde tabel-UPDATE-grants read-only bevestigd.
  Een versleutelde backup is netwerkgeïsoleerd hersteld. Zowel de kandidaat als
  de concrete vorige V13-binary starten daarop zonder tabelinhoud te veranderen.
- Na graceful stop/drain (`drained=true pending=0`) is een tweede coherente
  backup gemaakt, geïsoleerd hersteld en exact vergeleken vóór de kandidaatstart.
- **167313 bestaande meetrijen**, accounts, rollen, MQTT-/weatherhistorie,
  reserveringen, checkpoints, Flyway-history en de volledige credentialstaat
  zijn bij omschakeling inhoudelijk behouden. De snapshot bevat twee
  passkeyhandletabellerijen en drie credentialrijen; geen rij opnieuw gebonden,
  aangemaakt, ingetrokken of hersteld door de deployment.
- **Registratie en passkeylogin blijven ingeschakeld**, beide `true`,
  configuratierevisie `1`. De uitrol overschrijft de eigenaarskeuzes niet met
  historische disabled-defaults.
- Runtimebasis, effectieve environment, gebruiker/keep-id, netwerk, mounts,
  limieten en cookie-/proxyconfiguratie zijn behouden. Bij-Houden en de
  Home Monitor-proxy zijn tijdens de uitrol niet herstart of gewijzigd.
- Beide hosted codebuilds en dependencyreview zijn groen. De deployment
  startte op basis van de lokale 412 tests plus de geïsoleerde restoreproef;
  de hosted builds zijn daarna succesvol afgerond.

Vorige container **`home-monitor-dev-before-passkey122-20261228t101029z`** en de
versleutelde backups/herstelsleutel blijven behouden. Het private record staat in
`~/.local/state/home-monitor/backups/deployment-passkey122-20261228T101029Z.json`.
Eindrooktest geslaagd:

- Vertrouwde HTTPS-wachtwoordlogin/logout, sessie-ID-wissel en rootcookie zijn
  met én zonder JavaScript gecontroleerd. De huidige ADMIN-instellingen en het
  eigen overzicht zijn alleen bekeken; wachtwoordbevestiging leverde uitsluitend
  kortlevend sessiebewijs op, dat met logout is verwijderd.
- Anonieme passkey-options met vaste RP ID/vereiste UV en vervolgens annuleren
  slagen. Geen authenticatorprompt, assertion of echte credentialoperatie uitgevoerd;
  dit is geen nieuwe fysieke Windows-/Android-passkeyloginacceptatie.
- Beide gewijzigde JS-assets zijn via vertrouwde HTTPS inhoudelijk vergeleken.
  De HTTPS-uitleg en status ná het registratieformulier zijn in de echte
  browserpagina gecontroleerd. HTTP-/HTTPS-Basic-GETs en de MQTT-listener slagen,
  zonder testpublicaties of credential-/rol-/flagwijzigingen.
- De eerste metingcontrole viel vóór nieuwe normale sensorontvangst. De
  begrensde herhaling ontving **19 normale nieuwe sensormetingen**, zonder
  kunstmatige meetpublicaties. Bestaande historie, credentialstaat en instellingen
  waren tijdens de eindcontrole behouden.
- Bij hervatting na een latere hostherstart waren de tijdelijke `/tmp`-bestanden
  en de geïsoleerde browsertrust al verdwenen. Alleen de op ID/pod gecontroleerde,
  gestopte #122-restorecontainers, hun anonieme datavolume en de eigen pod zijn
  daarna verwijderd. De oude containers van andere uitrollen zijn niet aangeraakt.
- De vorige containerconfiguratie is beschermd vastgelegd vanuit de behouden
  vorige container. Beide versleutelde backups zijn op checksum gecontroleerd en
  de beschermde herstelsleutel is behouden. Dit bewijst geen off-host DR.
- De herstartte live container heeft nog dezelfde kandidaat-ID/revisionlabel en
  exact dezelfde JAR-checksum. Read-only nacontrole: V13, registratie/login beide
  `true` op revisie `1`, drie credentialrijen, vertrouwde HTTPS-loginpagina HTTP 200.
  Dit is een beperkte herstartnacontrole, geen volledige reboot-/clientacceptatie.

## Verlies, restore en toekomstige domeinmigratie

- Gebruik [eigen beheer en gecontroleerd herstel](passkey-management-recovery.md):
  één verloren credential intrekken versus volledige recovery van alle actieve
  credentials en het wachtwoord. Gewone reset behoudt passkeys. Geen automatische
  accountprovisioning of recovery op alleen naam/e-mail.
- Een serverbackup bevat verificatiemateriaal/bindingen, **geen authenticator-
  privésleutel of biometrie**. Backup-/providersynchronisatie is geen serverexport.
  Beveilig zowel archief als sleutel en arrangeer afzonderlijke off-hostbewaring
  volgens het bestaande eigenaarsbeleid; lokale restoreproeven bewijzen geen DR.
- Een oude restore kan ingetrokken toegang herleven. Stop writers, herstel eerst
  geïsoleerd en houd de herstelinstantie afgeschermd. Sinds V13 moet de duurzame
  featurecontrol worden beoordeeld: alleen envflags uitzetten overschrijft een
  eerder opgeslagen enabled-keuze **niet**. Geen verkeer toelaten vóór controle
  van wachtwoorden, rollen, revisies, tombstones en intrekkingen na de backup.
  Bij onbetrouwbare historie: afzonderlijk goedgekeurd volledig credentialherstel
  en herregistratie, niet “even oude credentials proberen”.
- Behoud van RP ID/vertrouwde origin bij een host-/IP-wissel verschilt van een
  domeinmigratie. Een nieuwe RP ID vraagt apart plan, vertrouwde TLS en nieuwe
  registraties met behouden wachtwoordfallback. Oude credentials niet ombinden
  of als bewijs voor het nieuwe domein gebruiken; ook poort-/originwijzigingen
  vereisen expliciete contractreview.

[parent]: https://github.com/mcslooff/home-monitor/issues/112
[pr]: https://github.com/mcslooff/home-monitor/pull/138
[coverage]: https://github.com/mcslooff/home-monitor/pull/138#issuecomment-8146942565
