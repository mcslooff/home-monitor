# Beheerder-handoff en uitrolvoorbereiding (#48)

De beheerinterface uit #40 is beschikbaar voor het private, vertrouwde netwerk:
HTTP-gebruikers/clients, MQTT-identiteiten en exacte grants, met bestaande
services, actuele ADMIN-/sessiecontroles en CSRF. Het
[bedieningsrunbook](operations.md#dagelijks-browserbeheer) is het startpunt voor
de operator; [fouten en onzekerheid](operations.md#fouten-en-onzekere-uitkomst-in-de-beheerinterface)
beschrijft wanneer niet opnieuw te verzenden.

Dit issue wijzigt alleen documentatie. Het voert geen deployment, account-/
credentialmutatie of restore uit. Een merge of groene CI verleent die toestemming
niet. Het meetdashboard is de volgende **afzonderlijke** roadmapstap: geen
dashboard, historie-API of nieuwe bronintegratie als neveneffect van deze handoff.

## Overdracht aan de beheerder

- **Normale bediening:** login/logout, routes, HTTP-rollen/reset/lock/delete en
  MQTT-create/rotate/status/grants/delete staan in
  [dagelijks beheer](operations.md#dagelijks-browserbeheer).
  Gebruik de actuele detailpagina na een mutatie, niet een oude preview.
- **Tweede toegang:** richt vóór ingrijpende mutaties een tweede actieve ADMIN in,
  sla de secret veilig op en test de onafhankelijke normale login volgens het
  runbook. Dit is een expliciete accountmutatie, geen hier uitgevoerde stap.
  Een disabled ADMIN of onbekend wachtwoord is geen herstelvoorziening.
- **Sessies/HTTP-clients:** eigen lock/delete/demote is verboden; de laatste actieve
  ADMIN blijft beschermd. Passwordreset en echte rol-/statuswijzigingen trekken
  bestaande logins bij het volgende request in. Werk machinecredentials handmatig
  bij; rollen zijn niet hiërarchisch. Zie [HTTP-lifecycle](http-user-lifecycle.md).
- **MQTT-impact:** plan brokerbrede reconnect en geaccepteerd mogelijk verlies
  vóór rotatie/disable/revoke/delete. Werk secrets, generaties/client-ID's en
  Camel-topiclijsten handmatig bij; een UI-succes configureert clients niet.
  Zie [rotatie en status](operations.md#credentialrotatie-en-status) en
  [grantcontract](mqtt-lifecycle-grants.md).
- **Geheimen:** alleen een succesvolle MQTT-create-/rotatie-POST toont de secret.
  Gebruik veilige secretopslag/overdracht; verlies vraagt bewuste nieuwe rotatie,
  niet teruglezen of POST-resubmit. Zie
  [browsergegevens en diagnostiek](operations.md#secrets-browsergegevens-en-diagnostiek).
- **Herstel:** andere ADMIN eerst; anders listeners isoleren en bevoegde operator
  inschakelen volgens [operatorherstel](operations.md#7-herstel-door-een-beperkte-operator).
  Geen noodaccount, table-delete, bootstrapreset of handmatige hashreset.
- **Bewaring/compatibiliteit:** actuele coherente back-up met identity én
  measurement-historie, revisies, reserveringen, grants/generaties en Flyway-history;
  geïsoleerde restore vóór acceptatie. Zie
  [back-up/restore](operations.md#coherente-back-up-en-veilige-restore) en
  [V1–V8-compatibiliteit](operations.md#schema-en-rollbackcompatibiliteit-van-beheer).
  Geen destructieve downgrade of oude identity-writer.

De code bewaakt de laatste actieve ADMIN, niet de beschikbaarheid van diens
secret of van een tweede beheerder. De operator moet deze overdrachtsvoorwaarden
zelf bevestigen. Voor deze handoff is geen tweede live ADMIN aangemaakt of getest.

## Verificatieregister

| Bewijs | Resultaat en grens |
| --- | --- |
| #47, lokale disposable verificatie, 12 december 2026 | `mvn -B clean verify`: **139 geslaagd** (77 unit/architectuur + 62 integratie), nul fouten/skips/Checkstyle-overtredingen; 7:03 min. Zie [bewijsmatrix](admin-ui-verification.md#bewijsmatrix) |
| Vastgezette browsersmoke | Playwright Java 1.57.0, Chromium Headless Shell revision 1200; twee echte browsercases met/zonder JavaScript, 16,84 sec. Geen live accounts; geen screenshots/traces/HAR/video/storage-state |
| Security/lifecycle/compatibiliteit | Bestaande policy-, MockMvc-, MariaDB-, broker- en packaged-JAR-tests: actuele ADMIN/CSRF/HX, sessie-intrekking, laatste-ADMIN-concurrency, reserveringen, historiebehoud, normale MQTT-revocatie, ingestie/replay en herstart; niet iedere permutatie is een browsercase |
| Java-coverage van #47 | Regels 93,7%, branches 82,5%, methoden 96,0%, instructies 94,9%; geen JS/CSS/HTML-meting of nieuwe drempel |
| Hosted CI voor #47 | PR [#57](https://github.com/mcslooff/home-monitor/pull/57), head `cb191255e5ad96a7d6c0660566418fd371f391a7`: [PR-build](https://github.com/mcslooff/home-monitor/actions/runs/48967174600/job/150609534293) en Dependency review geslaagd op 12 december; dependency submission overgeslagen op PR. Daarna gemergd als `653ed6e`; dit zegt niets over een nog niet gecontroleerde main-build |
| Apart opgedragen devinstallatie, 12 december | Image `localhost/home-monitor:ui47-685bebc0fd29`, gepubliceerd commit `cb191255`; V8 ongewijzigd. Runtimeklassen/resources bytegelijk aan vorige versie; Playwright niet gebundeld. Zie het [afzonderlijke installatieregister](admin-ui-verification.md#afzonderlijk-goedgekeurde-lokale-installatie-12-december-2026) |
| Devrooktest bij die installatie | Bestaande ADMIN-login/logout, HTTP-overzicht/detail/read-only formulieren, mobiel en MQTT-overzicht geslaagd. Alle POSTs behalve login/logout geblokkeerd; dit bewijst **geen live accountmutaties of tweede-ADMIN-login** |
| Bewaring bij die installatie | Actuele versleutelde back-up op aparte MariaDB hersteld/gecontroleerd; alle 32450 bestaande meetrijen en identitygegevens behouden, 8 nieuwe normale sensorrijen na start. Geen restore over live data |
| Historische afwijking | De #45-cutover trof 1 meetrij aan, tegenover 1748 in de eerdere #44-handoff; oorzaak vóór die cutover niet onderzocht. Latere behoudchecks bewijzen alleen behoud van hun eigen bronsnapshot, geen herstel van eerder ontbrekende historie. Zie [#45-register](mqtt-admin-ui.md#afzonderlijk-goedgekeurde-lokale-uitrol-8-december-2026) |
| Niet aangetoond | Andere browsers, volledige toegankelijkheid, echte HTTPS/proxycookies, echte 30-minuten-idle, browserinterne caches/passwordmanagers, tweede fysieke node/nieuwe firmwaremigratie, externe LAN-clients, off-host back-up/key-retentie en disk-/stroomherstel |
| Brokergrenzen | Moquette 0.17 ongewijzigd: last wills buiten normale policy, bestaande subscriptions niet per aflevering opnieuw gecontroleerd. Geen complete topicisolatie, publieke geschiktheid of lossless delivery; geen uitgesloten netwerkproeven |

De lokale #47-testlogs staan buiten Git onder `/tmp/opencode/home-monitor-47-*`.
Het beschermde devrecord is
`~/.local/state/home-monitor/backups/deployment-ui47-20261212T111537Z.json`;
archief, sleutels en credentials horen niet in de repository.
De toen bewaarde vorige container/image is een kandidaat voor beoordeeld herstel,
geen geteste rollback. De snapshot bevat geen metingen na het back-uptijdstip.

## Goedkeurings- en rooktestplan voor de volgende devuitrol

**Status: plan, niet uitgevoerd door #48.** De eerder expliciet opgedragen
installatie hierboven geldt niet als doorlopende toestemming. Bij uitsluitend
deze documentatiewijziging is geen runtimevervanging nodig.

### Beslissing vóór uitvoering

- [ ] Eigenaar geeft expliciet toestemming voor exact commit/artifact/image,
      doelomgeving, onderhoudsvenster en toegestane acties. Account-/secretmutaties,
      firmwarewijzigingen en restore over waardevolle data vragen eigen toestemming.
- [ ] Leg bron/commit, JAR-/imagechecksum, configuratie- en schemawijzigingen,
      huidige versie, listeners en UID/GID/keep-id/secretrechten vast zonder secrets.
      Controleer CI voor het bedoelde commit; een lokale build is geen hosted bewijs.
- [ ] Controleer beschikbare tweede ADMIN-login en secretopslag. Ontbreekt dit,
      pauzeer ingrijpende mutaties en vraag toestemming voor inrichting.
- [ ] Beoordeel V8-/schrijvercompatibiliteit en een herstelkandidaat; bewaar huidige
      container/image/configuratie. Geen automatische downgrade of dubbele app
      met dezelfde SERVICE-basis-ID.
- [ ] Maak via goedgekeurde procedure een actuele coherente versleutelde back-up;
      verifieer decryptie en restore op afzonderlijk geïsoleerd doel. Noteer
      identity-/historie-inventaris en snapshotgrens. Regel off-host bewaring/key-
      beschikbaarheid of leg het ontbrekende disaster-recoverybewijs expliciet vast.
- [ ] Accepteer brokeronderbreking en mogelijk MQTT-verlies; plan voldoende
      stopgrace voor de 30-seconden-opslagdrain plus frameworkfasen.

### Uitvoering en rooktest binnen de verleende toestemming

1. Stop graceful; controleer `drained=true pending=0`. Bij afwijking pauzeren en
   onzekere opslag onderzoeken. Geen geforceerde stop als stilzwijgende fallback.
2. Start één beoordeelde versie met de bedoelde schema-/secretconfiguratie.
   Controleer Flyway, effectieve HTTP/MQTT-listeners, container-JARchecksum,
   keep-id en secretmount; geen ruimere binding of rechten.
3. Meld normaal aan, open HTTP- en MQTT-lijst/detail plus read-only formulieren;
   controleer lokale assets, navigatie, bruikbaarheid op mobiel en logout.
   Blokkeer muterende POSTs behalve login/logout voor deze rooktest.
   Gebruik geen screenshots/traces/HAR/video met echte accounts.
4. Controleer waar beschikbaar beide onafhankelijke ADMIN-logins zonder accounts
   te wijzigen. Test create/reset/rotate/revoke/delete met disposable data via #47,
   **niet** op live identities om de rooktest af te vinken.
5. Vergelijk bestaande identity-/rol-/grant-/generatie-/revisie-/reserveringsgegevens
   en measurement-sleutels/waarden/UTC-tijden met de snapshot. Observeer normale
   nieuwe gecommitte sensorrijen binnen het geïnventariseerde meetinterval.
   Login, PUBACK en reconnect alleen bewijzen geen opslag.
6. Controleer veilige logs op fouten/lekkage zonder credentials in zoekopdrachten
   of output te plaatsen. Geen uitgesloten brokerproeven. Een extra herstart,
   rollback of live restore is geen impliciet onderdeel van deze korte rooktest.

**Stop-/herstelbeslissing:** bij verlies van ADMIN-toegang, afwijkende data/schema,
verkeerde listeners, credentiallekkage, blijvende SERVICE-fouten of ontbrekende
verwachte metingen: pauzeer, beperk listeners zo nodig en onderzoek. Geen grants
verruimen, blinde POST-retry, oude writer starten of automatisch restore uitvoeren.
Gebruik het runbook; een nieuw herstelbesluit moet compatibiliteit en effecten op
latere data/toegang expliciet behandelen.

### Vastlegging na uitvoering

Noteer datum/toestemming, bron/commit/artifact, oude/nieuwe versie, schema,
back-up-/restorebewijs, login-/read-only rooktest, bewaarde data en nieuwe
meetrijen, veilige logbevindingen, herstelkandidaat en beperkingen. Alleen veilige
metadata/verwijzingen, geen secrets. Houd dit uitvoeringsrecord apart van het
disposable testbewijs en markeer niet uitgevoerde controles als **niet getest**,
niet als geslaagd. Meld dat bestaande browsersessies door herstart vervallen.

## Documentatiecontrole #48 (12 december 2026)

- Routes, knoppen en vervolgstappen vergeleken met de HTTP-/MQTT-UI-controllers,
  templates, browsersecurity en bestaande lifecycle-/verificatiedocumentatie.
- 78 lokale Markdown-links en ankers in README en de 14 documentatiebestanden
  gecontroleerd; vier bestaande CI-wijzigingsfiltertests geslaagd.
- `git diff --check` geslaagd. Alleen Markdown gewijzigd; geen nieuwe Maven-/
  browsersuite gedraaid. De 139 tests hierboven zijn het bestaande #47-bewijs,
  niet opnieuw uitgevoerde #48-tests.
- Geen uitrol, live login-/account-/credentialmutatie of restore uitgevoerd
  voor #48. Het eerdere afzonderlijke installatieregister is behouden.
