# Eigen passkeybeheer en gecontroleerd herstel (#121)

Deze stap implementeert het lifecyclebeleid uit [#113](passkey-contract.md).
Wachtwoordlogin blijft bestaan. Er worden geen accounts, rollen, passkeys,
featureflags of live diensten automatisch gewijzigd.
Actuele clientacceptatie en het toekomstige private smokeplan staan bij
[#122](passkey-acceptance.md); de uitrolverslagen hieronder zijn historisch.

## Eigen beheer

1. Meld aan als bestaand actief USER- en/of ADMIN-account op
   `https://pai01.home:8443`. Open **Mijn passkeys**.
2. Gebruik **Wachtwoord voor beheer → Beheer bevestigen**. Deze server-side
   bevestiging vervalt na vijf minuten; normaal verkeer verlengt haar niet.
   Dit formulier werkt ook zonder JavaScript of geschikte authenticator.
3. Bekijk eigen labels, registratietijd en laatste gebruikstijd (UTC).
   Een nooit gebruikte credential wordt expliciet zo aangeduid.
4. **Naam wijzigen…** wijzigt alleen het Home Monitor-label, niet de naam in de
   authenticator, andere credentials of de sessierevisie.
5. **Passkey intrekken…** toont de gevolgen en vereist bewuste bevestiging.
   Intrekking en revisieverhoging worden samen gecommit. Alle oude browsersessies
   vervallen, ook de huidige; die wordt direct afgemeld. Andere actieve passkeys
   blijven bruikbaar. Bevestig na een nieuwe login het wachtwoord opnieuw.

De huidige UI gebruikt voor beheer steeds verse **wachtwoordbevestiging**, ook
als meer dan één passkey bestaat. Dat is een toegestane beperkte invulling van
het contract en garandeert wachtwoordterugval vóór intrekking van de laatste
passkey. Er komt geen nieuwe passkey-reauthenticatieceremonie bij.

GET toont uitsluitend gegevens/een bevestigingsformulier. Mutaties gebruiken
POST, framework-CSRF, vaste HTTPS-origincontrole en bij label/intrekking een
eenmalige, sessie-/actie-/credentialgebonden formuliernonce. Eigenaarschap,
actief webaccount, actuele revisie en recente bevestiging worden door de
bestaande opslag-use-case opnieuw binnen de lifecycletransactie gecontroleerd.
Een credential-ID uit het URL-pad kiest nooit een ander account.

Beheer en herstel blijven op de vaste vertrouwde HTTPS-origin beschikbaar als
nieuwe registratie of passkeylogin is uitgeschakeld. Zij schakelen die functies
**niet** in. Registratie blijft JavaScript en een geschikte authenticator
vereisen; de bestaande registratie-/loginvlaggen blijven leidend.

## Verlies en vervanging

- **Eén apparaat kwijt:** gebruik wachtwoordlogin of een andere actieve passkey,
  bevestig vervolgens het wachtwoord en trek de verloren credential in.
  Een gesynchroniseerde passkey kan op meerdere apparaten beschikbaar zijn:
  intrekking in Home Monitor betreft die credential, niet één fysieke kopie.
- **Alle passkeyapparaten kwijt, wachtwoord bekend:** gebruik hetzelfde beheerpad.
  Trek de verloren credentials bewust in, meld opnieuw aan en registreer op het
  nieuwe apparaat wanneer registratie is ingeschakeld. Meerdere eigen passkeys
  kunnen worden toegevoegd tot de bestaande limiet van tien.
- **Ook het wachtwoord kwijt:** gebruik de bestaande beheerde route via een
  bevoegde ADMIN. Geen automatische recovery per gebruikersnaam/e-mail,
  nieuwe ADMIN, tijdelijke bypass of publieke recoverylink.

## Gewone reset versus volledig herstel

| Operatie | Wachtwoord | Passkeys | Sessies |
|---|---|---|---|
| Bestaande gewone wachtwoordreset (UI/JSON) | Vervangen | **Blijven geldig** | Oude revisie ongeldig |
| Eén eigen passkey intrekken | Ongewijzigd | Alleen geselecteerde credential ingetrokken | Alle oude sessies ongeldig |
| Expliciet volledig credentialherstel | Vervangen | **Alle actieve credentials van het geselecteerde account ingetrokken** | Alle oude sessies ongeldig |

De bestaande gewone reset krijgt geen verborgen cascade. UI-waarschuwingen en
resultaatmeldingen benoemen dat passkeys blijven bestaan. Dezelfde bestaande
`resetPassword`-use-case geldt voor de stateless beheer-JSON-API: ook daar is een
wachtwoordreset **geen** intrekking van andere credentials.

### Expliciete ADMIN-actie

Open het gecontroleerd geselecteerde USER-/ADMIN-account in **Beheer →
Gebruikers en HTTP-clients → Volledig credentialherstel…**. Hiervoor is de
vertrouwde HTTPS-origin nodig.

- Controleer de eigenaar eerst langs een passende onafhankelijke weg volgens
  het lokale beheerproces. Alleen een naam, e-mail of bezitsclaim is onvoldoende.
- Typ de geselecteerde gebruikersnaam opnieuw, bevestig je **eigen actuele
  beheerderswachtwoord**, geef een nieuw wachtwoord voor het geselecteerde
  account tweemaal op en bevestig expliciet alle gevolgen.
- De service controleert in één bestaande account-administration-transactie
  actuele ADMIN-rol, enabled-status, sessierevisie en het wachtwoord van de actor.
  Dit bewijs wordt niet als langdurige of herbruikbare herstelgrant opgeslagen.
- Dezelfde transactie trekt alle actieve credentials van uitsluitend het
  geselecteerde webaccount in, vervangt diens wachtwoord en verhoogt de revisie
  precies eenmaal. Een fout rolt **alles** terug. Er is geen geneste
  `resetPassword`-transactie en geen gedeeltelijke succesmelding.
- Labels en registratiemateriaal van ingetrokken credentials worden door de
  bestaande repository gewist; ID-/handletombstones blijven gereserveerd.
  De opaque handle verandert niet.
- Enabled-status en rollen blijven exact gelijk. Een vergrendeld doelaccount
  wordt dus niet ingeschakeld. SENSOR-only is geen doel voor passkeyherstel.
  Er komt geen route voor roltoekenning, zelf-demotie, verwijderen of het
  omzeilen van de laatste-ADMIN-bescherming bij.
- Herstel van het eigen ADMIN-account is met het huidige wachtwoord mogelijk;
  het behoudt diens rollen maar meldt ook de huidige sessie af.

Geen bevoegde beheerder met werkend wachtwoord meer beschikbaar? **Stop.**
Gebruik alleen het afzonderlijk goedgekeurde operatorherstelproces. Deze stap
levert geen SQL-workaround, bootstrapherhaling of onbeschermd herstelendpoint.

Bij opslaguitval/een onzekere uitkomst wordt geen succes gemeld en niet
automatisch opnieuw geprobeerd. Controleer de actuele toestand via normaal
beheer nadat de opslag weer beschikbaar is. Wachtwoorden worden niet teruggevuld,
in URLs gezet of in foutmeldingen opgenomen.

## RP-ID-wijziging en databaseherstel

- Een vervangend apparaat krijgt een **nieuwe registratie** op de bestaande RP
  `pai01.home`; geen serverexport of kopie van privésleutels. De authenticator/
  provider beheert eventuele synchronisatie buiten Home Monitor.
- Een andere RP ID is geen gewone hernoeming of DNS-migratie. Maak eerst een
  afzonderlijk goedgekeurd migratieplan met vertrouwde TLS/origins, behouden
  wachtwoordterugval en herregistratie op de nieuwe RP. Behandel oude credentials
  niet als bewijs voor de nieuwe RP en verruim de origin-/RP-allowlist niet.
  Deze implementatie wijzigt RP ID/origin niet.
- Backup/restore omvat dezelfde consistente snapshot van accounts, rollen,
  wachtwoordhashes, revisies, beide passkeytabellen en tombstones. Bewaar handles
  exact; genereer ze niet opnieuw. Zie [opslag en herstel](passkey-storage.md).
- Herstel eerst geïsoleerd en controleer accountbinding, tombstones en metadata.
  Vervang geen database onder een draaiende applicatie: stop eerst de instantie
  en houd na herstel passkeylogin/registratie uit. **Sinds V13 moet dit ook in
  de duurzame beheerkeuzes gecontroleerd worden:** alleen envflags uitzetten
  overschrijft eerder opgeslagen enabled-keuzes niet. Houd de herstelinstantie
  afgeschermd tot die controle volgens het goedgekeurde herstelplan is uitgevoerd.
  Zo zijn oude in-memory
  browsersessies, herauthenticatiebewijzen en ceremonies weg vóór een mogelijk
  teruggedraaide sessierevisie weer gelezen wordt.
  Houd de herstelinstantie afgeschermd van normaal gebruik tot wachtwoorden,
  accountstatus en intrekkingen gecontroleerd zijn; een oud wachtwoord kan
  immers ook via de behouden wachtwoordmethode weer bruikbaar zijn.
  Houd passkeylogin/registratie uit totdat intrekkingen ná de backup zijn
  gereconcilieerd. Een oude backup kan ingetrokken credentials en een oud
  wachtwoord terugbrengen; een applicatierestart alleen trekt geen credential in.
- Is de intrekkingshistorie niet betrouwbaar te reconstrueren, voer gecontroleerd
  volledig herstel van de getroffen webaccounts uit en laat daarna opnieuw
  registreren. Begin niet met activeren om te kijken of oude credentials werken.
  Zonder beschikbare, onafhankelijk gecontroleerde ADMIN geldt het aparte
  operatorproces, niet een nieuwe ingebouwde bypass.

## Verificatie en grenzen

Policytests controleren accountselectie, actuele ADMIN-status/revisie/wachtwoord,
eigen proofbinding, begrensde identifiers, bevestiging en eenmalige nonces.
Disposable-MariaDB-cases controleren gewone reset versus volledig herstel,
behoud van handles/tombstones en rollback na een fout bij wachtwoordopslag.
MockMvc-cases oefenen toegestane eigen beheer-/hersteloperaties met echte
securitychain, CSRF, sessierevisies en wachtwoordfallback. De geïsoleerde
HTTPS-browserfixture oefent eigen hernoemen/intrekken met en zonder JavaScript.

Dit zijn geen claims over echte verloren apparaten, externe providers,
cross-devicegedrag of een live restore. Die acceptatie blijft bij #122 en
afzonderlijke uitrolgoedkeuring. Geen netwerk-aanvalstests, live accountmutaties,
cryptografische bypasses, Moquettewijzigingen of schemawijzigingen.

### Lokaal uitgevoerd op 27 december 2026

Codecommit `3a87e2f` is volledig geverifieerd met de bestaande rootless-Podman-
testomgeving, begrensde heap en geïsoleerde HTTPS-browserfixture:

- **237 unit-/policytests en 156 integratie-/browsertests**, zonder failures,
  errors of skips in de afsluitende ongefilterde `clean verify`.
- Checkstyle, beide JS-regressiechecks, JaCoCo en LCOV voor alle vijf eigen
  scripts geslaagd. Ook de zes Python CI-contracttests slagen lokaal.
- De eerste volledige poging had twee timeouts in bestaande `AdminBrowserIT`-
  cases voor accountfilters en historiepresets. Beide slaagden vervolgens
  gericht zonder code-/timeoutwijzigingen; daarna slaagde de gehele suite in
  10:48. De oorzaak van de eerdere timeouts is niet vastgesteld. Er zijn geen
  tests overgeslagen of gates/timeoutgrenzen verlaagd/verruimd.
- Logs: `/tmp/opencode/121-clean-verify.log` (eerste poging),
  `/tmp/opencode/121-browser-timeout-recheck.log` (gerichte hercontrole) en
  `/tmp/opencode/121-clean-verify-final.log` (volledig geslaagd).

Deze documentatie-update verandert de geverifieerde productie-/testcode niet.
Geen live wijzigingen, push of PR uitgevoerd bij deze lokale verificatie.

### SonarQube

De bestaande scanner is na de geslaagde volledige suite uitgevoerd en bevestigt
SCM-revision `3a87e2f3e48a13951e604ce79a89ad0ae263a9be`. De server verwerkte
het rapport; nieuwe-codecoverage **86,3%** en nieuwe duplicatie **0,0%** zijn
groen. De gate was aanvankelijk **ERROR** door onderstaande drie nieuwe
templatebevindingen. Scanner-exitcode 3 duidt hier op de gate, niet op een
mislukte rapportimport. Na handmatige triage bevestigt MCP **0 open issues,
0 nieuwe issues en Quality Gate OK**; er is geen tweede scan uitgevoerd.

| Issue | Regel / locatie onder `templates/` | Voorgestelde afhandeling |
|---|---|---|
| `99b0798a-595c-4414-a1c8-cc887f9c7e77` | `Web:PageWithoutTitleCheck`, `admin/users/credential-recovery.html:3` | False positive: `admin/fragments/layout :: head('Volledig credentialherstel')` levert via `browser/fragments/head :: metadata` de echte `<title>` op regel 7 van dat gedeelde fragment. |
| `67194eea-0f00-4f11-8130-3507290e651e` | `Web:PageWithoutTitleCheck`, `browser/passkey-edit.html:3` | False positive: de head includeert rechtstreeks `browser/fragments/head :: metadata('Eigen passkey beheren', '/admin/ui')`, inclusief `<title>`. |
| `0e326aae-2f23-435a-a0e8-ef505a91e974` | `Web:InputWithoutLabelCheck`, `admin/users/credential-recovery.html:18` | False positive: `th:replace` vervangt de placeholder door `admin/fragments/overview :: field`, uitsluitend een hidden input als filters actief zijn; anders verdwijnt hij. Een label is niet van toepassing. |

De motivering volgt hetzelfde gecontroleerde fragmentpatroon als #132.
De agent heeft geen Sonar-statussen/commentaren gewijzigd, productie-exclusions
toegevoegd of regels/gatedrempels aangepast. De tabel legt de motivering vast,
niet de historie van de handmatige statusovergangen.
De single-branchscanner registreert deze lokale featurebranch-snapshot onder
`home-monitor` / `main`; dit is geen Git-merge.

## Afzonderlijk goedgekeurde deployment naar home-monitor-dev

De eigenaar heeft op **27 december 2026** push, PR en lokale deployment expliciet
goedgekeurd. [PR #135](https://github.com/mcslooff/home-monitor/pull/135) is
aangemaakt; er is niet automatisch gemergd.

Codecommit **`3a87e2f3e48a13951e604ce79a89ad0ae263a9be`** draait op
`home-monitor-dev` als **`localhost/home-monitor:passkey121-3a87e2f3e48`**.
Het runtimebasisimage is ongewijzigd; alleen de geverifieerde applicatie-JAR en
revisionlabel zijn vervangen. Beide hosted CI-builds, dependencyreview en het
afzonderlijke coverage-commentaar voor de gepushte code/documentatie zijn groen.
Deze aanvullende deploymentdocumentatie verandert de productie-/testcode niet.

Uitgevoerd:

- Alle twaalf migratiebestanden zijn gelijk aan de vorige binary; schema
  **V12 blijft ongewijzigd**. Geen Flyway-repair, downgrade of nieuwe migratie.
- Vooraf is een versleutelde databasebackup geïsoleerd hersteld. Het nieuwe
  image start daarop zonder wijziging van de volledige tabelinventaris.
  Een bestandsrechtenfout van het eerste kandidaatimage is in die geïsoleerde
  proef gevonden en hersteld vóór enige live omschakeling.
- De vorige app is graceful gestopt met `drained=true pending=0`. Een tweede,
  coherente backup van de gestopte bron is opnieuw geïsoleerd hersteld en exact
  vergeleken vóór de nieuwe container is gestart.
- Gebruiker/keep-id, netwerk, environment, mounts, limieten en HTTPS/proxy/cookie-
  instellingen zijn behouden. Bij-Houden en de Home Monitor-proxy zijn niet
  herstart of gewijzigd; hun procesidentiteiten/starttijden zijn gelijk.
- **163752 bestaande meetrijen** zijn na startup op inhoud vergeleken en behouden,
  evenals accounts, rollen, passkey-/MQTT-gegevens, reserveringen, grants,
  Flyway-history en berekeningscheckpoint. Tijdens de controle zijn **9 nieuwe
  normale sensormetingen** ontvangen; geen kunstmatige meet- of MQTT-publicaties.
- Vertrouwde HTTPS-wachtwoordlogin, sessie-ID-wissel, Secure/HttpOnly/SameSite=Lax/
  host-only rootcookie en POST-logout slagen. Ook Basic-GETs via HTTP en HTTPS
  en de MQTT-listener zijn gecontroleerd, zonder brokerbeleid te beproeven.
- De nieuwe eigen beheerpagina, native wachtwoordbevestiging en het via normale
  ADMIN-accountselectie geopende herstelformulier zijn bereikbaar via HTTPS.
  Alleen kortlevend sessiebewijs is aangemaakt en daarna met logout gewist:
  geen live credential geregistreerd, hernoemd, ingetrokken of hersteld.
- **Registratie en passkeylogin blijven uitgeschakeld.** De beide passkeytabellen
  bevatten nog nul rijen. Echte authenticator-/provideracceptatie is niet uitgevoerd.
- TLS en het bestaande leafcertificaat zijn met de eerder vastgelegde publieke
  CA/fingerprints gevalideerd. Geen private CA-/serversleutels gelezen, TLS-
  verificatie uitgezet of globale trust gewijzigd. De tijdelijke NSS-trust,
  restorepod/data en losse tijdelijke credentialbestanden zijn verwijderd.

De vorige container **`home-monitor-dev-before-passkey121-20261227t171307z`**,
de versleutelde backups en de beschermde herstelsleutel zijn behouden.
Het private deploymentrecord staat onder
`~/.local/state/home-monitor/backups/deployment-passkey121-20261227T171307Z.json`.
Dit is geen off-host disaster-recovery- of rebootacceptatie.

Artifactrollback vereist eerst stoppen van de nieuwe app en vervolgens
gecontroleerd herstarten van de bewaarde vorige container; laat geen twee
identity-/measurementwriters tegelijk draaien. Behoud V12, de actuele data en
intrekkingen/revisies: geen automatische databaserestore, schema-downgrade of
Flyway-historywijziging. De vorige V12-binary begrijpt dezelfde credentialstatus
en sessierevisies, maar biedt deze nieuwe beheer-/herstel-UI niet.
