# Remeha-authenticatie en versleutelde opslag (#143)

Deze tweede stap van [#140](https://github.com/mcslooff/home-monitor/issues/140)
bouwt op het [responscontract](remeha-api-contract.md). Ze levert een interne
authenticatieservice, de cloud-login-/refreshadapter en additieve opslag V14.
Er zijn **geen** ADMIN-schermen, publieke authenticatie-endpoints,
periodieke API-read, scheduler of dashboard toegevoegd. Opstarten doet geen
Remeha-login, refresh of keyfile-read. Live verificatie, deployment,
databasegrants en activering zijn niet uitgevoerd of hiermee geautoriseerd.

## Expliciet valideren, opslaan en daarna inschakelen

De toekomstige ADMIN-boundary uit #141 roept
`RemehaAuthentication.validateAndSave(revision, account, password)` uitsluitend
na een expliciete, geautoriseerde formulieractie aan:

1. Valideer invoergrenzen: account niet blank en maximaal 254 tekens,
   wachtwoord niet leeg en maximaal 1.024 tekens. Wijzig het wachtwoord niet
   door trimmen/normaliseren.
2. Controleer of een bruikbare externe encryptiesleutel bestaat, vóór login.
3. Reserveer een databaselease en controleer configuratierevisie/cooldown.
   Deze reservering bewaart **geen** account, wachtwoord of formulierbody.
4. Voer één loginflow uit, met één wachtwoord-POST. Geen automatische retry.
5. Alleen bij een geldige tokenrespons: versleutel account, wachtwoord,
   access-/refreshtoken en vervaltijd samen en vervang de database-envelop
   atomair, mits lease/revisie nog geldig zijn.
6. Succes zet `enabled=false`. De ADMIN moet daarna afzonderlijk inschakelen
   via `setEnabled(revision, true)`. Inschakelen verricht geen login.

Bij mislukking blijven eventueel eerder gevalideerde credentials, tokens,
validatietijd en enablement behouden. Alleen veilige fout-/admissionmetadata
wijzigt. Bij een eerste mislukking blijven account en wachtwoord dus geheel
afwezig in de database. De UI onthoudt alleen het e-mailadres als geheugensteuntje
binnen de aangemelde beheersessie, tot uitloggen/sessieverval; zie het
[UI-runbook](remeha-admin-ui.md#credentialhygiëne-en-browserhistorie).
De service logt geen credentials en geeft alleen een veilige status
of enumreden terug.

De UI moet ADMIN/CSRF, eenmalige formuliersubmissie, lege
wachtwoordvelden en het niet-retineren van geheime formulierwaarden in sessies/history
blijven afdwingen. De interne service zelf is **geen** HTTP-autorisatieboundary.
Een onbekende/stale revisie vraagt eerst een nieuwe status; geen verborgen
resubmit van het wachtwoord.

## Tokenlifecycle en geen eindeloze loginpogingen

- `access()` is voor de [collector](remeha-collection.md), niet voor browserrequests.
  Een nog minimaal 60 seconden geldig access token wordt hergebruikt.
- Alleen een verlopen/bijna verlopen token kan één expliciete refreshrequest
  veroorzaken. Refresh gebruikt nooit het opgeslagen wachtwoord.
- Als refresh geen nieuw refreshtoken levert, blijft het vorige behouden;
  een aangeleverd nieuw token wordt met het access token samen gecommit.
- HTTP 400/401/403 in authenticatie zijn terminal. Ook een onbruikbare
  tokenrespons vereist aandacht. De integratie blijft duurzaam geblokkeerd.
  De collector verwerkt afgewezen bearer tokens onder dezelfde revisiefence,
  atomair met de collectiefout. `authenticationRejected(access.revision())`
  blijft de afzonderlijke interne authenticatiepoort.
- Een herstart, verlopen lease, enable/disable of herhaalde `access()` wist
  een authenticatieblokkade **niet**. Alleen expliciete succesvolle
  credentialvalidatie heft die op; die laat collection opnieuw uitgeschakeld.
- Voor refresh wordt vóór de netwerkrequest pessimistisch
  `authentication_blocked=true` vastgelegd. Een processtop/onzekere tokenrotatie
  laat daardoor een blokkade achter in plaats van een automatische
  refresh-/wachtwoordlus. Na zo'n crash is expliciete hervalidatie nodig.
- Transportproblemen en HTTP 429/5xx worden onderscheiden van afgewezen
  authenticatie. Geen requestretry binnen de adapter: de caller ontvangt een
  fout, en de database bewaart een cooldown van achtereenvolgens
  2, 4, 8 en maximaal 16 minuten bij opeenvolgende fouten.
  Ook een volgende expliciete credentialvalidatie respecteert deze cooldown.
  Sinds #149 verlengt OAuth-`Retry-After` deze duurzame cooldown waar nodig.
  De collector heeft bovendien eigen gedeelde requestadmission en backoff;
  dit zijn lokale capaciteitsgrenzen, geen bewezen providerquota.

## Fencing, tijd- en responsebudgetten

De singletonrij gebruikt een monotonisch oplopende `revision`, willekeurige
lease-owner en vervaltijd. Claim en statuswijzigingen gebruiken korte,
afzonderlijke transacties; er staat **geen DB-transactie open tijdens HTTP**.

- Databaselease: 90 seconden, gedeeld door validatie en refresh, ook tussen
  processen. Na succes: 60 seconden validatiecooldown, 5 seconden na refresh.
- Login/refresh: één totale monotone deadline van 60 seconden over
  headers én bodies; connecttimeout 5 seconden. Geen sleeps of retryloop.
- Alleen vaste productie-origin en OAuth-paden. De initiële loginpagina mag
  maximaal drie redirects binnen dezelfde origin volgen; credential- en
  token-POSTs volgen geen redirects.
- PKCE S256 en willekeurige state/nonce; callback-origin, unieke querykeys
  en teruggegeven state worden gecontroleerd. De custom appcallback wordt
  geparseerd, niet bezocht.
- Eigen cookiejar per loginflow, na afloop gewist. Login-HTML en foutbodies
  worden niet opgehaald; succesvolle JSON-bodies maximaal 65.536 bytes,
  nesting 12, string 16.384, propertynaam 256 en numerieke token 20 tekens.
- Tokenlengte maximaal 16.384 tekens; `expires_in` moet meer dan 60 en maximaal
  86.400 seconden zijn. Vervaltijd wordt vanaf de start van de tokenrequest
  berekend, niet verlengd door netwerkvertraging.
- Databaseoperaties: transactietimeout 2 seconden; de bestaande
  datasource-/sessietimeouts blijven van toepassing.

Disable verhoogt de revisie en maakt de lease ongeldig. Een late login of
refresh kan daardoor geen credentials vervangen of uitlezing opnieuw
inschakelen. Een afgewezen oude access-tokenrevisie kan geen nieuwere
configuratie blokkeren. Reeds begonnen netwerkrequests kunnen nog afronden;
de collector controleert enablement/revisie vóór nieuw werk en verwerkt
resultaten volgens zijn eigen opslagfence.

Persistente cooldown/leases gebruiken UTC-epochmilliseconden en vertrouwen op
de gesynchroniseerde hostklok; de netwerkdeadline gebruikt monotone tijd.
De administratieve status onderscheidt `configured`, `enabled`,
`authenticationBlocked`, revisie, volgende poging, validatietijd en veilige
laatste fout. Tijdens een refresh is de pessimistische blokkade al zichtbaar;
die is ook de crashbeveiliging, niet bewijs van een reeds ontvangen 401.

## V14 en opslagrechten

V14 maakt uitsluitend `remeha_authentication` aan en seedt singleton-ID 1.
Geen wijzigingen aan bestaande migraties, sensor-/weerhistorie of identiteit.
De tabel bevat:

- één `sealed_secret` voor account, wachtwoord en tokens;
- revisie, enablement en authenticatieblokkade;
- admission-/leasegegevens en veilige foutenum;
- tijdstip van de laatste geslaagde credentialvalidatie.

Runtime heeft SELECT/UPDATE nodig op deze tabel; INSERT/DDL blijft voor de
migratie-identiteit. De oude account-/granttabellen worden niet hergebruikt.
Controleer deze rechten bij een **afzonderlijk goedgekeurde** uitrol.
Zet geen JDBC-bind-, HTTP-body-, cookie- of token-debuglogging aan met echte
gegevens; ook backups en heapdumps verdienen credentialbescherming.

## Sleutel buiten database en broncode

Configuratie: `remeha.key-file` / `REMEHA_KEY_FILE`, standaard leeg.
Ontbrekende, onleesbare, ongeldige of verkeerde sleutel geeft veilig `KEY`,
zonder plaintextfallback of automatische nieuwe sleutel.

De keyfile bevat een actieve key-ID en base64-gecodeerde sleutels:

```text
active=k2026
k2026=<base64 van 32 cryptografisch willekeurige bytes>
```

Dit is een **formatsjabloon**, geen bruikbare voorbeeldsleutel. Genereer de
werkelijke 256-bit sleutel met de goedgekeurde secretvoorziening; nooit uit
het Remeha-wachtwoord afleiden. Bewaar het bestand buiten checkout en database,
alleen leesbaar voor de applicatie-identiteit (op Linux bijvoorbeeld mode 0600,
met afgeschermde parentdirectory). Maximaal 4.096 bytes; sleutel-IDs zijn
1–32 ASCII letters/cijfers/underscore/koppelteken. Dubbele IDs zijn ongeldig.
De parser accepteert geen inline comments.

De implementatie gebruikt de standaard JCE-provider met
`AES/GCM/NoPadding`, 128-bit tag, een nieuwe cryptografisch willekeurige
12-byte IV per encryptie en context/key-ID als associated data.
Envelopformaat: `v1:<key-id>:<base64 van IV + ciphertext + tag>`.
De versie/key-ID zijn geen geheim; de inhoud is nooit plaintext in de DB.
Geen eigen cipher, password hashing als encryptievervanging of nieuwe dependency.
De volledige bundel wordt atomair vervangen, zodat account/wachtwoord en
bijbehorende tokens niet uit verschillende validaties kunnen worden gemengd.
Tijdelijke plaintextbytebuffers worden gewist; Java-strings/heapkopieën
kunnen niet aantoonbaar worden gewist. Er wordt geen volledige
memory-zeroizationgarantie geclaimd.

### Backup, herstel en rotatie

1. Backup de database **en** de keyfile via gescheiden, beveiligde kanalen.
   Een DB-backup alleen herstelt het wachtwoord/tokens niet.
2. Voor rotatie: voeg een nieuw willekeurig key-ID/sleutelpaar toe, behoud de
   oude sleutel en zet `active` op de nieuwe ID. Vervang de keyfile atomair.
   Het bestand wordt per operatie gelezen; geen restart nodig voor keyselectie.
3. Een volgende geslaagde tokenrefresh of expliciete credentialvalidatie
   herschrijft de bundel met de actieve sleutel. Hervalidatie vereist een
   bewuste login en laat uitlezing uit; niet als verborgen rotatierequest doen.
4. Controleer uitsluitend versie/key-ID (niet de ciphertextinhoud) voordat een
   oude sleutel wordt verwijderd. Behoud oude sleutels zolang bijbehorende
   backups nog hersteld moeten kunnen worden. Geen aparte offline
   re-encryptiebeheerfunctie toegevoegd.
5. Bij sleutelverlies: geen decryptie-/loginpogingen blijven herhalen.
   Herstel de juiste sleutel. Een door `access()` vastgelegde blokkade vraagt
   daarna nog steeds expliciete hervalidatie, of voer een bewust
   geautoriseerde nieuwe credentialvalidatie uit met een nieuwe sleutel.

Rollback van applicatiecode hoeft de additieve tabel niet te verwijderen.
Behoud sleutels/data en maak geen destructieve downmigration. Er is in deze
stap nog geen actieve collection om bij rollback automatisch te stoppen.

## Bron en verificatiegrenzen

De login-/refreshrequestvormen volgen dezelfde vastgelegde upstreamrevision
als [#142](remeha-api-contract.md#herkomst-en-hergebruik). Er is geen
upstreamimplementatie gekopieerd. In tegenstelling tot het referentieproject
worden ruwe OAuth-foutbeschrijvingen niet gelogd, tokenredirects niet gevolgd
en callback-state wel gecontroleerd. De werking met het echte account en de
huidige cloud is **niet** aangetoond.

Context7 leverde bruikbare Spring/JDBC-documentatie maar geen passende JCE-
referentie; voor encryptie is de
[officiële JDK 21 Cipher-documentatie](https://docs.oracle.com/en/java/javase/21/docs/api/java.base/javax/crypto/Cipher.html)
geraadpleegd.

Tests gebruiken alleen fictieve credentials en lokale OAuth-mockresponses,
plus een eigen disposable MariaDB-database `remehaauthenticationit`.
Ze controleren eenmalige login, PKCE/state, refresh, stalled bodies, veilige
fouten, keyrotatie, ontbrekende/verkeerde sleutels, opslag-na-validatie,
afzonderlijke enablement, cooldown, herstartpauze en stale/concurrente
resultaten. De vier bestaande migratietests tellen V14 mee zonder hun eerdere
gegevensbehoudcontroles te verwijderen.

### Uitgevoerde lokale verificatie — 28 december 2026

- `mvn -B clean verify`: **270 unit-/architectuurtests geslaagd**;
  173 integratie-/browsertests uitgevoerd, waarvan 172 geslaagd en één
  fout in de bestaande V11-artifactfixture van `PasskeyMigrationIT`.
  Alle negen nieuwe Remeha-integratietests slaagden.
- Oorzaak en fix: de fixture sloot alleen V12/V13 uit en nam daardoor V14
  ten onrechte op in het gesimuleerde V11-artifact. Ze selecteert nu expliciet
  V1–V11 en controleert het aantal elf, zonder Flyway-validatie te versoepelen.
- Na uitsluitend die fixturefix:

  ```sh
  DOCKER_HOST="unix://${XDG_RUNTIME_DIR}/podman/podman.sock" \
  TESTCONTAINERS_RYUK_DISABLED=true \
  mvn -B \
    -Dtest=RemehaOAuthClientTest,FileRemehaSecretVaultTest,RemehaArchitectureTest \
    -Dit.test=PasskeyMigrationIT,RemehaAuthenticationIT \
    test failsafe:integration-test failsafe:verify
  ```

  **12 unittests en 10 integratietests geslaagd**, geen failures/errors/skips.
  Dit is een gerichte geslaagde hercontrole, niet een tweede volledige groene
  `clean verify`.
- Checkstyle: nul overtredingen; `git diff --check` geslaagd.
- Browserflows en de bestaande JavaScript-coverageconversie slaagden tijdens
  de volledige run. Geen CI-/Sonar-resultaat voor deze nog lokale wijzigingen.
- Geen live accountgegevens gebruikt, Remeha-cloud aangeroepen of uitrol
  uitgevoerd. Logs staan onder `/tmp/opencode/home-monitor-143-{verify,recheck}.log`.
