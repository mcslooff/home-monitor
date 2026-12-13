# Bucketaggregaties en periodeoverzichten (#62)

**Status: lokaal geïmplementeerd en geverifieerd; niet uitgerold.** De eigenaar heeft op
12 december 2026 ingestemd met maximaal **50.000 samples voor reeksen en
periodeoverzichten**; historiepagina's behouden 200.000. SQL-/transactie- en
driverlimieten blijven ongewijzigd. Deze D4-bijstelling is vastgelegd in het
[dashboardcontract](dashboard-contract.md). Geen nieuwe index of migratie.
Dit beschrijft de #62-baseline. [De historische UI uit #65](dashboard-history.md)
voegt een gecombineerde grafiek/tabel-read toe binnen hetzelfde sample-/querybudget:
smalle gapberekening en statistieken samen in één repository-statement, zodat de
ruwe tabelpagina in dezelfde snapshot nog binnen drie queries past.
Het bestaande losse series-/periodepad hieronder blijft behouden.

## Leesmodel en uitvoering

`ReadMeasurements.series(window, gapThreshold)` kiest raw alleen als de volledige
selectie binnen 600 samples past. Anders wordt vóór de resultaatquery de fijnste
passende resolutie gekozen: minuut, 5/15 minuten, uur, 6 uur, dag, week, maand,
kwartaal of jaar. De interne leesresultaten bevatten de vijf metrieken; de latere
UI kiest één metriek per grafiek. #62 voegt zelf geen dashboardroutes of schermen
toe; de [beveiligde basis uit #63](dashboard-security.md) is afzonderlijk werk.

`ReadMeasurements.periods(window, period, gapThreshold)` ondersteunt expliciete
minuut-/uur-/dag-/week-/maand-/kwartaal-/jaarselectie. Meer dan 600 intersecterende
buckets geeft een expliciete limietfout, niet een stil grovere periode.
Beide operaties delen **dezelfde twee leespermits** als bron/latest/historie;
geen aparte capaciteit per aggregatie-use-case.

De bestaande `[from,to)`-selectie, bron-ID-/samplelimietcontrole en één read-only
`REPEATABLE_READ`-snapshot blijven gelden. Een aggregatie gebruikt maximaal:

1. De begrensde sampleprobe uit #61; bij een leeg venster eventueel een lookup
   om een onbekende bron te onderscheiden van een bekende bron zonder samples.
2. SQL-groepering met count, min, max, exacte DECIMAL-som en eerste/laatste meettijd.
3. Alleen waar een bucket meerdere samples bevat: smalle SQL-windowfunctie voor
   interne meetgaten, met uitsluitend bucketkey/meet-/vorige meettijd.

Een leeg bekend venster wordt zonder verdere aggregatie-SQL aangevuld met lege
buckets. Java ontvangt hoogstens 600 raw samples óf hoogstens 600 bucket- en
meetgatprojections. Geen ruwe jaarreeks of 200.000 meetobjecten in Java.
Elke response behoudt counts, extrema, sampletijden en gaten; een onbekende
bron, selectie-/samplelimiet en opslag-/timeoutfout blijven onderscheiden.
De probe voor reeksen/periodes leest hoogstens 50.001 sleutels. Meer dan 50.000
geeft `MeasurementAggregationLimitException`, een vaste veilige selectiefout,
vóór statistiek-/meetgat-SQL. Ook een ruwe reeks volgt deze samplelimiet.
`MeasurementWindowLimitException` blijft uitsluitend het 200.000-samplebudget
voor historiepagina's aanduiden. Latere UI-adapters moeten beide als veilige
limietmelding behandelen, niet als 503 of stil afgekapt resultaat.

## Tijd en precisie

- Vaste minuut-/uurresoluties op UTC-grenzen; dag/week/maand/kwartaal/jaar op
  lokale kalendergrenzen in Europe/Amsterdam. Weken beginnen maandag;
  kwartalen in januari/april/juli/oktober, jaren in januari.
- Java plant de echte bucketgrenzen en maximaal drie offsetovergangen binnen
  een geldig 366-dagenvenster. Gebonden offset-/UTC-grenzen sturen de SQL-
  groepering; geen MariaDB-tijdzonetabellen of impliciete sessiontimezone.
- Natuurlijke bucketgrenzen blijven beschikbaar naast de geclipte selectie.
  Een afgesneden rand of lopende periode wordt als gedeeltelijk gemarkeerd.
  De 23/25-uursdag en twee afzonderlijke herhaalde UTC-uren blijven correct.
- `SampleStatistics` bewaart exacte som en count voor heraggregatie.
  `average()` berekent **eenmalig** `sum/count` op 6 decimalen, `HALF_EVEN`.
  Elke meting telt even zwaar; geen gemiddelde van reeds afgeronde gemiddelden,
  tijdweging, verbruiksteller of luchtkwaliteitsafleiding.
- Leeg: count 0, min/max/average afwezig. Gaten worden niet nul of interpolatie.
  `gapWithin` en `gapBefore` maken lijnonderbreking later mogelijk; voor raw
  samples blijft de positieve gapThreshold bij het resultaat beschikbaar.
- De bestaande opslagbovengrens blijft leesbaar, ook wanneer de Amsterdamse
  kalenderdatum door de offset al in jaar 10000 valt.

## Budgetonderzoek en indexafweging

Alleen disposable MariaDB 11.8 is gebruikt, op dezelfde Linux/ARM64-host met
vier Cortex-A76-cores als #61. Dataset: 1.000.000 rijen, 20 bronnen, waarvan
één bron met 200.001 samples. Geen tests tegen live gegevens of accounts.

De bestaande bron-/tijdindex wordt ook voor de aggregaties als range gebruikt.
Een brede window-query overschreed de limiet; statistiek en smalle meetgatdetectie
zijn daarom gescheiden binnen hetzelfde maximum van drie queries.
Een tijdelijk covering-indexexperiment uitsluitend in de disposable database
veranderde de blokkade niet; die onderzoekscode is verwijderd en er is geen
Flyway-migratie of nieuwe index toegevoegd.

De oorspronkelijke aanvraag over **200.000 samples** eindigde met een query-/
transactietimeout en veilige opslagfout, niet met een gedeeltelijk succes.
Na de goedgekeurde bijstelling worden 50.001, 200.000 en 200.001 samples voor
reeksen/periodes vóór aggregatie afgewezen met één begrensde probe. De historie-
aanvraag over 200.000 samples blijft toegestaan. De SQL-/transactietargets
van 2 seconden en bestaande driverlimieten zijn niet verruimd.

Met een kleiner venster van **50.000 samples**, zonder extra index, zijn twintig
warme waarnemingen per aanvraag uitgevoerd:

| Aanvraag | p95 | Maximum |
| --- | ---: | ---: |
| Automatisch gebuckette reeks | 609 ms | 950 ms |
| Dagoverzicht | 521 ms | 546 ms |

Dit is een afzonderlijke lokale onderzoekswaarneming vóór de budgetbijstelling,
geen cold-cachemeting, SLA of hosted-CI-bewijs. De eigenaar heeft op basis van dit
onderzoek de afzonderlijke aggregatielimiet van 50.000 goedgekeurd.

De onderzochte covering index was
`(device_id, measured_at, temperature, humidity, air_pressure, gas_resistance, battery_voltage)`.
EXPLAIN gebruikte die in de disposable proef als range met `using_index=true`,
maar de 200.000-samplecase overschreed nog steeds het budget. Daarom wordt deze
index **niet voorgesteld voor uitrol**: hij dupliceert een brede meetwaardeset,
kost extra opslag en insert-/back-up-/migratiewerk, zonder aangetoonde oplossing
voor het geteste knelpunt. De unieke bron-/tijdindex moet bovendien behouden
blijven voor replay; meetwaarden eraan toevoegen zou het unieke contract wijzigen.
Een index voor bijvoorbeeld `received_at` helpt deze op meettijd gebaseerde
queries niet aantoonbaar en wordt evenmin toegevoegd.

Een volgend indexvoorstel vereist een concreet ander queryplan, vergelijkbare
voor-/nametingen én beoordeling van ingestie-/opslagkosten. Alleen dan een
additive Flyway-migratie; geen wijziging van toegepaste migraties of live DDL.
De toestemming om indexen voor te stellen is geen automatische uitrolopdracht.

## Verificatie

- Gerichte functionele run: **26 tests geslaagd** (14 unit/architectuur + 12
  integratie), nul fouten/skips/Checkstyle-overtredingen; 2:11 minuten.
  De bekende grote budgetcase is in deze run expliciet niet geselecteerd.
- Gedekt: DST, herhaalde uren, ISO-week-/jaargrenzen, schrikkeljaar, kwartalen,
  geclipte/lege/sparse buckets, sampleweging, HALF_EVEN en grote DECIMAL-sommen,
  raw/600-grens, uitschieters, interne/tussenliggende gaten, tijdzones,
  opslagbovengrens, poolfout en snapshotconsistentie bij een concurrente insert.
- De oorspronkelijke miljoenrij-/budgetcase faalde op de aanvraag met 200.000
  samples. Na goedkeuring is de grenscase aangepast: 50.000 wordt volledig
  geaggregeerd, grotere selecties geven een expliciete limietfout vóór aggregatie.
- Aggregaties gebruiken de huidige gedeelde testdatabase/fixture. Seeding is
  verkleind naar batches van 1.000 om de bestaande setup-statementlimiet ook bij
  wisselende host-I/O te respecteren; runtime-timeouts blijven ongewijzigd.

Logs buiten Git:
`/tmp/opencode/home-monitor-62-functional.log`,
`/tmp/opencode/home-monitor-62-budget-measurement.log` en
`/tmp/opencode/home-monitor-62-index-investigation.log`.

### Definitieve lokale run — 12 december 2026

- **`mvn -B clean verify`: 163 tests geslaagd** (88 unit/architectuur + 75
  integratie), nul failures/errors/skips en nul Checkstyle-overtredingen.
  Totale Maven-tijd **9 min. 38 sec.** De 13 lees-/aggregatieintegratiecases
  namen **69,37 sec.** in beslag, inclusief contextwissels, miljoenrijfixture
  en herhaalde querymetingen.
- Exact 50.000 samples worden volledig geaggregeerd. Reeks- en periodeaanvragen
  met 50.001, 200.000 en 200.001 samples worden elk met **één begrensde query**
  afgewezen vóór aggregatie-SQL, met de specifieke limietexception. Historie
  met 200.000 blijft toegestaan; 200.001 behoudt zijn eigen limietfout.
- Binnen één miljoen rijen over twintig bronnen, twintig warme waarnemingen:

| Aanvraag | p95 | Maximum |
| --- | ---: | ---: |
| Automatisch gebuckette reeks, 50.000 samples | 593 ms | 791 ms |
| Dagoverzicht, 50.000 samples | 523 ms | 524 ms |
| Broncatalogus/latest-overzicht | 13 ms | 14 ms |
| Latest van één bron | 7 ms | 8 ms |
| Historiepagina met 200.000-sampleprobe | 159 ms | 159 ms |

De eerste historieaanvraag nam 283 ms in beslag, zonder caches te flushen.
Dit is een losse lokale waarneming, geen cold-cachemeting, vergelijking met een
gecontroleerde baseline of hosted-CI-/prestatiegarantie. EXPLAIN gebruikt voor
aggregatie de bestaande bron-/tijdindex als range; geen nieuwe index toegevoegd.

- Bestaande coverage-samenvatting uitgevoerd: regels **94,3%** (1518/1610),
  branches **83,5%** (680/814), methoden **96,5%** (443/459), instructies
  **95,4%** (8547/8960). Geen nieuwe drempel; packaged child-JVM's blijven
  niet-geïnstrumenteerd.
- Bestaande API-/ingestie-/replay-/revocatie-/restart-/browserregressies blijven
  groen. Na de run geen Testcontainers-containers achtergebleven, ook niet gestopt.
- Vier bestaande CI-wijzigingsfiltertests, 96 lokale Markdown-links/ankers en
  `git diff --check` geslaagd.

Definitieve log: `/tmp/opencode/home-monitor-62-full-verify.log`.
De oudere onderzoekslogs bevatten bewust de oorspronkelijke budgetfouten en
zijn geen bewijs dat de uiteindelijke suite faalt.

### Review: tijdelijke debuguitvoer verwijderd

De volledige queryplandumps, `System.out.println` en tijdelijke timingmeetlussen
zijn verwijderd uit de permanente tests, niet vervangen door logger-debuguitvoer.
De gegevens-/limietassertions blijven behouden; ook het aggregatieplan wordt
nu expliciet op gebruik van de bron-/tijdindex gecontroleerd. De timingtabellen
hierboven blijven historische onderzoeksresultaten uit de eerdere runs.

Na deze cleanup zijn **7 gerichte tests geslaagd** (6 unit + de miljoenrij-
integratiecase), nul fouten/skips en nul Checkstyle-overtredingen; `git diff --check`
geslaagd. Log: `/tmp/opencode/home-monitor-62-no-debug-verify.log`.
De volledige 163-test-run hierboven was vóór deze testcleanup en is daarvoor
niet opnieuw uitgevoerd; applicatiecode is bij deze cleanup niet gewijzigd.

Geen broker-/firmware-/account-/credentialwijziging, nieuwe autorisatie of uitrol.
Geen uitgesloten MQTT-netwerkproeven. Hosted CI voor de nieuwe code, echte
cold-cachemetingen, externe-testdatabaseverificatie en gecombineerde maximale
read/write/identitybelasting zijn niet uitgevoerd. Dit is geen bewijs van
volledige poolisolatie, gegarandeerde levering of nul ingestievertraging.
#62 blijft voor publicatie/review open; deze verificatie autoriseert geen uitrol.
