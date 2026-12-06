# MQTT-lifecycle en begrensd grantbeheer — #44

Implementeert R3–R5 uit het [goedgekeurde beheercontract](admin-ui-contract.md)
voor MQTT. HTTP-accountdelete/reserveringen horen bij #43; schermen bij #45.
Moquette blijft ongewijzigd. Geen volledige topicisolatie of lossless delivery.

## Contract en API

De ADMIN-only Basic/JSON-adapter biedt naast provisioning, status en rotatie:

- `PUT /admin/mqtt-identities/{id}/grants`: `{"deviceId":"room","permission":"SUBSCRIBE"}`.
- `DELETE /admin/mqtt-identities/{id}/grants`: dezelfde body.
- `DELETE /admin/mqtt-identities/{id}`: body `{}`.

Alle mutaties vereisen `Content-Type: application/json` en een body; gewone
browser-/UI-mutaties blijven CSRF-beveiligd. De UI kan de frameworkvrije services
direct hergebruiken. Geen vrije topictekst: `deviceId` bepaalt het concrete topic
`sensors/{deviceId}/measur`. Summaries en delete-resultaten bevatten geen secrets
of hashes en zijn no-store; rotatie blijft de bestaande eenmalige uitgifte.

DEVICE kan alleen eigen PUBLISH beheren. SERVICE-SUBSCRIBE betreft uitsluitend
geprovisioneerde DEVICE-topics, ook disabled apparaten. Nieuwe SERVICE-PUBLISH
vereist precies het ingeschakelde producer-topic van een bestaand DEVICE.
Een reeds aanwezige producergrant mag na config-opt-out wel worden ingetrokken.
Een ontbrekende/out-of-config PUBLISH-grant kan niet worden toegevoegd of via
revoke als een toegestane grant worden behandeld. Revoke verruimt geen rechten.
Producer-opt-out stopt de Camel-producer, maar verwijdert geen opgeslagen grants;
gebruik expliciet revoke als ook bestaande SERVICE-publishrechten moeten vervallen.

Add van een bestaande grant is idempotent, zonder disconnect/generatieverhoging.
Revoke stopt eerst de broker, neemt dan de exclusieve MQTT-beheertransactie en
controleert de actuele toestand opnieuw. Een werkelijke verwijdering verhoogt
de generatie; ontbrekende toegestane grant is een no-op, maar gebruikt nog steeds
de stop/commit/start-barrière. Status, hash en andere grants blijven behouden.

Delete reserveert username en DEVICE-ID en verwijdert credentials/eigen grants.
DEVICE-delete ruimt ook beide grantsoorten op zijn topic bij SERVICE-accounts op;
iedere getroffen SERVICE krijgt eenmaal een hogere generatie, ook als hij disabled
is. Het delete-resultaat bevat `deletedId` en `affectedIdentities` met hun actuele
grants/client-ID's. Verwijdering van een SERVICE raakt andere identiteiten niet.
Alles gebeurt in dezelfde beheertransactie en brokerbarrière.

## Provisioning en historie

V7 voegt alleen `mqtt_identity_reservation` toe: hoofdlettergevoelige username-PK
en unieke optionele DEVICE-ID, zonder FK, secret, hash of herstel/vrijgave-API.
Reserveren is INSERT-only: een dubbele naam mag een oude reservering niet
overschrijven. Het runtime-account heeft `SELECT`/`INSERT` nodig op deze tabel.
Flyway blijft eigenaar van schemawijzigingen; V1–V6 worden niet gewijzigd.

Alle nieuwe MQTT-identiteiten controleren gereserveerde usernames. Nieuwe DEVICE-
provisioning weigert ook gereserveerde DEVICE-ID's en reeds aanwezige metingen
voor die ID (`409`), bijvoorbeeld uit HTTP-ingestie. Geen credentialoperatie
schrijft naar `measurement`; bestaande waarden, sleutels en ontvangsttijden blijven
behouden. Reserveringen blijven ook na delete zonder ooit ontvangen metingen bestaan.

Nieuwe SERVICE krijgt defaults voor bestaande DEVICE-topics; een nieuw DEVICE
voegt alleen zijn eigen nieuwe topic toe aan bestaande SERVICE-accounts. Een revoke
op een oud topic blijft weg bij andere provisioning, enable, rotatie en restart.
Een nieuwe SERVICE is wel een nieuwe uitgifte met de getoonde defaults, geen
voortzetting van een verwijderde account. Dit is geen opt-out voor toekomstige topics.

De bestaande HTTP SENSOR-API blijft bron-ID's accepteren en neemt de MQTT-
administration-lock niet. De history-check is een provisioningcontrole, geen
nieuwe per-device HTTP-binding, globaal bronregister of garantie tegen alle
gelijktijdige HTTP-insert/provisioningraces.

## Onderbreking en herstel

Revoke/delete/disable/rotatie kunnen **alle** MQTT-clients disconnecten en
ongecommitte berichten/in-memory queues verliezen. Grant-add start geen
subscriptions of Camel-routes. `MQTT_CONSUMER_TOPICS`, producer-opt-in,
`MQTT_CLIENT_ID` en externe credentialbestanden worden nooit door deze API aangepast.
Na een generatieverhoging moeten betrokken SERVICE-clients hun basis-ID bijwerken;
hun secret is niet geroteerd. Bij DEVICE-delete kan ook een geconfigureerd
producerdoel verdwijnen: pas de externe producer-/consumerconfiguratie bewust aan.

- `400`: ongeldige combinatie/invoer; `404`: account of grantdoel ontbreekt.
- `409`: live/gereserveerde naam/ID of bestaande devicegeschiedenis.
- Opslagfout of onzekere commit: `503`, listener kan gesloten blijven.
- Mislukte brokerstart **na commit**: `503`, maar de mutatie blijft gecommit.
  Inspecteer daarna metadata en herstel de broker volgens het
  [runbook](operations.md); concludeer geen rollback uit een foutresponse.
- Delete na zo'n commit opnieuw uitvoeren geeft `404`; dat herstart de broker
  niet. Geen blinde retries of automatische restore. Gebruik expliciet
  operatorherstel/appherstart en lees de nieuwe SERVICE-client-ID's via de lijst.
- Een doel kan na de eerste validatie door een gelijktijdige beheeractie
  verdwijnen. De hercontrole binnen de barrière kan dan `404` geven nadat de
  listener al gestopt is; ook zo'n response bewijst geen brokerbeschikbaarheid.

Maak vóór een geautoriseerde uitrol een coherente backup van de volledige
applicatiedatabase inclusief reserveringen. Meng na deletes geen oude en nieuwe
schrijvers: oude code negeert de reserveringen en kan ID-/naamhergebruik toelaten.
Geen automatische schema-downgrade, tombstone-delete of herstel over waardevolle
meetgeschiedenis. Deze implementatie autoriseert geen uitrol of live accountmutaties.

## Verificatie

Gerichte tests dekken de grantmatrix policy-only, permanente/casegevoelige
reserveringen, INSERT-only gedrag, geen impliciete grantreparatie, delete/
provisioningconcurrency, historiebehoud, volledige transactionele rollback en
gecommitte delete bij falende brokerherstart. Normale MQTT-tests gebruiken alleen
toegestane reconnect/subscription/eigen-topic-publicatie na expliciet herstel
van de grant; geen verboden topicoperaties op de draad.

Geen cross-device publicatie, wildcard subscription, ongeautoriseerde retained
write of broker-bypass-tests toegevoegd. De geaccepteerde brokergrenzen blijven
verificatiegaten, geen geslaagde isolatieclaims. Actuele Maven-resultaten worden
hieronder vastgelegd; geen live installatie gebruikt voor tests.

Volledige lokale verificatie op 6 december 2026:

- **`mvn -B clean verify`: 106 tests** (59 unit/architectuur, 47 integratie),
  nul failures/errors/skips en nul Checkstyle-overtredingen; build geslaagd.
- De tests bevestigen ook actuele grantmetadata na revoke. De standaard JPA-
  delete slaat het bestaande insert-only grantmodel over; verwijderen gebruikt
  daarom een expliciete repository-`@Query`, met een regressiecheck op DB-toestand.
- JaCoCo: **93,6% regels** (893/954), **81,4% branches** (371/456),
  **95,5% methoden** (294/308), **94,6% instructies** (4875/5155).
  Packaged child-JVM's blijven niet geïnstrumenteerd.
- Markdownlinks en `git diff --check` geslaagd.
- Log buiten Git: `/tmp/opencode/home-monitor-44-full-verify.log`.
- Geen V7-migratie, account-/grantmutatie of deployment op de lokale devomgeving
  uitgevoerd. De tests gebruikten uitsluitend de bestaande disposable fixtures.
