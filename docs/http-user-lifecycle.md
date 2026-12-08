# HTTP-accountlifecycle (#43)

De frameworkvrije `UserAdministrationService` levert create/list/rollen/reset/
lock/unlock/delete voor HTTP-gebruikers en machineaccounts. De JSON-adapter
vereist ADMIN en gebruikt het stabiele actor-ID uit `StoredUserDetails`, nooit
uit requestdata. De [browserschermen uit #46](http-user-admin-ui.md) gebruiken
dezelfde use-cases en een veilige detail-summary, zonder aparte accountstore.

## Regels en transacties

- Eigen delete, lock en verwijderen van de eigen ADMIN-rol zijn conflicten,
  ook met meerdere beheerders. Eigen passwordreset is toegestaan.
- Iedere mutatie gebruikt de bestaande gedeelde administration-rijlock met een
  nieuwe transactie. Laatste-enabled-ADMIN-controle en wijziging zijn atomair,
  ook over applicatie-instanties heen. Disabled ADMINs tellen niet mee.
- Delete reserveert eerst de naam en verwijdert daarna account en afhankelijke
  rollen; beide stappen committen of rollen samen terug. Er is geen
  measurement- of MQTT-mutatie. Een HTTP-account-ID is geen measurement-device-ID.
- Lock/unlock is exact `enabled=false/true`. Reset en rolwijziging behouden
  de status; reset behoudt ook rollen. Alleen echte status-/rolwijzigingen en
  iedere reset verhogen de persistente sessierevisie.
- Basic controleert volgende aanvragen opnieuw. Browsers controleren account-ID,
  actuele status/rollen en revisie; delete trekt bestaande logins bij de volgende
  beschermde request in. Reeds lopende requests worden niet afgebroken.
  Een vertrouwde adapter autoriseert de actor; het applicatiebeleid vervangt
  die authenticatie/autorisatie niet.

## JSON

Bestaande payloads blijven gelijk. Nieuw: `DELETE /admin/users/{id}` met Basic
ADMIN en `Content-Type: application/json`, zonder body; succes `204`.
Ontbrekend account `404`, policy-/naamconflict `409`, opslag-/transactiefout `503`
met bestaande veilige foutresponsen. DELETE herhalen na succes geeft `404`.
De bestaande CSRF-afbakening blijft gelden: alleen expliciete JSON-API-mutaties
zijn uitgezonderd; browserformulieren zijn niet uitgezonderd.

## V8 en beheer

`V8__reserve_deleted_http_usernames.sql` voegt uitsluitend
`http_user_reservation(username)` toe, zonder hashes/secrets of verwijzing naar
een verwijderd account. Insert-only reservering; hoofdlettergevoelig binnen de
HTTP-namespace, onafhankelijk van MQTT. Create én lege-store-bootstrap weigeren
gereserveerde namen. Geen rename, release of restore.

Vóór een afzonderlijk goedgekeurde uitrol: volledige backup inclusief
reserveringen en restorecontrole; migratieprivileges en runtime SELECT/INSERT
op de nieuwe tabel, plus DELETE op account/rollen. Meng na deletes geen oude en
nieuwe identity-writers: oude code kent de reserveringen niet. Een oude image
terugzetten maakt permanente reserveringen niet veilig afdwingbaar; kies een
voorwaartse reparatie of expliciet beoordeeld herstel. Een database-restore
verliest latere metingen en accountwijzigingen.

Er is voor #43 geen live database of deployment gebruikt. Verificatie gebruikt
de bestaande disposable MariaDB-fixtures, policy-unitcases en securityregressies.
Geen nieuwe MQTT-netwerkprobes; Moquette en de geaccepteerde beperkingen blijven
ongewijzigd.

## Verificatie (6 december 2026)

- `mvn -B clean verify` met de gedocumenteerde rootless-Podman-testconfiguratie:
  **114 tests geslaagd** (62 unit/architectuur + 52 integratie), nul
  failures/errors/skips en nul Checkstyle-overtredingen.
- Policy: eigen delete/lock/demote ook met tweede ADMIN, laatste-enabled-ADMIN,
  disabled ADMIN, onbekend account, gereserveerde create/bootstrap en revisies.
- MariaDB: insert-only en hoofdlettergevoelige HTTP-reserveringen na heropenen,
  onafhankelijke MQTT-namespace, rollback van delete/reservering/rollen en
  volledige rolverwijdering na commit.
- HTTP/security: ADMIN-only JSON-delete, veilige 404/409, Basic-intrekking,
  browserintrekking na echte lifecycle-delete, lock→unlock en passwordreset,
  behoud van meetgeschiedenis én gelijknamige MQTT-identiteit.
- Gelijktijdig delete versus lock/demote en lock versus lock laten precies één
  enabled ADMIN over. V4→V8 behoudt bestaande data; packaged-restart-,
  replay-/opslag- en bestaande MQTT-regressies blijven groen.
- Markdownlinks en `git diff --check` geslaagd. Geen nieuwe browserscreens of
  interactieve Chromium-check voor #43; browserregressies gebruiken MockMvc.

De eerste volledige poging miste de Podman-socketconfiguratie; de daaropvolgende
integratierun vond een ontbrekende DELETE-autorisatieroute. Deze is hersteld en
zowel de gerichte suite als de volledige clean-run zijn daarna geslaagd.
