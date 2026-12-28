# Registratie van een eigen passkey (#120)

Dit document beschrijft de historische #120-stap: registratie, **niet passkeylogin**.
De toenmalige test-/uitrolclaims hieronder zijn geen actuele statusweergave.
Sinds V13 is `passkeys.registration.enabled=false` alleen een initiële waarde;
de duurzame beheerkeuze is leidend. Zie [beschikbaarheidsbeheer](passkey-settings.md)
en de [actuele clientacceptatie en uitrolgrenzen (#122)](passkey-acceptance.md).

## Gebruikersflow

1. Meld normaal aan met het bestaande wachtwoord. USER en/of ADMIN mogen hun
   **eigen** passkeys registreren; SENSOR-only krijgt geen webtoegang.
2. Open **Mijn passkeys** in de gedeelde navigatie. Eigen beheer blijft sinds #136
   zichtbaar bij uitgeschakelde registratie; toevoegen vereist afzonderlijke
   activering. Gebruik de vertrouwde origin `https://pai01.home:8443`.
3. Bevestig het eigen actuele wachtwoord opnieuw. Een gewone sessie of het
   openen van een pagina verlengt deze bevestiging niet.
4. Kies een herkenbaar label en druk bewust op **Passkey toevoegen**.
   De authenticator moet een resident/discoverable credential en user
   verification ondersteunen. Er is geen automatische prompt of signup.
5. Succes wordt pas na libraryverificatie en bevestigde opslag getoond.
   Vernieuw het overzicht om de actuele opgeslagen labels te zien.

De eerste registratie vereist wachtwoordbevestiging. Deze stap gebruikt ook
voor verdere registraties het wachtwoord; de opslag ondersteunt bewijs via een
eigen passkey voor de latere authenticatie-/reauthenticatiestap. Het bestaande
wachtwoord blijft altijd beschikbaar.

Zonder JavaScript, secure context of geschikte authenticator blijft de
wachtwoordlogin bruikbaar. De pagina legt uit waarom registratie niet kan.
Registratie annuleren verandert geen wachtwoord of accountrol. Bij timeout,
transport-/opslagproblemen of een onzekere uitkomst wordt niet automatisch
opnieuw geregistreerd: controleer eerst het actuele overzicht.

## Browser- en servergrenzen

| Route | Gedrag |
| --- | --- |
| GET `/account/passkeys` | Eigen pagina; overzicht na recente bevestiging |
| POST `/account/passkeys/reauthenticate` | JSON-wachtwoordbevestiging voor de sessie-account |
| POST `/webauthn/register/options` | JSON-label, servergekozen account/handle, nieuwe options |
| POST `/webauthn/register` | Begrensde registratieresponse, eenmalige voltooiing |
| POST `/account/passkeys/cancel` | Pending state wissen; geen credentialmutatie |

Alle routes vallen in de bestaande browser-securitychain. POSTs houden
**CSRF**, bestaande sessie-/account-/rol-/revisiecontrole en eigen-accountbinding.
Ze vallen niet onder de stateless Basic/JSON-uitzonderingen. Registratie-POSTs
vereisen bovendien de geconfigureerde HTTPS-origin én de bijbehorende `Origin`
header. De origin wordt niet uit clientheaders gekozen. Productiewiring fixeert
RP ID **`pai01.home`** en origin **`https://pai01.home:8443`**.

Het bodyfilter leest maximaal **128 KiB + één detectiebyte** vóór JSON-conversie,
ook bij chunked requests. Alleen UTF-8 JSON wordt gebruikt; nesting is maximaal
16, strings zijn begrensd, duplicate JSON-velden/trailing tokens worden
geweigerd. Credential-ID, clientDataJSON, attestationObject en transports worden
vóór verificatie begrensd conform #113. Het lokale WebAuthn-codec verandert niet
de bestaande Basic/JSON-mapper.

De server neemt geen doelaccount, user handle of username uit het verzoek over.
Het label wordt bij de options-aanvraag gevalideerd en server-side gebonden;
het label bij voltooiing kan die binding niet wijzigen. Labels worden als tekst
getoond, niet als HTML.

## State, verificatie en transacties

- Server-side herauthenticatiebewijs bevat alleen account-ID, sessierevisie,
  verificatiemethode en tijdstip; minder dan **vijf minuten** oud.
  Een vers wachtwoord wordt alleen tegen de actuele opgeslagen hash getoetst,
  niet bewaard of opnieuw getoond.
- Pending state leeft maximaal **120 seconden**, heeft een proceslimiet van
  **256** en bevat hoogstens één registratie- en één authenticatieslot per
  server-side sessiesleutel. Authenticatieroutes zijn in deze stap nog niet actief.
- Iedere ceremony bindt sessie, operatie, account/revisie, user handle en vaste
  RP/origin. Nieuwe options vervangen hetzelfde soort verzoek.
- Pending state wordt atomair verwijderd **vóór** bindings-/expirycontrole,
  JSON-decodering en libraryverificatie. Ook een fout of opslaguitval maakt de
  challenge niet herbruikbaar. Verlopen entries worden bij gebruik opgeruimd;
  een applicatieherstart wist alle pending state.
- Logout/session-invalidatie wist bewijs en pending state via een session
  binding listener. Gewone login/accountwissel wist ook eerder bewijs.
  Een nieuwe bevestiging vervangt het oude bewijs; gewone navigatie doet dat niet.
- De completion controleert de sessiestate ook rond de verificatiecallback.
  Opslag controleert actuele status, webrollen, revisie en recent bewijs binnen
  de gedeelde account-administration-transactie, ook na de verificatiecallback.
- `PasskeyRegistrationLibrary` gebruikt de gekozen Spring Security
  `Webauthn4JRelyingPartyOperations`, met UV **required**, resident key
  **required**, attestation **none**, timeout 120 seconden en de standaard
  libraryalgoritmen. Geen eigen signature-, CBOR-/COSE- of counterverifier.
- Invocation-scoped libraryrepositories kunnen geen accounts provisionen,
  credentials verwijderen of duurzaam upserten. Ze leveren alleen de actuele
  eigen metadata en vangen geverifieerde libraryoutput op.
- `PasskeyStorageService.registerVerified` voert verificatie en insert in één
  lifecycletransactie uit. De bestaande limiet van tien actieve credentials,
  unieke/permanent gereserveerde ID's en onveranderlijke accountbinding blijven.
  Er wordt geen tweede `REQUIRES_NEW`-transactie binnen die callback gestart.

## Privacy en activering

Challenges, bevestigingswachtwoorden en responses staan niet in URLs, logs,
browserstorage of traces. De frontend logt geen ruwe fouten/payloads, bewaart
geen verzoek voor automatische herhaling en maakt een onzekere opslaguitkomst
zichtbaar. Responses gebruiken `Cache-Control: no-store`. De nieuwe passkey
zelf en eventuele biometrie/PIN blijven bij de authenticator.

Activering vereist afzonderlijke toestemming en de bestaande uitrol-/backup-
procedure. Behoud daarbij de bestaande externe HTTPS-runtimeconfiguratie uit
[#114](private-https.md). Geen nieuwe globale HTTP-redirect, clienttrustinstallatie,
publieke listener, DNS-, CA- of brokerwijziging. HTTP/Basic/JSON/SENSOR en MQTT
blijven hun bestaande contract gebruiken.

Passkeylogin staat afzonderlijk beschreven bij [#115](passkey-login.md).
Label-/intrekkingsbeheer en volledig credentialherstel volgen in
de vervolgtickets. Opslag-/backup-/rollbackgrenzen staan in
[`passkey-storage.md`](passkey-storage.md); geen schema-downgrade.

## Verificatie

Policy-/functionele tests controleren TTL, eenmaligheid, capaciteit, bindings,
actuele account-/sessierevisie, aparte wachtwoordbevestiging, body-/origingrenzen
en het wissen van sessiestate. Geen netwerk-bypass- of aanvalstests.

De positieve browserfixture gebruikt alleen disposable MariaDB/accounts, een
eigen tijdelijke test-CA en een virtuele authenticator. Hij bindt HTTPS alleen
op loopback **18443**, met browsernaam `pai01.home`, tijdelijke geïsoleerde
NSS-trust en **zonder TLS-bypass**. De testorigin bestaat alleen in een
expliciete testbean, nooit als tweede productietoegestane origin.
Privésleutels van de virtuele authenticator worden niet geëxporteerd.

Deze fixture bewijst geen werking van iedere fysieke authenticator, cloud-
credentialprovider of desktop-/mobielcombinatie. Reële clientacceptatie en
live activering blijven afzonderlijke stappen; er zijn geen live passkeys gemaakt.

Lokaal bewezen:

- **205 unit-/architectuurtests** geslaagd, inclusief ceremony-, reauthenticatie-,
  library-/codec- en webgrenzen.
- **3 positieve HTTPS-browsertests** geslaagd: twee eigen credentials op
  afzonderlijke virtuele authenticators, bewuste annulering zonder credential-
  mutatie en werkende wachtwoordlogin zonder JavaScript.
- De registratiefixture bevestigt dezelfde opaque handle voor beide credentials,
  geverifieerde UV-metadata en een ongewijzigd HTTP-account, inclusief wachtwoord,
  rollen en sessierevisie. Er wordt geen extra account aangemaakt.
- JavaScript-syntax, whitespace en documentlinks gecontroleerd.
- Regressies voor duurzame opslag/lifecycle (**8**), bestaande HTTP-security
  (**36**), gedeelde browserflows (**20**) en het uitvoerbare JAR (**3**) zijn
  geslaagd. Samen met de registratiefixture zijn dit **70 unieke integratie-/
  browsertests**.
- De regressierun vond een ontbrekende featurevlag in handmatig gerenderde
  navigatie-/HTMX-foutfragmenten. De voorwaarde is nu veilig bij een ontbrekende
  vlag; de vijf geraakte HTTP-tests en drie browsercases zijn gericht opnieuw
  geslaagd. Die herhalingen zijn niet dubbel geteld.
- Dit is gericht lokaal bewijs, geen claim dat de volledige, ongefilterde
  CI-suite lokaal is uitgevoerd. CI en review blijven vereist vóór merge.
