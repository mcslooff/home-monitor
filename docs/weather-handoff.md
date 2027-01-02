# KNMI — bediening en overdracht (#87)

Onderdeel van [#79](https://github.com/mcslooff/home-monitor/issues/79).
Dit runbook bundelt de gerealiseerde keten #80–#86 en beschrijft een **plan**
voor toekomstige handelingen. Het voert geen registratie, provisioning,
secretrotatie, checkpointmutatie, restore, live API-proef of deployment uit.
Daarvoor blijft afzonderlijke eigenaarstoestemming nodig.

## Dagelijks gebruik

- Meld aan met een bestaande actieve **USER** op `/dashboard/login`.
  `/dashboard` bevat een afzonderlijk KNMI-blok;
  `/dashboard/weather` toont alle 16 velden van de nieuwste opgeslagen
  bronmeettijd; `/dashboard/weather/history` toont één parameter.
  #181 voegt een afzonderlijke [Steadman/BOM-gevoelstemperatuur in de schaduw](apparent-temperature.md)
  toe op overzicht en brondetail, uit ongeronde `ta`, `rh` en gemiddelde wind
  `ff` van datzelfde station/tijdstip. Geen windstoot, aanvulling uit een ouder
  tijdstip of nieuwe providerrequest. Geen nieuwe historische meetparameter.
- ADMIN alleen geeft geen meettoegang. Beheer blijft ADMIN-only en de
  bestaande Basic-/SENSOR-API's accepteren de browsercookie niet als login.
  Dashboard en beheer delen één sessie en POST-logout. Een appherstart
  beëindigt die in-memory sessies; maak geen extra account voor een rooktest.
- Pagina's lezen alleen eigen opslag. Vernieuwen veroorzaakt geen KNMI-
  aanvraag. Alleen het bronoverzicht ververst automatisch; weerpagina en
  historie worden handmatig ververst en werken ook zonder JavaScript.
- Historie: standaard 24 uur, maximaal vier verstreken dagen en 600 punten.
  Kies bij 400 een kleiner venster. Expliciete grenzen zijn hele
  ISO-8601-seconden met offset, `[van, tot)`. Weergave is Europe/Amsterdam met
  UTC-offset; vier dagen is 96 uur, ook rond zomertijd.
- Controleer **bronmeettijd**, ouderdom en laatste geslaagde import apart.
  Meer dan 30 minuten bronouderdom heet verouderd. Een succesvolle lege
  response vernieuwt de importtijd, niet de bronmeettijd. Een latere ontvangst
  van een oud punt maakt dat punt niet recent. Een toekomstige meettijd
  vraagt klokonderzoek.

## Bron en meetbetekenis

Vast station **Rotterdam Airport, `0-20000-0-06344`**, circa 24 km van het
publieke dorpspunt Zuid-Beijerland. Dit is geen huissensor of gebiedsgemiddelde;
lokale wind, zicht en neerslag kunnen afwijken. Er staat geen exacte privélocatie
in de configuratie of dit contract. Het
[goedgekeurde contract v1.0](https://github.com/mcslooff/home-monitor/issues/81#issuecomment-7679544073)
en [akkoord](https://github.com/mcslooff/home-monitor/issues/81#issuecomment-7679629313)
blijven leidend bij gewijzigde station-/productmetadata.

De meettijd is het einde van het broninterval. Waarden worden exact opgeslagen;
HALF_EVEN-afronding gebeurt alleen in de presentatie.

| Veld | Eenheid | Betekenis / voorafgaand interval |
| --- | --- | --- |
| `dd` | ° | Windrichting waaruit de wind komt, gemiddelde maximaal 10 min, met MD |
| `ff` | m/s | Wind op referentiehoogte 10 m, gemiddelde maximaal 10 min, met MD |
| `ta` | °C | Luchttemperatuur op 1,50 m, gemiddelde 1 min |
| `rh` | % | Relatieve vochtigheid op 1,50 m, gemiddelde 1 min |
| `p0` | hPa | Stationsdruk, gemiddelde 1 min |
| `pp` | hPa | Druk herleid naar gemiddeld zeeniveau, gemiddelde 1 min; geen QNH |
| `R1H` | mm | Voortschrijdende neerslaghoeveelheid 1 uur |
| `rg` | mm/uur | Regenmeterintensiteit, gemiddelde 10 min |
| `dr` | s | Neerslagduur binnen 10 min, detectiedrempel volgens KNMI >0,05 mm |
| `td` | °C | Dauwpunt op 1,50 m, gemiddelde 1 min |
| `gff` | m/s | Hoogste windstoot op referentiehoogte 10 m, maximaal 10 min, met MD |
| `ss` | min | Zonneschijnduur binnen 10 min |
| `qg` | W/m² | Globale straling, gemiddelde 10 min; geen energiehoeveelheid |
| `tg` | °C | Temperatuur op 10 cm boven de grond, gemiddelde 1 min; geen bodemtemperatuur |
| `vv` | m | Zicht, gemiddelde 10 min |
| `pwc` | code | Gecorrigeerde maximumcode neerslagtype over 10 min |

MD (Marked Discontinuity) kan eerdere windsamples bij abrupte verandering
uitsluiten. De eigenaar heeft op 2 januari 2027 bevestigd dat `dd=0`
voor deze bron noord betekent, net als 360°. Overige bijzondere windcodes
blijven onbevestigd; leid uit 0° geen windstilte af. Onbekende neerslagcodes
blijven herkenbaar; 87 blijft broncode 87 (handboekgelijkstelling met 89 is
geen opslagconversie). `R1H`-intervallen overlappen: tel ze niet op tot
dagtotalen. Geen hoekgemiddelden, interpolatie of automatische weeraggregaties.

Ontbrekende rij, `MISSING_PARAMETER`, `NULL_VALUE`, `INVALID` en
`UNKNOWN_CODE` zijn verschillend; geldige nul blijft nul. Late bruikbare data
vult ontbrekende/ongeldige cellen aan, met eigen veldontvangsttijd en behoud
van de eerste ontvangst. Een afwijkende geldige kandidaat wordt gededupliceerd
in `weather_conflict`, niet over de eerdere goede waarde geschreven.
Zie [opslagcontract](weather-storage.md).

Bron: [KNMI tienminutenwaarnemingen, dataset 1.0](https://dataplatform.knmi.nl/dataset/10-minute-in-situ-meteorological-observations-1-0),
[CC BY 4.0](https://creativecommons.org/licenses/by/4.0/).
Eigen bewerkingen zijn veldselectie, presentatieronding, lokale tijdnotatie en
de afzonderlijk benoemde gevoelstemperatuurindicatie. Deze gebruikt de
BOM-dampdrukbenadering en expliciete project-weergavegrenzen; geen
zoncorrectie uit `qg` of automatische wintermodelwissel. De wetenschappelijke
geldigheidsgrenzen zijn niet gelijk aan deze goedgekeurde productkeuzes.
Behoud bron/licentie en wijzigingsvermelding bij hergebruik. De waarnemingen
zijn near-real-time, niet handmatig gevalideerd; geen verwachting of
KNMI-endorsement. De algemene disclaimerteksten zijn op eigenaarsverzoek uit
de UI verwijderd, niet uit het technische gegevenscontract.

## EDR-key: inrichting, rotatie en uitschakelen

1. De eigenaar registreert/beheert zelf toegang tot de
   [KNMI EDR API](https://developer.dataplatform.knmi.nl/edr-api) en controleert
   actuele voorwaarden, producttoegang en quota. Gebruik een EDR-key, geen
   ongemotiveerde vervanging door een andere KNMI-API of product.
2. Bewaar de key buiten Git/buildcontext/artifacts, via de bestaande
   secretprocedure. Eén niet-lege ASCII-tokenregel, maximaal 4096 bytes;
   alleen leesbaar voor de bedoelde runtimegebruiker. Mount het bestand
   readonly op een expliciet server-side containerpad. Een beschermd hostpad
   alleen is geen mount en een nieuwe hostfile-inode vervangt niet
   noodzakelijk een bestaande bindmount.
3. Configureer alleen het **pad**, nooit de tokenwaarde. Voorbeeld
   containerpad (geen live hostpad of opdracht tot activering):

   ```text
   KNMI_ENABLED=false
   KNMI_IMPORT_ENABLED=false
   KNMI_EDR_API_KEY_FILE=/run/secrets/knmi-edr-key
   ```

   Beide opt-ins moeten na afzonderlijke toestemming `true` zijn voor
   periodieke import. De defaults zijn `false`; migratie of alleen
   `KNMI_ENABLED=true` start geen import. De productie-EDR-URL is vast.
4. Controleer vóór activering de mountmetadata en leesbaarheid als runtime-
   UID, zonder `cat`, inspect van tokeninhoud, shelltracing, commandline-key,
   wire-/headerdebugging of key in screenshots/CI-output. Geen losse `curl`
   om een key te proberen: de normale import is de toegestane verificatieroute.
5. **Rotatie na toestemming:** inventariseer de huidige secretversie en
   behouden checkpoint/pauze; zet import uit in de runtimeconfiguratie en
   pas dit gecontroleerd toe (appherstart kan sensoringestie kort onderbreken).
   Richt de vervangende key/mount beschermd in en laat de eigenaar oude
   toegang intrekken volgens diens secretbeleid. Herstart met de juiste
   mount; een authstop vereist daarnaast de gerichte procedure hieronder.
   Hervat alleen na toestemming en niet vóór de opgeslagen toelatingstijd.
   Deel alleen versie-/tijd-/resultaatmetadata, geen keyhash of token.
6. **Uitschakelen na toestemming:** zet beide opt-ins `false` en pas de
   runtimeconfiguratie gecontroleerd toe. Een gewijzigd env-bestand verandert
   het al draaiende proces niet. Bestaande weerhistorie blijft leesbaar,
   checkpoint/activeringsgrens blijven behouden. Verwijder mount/toegang
   uitsluitend volgens de goedgekeurde secretprocedure, niet de data.

## Planning, quota en voortgang

- Normaal tienminutencadans, gepland vanaf 3 min 15 s na de bronperiode.
  Alle 16 velden samen; actuele overlap hoogstens één uur.
- **Maximaal 20 pogingen per rolling uur**, inclusief fouten en herstel,
  minimaal drie minuten ertussen. Dit is het eigenaarsbudget, niet het veel
  hogere providerplafond (1000/uur volgens de in december 2026 geraadpleegde
  documentatie). Controleer providerwijzigingen zonder live probes.
- De vijftiensecondencontroletick is geen HTTP-pollinterval. De persistente
  reservering en lease committen vóór I/O; een restart geeft geen nieuw budget.
  Gebruik één bedoelde actieve importer en gesynchroniseerde klokken.
  Andere software met dezelfde key deelt KNMI-quota, niet deze lokale bewaking.
- Geen initiële historische bulkimport. Herstel kijkt alleen vanaf de
  vastgelegde activering en binnen zeven verstreken dagen, in vensters van
  maximaal 24 uur. Complete lokale vensters kosten geen API-request.
  Na een herstelronde volgt zes uur pauze; actuele planning gaat voor.
  Langere uitval en te late aanvullingen kunnen blijvende gaten geven.
  Eerste activering wordt bij bereikbare controledatabase eenmalig vastgelegd;
  het eerste toegestane bronpunt is de tienminutengrens op/na die activering.
- Per waarneming een transactie; bij een fout blijven eerdere commits staan
  en blijft het pending venster herhaalbaar. Replay verandert eerste ontvangst
  niet. De tienminutenlease vervalt vanzelf als een worker verdwijnt;
  een oud token kan geen checkpoint afronden. Geen lease handmatig leegmaken.

### Diagnose zonder nieuwe requests

Begin bij `/dashboard/weather`: bronmeettijd, laatste geslaagde import,
laatste goede bronmeettijd, pauze/authstop en eventuele fout met tijdstip.
Een historische fout blijft opgeslagen maar wordt na een latere succesvolle
import niet meer als actuele UI-fout getoond.

Zo nodig inspecteert een bevoegd operator **read-only**, met een beschermd
DB-clientoptiebestand, de singleton `weather_import_control.id=1`:
`checkpoint` (JSON-versie 1), `next_attempt_at`, `lease_until`; publiceer
geen database-/identitydump. Relevante checkpointvelden zijn `activatedAt`,
`pending`, `repairCursor`, `nextLiveAt`, `lastGoodMeasuredAt`,
`lastSuccessfulImportAt`, `lastFailureAt`, `lastFailure`, `blockedUntil`,
`consecutiveFailures` en `authenticationBlocked`.
De werkelijke pauze respecteert ook `blockedUntil` in JSON; alleen de
SQL DATETIME-kolom lezen kan bij een extreem lange Retry-After misleiden.
Er is geen publieke status- of reset-API.

| Fout / signaal | Actie |
| --- | --- |
| `AUTHENTICATION_HTTP_401/403` | Persistente authstop; eigenaar laat key/toegang herstellen, daarna gerichte vrijgave |
| `REMOTE_HTTP_429`, 5xx, overige HTTP-fouten | Wacht 20/40/80 min bij opeenvolgende fouten; langere Retry-After blijft leidend |
| `TRANSPORT`, `RESPONSE[_HTTP_200]` | Controleer bereikbaarheid/contract via veilige metadata; dezelfde backoff, geen losse probe of parser versoepelen |
| `UNCONFIGURED` | Controleer vlaggen/pad/mount/UID zonder keyoutput; geen requestlus |
| `STORAGE` / status tijdelijk onleesbaar | Onderzoek DB-beschikbaarheid en beperkte grants; geen rechten verbreden tijdens rooktest |
| `PAUSED`, `BUSY`, `INTERRUPTED` | Respecteer toelating/lease; geen concurrerende importer of restartlus |
| Geslaagde import maar oud/ontbrekend punt | Vergelijk bron-/importtijd; bronpublicatie of gedeeltelijke data kan achterlopen |

Opslag-/configuratiefouten pauzeren ten minste twintig minuten; ook deze
falen tellen verder op. Onbereikbare controledatabase laat geen request toe.
Veilige foutcodes bevatten geen bodies, headers, volledige URL's, token of
oorspronkelijke exception causes. Zet ook SQL-/bind-debuglogging niet aan.
De allereerste historische `REMOTE`-fout had geen bewaarde HTTP-status:
verzin daar achteraf geen status of oorzaak voor.

### Gerichte vrijgave na 401/403

Er bestaat geen self-service resetknop. Laat de bevoegde operator na
afzonderlijke toestemming:

1. De oorzaak/key herstellen, import stilzetten en afwezigheid van actieve
   workers controleren; bewaar een beschermde coherente backup/inventaris.
2. Binnen één gereviewde DB-transactie de singleton vergrendelen, geldig
   checkpointversie 1 en de authstop controleren, en **uitsluitend**
   `authenticationBlocked` van boolean `true` naar boolean `false` wijzigen.
   Behoud alle andere JSON-velden, pending venster, foutgeschiedenis,
   `blockedUntil`, `next_attempt_at` en leasekolommen exact. Controleer
   wijzigingsomvang/type vóór commit; bij afwijking rollback en stoppen.
3. De client via een gecontroleerde appherstart herinitialiseren, omdat die
   ook een in-memory authstop heeft. Hervat met de goedgekeurde configuratie;
   laat de volgende normale toegelaten poging het resultaat vastleggen.

Dit is een handmatig te reviewen herstelplan, geen uitgevoerde of end-to-end
beproefde resettool. Wis nooit de hele checkpoint naar `{}`, zet de
activeringsgrens niet terug en verkort geen backoff om “even te testen”.

## Migraties, beperkte rechten en gegevensbehoud

Actueel schema: **V11**. V10 voegt alleen `weather_observation` en
`weather_conflict` toe; V11 voegt `weather_import_control` met een inactieve
seed toe. Migraties draaien ook met KNMI uit. Een volgende installatie
vereist dus vooraf Flyway-DDL-/historieprivileges en een compatibele binary.
Geen nieuwe migratie of productierecht wordt door #87 toegevoegd.

Beoordeel runtimegrants via de DBA, los van app-rollen:

| Tabel | Benodigde weather-runtimeoperaties |
| --- | --- |
| `weather_observation` | SELECT, INSERT; UPDATE alleen `readings`, `last_supplemented_at` |
| `weather_conflict` | SELECT, INSERT |
| `weather_import_control` | SELECT; UPDATE `checkpoint`, `next_attempt_at`, `lease_owner`, `lease_until` |

De definitieve insert is gevalideerde `INSERT IGNORE` met verplichte locked
lookup, niet `ON DUPLICATE KEY UPDATE id=id`. Een UPDATE-grant op `id` is
hiervoor niet nodig; trek eerder toegekende rechten niet automatisch in.
De [beperkte-accounttest en live correctie](weather-storage.md) onderbouwen
dit contract. Ken geen brede UPDATE/DELETE toe op raw/derived/identitydata.
Rechten voor V9-backfill en Flyway blijven afzonderlijke bestaande voorwaarden.

Volg [coherente backup en geïsoleerde restore](operations.md#coherente-back-up-en-veilige-restore):
volledige InnoDB-snapshot zonder gelijktijdige DDL, versleuteling, beschermde
sleutel en onafhankelijke bewaring. Inventariseer ook servergrants,
artifact/config en secretversies afzonderlijk. Een restoretest vraagt toestemming
en gebruikt een aparte geïsoleerde server; de restore-app heeft MQTT-consumer/
producer en beide KNMI-opt-ins uit. Vergelijk:

- identities, rollen, sessierevisies, MQTT-grants/generaties/reserveringen,
  beheerslocks en Flyway-versies/checksums;
- bestaande raw/derived bron-/tijdsleutels, exacte waarden, ontvangsten,
  berekeningsversie en backfillcheckpoint;
- weather-sleutels, exacte snapshots/statussen, veld-/eerste ontvangsten,
  aanvultijden, conflicten en de volledige importcontrole.

Een oude backup kan ingetrokken toegang en oude toelatingsmetadata doen
herleven. Beoordeel dat vóór gecontroleerde hervatting; restore niet over
nieuwere waardevolle metingen. Geen Flyway clean/ongerichte repair,
schema-downgrade, tabeldrop of automatische retentieverwijdering.
Een bewaard image is slechts een rollbackkandidaat: toets Flyway, actieve
writers, V9-berekeningssemantiek en V11-checkpointcompatibiliteit.
Bij onzekerheid import uit houden, data behouden en forward-fix voorbereiden.

## Plan voor een volgende uitrol of activering

Elke stap hieronder is een checklist voor een afzonderlijk goedgekeurd
onderhoudsvenster, geen huidige opdracht.

1. **Besluit:** leg doelomgeving, exacte commit/tree, geteste JAR SHA-256,
   image-ID/digest, configuratiediff zonder secrets, secretversie, migraties/
   grants en rollback/forward-fixkandidaat vast. Provisioning, activering en
   eventuele restore krijgen ieder expliciete toestemming. Hergebruik groen
   test-/CI-bewijs wanneer de relevante inputs ongewijzigd zijn.
2. **Preflight:** inventariseer bestaande sensorontvangst en data, actieve
   writers/leases, checkpoint/pauze, gesynchroniseerde klok, capaciteit,
   beperkte grants en keymountmetadata. Regel coherente backup en beoordeeld
   geïsoleerd restorebewijs passend bij de datarisico's. Geen live keyprobe.
3. **Cutover:** deploy dezelfde geteste artifact, geen onnodige herbouw.
   Behoud runtimeconfig, grants, mounts en bestaande data; geen tweede
   importer. Houd bij een nieuwe omgeving KNMI uit tot aparte activering.
   Graceful stoppen kan ongecommitte MQTT-invoer verliezen; beoordeel dit
   onderhoudseffect en controleer normale ingestie na hervatten.
4. **Read-only USER-rooktest:** gebruik een bestaand bevoegd account.
   Controleer dashboard, 16 weervelden, bron-/ontvangsttijd, ontbreekstatussen,
   bron/licentie en één historievenster. Controleer no-store, normale
   gedeelde logout en opnieuw login. Geen accounts/rollen toevoegen om een
   controle groen te maken; ontbrekend USER-account is een verificatiegat.
5. **Afzonderlijke activering:** alleen indien goedgekeurd beide opt-ins aan,
   met geldige mount en grants. Respecteer bestaande activeringsgrens en
   pauze; wacht op de normale toegelaten import, geen handmatige trigger.
   Leg succes-/bronmeettijd en veldstatussen vast. Eén geslaagde import is
   geen actualiteitsgarantie; observeer een volgende normale cyclus.
6. **Behoud:** vergelijk bestaande identiteit/raw/derived-gegevens en
   checkpoint met de inventaris; bevestig nieuwe normale sensorcommits.
   Geen synthetische live MQTT-publishes of uitgesloten brokerproeven.
   Bewaar alleen veilige versie-/tijd-/aantal-/resultaatmetadata in de overdracht.
7. **Stopcriteria:** onverwachte migratie-/grantwijziging, dataverschil,
   stilgevallen normale sensoropslag, gelekt secret, ongeldige artifact/
   mount, ontbrekende backup/herstelbasis of requestlus betekent pauzeren
   en onderzoeken. 401/403 betekent authstop; 429/backoff betekent wachten.
   Schakel waar nodig alleen KNMI uit via de goedgekeurde runtimeprocedure.
   Geen blinde rollback/restore of verruiming van rechten.

## Bewijs en grenzen bij overdracht

| Bewijs | Wat het aantoont / niet aantoont |
| --- | --- |
| [#86 lokale ketenverificatie](weather-verification.md) | Vijf checks: loopback-EDR→MariaDB→USER-HTML, replay/aanvulling/conflict en sensorcommit/read tijdens wachtend weerantwoord. Geen live key of volledige brokerloadtest |
| [Groene #93 CI-build](https://github.com/mcslooff/home-monitor/actions/runs/50369102039/job/155391100775), 2026-12-18 | Volledige Maven-workflow op de opvolgende geïntegreerde PR. De eerdere [#92-build](https://github.com/mcslooff/home-monitor/actions/runs/49903354372/job/153796456675) faalde en wordt niet als groen bewijs opgevoerd |
| [Live register 2026-12-15](weather-dashboard.md#activering-en-live-foutonderzoek--2026-12-15) | Werkelijke key/mount, beperkte grants, geslaagde opslag en volgende normale cycli; geen nieuw live onderzoek door #87 |
| UI-opruiming 2026-12-16 | 13 gerichte lokale tests; geteste JAR `24e0b26dbb7aefb21500b4fbc99859c14c1278a103d65fbdbe4b359ae803838d` uitgerold als `localhost/home-monitor:ui-disclaimers-24e0b26dbb7a`; vier nieuwe normale sensorrijen bevestigd |

De laatste genoemde uitrol is een historisch uitgevoerd artifact, **geen
nieuwe controle van de huidige devstatus of bewijs dat de huidige main-JAR
dezelfde is**. De live browserrooktest gebruikte een ADMIN-only operator:
meetpagina's bleven terecht 403. USER-rendering is bewezen met disposable
browser-/MVC-tests, niet met een live USER-account. De latere groene CI
vervangt geen artifactidentiteitsvergelijking voor een volgende deployment.

Resterende grenzen: handmatige keyrotatie/authstopvrijgave niet live beproefd,
geen onafhankelijke off-host disaster-recovery-/stroomuitvalproef, langdurige
beschikbaarheids-/compleetheidsmeting of SLA. Geen publieke topicisolatieclaim:
Moquette blijft ongewijzigd voor dit private vertrouwde netwerk. Uitgesloten
cross-device publishes, wildcardsubscriptions, onbevoegde retained writes en
brokerbypasses blijven uitgesloten, ook voor verificatie.

### Controle van deze documentatiewijziging

Op 2026-12-18 zijn de 16 velden/eenheden/intervallen vergeleken met
`WeatherParameter` en `WeatherField`, en de planning, pauzes, checkpointvelden
en grants met planner, client, codec, JPA-adapters en migraties.
192 lokale Markdown-bestandsverwijzingen hebben een bestaand doel;
`git diff --check` slaagt. Externe URLs/ankers zijn daarmee niet geverifieerd.
Alleen Markdown gewijzigd: geen nieuwe build, tests, live inspectie of
deployment. De groene #93-CI hierboven blijft het hergebruikte runtimebewijs,
niet een nieuwe #87-testrun.

#80–#86 zijn gerealiseerd en gemerged; #87 levert deze overdracht voor review.
Dit sluit #79 niet automatisch en verleent geen nieuwe uitvoeringsmachtiging.
Remeha, slimme meter, verwachtingen/modeldata, correlaties, initiële historische
bulkimport en automatische retentieverwijdering blijven buiten scope.
