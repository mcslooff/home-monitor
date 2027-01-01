# Indicatieve IAQ per sensor (#180)

## Goedgekeurd rekencontract: eigen model v1

De eigenaar heeft vóór implementatie de volgende mapping met rekenvoorbeelden
goedgekeurd. Dit is een transparante productheuristiek, **geen Bosch BSEC-index,
concentratiemeting, sensorcalibratie of gezondheidsbeoordeling**.

```
index = round_HALF_EVEN(500 × max(0, 1 − R/B))
```

- R is de positieve **opgeslagen** gecompenseerde gasweerstand, in kΩ, uit
  dezelfde latest-meetrij als de andere tegels.
- B is een sensor-eigen historische weerstandreferentie, eveneens in kΩ.
- Eigen modelversie: `relative-iaq-v1`; uitsluitend compensatieversie 1 is
  ondersteund. De bestaande compensatieformule/versie en opgeslagen meetrijen
  blijven ongewijzigd. Geen tweede vochtcorrectie of fallback naar ruwe weerstand.
- Bereik 0–500, zonder %-eenheid; lager = lager indicatief niveau.
- Bij R≥B is de index 0. De **ongecapte** verhouding blijft zichtbaar in details.
- R≤0, ontbrekende waarden/versies, onondersteunde compensatie, toekomstige
  meettijd, onvoldoende referentie of leesfouten leveren geen verzonnen score.

| R/B | Getoonde index |
|---:|---:|
| 1,20 | 0 |
| 1,00 | 0 |
| 0,90 | 50 |
| 0,80 | 100 |
| 0,50 | 250 |
| 0,30 | 350 |
| 0,10 | 450 |

Er wordt eenmaal HALF_EVEN afgerond naar het getoonde gehele getal. Bijvoorbeeld
50,5 wordt 50 en 51,5 wordt 52. Ook de kleur kiest uitsluitend op dat getal.
De numerieke mapping en de onderstaande kleuren zijn productkeuzes, geen
wetenschappelijk gevalideerde blootstellings- of alarmgrenzen.

## Referentie uit bestaande historie

Per stabiele `device_id`, met gelijke ondersteunde compensatieversie:

1. Neem het UTC-uurbegin van de latest-bronmeettijd als exclusieve eindgrens.
2. Gebruik het halfopen venster `[uurbegin − 7 dagen, uurbegin)`.
   Het gehele huidige meetuur blijft buiten de referentie.
3. Filter uitsluitend positieve, niet-NULL opgeslagen compensatiewaarden met
   compensatieversie 1. Lege uren blijven leeg; geen interpolatie.
4. Maak per gevuld UTC-uur een gemiddelde. Elk gevuld uur krijgt één stem,
   onafhankelijk van het aantal metingen in andere uren. De verdeling binnen
   één uur beïnvloedt nog wel het gemiddelde.
5. Vereis minimaal 72 gevulde uren over minimaal 72 uur, van eerste uurbegin
   tot einde van het laatste gevulde uur. Dus 72 opeenvolgende volle uurvakken
   voldoen; minder dan 72 uurvakken nooit.
6. Sorteer de uurgemiddelden; neem nearest-rank P90, rang `ceil(0,9 × n)`
   met rang 1 als kleinste waarde. Geen interpolatie tussen percentielpunten.

SQL levert uitsluitend uursom en aantal, niet de ruwe weekmetingen. Sorteren
vergelijkt rationele gemiddelden via kruisvermenigvuldiging; het geselecteerde
gemiddelde blijft als som/aantal behouden. De index wordt direct uit deze
exacte verhouding afgerond, zonder tussenafronding van B of R/B.
Decimale B-/ratio-details zijn uitsluitend benaderingen met DECIMAL128-precisie.
De index is onafhankelijk van een gezamenlijke wijziging van de weerstandseenheid.

Voldoende bestaande historie werkt meteen na een applicatieherstart; er is geen
kunstmatige nieuwe driedaagse kalibratie- of opwarmperiode.

## Begrenzing en foutisolatie

- De latest-source-read bepaalt eerst de maximaal 25 zichtbare
  sensoren. Een lookahead-sensor krijgt geen referentielezing.
- Alle ontbrekende referenties worden met maximaal één extra statement gelezen:
  een gebonden `UNION ALL` van sensor-/tijdindexbereiken. Per sensor maximaal
  168 uuraggregaten; per pagina maximaal 4.200 resultaatrijen.
- De bestaande twee gelijktijdige meetread-permits, read-only snapshot,
  transactiedeadline van twee seconden en SQL-/pooltime-outs blijven gelden.
  Een resultaatlimiet is op zichzelf geen scanarbeidgarantie; hiervoor zijn
  EXPLAIN en de representatieve weekfixture nodig.
- Maximaal 1.000 LRU-cacheentries, TTL 15 minuten. De sleutel omvat device-ID,
  referentie-uur, compensatieversie en eigen modelversie.
- Ook onvoldoende dekking en leesfouten zijn begrensde negatieve entries.
  Een verlopen succes wordt bij een leesfout niet opnieuw als score gebruikt.
- Eén niet-wachtende batchflight voorkomt gelijktijdige koude query-stormen.
  Andere koude verzoeken tonen tijdelijk een ontbrekende referentie; bestaande
  warme referenties en de overige tegels blijven beschikbaar.
- Alleen referenties worden gecachet. De huidige R komt altijd uit een nieuwe
  latest-read; late backlog zet latest niet terug. Late referentiemetingen kunnen
  na cacheverloop wel B veranderen.
- Geen meetrijupdates, IAQ-backfill, nieuwe collectie, providerverzoeken,
  extra browserpolling of schemawijziging.

## Tegel en uitleg

De zevende sensortegel heet **IAQ (indicatief)** en linkt naar `#iaq` op het
bestaande sensordetail. De zes bestaande waarden blijven staan. Rechtsboven
staat één klein decoratief rondje, zonder focusstop, tooltip of toegankelijke
classificatie. Getal en indicatief label blijven zichtbaar zonder kleur.

| Getoond getal | Rondje |
|---|---|
| 0–50 | `#2E7D32` |
| 51–100 | `#7CB342` |
| 101–150 | `#FBC02D` |
| 151–200 | `#F57C00` |
| 201–250 | `#EF6C00` |
| 251–350 | `#E64A19` |
| ≥351 | `#C62828` |
| Ontbrekend | Neutraal grijs, `—` en specifieke reden |

Geen luchtkwaliteitsklassen in zichtbare tekst, title/tooltip, ARIA-label,
legenda of statusmelding. Bestaande meettijd-/stale-/toekomstwaarschuwingen
blijven behouden. Referentie-eindtijd, referentieleestijd en evaluatiemoment
zijn geen nieuwe bronmetingen.

De details geven R, B, de ongecapte verhouding, venster, dekking, model en
beperkingen. Een constant belaste ruimte kan een lage relatieve index tonen;
langdurige belasting kan in de bewegende referentie terechtkomen. Een laag getal
of groen rondje bewijst dus geen schone lucht en ondersteunt geen vergelijking
tussen verschillende sensoren. Sensorwissels of gewijzigde heater-/firmware-
instellingen zijn uit deze kolom niet betrouwbaar herkenbaar; gebruik daarbij
een nieuwe bronidentiteit. Geen automatische reset of fictieve BSEC-accuracy,
inbrandings-/opwarmstatus, ppm/ppb, eCO₂ of bVOC.

## Verificatiestatus

De gerichte model-, cache-, tegel- en architectuurtests zijn geslaagd.
De disposable MariaDB-proef voor cacheverloop, herstart en late historie slaagt
eveneens. De numerieke UTC-/versie-/sensorproef vond aanvankelijk een onjuiste
schaalgevoelige testvergelijking (`100` versus `100.000000`); deze vergelijkt nu
numeriek, zonder de berekening of productiewaarden te wijzigen.

**Eerdere proef met de oude grens:** de koude pagina met 100 sensoren, zeven dagen historie en één
meting per minuut vereist aggregatie van 1.008.000 referentiemeetrijen.
De bestaande MariaDB-limiet `max_statement_time=2` onderbreekt dit statement.
De service toont dan eerlijk ontbrekende IAQ-waarden; de acceptatietest blijft
rood en verbergt dit niet als een geslaagde pagina zonder data.
De deadline, databasedichtheid en bestaande resourcecaps zijn niet verruimd of
verlaagd om de proef groen te maken.

De herhaling op 1 januari 2027 bevestigt de blokkade, nu met bewaarde EXPLAIN en
numerieke evidence vóór de acceptatieasserties:

- UTC-/interval-/versie-/sensor-/opslagproef en cache-/late-data-/herstartproef
  geslaagd; de derde, representatieve belastingproef faalt op beschikbaarheid.
- Alle 100 querytakken gebruiken werkelijk `range` op beide delen van
  `uq_measurement_device_time` (`device_id`, `measured_at`). Dit is dus niet
  simpelweg een ontbrekende bron-/tijdindex.
- Koude pagina: twee statements, 2.372 ms, nul beschikbare IAQ-scores door
  `SQLTimeoutException: max_statement_time exceeded`.
- Warme pagina: één statement, 183 ms, maar met de **negatieve foutcache**.
  Dit is geen succesvol IAQ-belastingsbewijs.

Evidence: `target/iaq-query-evidence.json`; duurzame kopie, test-/foutlogs en
resourcegegevens:
`.local/verification/home-monitor-query-180-20270101T144153Z/`.

### Nieuwe gebruikersgrens: maximaal 25 zichtbare sensoren

De eigenaar heeft de grens voor het overzicht en de IAQ-batch verlaagd naar
25 sensoren: 100 is niet representatief voor het beoogde huisgebruik.
De gerichte proef wordt herhaald met dezelfde zeven dagen minuutmetingen:
252.000 referentiemeetrijen, maximaal 4.200 uuraggregaten en één lookahead.
SQL-deadline, venster, meetdichtheid, minimale dekking en resourcecaps veranderen
niet. Dit is een expliciete productgrenswijziging, geen stil verkleinde fixture.

Bronpaginering gebruikt nu een afzonderlijke limiet van 25. Historiepagina's
behouden hun 100 meetrijen; ingestie, bestaande meetrijen en vervolgtoegang tot
eventuele extra opgeslagen bronnen worden niet gewijzigd.
Een aanvraag voor 26 IAQ-sensoren wordt vóór repositorytoegang geweigerd.
De herhaling op 1 januari 2027 is **geslaagd**:

- 24 gerichte unit-/model-/cache-/tegel-/architectuurtests en vier
  integratietests geslaagd, zonder failures, errors of skips; 3m15s.
- Alle 25 sensoren krijgen een beschikbare index uit 168 uuraggregaten;
  de lookahead-sensor blijft buiten de referentielezing.
- Koude pagina: twee statements (latest + één batch), **1.408 ms**.
- Warme pagina: één latest-statement, **76 ms**, met dezelfde beschikbare
  scores; ditmaal geen negatieve foutcache.
- Alle 25 EXPLAIN-takken gebruiken een range-scan op beide delen van de
  bestaande bron-/tijdindex. De deadline van twee seconden en alle bestaande
  resourcecaps zijn ongewijzigd; nul OOM-events.
- Bronpaginering met 25 zichtbare bronnen plus lookahead is eveneens getest.

Duurzame logs, queryplan, numerieke evidence en rapportkopieën:
`.local/verification/home-monitor-query-180-20270101T145140Z/`.
Dit is een gerichte proef; de volledige suite en de resterende UI-/browser-
acceptatie zijn hiermee nog niet bewezen.

### Alleen indien ook de nieuwe grens niet haalbaar blijkt

De geslaagde 25-sensorproef geeft nu **geen aanleiding voor een nieuwe tabel**.
De eerdere 100-sensorproef blijft als historische grensmeting bewaard.
Een mogelijk alternatief is een persistente uur-samenvatting per device-ID,
UTC-uur en compensatieversie, met positieve weerstandsom en aantal. Een koude
dashboardread hoeft dan hoogstens 4.200 samenvattingen te lezen in plaats van
de volledige ruwe week voor 25 sensoren. Dit voorstel wordt niet geïmplementeerd
zolang de nieuwe gerichte proef nog geen noodzaak aantoont en de eigenaar het
opslag-/bijwerkingscontract niet heeft goedgekeurd.

Dit is nog geen goedgekeurd schema-/schrijfcontract. Vóór implementatie moeten
de eigenaar en implementatie expliciet vastleggen:

- Begrensde, hervatbare en idempotente opbouw uit bestaande historie, zonder
  wijziging van raw/derived meetrijen of een fictieve nieuwe kalibratieperiode.
- Consistente verwerking van late metingen en onvoltooide transacties; een
  oplopend ID-checkpoint alleen bewijst geen volledige commitvolgorde.
- Welke bijwerkingsroute en versheids-/falenstatus gelden, zonder ongemerkt
  extra synchrone schrijffouten of kosten aan het ingestie-/replaycontract toe
  te voegen. Geen stille verouderde samenvatting als actuele referentie.
- Read-/schrijf-/concurrentiebudgetten, migratie en herstel van uitsluitend de
  nieuwe projectiedata; bewijs op dezelfde representatieve weekfixture.

Dit opslagalternatief is niet geïmplementeerd: er is geen nieuwe
productietabel, trigger of achtergrondworker toegevoegd. Zie hieronder voor
de latere volledige verificatie en de afzonderlijk geautoriseerde devuitrol.

## Geautoriseerde devuitrol: voorbereiding en browserregressie

De eigenaar heeft uitrol naar `home-monitor-dev` geautoriseerd. De eerste
veilige deployrun stopte vóór omschakeling: 390 unit-/policytests slaagden,
maar één van 248 integratie-/browsertests liep vast op tegelnavigatie.
De oorspronkelijke container bleef ongewijzigd draaien; vertrouwde
HTTPS-`/login` gaf daarna 200. Er is bij deze poging geen live databasebackup
of cutover gestart.

Een schone, geïsoleerde gerichte proef heeft een test-synchronisatierace
zichtbaar gemaakt: in alle drie browserzones en zonder JavaScript was de
documentstatus nog `loading`, met nul gerenderde Remeha-subgroepen; na `load`
waren de drie verwachte subgroepen aanwezig. De test wacht nu op documentload
en op het daadwerkelijk vervangen van de oude tegel bij de handmatige
fragmentswap, vóór de focusassertie. De oorspronkelijke structuur-, tijd-,
focus- en navigatieasserties blijven behouden; geen retries of ruimere time-outs.

Deze gerichte proef slaagde: zes tegelprojectietests en de browserflow met alle
vier varianten. Er zijn geen oorspronkelijke bronbestanden tijdens de run
gewijzigd; alleen build-/tooloutput is toegevoegd in de geïsoleerde kopie.
Synthetische screenshots en veilige navigatie-/DOM-statusmetadata staan onder
`~/.local/state/home-monitor/verification/home-monitor-navigation-180-20270101T153547Z/`.
De oorspronkelijke deployfout staat beschermd onder
`~/.local/state/home-monitor/dev-deploy/20270101T150746.445805Z/`.

## Devuitrol afgerond — 1 januari 2027

De tweede deploymentrun heeft de volledige geïsoleerde `clean verify` succesvol
afgerond: **390 unit-/policytests en 248 integratie-/browsertests**, nul failures,
errors of skips. Ook Checkstyle, CI-/artifactcontracttests en de bestaande
JavaScript-regressie-/coveragerapportage zijn geslaagd.

De bestaande code-only flow heeft vervolgens bevestigd:

- Migratiebestanden en runtimeconfiguratie ongewijzigd.
- Graceful drain vóór backup; verse versleutelde databasebackup en geslaagde
  decryptiecontrole. Geen volledige database-restoretest bij deze code-only run.
- Fingerprints van vaste tabellen en reeds bestaande meetrijen ongewijzigd
  na startup; normale nieuwe ingestie blijft mogelijk.
- Geïnstalleerde JAR-checksum gelijk aan het volledig geverifieerde artifact:
  `fb990955231f0697b40a22124b15280004542db7d0860e6cf1f11c1ac7bb46f5`.
- Image `localhost/home-monitor:dev-20270101t154155.603603z-fb990955231f`.
- Oude container behouden als
  `home-monitor-dev-before-20270101t154155.603603z`.

### Nacontrole en herstel van launcher-stop

De wrapper meldde `verified` om 16:01:47 UTC. Direct na het eindigen van de
tijdelijke systemd-deployservice stopte de nieuwe container echter met
SIGTERM/exitcode 143, zonder OOM; de onafhankelijke nacontrole vond HTTPS 502.
Dit viel samen met het afsluiten van de launcher, die `KillMode=control-group`
gebruikte. De exacte signaalherkomst is niet rechtstreeks gelogd; de
launcher-lifecycle is de waarschijnlijke oorzaak, niet een bewezen applicatiecrash.

De **zelfde geverifieerde kandidaat** is buiten die afgeronde launcherservice
opnieuw gestart. Om 16:03:01 UTC waren vertrouwde HTTPS-`/login` (200), draaiende
container en geïnstalleerde JAR-checksum opnieuw bevestigd. Een latere controle
bevestigde dat de runtime actief bleef en niet meer in de launcher-cgroup zat.
Geen binary-rollback of database-restore uitgevoerd; oude container en backup
blijven behouden.

Beschermd deploymentrecord, checksums, testresultaten en nacontrole:
`~/.local/state/home-monitor/dev-deploy/20270101T154155.603603Z/`.
De aanvullende bestanden `post-service-container-state.json`,
`post-restart-verification.json` en `post-restart-cgroups.json` bewaren de
stop-/herstelcontrole. Deel deze beschermde deploymentmap niet ongefilterd.

Uitgerold uit de vastgelegde ongecommitte bronkopie; geen commit, push of merge
uitgevoerd. Geen schemawijziging, credentialmutatie of extra collectie
geactiveerd. Bestaande browsersessies zijn door de herstart vervallen.
De eigenaar heeft na de uitrol goedkeuring gegeven voor commit, push en een PR.
Er is geen geautomatiseerde geauthenticeerde live-UI-controle of live
sensorcalibratie geclaimd.

## Bronnen en grenzen

- [Oorspronkelijk artikel](https://bluegrays.com/nl/blog/bme680-arduino-iaq):
  aanleiding voor sensor-eigen referenties en onderscheid met BSEC, geen
  validatie van dit model.
- [Opgeslagen compensatie](stored-air-values.md): de bestaande empirische
  absolute-vochtcorrectie, niet opnieuw toegepast.
- [Tegeloverzicht](dashboard-tiles.md) en [dashboardtijd-/refreshcontract](dashboard-live.md).

Het aanvullende door de eigenaar gedeelde AI-antwoord is secundaire context,
geen onafhankelijke sensorcalibratie. Zeven dagen, P90, dekkingsgrens, mapping
en cache-TTL zijn expliciete eigen engineeringkeuzes.
