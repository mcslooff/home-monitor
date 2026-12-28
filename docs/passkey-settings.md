# Passkeys instellen en eenvoudiger rollenbeheer (#136)

De uitrolgegevens hieronder beschrijven de afzonderlijk goedgekeurde #136-uitrol,
waarbij beide functies uit bleven. De eigenaar heeft ze daarna ingeschakeld en
Chrome op Windows/Windows Hello en Chrome op Android als werkend gevalideerd.
Zie [de #122-clientmatrix en het volgende uitrolplan](passkey-acceptance.md).

## Gebruik

Ga als ADMIN op `https://pai01.home:8443` naar **Beheer → Passkeys instellen**.
De pagina toont de actuele, opgeslagen status en biedt twee onafhankelijke keuzes:

- **Nieuwe passkeys registreren**: gebruikers kunnen via **Mijn passkeys** na
  wachtwoordbevestiging een eigen passkey toevoegen.
- **Inloggen met passkeys**: de HTTPS-loginpagina biedt **Aanmelden met passkey**.

Vul je huidige beheerderswachtwoord in en kies **Instellingen opslaan**.
Er is geen generieke bevestigingscheckbox. De pagina werkt zonder JavaScript;
het daadwerkelijk gebruiken/toevoegen van een passkey vereist wel JavaScript
en een geschikte browser/authenticator. Wachtwoordlogin blijft beschikbaar.

Uitschakelen verwijdert of herstelt geen credentials, accounts of rollen en
beëindigt geen bestaande ingelogde sessies. **Mijn passkeys** blijft zichtbaar
voor USER/ADMIN, ook wanneer beide functies uitstaan, zodat bestaande passkeys
bekeken, hernoemd en ingetrokken kunnen worden.

Op **Rollen wijzigen** zijn de generieke bevestigingscheckbox en het blok
**Gevolgen voor toegang en metingen** verwijderd. Rollen worden direct met
**Rollen opslaan** bewaard. CSRF, eenmalige formuliernonces, rolvalidatie,
zelfbescherming en de laatste-ADMIN-regel blijven gelden. Andere acties, zoals
accountverwijdering en volledig credentialherstel, zijn niet vereenvoudigd.

## Opslag en opstart

De additieve migratie **V13** maakt `passkey_feature_control` aan. De bestaande
V1–V12-bestanden worden niet gewijzigd. De tabel bevat één rij met twee booleans
en een monotone configuratierevisie.

Bij de eerste applicatiestart met een lege tabel worden
`passkeys.registration.enabled` en `passkeys.login.enabled` gebruikt als
**initiële waarden** (beide standaard `false`). Daarna zijn de opgeslagen
beheerkeuzes leidend; andere environmentwaarden overschrijven die niet bij
een herstart. Een lege rij is dus geen stille fallback naar enabled.

Wijzigingen controleren de huidige ADMIN-rol, accountstatus, sessierevisie en
het huidige eigen wachtwoord binnen dezelfde lifecycletransactie als andere
identitymutaties. Het formulier vereist CSRF, eenmalige nonce en de vaste
HTTPS-origin. Een verouderde formulierrevisie geeft een conflict in plaats van
de keuze van een andere beheerder te overschrijven.

Nieuwe ceremonies krijgen de configuratierevisie mee. Voltooiing controleert
beschikbaarheid en revisie onder de lifecyclelock vóór credentialopslag of
gebruiksregistratie. Na uit/weer aan moet een nieuw verzoek worden gestart;
een oude challenge wordt niet opnieuw geldig. Een echte wijziging van een
van de twee schakelaars maakt alle oude pending ceremonies ongeldig; opnieuw
opslaan van identieke waarden doet dat niet.

Bij onbeschikbare configuratie verschijnen geen registratie-/loginopties;
wachtwoordlogin en gewone navigatie blijven mogelijk. Er ontstaat geen
passkeylogin op basis van een gecachete enabled-waarde.

## Uitrol en herstelgrenzen

De eigenaar heeft commit, push, PR en lokale deployment apart goedgekeurd.
Codecommit `771bed173302cf9289a4c6925c3b740cd2418dd8` is op **28 december 2026**
naar `home-monitor-dev` uitgerold als
`localhost/home-monitor:settings136-771bed173302`, met **schema V13**.
De uitrol schakelt **niets automatisch in**: registratie en passkeylogin blijven
uit. Live activering is een afzonderlijke beheerderskeuze; controleer daarbij
ook de bestaande private HTTPS-proxy en authenticatorcompatibiliteit.

Controleer vóór uitrol de runtimeprivileges: naast de al bestaande database-
`CREATE`/`SELECT`/`INSERT`-rechten is `UPDATE` op uitsluitend
`homemonitor.passkey_feature_control` nodig. Bij een nog ontbrekende tabel kan
een DBA vooraf onderstaande tabelgrant vastleggen; `CREATE` heeft het huidige
devaccount al op databaseniveau. De migratie blijft verantwoordelijk voor het
aanmaken van de tabel:

```sql
GRANT CREATE, UPDATE ON homemonitor.passkey_feature_control TO 'home_monitor'@'%';
```

Dit is geïsoleerd met MariaDB 11.8 bevestigd terwijl de tabel nog niet bestond.
Geen breed database-`UPDATE` of `GRANT OPTION` nodig. Het devaccount kan deze grant
niet zelf geven; de eigenaar heeft de beperkte toevoeging apart goedgekeurd en
uitgevoerd vóór de #136-uitrol.

Neem de nieuwe tabel mee in volledige backups en in eventuele
behoud-/restorevergelijkingen. Een restore herstelt ook de beschikbaarheidskeuzes.
Controleer deze vóór heropening van verkeer. Verwijder geen migratiehistorie,
credentials of revisies om een instelling te wijzigen.

Een eventuele artifactrollback naar de V12-binary mag de V13-tabel niet
verwijderen. De oudere binary kent deze beheerschakelaars niet en gebruikt zijn
oude opstartflags; controleer die afzonderlijk en stop eerst de nieuwe writer.
Geen impliciete database-downgrade of restore over live data.

### Bewijs van de goedgekeurde lokale uitrol

- [PR #137](https://github.com/mcslooff/home-monitor/pull/137) staat open; geen
  automatische merge. Beide hosted CI-builds en dependencyreview op codecommit
  `771bed1` zijn groen.
- Het runtimebasisimage, effectieve environment, gebruiker/keep-id, netwerk,
  mounts, limieten en cookie-/proxyinstellingen zijn behouden. Alleen de exact
  volledig geteste JAR en revisionlabel zijn vervangen.
- De twaalf bestaande migratiebestanden zijn byte-identiek. Een versleutelde
  preflightbackup is op een netwerkgeïsoleerde MariaDB hersteld. De nieuwe binary
  migreert naar V13 zonder bestaande tabelinhoud te veranderen; de nieuwe
  configuratierij bevat `false`, `false`, revisie `0`.
- Ook de concrete vorige V12-binary is op de geïsoleerde V13-database gestart,
  zonder datawijziging. Dit toetst artifactrollback, niet een schema-downgrade.
- Voor omschakeling is de oude app graceful gestopt met
  `drained=true pending=0`. Een tweede coherente versleutelde backup is opnieuw
  geïsoleerd hersteld en exact vergeleken, gevolgd door een nieuwe V13-startproef.
- **166776 bestaande meetrijen** zijn inhoudelijk behouden, naast accounts,
  rollen, MQTT-identiteiten/grants/reserveringen, passkeytabellen, weatherhistorie,
  berekeningscheckpoint en de oorspronkelijke Flyway-history. De bestaande
  KNMI-importer blijft ongewijzigd ingeschakeld; latere succesvolle import heeft
  alleen zijn normale voortgang/volgende poging bijgewerkt en nieuwe historie
  toegevoegd. Die voortgang is afzonderlijk van historische databewaring getoetst.
- Vertrouwde HTTPS-wachtwoordlogin/logout, sessie-ID-wissel en
  Secure/HttpOnly/SameSite=Lax/host-only rootcookie zijn met én zonder JavaScript
  gecontroleerd. De nieuwe instellingenpagina en vereenvoudigde rollenformulieren
  zijn read-only bezocht; geen live rollen, credentials of instellingen gewijzigd.
  HTTP-/HTTPS-Basic-GETs slagen; de MQTT-listener is zonder publicatie gecontroleerd.
- Tijdens de eindcontrole zijn **21 normale nieuwe sensormetingen** ontvangen;
  geen kunstmatige meet-/MQTT-publicaties. De tijdelijke restorepod met datavolume,
  losse credential-/JAR-kopieën en tijdelijke NSS-browsertrust zijn opgeruimd.
  Beide passkeytabellen bevatten nog nul rijen; registratie/login blijven uit.
- De bestaande publieke CA- en leaf-fingerprints zijn gecontroleerd. Geen private
  CA-/serversleutels gelezen, TLS-verificatie uitgezet, DNS/proxy gewijzigd of
  globale browsertrust toegevoegd. Bij-Houden en de Home Monitor-proxy hebben
  dezelfde procesidentiteiten/starttijden als vóór de uitrol.

De vorige container
`home-monitor-dev-before-settings136-20261228t083913z` en beide versleutelde
backups blijven behouden, samen met de beschermde herstelsleutel. Het private
deploymentrecord staat onder
`~/.local/state/home-monitor/backups/deployment-settings136-20261228T083913Z.json`.
Dit is geen off-host disaster-recovery-, reboot- of echte-authenticatoracceptatie.

## Verificatie

De gerichte verificatie slaagt: **18 unit-/policytests en 20 integratie-/
browsertests**, inclusief disposable MariaDB-opslag/herstart/rollback en de
vertrouwde HTTPS-browserfixture. Ook de zes Python CI-contracttests slagen.

De eerste volledige `clean verify` had **248 groene unit-/policytests**.
De nieuwe passkeybrowser-, opslag- en MVC-controles slaagden eveneens. Vier
oudere verwachtingen faalden: drie vaste aantallen resterende migraties telden
V13 nog niet mee, en de navigatietest verwachtte de nu altijd zichtbare link
**Mijn passkeys** nog niet. Deze verwachtingen zijn aangepast zonder checks
over te slaan of productiegedrag daarvoor te wijzigen. De tweede volledige
poging draaide alle **160 integratie-/browsertests**: 158 slaagden, twee
schema-versieasserties in de nu bereikte meet-/weeropslagtests verwachtten nog
V12 in plaats van V13. Ook die verwachtingen zijn aangepast. De gerichte
hercontrole slaagt. De afsluitende ongefilterde **`clean verify` slaagt in
10:56: 248 unit-/policytests en 160 integratie-/browsertests, samen 408 tests,
zonder failures, errors of skips**. Checkstyle en de bestaande JS-/coverage-
buildstappen slagen eveneens.

Logs: `/tmp/opencode/136-focused-verify.log`,
`/tmp/opencode/136-clean-verify.log` (eerste volledige poging) en
`/tmp/opencode/136-clean-verify-final.log` (tweede volledige poging) en
`/tmp/opencode/136-migration-recheck.log` (gerichte migratiehercontrole).
De volledig geslaagde run staat in
`/tmp/opencode/136-clean-verify-complete.log`.
Geen live account-/credentialmutaties of brokerproeven.
