# Remeha-dashboardopslag en begrensde reads (#148)

Deze vierde stap van [#140](https://github.com/mcslooff/home-monitor/issues/140)
voegt alleen opslag-/applicatiepoorten en de **additieve V15-migratie** toe.
Geen collector, providerrequest, authenticatieactie, nieuwe webroute of enablement.
De implementatie autoriseert op zichzelf geen live databasewijziging; de latere
afzonderlijk goedgekeurde devuitrol staat hieronder. #149 moet deze poorten expliciet gebruiken.

Vervolg: [#149](remeha-collection.md) gebruikt de opslag nu met een aparte,
transactionele consent-/revisiefence en duurzame collectiestatus. De hieronder
beschreven V15-uitrol activeerde die collector niet; V16 vraagt een nieuwe
afzonderlijk goedgekeurde uitrol.

## Snapshotidentiteit en collectorafspraak

Een snapshot is één **hele geslaagde dashboardcollectie**, niet één meting
per apparaat. Sleutel: **`(sourceId, dashboard.collectedAt)`**. Een collectie met
dezelfde waarden maar een nieuwe ophaaltijd is een nieuwe snapshot. Alle
appliances en beide soorten zones worden samen atomair opgeslagen.

Dit concretiseert de eerdere voorsteltekst in #142: geen losse appliance-rijen
die bij een verdwenen apparaat met een oudere collectie worden samengevoegd.
Een nieuw leeg dashboard is een aanwezige lege snapshot, niet “geen rij”.
Een appliance of zone die in de nieuwste collectie ontbreekt, blijft daar
ontbreken. History bevat uiteraard nog de oorspronkelijke oudere collecties.

- `sourceId`: opaque, hoofdlettergevoelige ASCII-identiteit, 1–128 tekens,
  `[A-Za-z0-9][A-Za-z0-9._:-]*`. Geen e-mail/wachtwoord/token als bron-ID.
- #149 kiest een stabiele integratie-/accountgeneratie en houdt deze gelijk
  over tokenrefreshes. Wijzig bij een accountwisseling de brongeneratie zodat
  geen gegevens van twee accounts worden samengevoegd. Deze stap leidt een
  bron-ID niet af uit credentials en schrijft geen authenticatie-instellingen.
- Appliance- en zone-ID's blijven exact in de typed snapshot staan.
  Zone-identiteit is `(applianceId, zonetype, zoneId)`, niet de veranderlijke naam.
- Eén poll krijgt **één vaste `collectedAt` en inhoud**. Bewaar dit object voor
  een opslagretry; vraag niet opnieuw providerdata op onder dezelfde sleutel.

`RemehaSnapshots` is de expliciete applicatiepoort. De repositorypoort biedt:

```text
store(snapshot) -> STORED | REPLAY
latest(sourceId) -> Optional<hele snapshot>
history(sourceId, from, to, before, limit) -> snapshots + nextBefore
```

De poorten authenticeren niet, roepen de cloud niet aan en retryen niet
automatisch. Bij een onbekende commituitkomst krijgt de caller `STORAGE`.
Een expliciete retry met dezelfde sleutel/inhoud convergeert naar één rij:
`REPLAY` als die al gecommit was, anders `STORED`. Gewijzigde inhoud onder
dezelfde sleutel geeft **`CONFLICT`**, zonder overschrijven.

## Opslagformaat en precisie

V15 maakt alleen `remeha_dashboard_snapshot`; geen wijziging of foreign key
naar BME680-, weer-, identity- of authenticatietabellen. Runtime vereist
**SELECT en INSERT** op de nieuwe tabel; migratie-/granttoekenning gebeurt
alleen bij een afzonderlijk goedgekeurde uitrol. Er is geen UPDATE-/DELETE-
repositorypoort en geen automatische retentie of downmigratie.

De composite primary key is `(source_id VARBINARY(128), collected_second BIGINT,
collected_nano INT)`. Epochseconden plus nanoseconden voorkomen afronding naar
microseconden of verwarring met lokale SQL-tijdzones. `collectedAt` heet nergens
“measuredAt”: het is ophaaltijd, niet gegarandeerd bronmeettijd.

De versie-1 payload is **private typed JSON** in een begrensde MEDIUMBLOB,
geen ruwe providerbody en geen Java-native serialisatie. De huidige domeinrecords
worden zonder verloren velden bewaard:

- alle statusstrings, metadata, namen en originele capabilitynamen/flags;
- expliciet **MISSING / NULL / PRESENT**, inclusief nul, false en lege lijsten;
- exacte numerieke waarde als `BigDecimal`, tot de bestaande contractgrenzen
  van 100 significante cijfers en absolute schaal 1000;
- de originele bronklokstring, offset, nanoseconden en sentinelbetekenis;
  ontbrekende/null/sentinel-brontijd wordt nooit met `collectedAt` aangevuld.

De canonical writer sorteert capabilitymaps en normaliseert decimale schaal.
`1.2300` en `1.23` zijn dezelfde inhoud; `10` kan terugkomen als `1E+1`.
Dat is exact dezelfde numerieke waarde, geen afronding. Java-`BigDecimal.equals`
of recordequals is daarom geen waardevergelijking over verschillende schaal;
gebruik `compareTo`. Lijstvolgorde blijft behouden en hoort bij de collectie.
Aanpassing van het canonieke opslagformaat vraagt een bewuste versie-/migratiekeuze.

Er is een aparte mapper, zonder wijzigingen aan globale Jacksoninstellingen.
Encodingversie, payloadlengte en nanos zijn ook databaseconstraints.
Een onbruikbare versie/payload of niet-kloppende ophaaltijd geeft `CORRUPT`,
geen gezond leeg resultaat. Payloads/IDs/SQL/onderliggende exceptiondetails
komen niet in de veilige opslagfouten terecht. Bewaar database/backups als
persoons-/woninggegevens; zet geen bind-/body-debuglogging aan.

## Grenzen en querygedrag

| Grens | Maximum / betekenis |
|---|---|
| Eén opgeslagen payload | 4 MiB |
| Historypagina | 20 collecties en samen 8 MiB payload |
| Eén historyvenster | 31 dagen |
| Interval | `[from,to)` op **collectietijd** |
| Volgorde | `collected_second DESC, collected_nano DESC` |
| Cursor | `before` exclusief, binnen hetzelfde bron-/tijdvenster |
| Transactie | Eigen REQUIRES_NEW, repeatable-read, timeout 5 seconden |

Latest gebruikt één geïndexeerde bronquery met LIMIT 1. History gebruikt de
primary-key range om maximaal `limit+1` **kleine headers** op te halen, kiest
het bytebegrensde prefix en haalt de gekozen payloads in één batch op.
Dus één query bij een lege pagina, anders **twee queries**, onafhankelijk van
het aantal appliances/zones/velden. Geen OFFSET, onbeperkte scan of N+1 per veld.
De cursor is de laatste werkelijk geretourneerde ophaaltijd, ook als het
bytebudget eerder dan de gevraagde paginagrootte stopt.

Metadata- en payloadread vallen onder één consistente readtransactie.
Store rapporteert pas `STORED` na commit. Roep deze korte poorten niet aan
vanuit een langlevende callertransactie: REQUIRES_NEW kan dan een extra
poolverbinding nodig hebben. Er worden geen providerrequests in de
databasetransactie uitgevoerd.

Een repositoryfout is **READ**, geen `Optional.empty()` of oude-waarde-fallback.
`latest` betekent uitsluitend *laatste opgeslagen succesvolle collectie*.
#149/#151 moeten de expliciete collectietijd combineren met collectiefouten/
authenticatiepauzes en mogen oude data niet als momenteel gezond labelen.
Dit opslagissue implementeert geen freshnessclaim of last-error-collectorstatus.

## Verificatie

Synthetische fixtures en disposable testdatabases, met de bestaande begrensde
build-/testcontainerhulpmiddelen. Geen live Remeha-gegevens of live DB-mutaties.

- Typed encode/decode van alle bekende velden, exacte decimalen, canonieke replay,
  corruptie-/versieweigering en venster-/cursorpolicy.
- MariaDB: meerdere zones, metadata/statussen/capabilities, nullable bronklok,
  nanoseconden, replay, conflict zonder overschrijven, concurrency, rollback
  en expliciete retry na een gesimuleerde verloren commitbevestiging.
- Latest-ordering, verdwenen appliances/zones, geslaagde lege root, source-isolatie,
  keysetpagina's, primary-keygebruik, constant queryaantal en bytebudget.
- V14→V15 behoudt alle bestaande tabellen/inhoud, inclusief vooraf ingevoerde
  meet-/weerrijen; V14-Flywayresources accepteren de uitgebreidere database.
  Dit is geen werkelijk uitgevoerde oude-binary-/live-restoreproef.
- Bestaande migratieverwachtingen zijn alleen voor de extra additieve V15
  bijgewerkt; oude migratiebestanden blijven ongewijzigd.

Een toekomstige uitrol vraagt eigen toestemming, controle van grants en het
migratie-/rollbackplan. Het code-only devscript weigert een gewijzigde
migratieset bewust: dit issue mag dus niet blind via dat pad live worden gezet.

### Uitgevoerd — 29 december 2026

De verificatie draaide in geïsoleerde bronkopieën, met het bestaande gezamenlijke
budget van 150% CPU / 3 GiB / geen swap, inclusief begrensde disposable databases.
Geen IDE-buildoutput hergebruikt en geen bestaande diensten gestopt.

1. Gerichte codec-/architectuurselectie: **7 unittests geslaagd**. In dezelfde
   brede integratierun slaagden **32 bestaande regressies**:
   RemehaAuthenticationIT (9), PasskeyMigrationIT (1), WeatherStoreIT (11),
   MeasurementStoreIT (10), AirPropertiesBackfillIT (1).
   De nieuwe opslagtest stopte toen op een te laat geïnitialiseerde tijdelijke
   testmap; de volledige eerste run was daarom niet groen.
2. Na correctie en expliciete trailing-documentweigering:

   ```sh
   # Alleen uitvoeren binnen de begrensde, geïsoleerde buildomgeving.
   mvn -B -Dtest=RemehaSnapshotCodecTest,RemehaArchitectureTest \
     -Dit.test=RemehaSnapshotStoreIT \
     package failsafe:integration-test failsafe:verify
   ```

   **7 unittests en alle 8 nieuwe database-integratietests geslaagd**;
   geen failures/errors/skips, nul Checkstyle-overtredingen, BUILD SUCCESS.
   Ook het werkelijke history-queryplan gebruikt PRIMARY, de historyread
   blijft twee queries en het paginabytebudget is op MariaDB getest.
   Gezamenlijke geheugenspiek circa **1,12 GiB**, geen OOM/limietoverschrijding.
3. `git diff --check` geslaagd. Alle veertien historische migratiebestanden
   blijven ongewijzigd. Op dat verificatiemoment nog geen volledige project-
   `clean verify`, browsercoveragegate, hosted CI, live login of deployment;
   de daaropvolgende afzonderlijk goedgekeurde uitrol staat hieronder.

De beschermde bron-/rapport-/budgetrecords staan onder
`~/.local/state/home-monitor/verification/remeha148-20261229T111401Z/`
(brede run) en `remeha148-20261229T112013Z/` (groene opslagrun).

## Afzonderlijk goedgekeurde devuitrol — 29 december 2026

De eigenaar heeft deployment naar `home-monitor-dev` en de nieuwe grants
expliciet bevestigd. **SELECT, INSERT en CREATE** voor de runtime-/migratie-
identiteit zijn read-only geverifieerd; de agent heeft geen grants gewijzigd.
De publieke CA is aan de bekende SHA-256-fingerprint getoetst.

Omdat de algemene devprocedure schemawijzigingen terecht weigert, is voor
deze goedgekeurde V14→V15-uitrol een aparte migratieprocedure gebruikt met de
gedeelde buildbudget-, runtimevergelijkings-, backup- en rollbackhelpers.
De code-only migratieguard is niet versoepeld.

- Nieuwe volledige, geïsoleerde en begrensde `clean verify`: **288 unittests
  en 187 integratie-/browsertests geslaagd**, geen failures/errors/skips;
  Checkstyle en de JavaScript-coveragegate zijn groen. Maven-duur **15:23**.
  Gezamenlijke geheugenspiek **2294677504 bytes** (circa **2,14 GiB**),
  CPU-quota 150%, geen swap, geen OOM/limietoverschrijding.
- De veertien bestaande migraties zijn byte-identiek met de concrete oude JAR;
  alleen `V15__remeha_dashboard_snapshots.sql` is toegevoegd.
- Een versleutelde preflightbackup is in een eigen **netwerkloze pod** hersteld.
  De kandidaat migreerde deze kopie naar V15; inhoud van alle **18 bestaande
  tabellen**, inclusief de oude Flyway-history, bleef behouden. Ook de concrete
  vorige binary startte succesvol op deze V15-kopie zonder inhoudswijziging.
  De nieuwe tabel bleef leeg. DB/app-proefcontainers hadden eigen CPU-/RAM-caps.
- De eerste geïsoleerde appstart stopte veilig op een naamconflict met de
  nog gestopte uitrolkandidaat. Er was toen geen live downtime/migratie.
  Na een andere naam voor de proefcontainer zijn restore/proeven hervat met
  exact dezelfde geverifieerde JAR, zonder een tweede build.
- Voor omschakeling is de oude writer graceful gestopt met
  `drained=true pending=0` en is een **verse tweede versleutelde backup** gemaakt.
  Daarna startte de kandidaat op live en migreerde uitsluitend naar V15.
  Geen restore/downgrade over de live database, geen Flyway-repair.
- Alle **176472 bestaande meetrijen** zijn inhoudelijk behouden; bij de
  eindcontrole zijn **12 normale nieuwe metingen** ontvangen. Geen synthetische
  publicaties. Vaste instellingen, opgeslagen Remeha-credentials/authmetadata,
  passkeykeuzes en externe keyfiles zijn ongewijzigd. Proxy-/Bij-Houden-
  diensten behielden hun PID/starttijd. Normale weatherimport blijft toegestaan.
- Vertrouwde HTTPS, lokale beheerwachtwoordlogin/logout, veilige cookie en de
  read-only Remeha-beheerpagina slagen. Geen Remeha-login/API-read of wijziging
  van enablement door de agent. De nieuwe snapshottabel is leeg; #149 moet
  de collector nog realiseren. Geïnstalleerde JAR-checksum komt exact overeen.

Devimage: `localhost/home-monitor:schema148-20261229t113340z-ee31086e7879`.
Geteste/geïnstalleerde JAR-SHA-256:
`ee31086e7879cbb0135cfaab72ae40a02663d686152058e99abf1cd47ecae313`.
Dit is een expliciet toegestane dirty build vóór commit/push; er wordt geen
niet-bestaande coderevisie aan toegekend.

De vorige container `home-monitor-dev-before-schema148-20261229t113340z`,
vorige/geteste JAR's, twee versleutelde backups en de bestaande herstelsleutel
blijven behouden. Bewijs en beschermde rapporten:
`~/.local/state/home-monitor/dev-deploy/schema148-20261229T113340Z/deployment.json`.
Alle eigen restorecontainers/pod/datavolume en tijdelijke credential-/sessie-
en artifactkopieën zijn opgeruimd. Geen commit, push of nieuwe hosted CI in
deze uitrolopdracht.
