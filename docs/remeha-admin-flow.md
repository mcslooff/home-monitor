# Taakgericht Remeha-beheer (#168)

De eigenaar heeft de volgende hoofdstatussen en ordening bevestigd:

| Status | Hoofdactie |
|---|---|
| Nog niet gekoppeld | Account koppelen vóór geavanceerde planning |
| Klaar voor uitlezen | Afzonderlijk toestemming geven |
| Uitlezen ingeschakeld | Uitschakelen direct beschikbaar |
| Opnieuw aanmelden nodig | Herstelroute openen met eventuele wachttijd |
| Aanmelden of vernieuwen bezig | Wachten, status vernieuwen of verwerking ongeldig maken via uitschakelen |

Een lopende operatie heeft voorrang boven de pessimistische
authenticatieblokkade tijdens tokenvernieuwing. **Uitlezen ingeschakeld is
uitsluitend opgeslagen toestemming**, geen bewering dat het apparaat
online is, de collector beschikbaar is of de gegevens actueel zijn.
Collectiefouten blijven los daarvan zichtbaar.

## Ordening en acties

- Bij de eerste koppeling staat het accountformulier vóór alle aanvullende
  instellingen. Succes schakelt niet automatisch in: de volgende stap is
  een afzonderlijke **Uitlezen inschakelen**-actie.
- Bij een gekoppeld account blijft **Account vervangen of opnieuw
  aanmelden** standaard ingeklapt. Een blokkade of relevante foutfeedback
  opent dit onderhoudsblok zodat herstel vindbaar is.
- Bij die actie staat het gevolg expliciet: succesvolle validatie vervangt
  de opgeslagen accountgegevens en zet uitlezen uit. Opnieuw toestemming
  geven blijft nodig. Er is één loginpoging per ingediend formulier,
  zonder automatische retry.
  Een afgewezen aanmelding behoudt oude gegevens en toestemming; bij een
  onzekere opslaguitkomst moet de beheerder eerst de actuele status
  controleren. Er wordt geen onvoorwaardelijke behoudgarantie gegeven
  na een onzekere commit.
- De presentatie gebruikt dezelfde bestaande statusvelden en een
  render-time klok voor de wachttijd. Gedurende de huidige cooldown of
  lopende operatie is het formulier niet actief. De backend blijft de
  autoriteit: een oude pagina, directe POST of aflopende wachttijd kan
  lease-, revisie-, nonce- en cooldowncontroles niet omzeilen.
- De validatiecooldown blokkeert **niet** de aparte toestemming na een
  geslaagde koppeling. Inschakelen gebruikt opgeslagen credentials en
  doet geen nieuwe aanmeldpoging.
- Uitschakelen blijft juist tijdens een lopende validatie/refresh
  direct beschikbaar, ook wanneer toestemming al uit staat. Buiten
  actieve toestemming of een lopende operatie blijft dezelfde
  uitschakelactie bereikbaar onder de aanvullende gegevens. De POST,
  revisiecontrole en het ongeldig maken van late reacties zijn ongewijzigd.

De processchakelaar is een aparte waarschuwing: **Ophalen staat uit op
deze installatie**. Alleen hier staat aanvullende hulp voor
`REMEHA_COLLECTION_ENABLED`. Concrete hulp voor `REMEHA_KEY_FILE` komt
naar voren na een sleutelfout, niet als dominante standaardtekst.
Een GET leest of ontsleutelt geen accountsecret of externe sleutel.

**Geavanceerd: ophaalperioden en historie** is een native uitklapbaar
blok, met groepen voor intervallen in minuten, verwerkingsmarge in minuten
en eerste historie in dagen/maanden. Grenzen, defaults, UTC-kalenderbetekenis,
verwerkingsmarge en de bestaande historische voortgang blijven intact.
Opslaan verandert geen toestemming of accountgegevens.

De technische tijden, laatste authenticatiefout en afzonderlijke
ophaalstatus blijven onder **Details over koppeling en ophalen**
beschikbaar. Validatie-, dashboard- en energie-uitkomsten blijven
verschillende begrippen. Alles werkt via gewone formulieren en native
details, ook zonder JavaScript.

## Beveiliging en gegevens

De wijziging is presentatie, geen nieuwe statusmachine of toestemmingsmodel.
ADMIN-afscherming, actieve sessies, CSRF, afzonderlijke eenmalige nonces en
revisieconflicten blijven gelijk. Er zijn geen nieuwe providerpogingen,
polling, schemawijzigingen, hints in opslag, tokens in de view of geheime
flashparameters toegevoegd.

Het bestaande bounded e-mailadres-geheugensteuntje blijft uitsluitend
binnen dezelfde beheersessie bestaan tot logout/sessieverval. Wachtwoorden
en tokens worden niet teruggevuld. De bestaande gevoelige-formuliermarkering,
DOM-scrubbing na serialisatie en veilige POST/redirect/GET-flow blijven
behouden.

## Verificatie

Gerichte view- en controllertests controleren de hoofdstatussen,
voorrang van lopende operaties, cooldown, aparte toestemming en
onderhoudsfeedback. De echte sessie/template/opslagtests behouden de
coverage voor nonce, CSRF, oude configuratie bij afgewezen vervanging en
ongeldige late resultaten na uitschakelen.

De browserflow controleert initiële setup, opgeslagen toestemming,
geblokkeerd en lopend-met-toestemming-uit, met én zonder JavaScript,
toetsenbordbediening en screenshots op 1440/390/320 pixels.
De synthetische statusfixture draait uitsluitend op de disposable database
met een expliciet uitgeschakelde collector; alle gewijzigde authvelden
worden achteraf hersteld. Er wordt nooit een echte Remeha-aanmelding gestart.

De eerste geïsoleerde gerichte run is geslaagd: **12 view-/controllertests
en 18 authenticatie-/HTTP-/browsertests**, nul failures/errors/skips en nul
Checkstyle-overtredingen. Bronmanifest bleef tijdens die run ongewijzigd.
Bewijs: `/tmp/opencode/remeha168-c0390cc3b2be42e594959208433c1308/`.
Desktop-, initiële mobiele en geblokkeerde 320px-beelden zijn bekeken.

Daarna zijn alleen de knopafstand en tekst over een onzekere opslaguitkomst
afgewerkt, de normale succesfeedback vereenvoudigd en aanvullende checks
voor een beschikbare collector en toetsenbordbediening van de geavanceerde
instellingen toegevoegd.

De definitieve volledige geïsoleerde `clean verify` is geslaagd:
**360 unit-/architectuur-/policytests en 240 integratie-/browsertests**,
nul failures/errors/skips; BUILD SUCCESS in **16:04**. Nul
Checkstyle-overtredingen; brongecontroleerde JavaScript-browsercoverage
voor alle vijf bestaande applicatiescripts geslaagd. Er is geen nieuw
browserscript toegevoegd.

Bronmanifest bleef ongewijzigd. Bewijs:
`/tmp/opencode/remeha168-1216b6073e754f03b3ce540cf7feb41c/`.
Het gezamenlijke budget bleef 150% CPU / 3 GiB / geen swap, met
2416918528 bytes piek en tien MemoryHigh-events; geen hardlimiet-/OOM-events.
Nieuwe screenshots onder `target/ui-review/remeha168` zijn bewaard voor
initiële setup, ingeschakelde toestemming, blokkade en lopende operatie
terwijl toestemming uit staat, op 1440/390/320 pixels en met/zonder
JavaScript. De definitieve desktopweergave en de lopende operatie op 320
pixels zonder JavaScript zijn ook bekeken. De actieknoppen raken elkaar
niet meer en uitschakelen blijft zichtbaar.

De browser-/toetsenbordautomatisering bewijst geen afzonderlijke
schermlezer- of echt mobiel toetsenbordvalidatie. Functionele acceptatie
op de devomgeving door de eigenaar volgt afzonderlijk.

## Geautoriseerde devuitrol — 31 december 2026

De eigenaar heeft vervolgens expliciet om uitrol naar `home-monitor-dev`
gevraagd. Het bestaande script heeft opnieuw een volledige geïsoleerde
`clean verify` uitgevoerd: **360 unit-/architectuur-/policytests en 240
integratie-/browsertests**, nul failures/errors/skips.

De uitrol is geverifieerd op **11:30:46 UTC**:

- `home-monitor-dev` draait op #168; vertrouwde HTTPS-`/login` geeft 200.
- Geïnstalleerde JAR SHA-256:
  `b1bb8828df182f39ca8195c58b126fb8b7698a3c06d50c580789ab03e50e7187`.
- Het actuele buildbronmanifest komt overeen met de geverifieerde uitrol.
- Migraties byte-identiek, geen schemawijziging. Runtimeconfiguratie en
  vaste tabellen, inclusief accounts, rollen, passkeys en
  Remeha-toestemming, zijn behouden.
- Graceful measurement-drain bevestigd, verse versleutelde databasebackup
  en decryptiecontrole geslaagd. Bestaande meetrijen tot en met ID
  **193608** zijn ongewijzigd gecontroleerd; dit is geen rijentelling.
- Rollbackcontainer behouden:
  `home-monitor-dev-before-20261231t111351.387603z`.
- Beschermde backups, logs en deploymentrecord:
  `~/.local/state/home-monitor/dev-deploy/20261231T111351.387603Z/`.
  Containerinspectie en logs niet ongefilterd publiceren.

Geen echte login, accountvervanging, enable/disable of wijziging van
Remeha-toestemming door de agent uitgevoerd. De lokale
rollbackvoorziening is geen nieuwe volledige restore-/off-host
disaster-recoveryproef.

## Eigenaarsacceptatie

Na de geverifieerde devuitrol heeft de eigenaar het resultaat goedgekeurd
en expliciet opdracht gegeven voor commit, push en een PR. De gebruikte
browser-/apparaatcombinaties zijn niet gespecificeerd; dit akkoord is geen
afzonderlijk bewijs voor schermlezer- of echt mobiel toetsenbordgedrag.
