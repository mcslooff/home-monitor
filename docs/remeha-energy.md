# Herzienbare energieperioden (#150)

Vervolg: [begrijpelijke energiecategorieën, reeksselectie en periodetabel (#169)](remeha-energy-presentation.md).

De nieuwe [instelbare planning en historievoortgang](remeha-scheduling.md)
vervangt met V18 de hieronder beschreven vaste 900-secondenplanning en het
terugkerende overlappende lookbackvenster. Opslagsleutels en veilige API-validatie
blijven behouden.

Vervolg: [veilige foutdiagnostiek](remeha-diagnostics.md) voegt HTTP-/parser-/
validatie-/opslagdetails toe zonder bodies, geheimen of retrygedrag te wijzigen.

Deze zesde stap van [#140](https://github.com/mcslooff/home-monitor/issues/140)
breidt de bestaande [collector](remeha-collection.md) uit met read-only
daily/monthly/yearly-energie. Eigen additieve migratie **V17**; geen
meetpresentatie (#151) of verwarmingsbediening. De oorspronkelijke implementatie
deed geen live verificatie/deployment; de latere afzonderlijk goedgekeurde
devuitrol staat onderaan.

## Contractbewijs en expliciete onzekerheden

Voor de verwarmingsanalyse heeft de eigenaar op 1 januari 2027 aanvullend
bevestigd dat het verbruik een periodetotaal is, het tijdlabel de periode
begint en de Remeha op Europe/Amsterdam met automatische zomer-/wintertijd
staat. Zie [het actuele analysecontract](heating-analysis.md).
De onderstaande onzekerheden beschrijven het eerdere upstreambewijs;
er is geen nieuwe onafhankelijke providerproef uitgevoerd.

Referentie blijft de door de eigenaar aangewezen
[`msvisser/remeha_home`-revision `691f0c5f12666c1f0b618e252ceb9255c0ec4690`](https://github.com/msvisser/remeha_home/tree/691f0c5f12666c1f0b618e252ceb9255c0ec4690).
Context7 had geen specifieke match voor deze integratie; daarna zijn de reeds
bekende upstreambestanden gericht geraadpleegd:

- `documentation/api.md` beschrijft GET
  `/appliances/{id}/energyconsumption/daily`, `monthly` en `yearly`,
  alle met `startDate`/`endDate` en dezelfde responsvorm.
- `const.py` labelt alle zes velden als **kWh**. Dit is upstreambewijs, geen
  onafhankelijk bevestigde providerberekening of officiële eenheidgarantie.
- `coordinator.py` gebruikt ongeveer vijftien minuten voor energie, maar vult
  ontbrekende data met nullen/zeros aan. Die fallback wordt **niet** overgenomen.
- `api.py` bouwt lokale naive kalendergrenzen en plakt daar `Z` achter. Dat wordt
  **niet** overgenomen: alle requestgrenzen komen van echte UTC-instants.

De bron is afgeleid van appverkeer. De echte providerkalender/-tijdzone,
inclusiviteit van eindgrenzen, betekenis van `startDateTimeUsed`/`endDateTimeUsed`,
revisietermijn en consumed/delivered-berekening zijn hiermee **niet bewezen**.
De integratie bewaart die onzekerheid; geen kalenderlabels, totalen, tarieven,
gasvolume uit kWh of `gasCalorificValue`, COP of optelling van granulariteiten.
Geen upstream implementatiecode gekopieerd.

## Requestadmission en planning

Er is geen tweede worker of eigen loginlus. Per bestaande toegelaten poll:

1. Dezelfde auth-/consent-/cooldown-/databaselease laat één dashboard-GET toe.
2. Alleen appliances in **dat** dashboard met expliciet
   `capabilityEnergyConsumption=PRESENT true` komen in aanmerking.
   Missing/null/false is niet ondersteund, niet nulverbruik.
3. Eén begrensde databasequery leest maximaal 32 huidige appliance-ID's × drie
   granulariteiten. De planner kiest **hoogstens één** oudste due sleutel.
   Verdwenen of niet meer ondersteunde appliances worden niet op basis van oude
   snapshots doorgestuurd.
4. Vlak vóór het extra request wordt dezelfde lease/revisie opnieuw gecontroleerd.
   Revalidatie/disable tijdens de dashboard- of DB-fase kan geen energie-GET
   meer autoriseren.
5. Dezelfde bearer token gaat naar één energie-GET, zonder redirect/retry.
   De gedeelde transportlaag behoudt 15 seconden totale deadline, 5 seconden
   connecttimeout, streaminggrens 1 MiB en geen foutbodyconsumptie.
6. Dashboard, energieperioden, energiestatus en volgende due tijd committen
   samen onder dezelfde auth→collection-lockvolgorde en consent-/revisiefence.
   Geen DB-transactie tijdens HTTP. De bestaande ene opslagretry hergebruikt
   dezelfde immutable snapshot én energie-uitkomst; geen nieuw providerrequest.

Per bron/appliance/granulariteit wordt na een geslaagde, lege of afgehandelde
mislukte poging minimaal **900 seconden** gewacht. Een langere Retry-After gaat
voor. Bij een procesherstart blijft dit in de database staan.
Nieuwe/achterstallige sleutels worden eerlijk op oudste due tijd afgewerkt,
niet via onbeperkt inhaalwerk. Alle appliances/granulariteiten worden meegenomen,
maar de capaciteit is **één extra GET per dashboardpoll**, niet 96 tegelijk.
Bij veel appliances of een lang dashboardinterval kan de werkelijke interval
dus langer zijn dan vijftien minuten; dit is een lokale budgetkeuze, geen
bewezen providerquota of polling-SLA.

De bestaande `REMEHA_COLLECTION_ENABLED`-processchakelaar, afzonderlijke
ADMIN-toestemming en duurzame authpauze gelden voor **beide** soorten requests.
Er is geen extra energieflag die consent kan omzeilen.

### Begrensde overlapping, geen groeiende backfill

De terugkerende requests gebruiken echte UTC-grenzen:

| Granulariteit | Ophaalvenster bij normale planning | Maximale expliciete requestspanne |
|---|---|---:|
| DAILY | begin van twee UTC-dagen geleden t/m begin morgen | 7 × 24 uur |
| MONTHLY | begin van twee UTC-maanden geleden t/m begin volgende maand | 370 dagen |
| YEARLY | begin vorig UTC-jaar t/m begin volgend jaar | 1100 dagen |

`to` is een expliciete requestinstant; hiermee is de inclusiviteit bij de
provider **niet** vastgesteld. Overlap haalt lopende/recente perioden opnieuw
op voor correcties. Oude correcties buiten deze vensters worden niet automatisch
gevonden. Een historische caller kan alleen een afzonderlijk begrensd venster
vormen; er is geen nieuwe publieke backfillroute.

De decoder behoudt zijn oorspronkelijke grenzen; een opgeslagen energie-uitkomst
bevat extra maximaal **64 perioden**. De ondergrens blijft `from` minus **36 uur**.
Voor DAILY blijft de exclusieve bovengrens `to` plus **36 uur**. MONTHLY en YEARLY
accepteren ook de **volledige kalendermaand / het volledige kalenderjaar waarin
`to` valt**, plus dezelfde 36 uur marge. Deze bovengrens wordt in UTC met echte
kalendermaanden/-jaren bepaald, niet met vaste aantallen dagen. Bijvoorbeeld:
bij `to=2027-01-01` wordt een maandeindtimestamp van januari 2027 of een
jaareindtimestamp van 2027 geaccepteerd. Requestvensters veranderen niet en
brontimestamps worden niet aangepast. De timezone-/afrondingsmarge blijft
begrensd; dit claimt geen exacte provider-timezone. Een duplicaat UTC-instant of overschrijding wijst de energie-uitkomst
af, zonder een gedeeltelijke geslaagde periodebatch te bewaren.

## Identiteit, herzieningen en ontbrekende waarden

Sleutel:

```text
(sourceId, applianceId, DAILY|MONTHLY|YEARLY, provider.timeStamp.instant)
```

`sourceId` is dezelfde opaque credentialgeneratie als bij dashboards. Refresh
behoudt die; credentialvervanging krijgt een nieuwe generatie. Appliance-ID's
worden niet samengevoegd en granulariteiten worden niet bij elkaar opgeteld.

De originele timestampstring/offset/nanoseconden blijven naast de equivalente
UTC-instant behouden. Geen lokale tijd zonder offset als UTC behandelen; geen
UTC-instant teruglabelen als een bewezen lokale kalenderdag/maand/jaar.
Missing/null/sentinel is niet toegestaan voor een periode-identiteit.
De optionele response-`startDateTimeUsed`/`endDateTimeUsed` blijven inclusief
missing/null/sentinel bewaard, ook bij een lege respons.

Voor elk van de zes consumed/delivered × heating/hot-water/cooling-velden
blijven **MISSING / NULL / PRESENT** en de exacte `BigDecimal`-waarde behouden.
Geen SQL DOUBLE, afronding of gasconversie. Een nieuwere ontvangen periode
**vervangt** de vorige waarden, inclusief een nieuwe missing/null; niet optellen
bij elke poll en geen oude veldwaarde aanvullen. Ontvangstvolgorde bepaalt de
laatste bekende revisie; de provider levert geen bewezen revisienummer.

Een inhoudelijke wijziging verhoogt het lokale revisienummer. Numeriek
equivalente decimale schalen tellen niet als nieuwe inhoud. Een latere identieke
poll mag de ontvangsttijd bijwerken, maar voegt geen verbruik toe. Oude/gelijke
batchontvangsttijden kunnen een nieuwere poll of periode niet terugdraaien.

Een geslaagde lege root heeft uitkomst **EMPTY**, count 0, maar schrijft geen
periode met waarde nul en maakt eerder opgeslagen perioden niet opnieuw vers.
Een fout heeft een eigen categorie en **onbekende** count, niet 0.
Ontbrekende perioden worden niet verwijderd; hun oude ontvangsttijd blijft
zichtbaar. Een verdwenen capability kan oude historie niet tot actueel
ondersteunde/gezonde data verheffen.

## Fouten en behoud van dashboardcollectie

Een energie-HTTP-/responsfout wordt als veilige energie-uitkomst meegenomen.
Het al bruikbare dashboard wordt in dezelfde transactie nog opgeslagen;
de globale collectiecategorie meldt de energiefout, niet onterecht SUCCESS.
De laatste succesvolle dashboardtijd is dus **geen** energiesuccestijd.
De energiepoll heeft zijn eigen uitkomst/tijd/count/volgende poging.

API-401/403 blokkeert dezelfde authenticatierevisie duurzaam voor beide soorten
verzoeken. Transport/5xx/responsefouten en 429/Retry-After gebruiken de bestaande
gedeelde backoff; er kan niet tegelijk een dashboard-/energieretry starten.
Als zelfs het vastleggen onzeker blijft, blijft de bestaande conservatieve
leasepauze van kracht na herstel/herstart.

Elke databasefout rolt snapshot, perioden en pollstatus samen terug. Er is geen
gedeeltelijke energie-succesclaim. Een verloren commitbevestiging kan één expliciete
retry veroorzaken; die herhaalt geen HTTP en verdubbelt geen lokale failureteller.
Late resultaten na disable/accountwisseling/shutdown herstellen geen toestemming
en overschrijven geen nieuwere keuzes.

## V17, opslag en leesgrenzen

V17 maakt uitsluitend `remeha_energy_period` en `remeha_energy_poll`; V1–V16
blijven byte-ongewijzigd. Geen ALTER of inhoudsmigratie van bestaande tabellen.
Runtime heeft **SELECT, INSERT en UPDATE** op beide nieuwe tabellen nodig;
de migratie-identiteit daarnaast CREATE. Geen DELETE-/retentiepoort en geen
automatische downmigratie.

- Exacte periodesleutel: epochseconden+nanos, binaire source-/appliance-ID's.
- Private versie-1 typed JSON: maximaal **32 KiB per rij**, met DB-byte-/
  encoding-/nano-/countconstraints; geen onbegrensde bronbody of Java serialisatie.
- Eén poll schrijft maximaal 64 perioden + één pollstatus onder een korte
  snapshottransactie van vijf seconden. Periodewrites zijn expliciet begrensd,
  niet een onbeperkte bulkimport.
- De interne periodepoort geeft een geïndexeerd chronologisch prefix van
  maximaal **64 rijen** binnen een begrensd venster, zonder aggregaties of
  aanvullen van gaten. Dit is geen belofte van een volledige historie-export.
- Reads valideren encoding, identiteit en tijden. Onleesbare/corrupte opslag
  is STORAGE, nooit een gezond lege serie. Pollmetadata bewaren eveneens de
  oorspronkelijke aanvraag en responsegrenzen.

Een latere uitrol vraagt eigen toestemming, controle van grants en het aparte
migratie-/backup-/rollbackplan. De huidige devcollectie wordt door deze
implementatieopdracht niet gewijzigd. Bij een toekomstige uitrol kan bestaande
ADMIN-toestemming ook de nieuwe energie-endpoints activeren; dat moet expliciet
worden meegenomen in de goedkeuring. De algemene code-only deployguard blijft
een nieuwe migratieset weigeren.

## Verificatie

Fake clock, synthetische fixtures en disposable MariaDB; geen live provider-
login/read, credentialmutatie of brokerproef. Alleen het positieve
client→decoder→opslagpad doet toegestane loopback-GETs. Afwijzings- en
budgetpolicy worden lokaal of met mocks getest.

Uitvoerresultaten worden na de gerichte verificatie hieronder vastgelegd.
Een beschreven test of contractaanname is op zichzelf geen bewezen providerfeit.

### Uitgevoerd — 30 december 2026

De gerichte verificatie draaide in geïsoleerde bronkopieën, onder het bestaande
gezamenlijke budget van 150% CPU / 3 GiB / geen swap, inclusief disposable
databases. Geen bestaande runtime/configuratie/keyfiles veranderd.

```sh
# Alleen binnen de begrensde, geïsoleerde buildomgeving:
mvn -B \
  -Dtest=RemehaEnergyIngestionTest,RemehaHttpEnergyClientTest,RemehaCollectorTest,RemehaHttpDashboardClientTest,RemehaArchitectureTest,RemehaCollectionConfigurationTest,RemehaSnapshotCodecTest \
  -Dit.test=RemehaEnergyStoreIT,RemehaCollectionIT,RemehaAuthenticationIT,RemehaAdminUiIT,RemehaSnapshotStoreIT,PasskeyMigrationIT,WeatherStoreIT,MeasurementStoreIT,AirPropertiesBackfillIT \
  package failsafe:integration-test failsafe:verify
```

- Eerste run: **24 unittests en 71 integratietests geslaagd**.
- Na twee extra gerichte regressies voor offset-equivalente periodesleutels en
  gedeelde admission tijdens een lopend energieantwoord: **24 unittests en
  73 integratietests geslaagd**, geen failures/errors/skips, nul Checkstyle-
  overtredingen; BUILD SUCCESS in **4:45**.
- Onder de integratietests vallen 14 nieuwe energiegevallen en 59 bestaande
  collector-/auth-/UI-/snapshot-/meet-/weer-/passkeyregressies. Correcties,
  numerieke replay, verdwenen/null/zero-velden, lege/unsupported data, meerdere
  appliances/granulariteiten, gedeelde 429-/authpauze, disable, atomair rollback,
  verloren commitbevestiging en de toegestane drie-endpoint-GET-pipeline slagen.
- V16→V17 behoudt de bestaande auth-/collectieconfiguratie; V16-Flywayresources
  accepteren de uitgebreide database. Bestaande upgradeverwachtingen zijn alleen
  voor de extra migratie bijgewerkt; V1–V16 zijn ongewijzigd. Geen uitgevoerde
  vorige-binary-/live-restoreproef.
- Gezamenlijke geheugenspiek **1539768320 bytes** (circa **1,43 GiB**),
  geen OOM/limietoverschrijding. Het bronmanifest bleef tijdens die run gelijk.

Beschermde bron-/rapport-/budgetrecords:
`~/.local/state/home-monitor/verification/remeha150-20261230T100127Z/`
(eerste run) en `remeha150-20261230T100757Z/` (extra regressies groen).

Daarna is alleen de bestaande beheerstatus verduidelijkt: de succestijd heet
expliciet **dashboardcollectie**, niet een impliciete energiesuccestijd.
Energie heeft zijn eigen ophaalstatus. De UI-regressie controleert beide teksten.
Geen nieuwe energiepresentatie of nieuwe routes.
Dezelfde unitselectie plus uitsluitend `RemehaAdminUiIT` is daarop opnieuw
uitgevoerd: **24 unittests en vijf UI-integratietests geslaagd**, geen
failures/errors/skips en een ongewijzigd definitief bronmanifest.
Bewijs: `~/.local/state/home-monitor/verification/remeha150-20261230T101314Z/`.
Geheugenspiek circa **1,36 GiB**, geen OOM/limietoverschrijding.

Tijdens deze gerichte implementatieverificatie nog geen volledige `clean verify`-/
browserverificatie of nieuwe JavaScriptcoveragegate, hosted CI, live providerrequest/
login, deployment, grantmutatie, commit of push. De later afzonderlijk goedgekeurde
uitrol staat hieronder. Werkelijke providerunits/kalendergrenzen en quota blijven
de hierboven benoemde verificatiegaten; de bestaande devconfiguratie bleef intact.

## Afzonderlijk goedgekeurde devuitrol — 30 december 2026

De eigenaar heeft daarna deployment naar `home-monitor-dev` gevraagd. De
SELECT/INSERT/UPDATE/CREATE-grants voor **beide** energietabellen zijn read-only
bevestigd; geen grants door de agent gewijzigd. Vertrouwde HTTPS en de bekende
publieke CA-fingerprint zijn gecontroleerd. De actuele beheerderstoestemming
stond bij deze uitrol **uit**, zonder authblokkade. Die keuze is behouden:
de collector blijft procesmatig beschikbaar met default true, zonder cloudwerk
of verborgen nieuwe validatie-/enable-actie.

- Nieuwe volledige, geïsoleerde en begrensde `clean verify`: **306 unittests
  en 215 integratie-/browsertests geslaagd**, geen failures/errors/skips.
  Checkstyle: nul overtredingen; JavaScriptcoverage/LCOV voor alle vijf assets
  groen. Maven-duur **14:52**. Gezamenlijke geheugenspiek **2296446976 bytes**
  (circa **2,14 GiB**), CPU 150%, geen swap/OOM/limietoverschrijding.
- De zestien historische migraties zijn byte-identiek met de concrete vorige
  JAR. Alleen `V17__remeha_energy_periods.sql` is toegevoegd. Het geteste
  artifact behoudt aantoonbaar de processchakelaar-default true.
- Een versleutelde preflightbackup is in een eigen **netwerkloze pod** hersteld.
  De kandidaat migreerde deze kopie van V16 naar V17; de inhoud van alle
  **20 oude tabellen**, inclusief bestaande snapshots/collectiestatus en eerdere
  Flyway-history, bleef behouden. De concrete vorige binary startte ook
  succesvol op V17 zonder wijziging van die gegevens. De proefapp had expliciet
  collectie uit en geen externe keyfile; DB/app hadden eigen CPU-/RAM-caps.
- De kandidaat is gestopt aangemaakt met dezelfde volledige runtimeconfiguratie:
  UID/GID, hostnetwerk, namespaces/mappings, environment, limieten/policies en
  read-only mounts. De eerder geteste vergelijking negeert alleen de volgorde
  van onafhankelijke mountbestemmingen, niet hun attributen of overlapping.
  De algemene code-only deployguard is ongewijzigd.
- Vóór downtime zijn ongewijzigde credentials, collectiekeuzes en keyfiles
  opnieuw gecontroleerd. De writer stopte graceful met
  `drained=true pending=0`; daarna is een **verse tweede versleutelde backup**
  gemaakt. Vervolgens is uitsluitend de geverifieerde kandidaat gestart en V17
  toegepast. Geen live restore, downmigratie of Flyway-repair.
- Alle **184671 bestaande meetrijen** zijn inhoudelijk behouden. Bij de
  eindcontrole zijn **drie normale nieuwe metingen** ontvangen, zonder
  synthetische publicaties. Vaste instellingen, auth-/collectiegegevens,
  passkeykeuzes, bestaande snapshotinhoud en externe Remeha-keyfiles zijn
  ongewijzigd. Proxy-/Bij-Houden-diensten behielden hun PID/starttijd.
- Vertrouwde HTTPS, lokale beheerwachtwoordlogin/logout, veilige cookie en de
  read-only Remeha-pagina slagen. De pagina toont de collector als beschikbaar
  en toestemming als uitgeschakeld. De verduidelijkte dashboard-succestijd en
  eigen energie-ophaalstatus zijn zichtbaar; de workerthread is aanwezig.
  **Beide energietabellen zijn leeg**, zoals verwacht zonder toestemming.
  Geen providerlogin/refresh/API-read of enable/disable-actie door de agent.
- Geïnstalleerde JAR-checksum komt exact overeen met het volledig geteste
  artifact. Alle eigen restorecontainers/pod/datavolume en tijdelijke
  credential-/sessie-/artifactkopieën zijn opgeruimd.

Devimage: `localhost/home-monitor:schema150-20261230t102334z-0af163c4d4d4`.
Geteste/geïnstalleerde JAR-SHA-256:
`0af163c4d4d4ec30d1f6aae5cf64cb0a5b8e975eab9b4edba426b0ee50387df9`.
Dit was een expliciet toegestane dirty build vóór commit/push; de bronhashes zijn
vastgelegd zonder fictieve coderevisie.

De vorige container `home-monitor-dev-before-schema150-20261230t102334z`,
vorige/geteste JAR's, twee versleutelde backups en de bestaande recoverykey
blijven behouden. Beschermd bewijs en volledige rapporten:
`~/.local/state/home-monitor/dev-deploy/schema150-20261230T102334Z/deployment.json`.
Geen commit/push of nieuwe hosted CI voor deze uitrol. Werkelijke
energie-providerwerking, units/kalendergrenzen en quota zijn hiermee niet live
bevestigd. Via **Beheer → Remeha → Uitlezen inschakelen** kan de eigenaar bewust
dashboard én capability-gated energie activeren.
