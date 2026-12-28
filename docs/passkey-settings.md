# Passkeys instellen en eenvoudiger rollenbeheer (#136)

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

Dit werk schakelt **niets live in** en is nog niet gedeployd. De bestaande
devinstallatie blijft op V12 met registratie/login uit. Live activering en
deployment vereisen afzonderlijke toestemming; controleer daarbij ook de
bestaande private HTTPS-proxy en authenticatorcompatibiliteit.

Neem de nieuwe tabel mee in volledige backups en in eventuele
behoud-/restorevergelijkingen. Een restore herstelt ook de beschikbaarheidskeuzes.
Controleer deze vóór heropening van verkeer. Verwijder geen migratiehistorie,
credentials of revisies om een instelling te wijzigen.

Een eventuele artifactrollback naar de V12-binary mag de V13-tabel niet
verwijderen. De oudere binary kent deze beheerschakelaars niet en gebruikt zijn
oude opstartflags; controleer die afzonderlijk en stop eerst de nieuwe writer.
Geen impliciete database-downgrade of restore over live data.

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
