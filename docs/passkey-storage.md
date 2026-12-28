# Passkeyopslag en accountlifecycle (#119)

Deze stap voegt **alleen opslag en applicatie-use-cases** toe conform
[het passkeycontract](passkey-contract.md). Geen nieuwe browserroutes,
registratie-/loginfilters, wachtwoordvervanging of passkeyactivering.
Live database-, account- en deploymentwijzigingen vallen buiten deze wijziging.
Dit beschrijft de historische #119-stap. De latere browserimplementatie en
client-/regressieacceptatie zijn gebundeld bij [#122](passkey-acceptance.md).

## Schema en binding

Flyway **V12** voegt twee InnoDB-tabellen toe en verandert geen bestaande tabel
of rij:

- `passkey_user`: eenmaal een willekeurige **32-byte** opaque handle bij een
  bestaande HTTP-account-ID, uniek en onafhankelijk van de gebruikersnaam.
- `passkey_credential`: wereldwijd unieke binaire credential-ID (1–1023 bytes),
  vaste handlebinding, publieke COSE-sleutel, de door Spring Security vereiste
  registratievelden (`attestationObject` en `attestationClientDataJSON`),
  begrensde transports, UV-/backupflags, signcounter, label en lifecycletijden.

Er worden geen privésleutels, biometrie, PINs, assertion-/registratie-enveloppen
of volledige authenticatieresponses opgeslagen. De twee registratievelden zijn
wel gevoelig correlatiemateriaal en onderdeel van dezelfde beschermde backup.
Het opslagmodel bevat geen sessies of herauthenticatiebewijzen.

Handle- en credentialinserts zijn insert-only, niet een gebruikersnaamgestuurde
upsert. Een credential-ID wordt ook na intrekking nooit opnieuw geregistreerd.
Een handle verandert niet bij een label-, wachtwoord- of accountnaamwijziging.
Nieuwe accounts krijgen een eigen ID en handle; er is geen provisioning op basis
van een ontvangen user handle. De bestaande reservering van verwijderde
gebruikersnamen blijft intact.

## Autorisatie, begrenzing en transacties

`PasskeyStorageService` is de applicatiegrens:

- Beheer gebruikt uitsluitend server-side `PasskeyAccess`: eigen account-ID,
  sessierevisie en recente herauthenticatie. Dit object is **geen request-DTO**.
  Een toekomstige controller mag het niet rechtstreeks uit JSON/formulieren
  deserialiseren. De ceremonylaag moet eerst de eigen gecontroleerde sessie en
  het wachtwoord of de eigen UV-assertion verifiëren.
- Account moet nog bestaan, enabled zijn en USER en/of ADMIN hebben. SENSOR-only
  geeft geen passkeytoegang. Revisie en bewijs worden opnieuw gecontroleerd;
  bewijs is minder dan vijf minuten oud, niet in de toekomst. Bewijs via een
  passkey moet nog naar een actieve eigen credential verwijzen.
- Maximaal tien actieve credentials per account; de query is op tien begrensd.
  Labels bevatten 1–64 Unicode-codepoints, geen controltekens of ongeldige losse
  surrogates. Binaire grenzen volgen #113; materiaal wordt defensief gekopieerd.
- Mutaties en actuele reads delen **de bestaande account-administration-lock**
  en `REQUIRES_NEW`-transactie. Lockvolgorde: administratieguard → account/
  handle/credential. Geen afzonderlijke lockvolgorde naast accountverwijdering.
  Dit serialiseert ook accounts onderling: bewust eenvoudig voor dit private
  systeem. Bestaande database-/pooltimeouts blijven gelden; timeout betekent
  een mislukte operatie, nooit een succesvolle login uit cache.
- Inserts zijn geen updates. Gebruik, label en intrekking hebben daarnaast een
  expliciete versievoorwaarde en `revoked_at IS NULL`; er is geen fallback-insert
  als een update nul rijen wijzigt.
- `authenticate` laadt binnen die grens de actuele credential, bijbehorende
  account en webrollen. De toekomstige ceremonyadapter voert de gevestigde
  libraryverificatie uit in de callback. Alleen daarna worden counter,
  UV-/backupstate en last-used bijgewerkt. Dit is **geen** nieuwe crypto-,
  signcounter- of signatureverifier.
- Verificatie, lookup- of schrijffouten geven geen principal terug. Een
  geretourneerde accountprincipal draagt de actuele sessierevisie; toekomstige
  browserlogin moet dezelfde `StoredUserDetails`-/sessiecontroles gebruiken.
  Een intrekking na commit kan die revisie meteen ongeldig maken.

`PasskeyRecordMapper` vertaalt de registratievelden naar/van de BOM-beheerde
Spring Security WebAuthn-module. De echte 7.2.1-API is tijdens compilatie de
bron van waarheid; de geraadpleegde Context7-documentatie kon geen exacte
versiematch garanderen. `last_used_at` blijft bij registratie null; voor de
libraryweergave wordt dan de registratietijd gebruikt. Er is bewust geen
algemene `UserCredentialRepository.save`-bean die een oude credential kan
upserten. De transactioneel begrensde ceremonyadapters volgen in #120/#115.

## Lifecycle en opruiming

| Gebeurtenis | Gedrag |
| --- | --- |
| Wachtwoordreset via bestaande UI/JSON | Passkeys blijven; bestaande sessierevisieverhoging blijft |
| Lock of verlies USER/ADMIN | Gegevens blijven; actuele controle verhindert browserauthenticatie |
| Label wijzigen | Alleen eigen actieve credential; versie omhoog, geen sessierevisiewijziging |
| Intrekken | Registratiemateriaal, transports en label wissen; tombstone met ID/handle/tijden/status behouden; sessierevisie in dezelfde transactie verhogen |
| Laatste passkey intrekken | Alleen met recente wachtwoordbevestiging, niet alleen met eigen passkeybewijs |
| Account verwijderen | In bestaande delete-transactie eerst alle actieve passkeys intrekken/materiaal wissen; accountbinding van handle wordt door FK null; handle en credential-ID blijven gereserveerd |
| Expliciet volledig credentialherstel | Verse ADMIN-wachtwoordcontrole, alle actieve passkeys intrekken, wachtwoord vervangen en revisie eenmaal verhogen in dezelfde lifecycletransactie; status/rollen behouden |

De bestaande self-/laatste-ADMIN- en username-reserveringsregels veranderen niet.
De [beheer-/herstelstap #121](passkey-management-recovery.md) ontsluit eigen
beheer en expliciet volledig herstel; gewone wachtwoordreset behoudt passkeys.
Meetgeschiedenis, MQTT-identiteiten en grants worden niet gewijzigd.
Mislukken van opruiming of accountdelete rolt de gezamenlijke transactie terug.
Een directe SQL-delete of oude artifact kent de nieuwe opruimingscode niet:
de FK ontkoppelt dan nog steeds de handle, zodat een oude credential **niet**
kan aanmelden. Het reguliere pad is de bestaande accountadministratie; directe
SQL is geen ondersteund beheerpad.

## Backup, rechten en herstel

- Neem **beide** passkeytabellen op in dezelfde consistente databasebackup als
  `http_user`, rollen en `session_revision`. Bewaar handles exact als binaire
  waarden; genereer ze niet opnieuw bij herstel.
- Ook ingetrokken ID-/handletombstones horen in backup/restore: verlies hiervan
  verwijdert de blijvende reserveringen. Geen losse export naar CSV/logs of
  reproductie van credentialmateriaal in incidentrapporten.
- De runtime heeft alleen de benodigde SELECT/INSERT/UPDATE- en bestaande
  accountadministratierechten nodig. Handles en tombstones worden niet normaal
  verwijderd. Flyway vereist afzonderlijk de rechten voor de additieve DDL;
  waar de huidige deployment één DB-account gebruikt, is dit geen claim dat
  migratie- en runtimerechten al gescheiden zijn.
- Herstel een backup eerst in een **disposable** database en vergelijk de
  accountbinding, tombstones, metadata en bestaande meetgegevens. Een oudere
  backup kan na de backup ingetrokken passkeys opnieuw bevatten. Vóór
  passkeyactivering moeten die intrekkingen worden gereconcilieerd of de
  teruggezette passkeys worden ingetrokken en opnieuw geregistreerd.
- Artifactrollback laat schema V12 staan. **Geen schema-downgrade**, Flyway
  history-edit of automatische tabelverwijdering. De vorige artifact gebruikt
  de nieuwe tabellen niet; wachtwoord/Basic/MQTT blijven zijn bestaande paden.
  Oude code kent geen passkeys en geen nieuwe purge bij accountverwijdering.
  Passkeys blijven daarom uit tijdens rollback/herstel.
- Spring/Flyway kan met een oudere artifact onbekende toekomstige migraties
  melden of afhankelijk van de validatieconfiguratie startup blokkeren. Test
  de concrete vorige artifact in een herstelde database; verander productie-
  validatiebeleid niet blind om startup af te dwingen.

## Verificatiegrenzen

Policy-unitcases controleren begrenzing, actuele account-/revisie-/eigenbinding,
herauthenticatie en fail-closed gedrag. Gerichte disposable-MariaDB-tests
controleren duurzame opslag, lifecycle, uniekheid en gelijktijdigheid.
Geen live account-/databasemutaties en geen netwerk-aanvalstests.
Echte WebAuthn-ceremonies, browsercontextopslag en devices volgen in de
implementatie-/acceptatietickets; een opslagtest bewijst geen passkeylogin.

Gericht lokaal uitgevoerd:

- **9** policy-/architectuurchecks: geslaagd.
- **18** MariaDB-tests (`PasskeyStoreIT`, `PasskeyMigrationIT`, `IdentityStoreIT`):
  geslaagd, inclusief heropenen, metadata tot de afgesproken binaire grenzen,
  intrekking plus sessierevisie/rollback, accountdelete en reserveringen,
  gelijktijdige registratie op de limiet en gebruik naast intrekking.
- V11→V12 voert één nieuwe migratie uit; snapshots van bestaande accounts,
  rollen, MQTT-identiteiten/grants, meetdata en administratieguards zijn gelijk.
  Een tweede migrate voert niets uit.
- Met uitsluitend de oude V1–V11-migratieresources accepteren de huidige,
  ongewijzigde Flyway-dependencies schema V12 zonder downgrade. Dit is bewijs
  voor migratie-/validatiecompatibiliteit, niet een volledige boot-/browserproef
  van een afzonderlijk oud artifact.
- De volledige **192 unit-/architectuurtests** zijn geslaagd.
- Regressies voor bestaande HTTP-security (**36**), meetopslag (**10**),
  berekeningsbackfill (**1**) en weeropslag (**11**) zijn geslaagd. Twee
  weersnapshotchecks zijn aangepast om uitsluitend de oorspronkelijke V9-tabellen
  te vergelijken, niet de nieuwe lege passkeytabellen, en gericht opnieuw groen.
- De brede `verify`-run werd tijdens de browserfixture door een herstart van de
  agentserver afgebroken. Er wordt daarom geen geslaagde volledige `verify`
  geclaimd. Afgeronde tests zijn behouden; de afzonderlijk hervatte
  browsercontrole (**20 tests**) is geslaagd met begrensde heap en tijdelijke
  bestanden op schijf wegens lokale geheugen-/tmpfsdruk.
- Totaal over de afgeronde runs: **192 unit-/architectuurtests en 96 gerichte
  integratie-/browsertests**, zonder dubbel tellen van de twee herhaalde
  weersnapshotchecks. Eigen disposable containers zijn na afloop opgeruimd;
  andere bestaande containers en live diensten zijn niet gewijzigd.
