# Opgeslagen berekende meetwaarden (#75)

De actuele kaarten en het brondetail lezen negen opgeslagen modelresultaten uit
dezelfde `measurement`-rij als de vijf ruwe waarden. Geen extra query, berekening
bij dashboardrefresh of fallback naar de huidige formule. Historische grafieken
en periodeoverzichten behouden hun vijf oorspronkelijke metrieken.

### Expliciete actuele-readmodeluitzondering (#181)

De nieuwe [gevoelstemperatuurindicaties](apparent-temperature.md) worden
uitsluitend bij lezen uit reeds geladen, ongeronde broninvoer berekend.
Dit wijzigt **geen** van de negen opgeslagen resultaten, `calculation_version`,
ingestie, replay of backfill. Sensor-T/RH komen uit dezelfde nieuwste meetrij;
KNMI-ta/rh/ff uit één opgeslagen stationtijd. Geen extra query of persistente
gevoelstemperatuurhistorie. Dit is een afzonderlijk benoemde uitzondering,
geen terugkeer naar runtimeherberekening of fallback voor de negen #75-velden.

## Schema en berekeningsversie

V9 voegt uitsluitend nullable kolommen toe; V1–V8 blijven ongewijzigd.

| Kolom | Eenheid | Type |
| --- | --- | --- |
| `wet_bulb_temperature` | °C | DECIMAL(20,6) |
| `dew_point_temperature` | °C, rijppunt bij ijsreferentie | DECIMAL(20,6) |
| `moist_air_enthalpy` | kJ/kg droge lucht | DECIMAL(20,6) |
| `absolute_humidity` | g/m³ | DECIMAL(20,6) |
| `vapor_pressure_deficit` | kPa | DECIMAL(20,6) |
| `humidex` | index, geen Celsius | DECIMAL(20,6) |
| `wbgt_shade` | °C, indicatieve schaduwschatting | DECIMAL(20,6) |
| `degree_of_saturation` | %, `100 W/Ws` | DECIMAL(20,6) |
| `compensated_gas_resistance` | kΩ | DECIMAL(24,6) |
| `calculation_version` | NULL = onverwerkt; 1 = modelversie 1 | INT |

Modelversie 1 gebruikt de [bestaande definities, referenties en beperkingen](calculated-air-values.md).
Het frameworkvrije model staat in
`measurement/domain/model/AirProperties.java`, gedeeld door opslag en backfill.
Transcendente functies gebruiken doubles vanuit ongeronde brondecimalen.
Afronding gebeurt eenmaal naar zes decimalen, HALF_EVEN, vóór opslag; de UI
formatteert deze opgeslagen resultaten naar twee decimalen.

`calculation_version=1` met NULL-resultaat betekent **Niet berekenbaar**;
NULL-versie betekent **Nog niet berekend**. Buiten −40..60 °C / 300..1100 hPa
zijn alle negen resultaten NULL. Binnen het bereik kunnen bijvoorbeeld dauwpunt
bij 0% RH en nattebol/WBGT rond de ijs/water-energieovergang ontbreken.
NULL-resultaten zijn geen fouten in de ruwe meting en worden niet steeds opnieuw
verwerkt. Programmeer-/databasefouten breken de transactie/startup af.

### Empirische gascompensatie

`R_comp = R_gas × exp(0,03 × AH)`, met AH in g/m³ en gasweerstand in kΩ.
De factor 0,03 heeft impliciet eenheid m³/g. Het model gebruikt **ongeronde AH**,
niet de opgeslagen of weergegeven afgeronde AH. Bij AH=0 is de factor 1;
ontbrekende AH geeft ontbrekende compensatie. Ruwe gasweerstand blijft apart
zichtbaar. Geen calibratie, luchtkwaliteitsscore of gezondheids-/veiligheidsclaim.

Binnen het modelbereik is AH maximaal circa 130 g/m³ (60 °C, 100% RH).
De compensatiefactor is dus kleiner dan `exp(3,9) < 50`; met de bestaande
ruwe bovengrens `<10^14 kΩ` blijft het resultaat `<5×10^15 kΩ`.
DECIMAL(24,6) biedt 18 gehele cijfers: ruim voldoende, ook na afronding.
De overige resultaten passen ruim binnen DECIMAL(20,6).
Geen NaN/Infinity, stille clamp of verlies van ruwe decimalen.

## Nieuwe ingestie en replay

De gedeelde persistence-mapper berekent zelf de resultaten bij de bestaande
HTTP-/MQTT-store en schrijft ze met de ruwe velden in **dezelfde insert en
transactie**. Meegegeven afgeleide objecten worden niet vertrouwd. Geen extra
admission-/retrylaag, async-update, accountlookup of dependency.

De unieke sleutel, raw-only `hasSameReadings`, ontvangsttijd en naamsnapshot
blijven behouden. Identieke replay blijft DUPLICATE, ook als bestaande
berekeningsversie/resultaten afwijken; een gewijzigde ruwe waarde blijft CONFLICT.
Replay verandert nooit eerder opgeslagen ruwe of afgeleide velden.

## Eenmalige, hervatbare historische backfill

**Onderhoudsvenster, één applicatieversie, geen gelijktijdige oude writers.**
De productie-`FlywayMigrationStrategy` voert eerst schema-migraties uit en daarna
de Java-backfill vóór JPA-initialisatie en applicatie-ingress. Een fout blokkeert
startup; geen bruikbaar dashboard met stil gedeeltelijke resultaten.

De V9-tabel `measurement_calculation_backfill` bevat voor versie 1 `last_id`,
`processed_rows` en `completed`. Per transactie:

1. Vergrendel alleen de checkpoint-rij met `FOR UPDATE NOWAIT`.
2. Selecteer maximaal 250 rijen met primaire-sleutelkeyset `id > last_id`.
3. Bereken voor rijen met NULL-versie dezelfde negen resultaten als nieuwe ingestie.
4. Update alleen de tien nieuwe kolommen en commit die samen met het checkpoint.

Een mislukte batch rolt volledig terug; eerdere batches blijven behouden.
Herstart hervat zonder Flyway-repair of een nieuwe globale transactie.
Een reeds gevulde versie wordt niet overschreven; verwerkte NULL-resultaten
tellen als afgerond. Een complete herstart leest alleen het checkpoint en
scant/berekent de meettabel niet opnieuw. Geen identiteit-FK, uitsluiting van
verwijderde identiteiten, wijziging van raw/tijden/sleutels of volledige tabel
in JVM-geheugen. SQL heeft een timeout; bestaande strengere pool-/lock-/driver-
timeouts blijven gelden. Geen onbegrensde retry.

Voortgang verschijnt zonder meetinhoud in de logs en is opvraagbaar:

```sql
SELECT version, last_id, processed_rows, completed
FROM measurement_calculation_backfill;
SELECT calculation_version, COUNT(*) FROM measurement GROUP BY calculation_version;
```

De tweede query is een operatorcontrole, niet een normale dashboard- of
restartquery. Alleen uitvoeren binnen de afgesproken onderhouds-/leesbudgetten.

## Uitrol en herstel (afzonderlijke autorisatie vereist)

1. Gebruik het bestaande versleutelde backup-/geïsoleerde herstelproces.
   Leg rowcount, ruwe-veldvergelijking, schema V8 en artifact-/configreferenties vast.
   Controleer vóór het stoppen ook de werkelijke DB-grants: de backfill vereist
   UPDATE op uitsluitend de negen resultaatkolommen plus `calculation_version`
   en op `measurement_calculation_backfill`. SELECT/INSERT/DDL-rechten alleen
   zijn niet voldoende. Verruim nooit stilzwijgend de rechten op ruwe kolommen;
   een DBA-uitvoering of kolomgerichte grants vereisen afzonderlijke goedkeuring.
2. Stop de oude applicatie gecontroleerd (`drained=true pending=0`); geen andere
   HTTP-/MQTT-/SQL-writer laten schrijven. Sensoren kunnen tijdens het venster
   alleen hun normale retry/backloggedrag gebruiken; geen nieuwe deliverygarantie.
3. Start uitsluitend het geverifieerde nieuwe artifact. Het voert V9 en daarna
   de backfill uit. Wacht op `completed=1` én normale startup/health vóór smoke.
4. Vergelijk bestaande raw velden/tijden/sleutels, rowcount (rekening houdend met
   nieuwe normale ingestie), berekeningsversies en representatieve resultaten.
   Verifieer nieuwe normale sensorwrites, replay, USER-kaarten/detail en
   ADMIN-only 403 zonder account-/rolmutatie. Behoud query-/pollingbudgetten.
5. Bij backfillfout: houd ingress gestopt, onderzoek de fout, herstel voorwaarts
   en herstart; het checkpoint hervat. Geen Flyway-repair voor een Java-backfillfout.

**Geen blinde binary-rollback met open ingress.** Oude writers kunnen de
additieve kolommen wel negeren, maar schrijven dan onverwerkte nieuwe rijen
achter een reeds compleet checkpoint. Oude readers berekenen bovendien opnieuw.
Houd een oude binary daarom alleen gestopt beschikbaar of gebruik die uitsluitend
zonder ingress tijdens diagnose; voorkeur is een voorwaartse fix.
Als er toch oude writes zijn geweest, is een afzonderlijk beoordeeld herstelplan
nodig (gecontroleerd checkpoint heropenen vanaf een veilige sleutel; reeds
verwerkte versies blijven intact). Niet ongemerkt automatisch resetten.

Geen schema-downgrade/drop, terugzetten van een backup over nieuwe waardevolle
metingen, credential-/rolwijziging of wijziging van LAN/MQTT. Herstel van een
backup alleen via het bestaande expliciet goedgekeurde recoveryproces.

## Verificatie

De uiteindelijke publicatieversie, inclusief tekstopschoning, grafiek zonder
meetrijtabel en waarderichtingpijlen, is opnieuw volledig geverifieerd:
`mvn -B clean verify` — **206 tests geslaagd** (115 unit/architectuur + 91
integratie), nul fouten/skips/Checkstyle-overtredingen; **9:15 min.**
Coverage: regels 94,7%, branches 84,4%, methoden 97,2%, instructies 95,8%.
Log: `/tmp/opencode/home-monitor-75-publication-full-verify.log`.
De hieronder beschreven 202-test-run betreft de oorspronkelijke opslaguitbreiding.

`mvn -B clean verify` is geslaagd: **202 tests** (113 unit/architectuur en
89 integratie), nul fouten/skips/Checkstyle-overtredingen; **8:26 min.**
Coverage: regels 94,7%, branches 84,8%, methoden 97,2%, instructies 95,9%.
De vier CI-filtertests en 136 lokale Markdown-links/ankers zijn gecontroleerd;
`git diff --check` is schoon en er is geen System.out/System.err-debugoutput.
Log buiten Git: `/tmp/opencode/home-monitor-75-full-verify.log`.
De packaged-app-tests bevestigen alle opgeslagen resultaten direct na normale
HTTP-/MQTT-ingestie, bij replay en na een nieuwe JVM-start. Browser/full/HX,
historie/periodes, Basic-/SENSOR-, MQTT-/account-/opslagregressies zijn groen.

Gerichte tests dekken onafhankelijke numerieke referenties, gascompensatie en
maximale kolomcapaciteit, DB-only dashboardwaarden (ook afwijkend van de huidige
formule), NULL-status, echte V8→V9-upgrade, batches/rollback/hervatten vóór startup,
onveranderlijke raw-snapshots, UTC met afwijkende JVM-zone, processed NULL,
nieuw-ingestie/backfill-equivalentie, DECIMAL-roundtrip en raw-compatible replay.

De onderhoudsvensterkeuze ondersteunt **geen concurrerende oude ingestie tijdens
backfill**. Een productievolumebenchmark en live uitrol zijn niet door deze code-
en disposable-fixturetests aangetoond. Moquette en uitgesloten netwerktests
blijven ongewijzigd.

## Goedgekeurde lokale uitrol — afgerond

Op 13 december 2026 is op verzoek de 202-test-build gestaged als
`localhost/home-monitor:stored75-9e7dae0b60a4`. De versleutelde V8-backup is
geïsoleerd hersteld; V9/backfill is op die kopie volledig uitgevoerd. Alle negen
resultaten van 42.332 rijen zijn opnieuw berekend en vergeleken, met identieke
ruwe/account-/V1–V8-gegevens.

Live is V9 toegepast; de eerste backfillbatch is volledig teruggerold omdat
het bestaande applicatieaccount geen UPDATE-rechten had. Toenmalig checkpoint:
versie 1, `last_id=0`, `processed_rows=0`, `completed=0`; geen ingevulde afgeleide
rijen. De hash van alle bestaande ruwe meetgegevens is onveranderd.
Beide writers zijn tijdens deze blokkade gestopt gehouden, zonder onveilige
binary-rollback, schema-downgrade of live restore. De eigenaar heeft daarna de
kolomgerichte UPDATE-grants en UPDATE op de checkpoint-tabel uitgevoerd en
bevestigd. Die beperkte rechten zijn vóór hervatten gecontroleerd; de agent
heeft geen grants, applicatieaccounts, rollen of credentials gewijzigd.

De hervatte uitrol is geslaagd: **42.332 historische rijen verwerkt**,
`completed=1`, `last_id=42332`, nul onverwerkte rijen. Alle negen opgeslagen
resultaten zijn read-only opnieuw berekend en vergeleken. Nieuwe normale
sensormetingen zijn bevestigd, inclusief opgeslagen resultaten. Het totale
aantal rijen was bij de eindcontrole 42.390; de bestaande raw/account-/V1–V8-
hashes zijn gelijk gebleven. LAN/MQTT, UID/GID, secrets en runtimeconfiguratie
ongewijzigd; de oude writer blijft gestopt bewaard voor diagnose, niet voor
automatische rollback.

Read-only LAN-browsersmoke bevestigt beheer, gedeelde sessie/logout, assets,
Basic-API-cookiegrenzen en ADMIN-only 403 zonder meetdata op dashboard/historie/
periodes. Het bestaande operatoraccount is ADMIN-only; live USER-weergave blijft
daarom uitsluitend bewezen met de disposable fixtures, zonder live rolmutatie.
Tijdens de eerste observatie kwamen geen verse sensormetingen binnen; bij
hernieuwde startup zijn die alsnog bevestigd. Geen synthetische data gepubliceerd,
screenshots/traces vastgelegd of secrets in applicatielogs gevonden.

Privé-uitrolrecord buiten Git:
`/home/pixy/.local/state/home-monitor/backups/deployment-stored75-20261213T144245Z.json`.
