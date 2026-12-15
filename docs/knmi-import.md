# Periodieke KNMI-import (#84)

De eigenaar heeft het totale budget vastgesteld op **maximaal 20 aanvragen per
voortschrijdend uur**, inclusief missers/herstel. De normale broncadans blijft
tien minuten. Het KNMI-plafond van 1000/uur is geen streefbelasting.
De [EDR-documentatie](https://developer.dataplatform.knmi.nl/edr-api) vermeldde
bij controle op 2026-12-14 nog 1000 requests/uur per geregistreerde EDR-key.

De [KNMI-weergave](weather-dashboard.md) leest uitsluitend eigen opslag en
start geen import of KNMI-request vanuit de browser.

De hieronder beschreven verificatie is code/fixturebewijs, geen live
importactivering. De eigenaar heeft daarna afzonderlijk #85 inclusief V11 naar
dev laten uitrollen; zie het uitvoeringsregister bij de KNMI-weergave.
Op 2026-12-15 heeft de eigenaar de beperkte DBA-grants toegekend en is KNMI
afzonderlijk geactiveerd, met readonly keymount. De eerste pogingen brachten
een HTTP-fout en daarna een native opslagrechtenprobleem aan het licht.
De [opslagcorrectie](weather-storage.md) is gericht getest en uitgerold;
KNMI staat aan. De normale poging op 2026-12-15 **19:53:42 UTC** heeft de
eerste waarneming succesvol opgeslagen en de backoff zelf beëindigd.
Dit was het pending bronpunt van 18:50 UTC; recente punten worden via de
normale vervolgplanning opgehaald. De poging van **19:56:42 UTC** bevestigt
zeven opgeslagen punten, nieuwste bronmeettijd **19:50 UTC**, alle 16 velden
PRESENT bij dat punt. Er is geen aanvraag geforceerd.
Ook de reguliere cyclus van **20:03:27 UTC** is geslaagd zonder nieuwe fout;
de bronhistorie stond toen nog op zeven punten met hoogste meettijd 19:50 UTC.
Importsucces en actuele bronmeettijd blijven daarom afzonderlijke metadata.

## Twee expliciete schakelaars

Import start alleen als zowel `KNMI_ENABLED=true` als
`KNMI_IMPORT_ENABLED=true` is ingesteld. Beide zijn standaard `false`.
Client-only opt-in start dus geen nieuwe scheduler. Een ontbrekende sleutel
leidt bij een toegestane poging tot een veilige configuratiefout en een pauze,
niet tot een crash van de sensorapplicatie of een requestlus.

Voor live activering zijn afzonderlijk nodig: eigenaarstoestemming, passende
databasegrants en een readonly gemount server-side sleutelbestand via
`KNMI_EDR_API_KEY_FILE`. Deze wijziging leest de bestaande privésleutel niet,
voert geen grant-/accountmutatie uit en registreert geen API-account.

De importer heeft een eigen enkele daemonworker, geen gedeelde
Camel-/ingestie-/webthread. Een lichte controletick om de vijftien seconden is
**geen HTTP-pollinterval**: de database en client moeten iedere echte poging
eerst toelaten. Er is geen groeiende taakqueue. Stoppen onderbreekt de worker
en wacht maximaal dertig seconden; een checkpoint/lease wordt niet gewist.

## Actuele waarnemingen

- De activeringsgrens wordt eenmalig opgeslagen bij de eerste succesvolle
  controletick met bereikbare database. Alleen bronmeettijden vanaf de eerstvolgende
  tienminutengrens op/na die activering zijn toegestaan. Een nanoseconde na een
  grens importeert niet alsnog het eerdere punt. Een restart vervangt deze
  activeringsgrens niet.
- Normaal wordt een bronpunt vanaf **3 minuten en 15 seconden na de
  tienminutengrens** opgevraagd. Dit is een conservatieve planningsdefault,
  geen KNMI-publicatiegarantie. Niet precies op een heel uur/minuut hameren.
- Een actuele aanvraag omvat hoogstens het laatste uur met alle 16 velden
  samen. De overlap vangt kort vertraagde/ontbrekende metingen op; opslag is
  idempotent. De bovengrens is één seconde na het gewenste laatste bronpunt,
  zodat dat punt binnen het lokale halfopen venster valt.
- De volgende actuele cyclus heeft voorrang boven nieuw herstelwerk.
  Een vrije herstelpoging wordt alleen gepland met ruimte vóór de volgende
  actuele cyclus. Langzame opslag, bronvertraging, backoff of storingen kunnen
  de actualiteit verslechteren: geen harde tienminuten-SLA.

## Beleefd budget en restartgedrag

Minimaal **drie minuten tussen toegelaten pogingen** begrenst deze import tot
maximaal twintig per voortschrijdend uur, zonder uurgrensburst. Geen directe
retry, nieuwe client per herstelactie of reset van de limiter om meer capaciteit
te krijgen. Twintig is een plafond; complete historie veroorzaakt geen extra
KNMI-verzoek.

V11 voegt uitsluitend `weather_import_control` toe, met één rij:

- activering, actuele voortgang en herstelcursor;
- het nog niet volledig verwerkte venster;
- volgende poging/backoff en een tijdelijk exclusief leasetoken;
- laatste goede bronmeettijd, laatste succesvolle import en laatste fout
  met eigen tijdstip.

De aanvraagreservering en lease committen **vóór** het netwerkverzoek. Een
herstart kan de wachttijd dus niet omzeilen. Twee importers met dezelfde
controledatabase kunnen niet gelijktijdig een geldige lease claimen.
De client gebruikt daarnaast een monotone procesklok: een vooruitspringende
wandklok geeft geen vroege extra poging vanuit dezelfde client.

De lease duurt tien minuten. Een verdwenen worker houdt capaciteit tijdelijk
vast; na verlopen kan een nieuwe worker het pending venster hernemen. Een
verouderd token kan geen checkpoint afronden. De worker controleert leaseverval
ook vóór verdere verwerking; opslag zelf blijft per waarneming idempotent.
Dit is geen onbeperkte distributed-lockgarantie bij procespauzes/netwerkpartities.
Gebruik één bedoelde actieve importinstantie en gesynchroniseerde hostklokken.
Andere toepassingen met dezelfde API-key maar zonder deze controletabel vallen
niet onder deze lokale budgetbewaking. Geen “nooit geblokkeerd”-garantie.

## Gemiste en later aangevulde gegevens

Herstel loopt in vensters van maximaal 24 uur, nooit vóór activering en nooit
ouder dan het ingestelde contractvenster van **zeven verstreken dagen**.
De recente uur-overlap blijft bij de actuele stroom; herstel behandelt oudere
intervallen en maakt na een afgeronde ronde pas **zes uur later** een nieuwe
ronde. Geen heel zeven-dagenarchief per tien minuten downloaden.

Vóór een herstelrequest controleert de importer de eigen begrensde opslag.
Als ieder verwacht tienminutenpunt alle 16 velden met `PRESENT` of
`UNKNOWN_CODE` bevat, schuift de cursor op **zonder KNMI-aanvraag**.
Een onbekende code is immers niet hetzelfde als een ontbrekende meting.
Ontbrekende rijen, NULL/ontbrekende/ongeldige velden vragen wel een begrensde
hercontrole. Een blijvend gat wordt niet als nul of fictieve meting opgeslagen.

De cursor schuift pas na volledige lokale verwerking van het venster op.
Elke waarneming commit afzonderlijk volgens #83. Bij een fout halverwege
blijven eerdere commits bestaan, maar het pending venster blijft staan.
Hernemen geeft idempotente replays; er is geen onbegrensde in-memory queue.
Wijzigingen van reeds goede bronwaarden worden volgens het
[opslagcontract](weather-storage.md) als conflict geaudit, niet overschreven.

Bij lang uitval worden verlopen intervallen buiten het zeven-dagenvenster niet
alsnog bulkgeïmporteerd. De zesuursronde garandeert evenmin dat iedere aanvulling
vlak voor KNMI's publicatie-/vervalgrens wordt gezien. Er blijft dus een expliciet
compleetheids-/continuïteitsgat, geen stilzwijgende belofte van volledige historie.

## Fouten en status

429/5xx/netwerk-/responsefouten houden de bestaande clientbackoff van
20/40/80 minuten. Een langere `Retry-After` wordt gerespecteerd en persistent
bewaard, ook als het tijdstip groter is dan het bereik van SQL DATETIME.
Opslag-/configuratiefouten krijgen ten minste twintig minuten pauze.
Als de controledatabase zelf onbereikbaar is, is er geen netwerktoelating;
de vooraf gecommitte lease/reservering blijft behouden waar aanwezig.

401/403 zet een **persistente authstop**. Een gewone restart wist die niet.
Laat eerst de eigenaar credentials/rechten herstellen. Daarna vraagt het
gericht vrijgeven van die authstop en herinitialiseren van de client een
afzonderlijke operatorhandeling; niet de hele checkpoint-rij leegmaken,
activeringsgrens terugzetten of andere wachttijden/leases wissen.

`WeatherImportControl.status()` biedt interne metadata, nog geen webendpoint:

- `lastGoodMeasuredAt`: hoogste verwerkte bronmeettijd met ten minste één
  `PRESENT`-veld; geen online-status of kwaliteitskeurmerk;
- `lastSuccessfulImportAt`: laatste volledig verwerkte geldige API-response,
  ook als deze leeg was;
- `lastFailure`/`lastFailureAt`: laatste vaste foutcategorie/tijd, ook na herstel
  bewaard zodat successen en fouten niet worden verward;
- pending venster, volgende poging, lease en authstop.

Een lokaal volledig herstelvenster overslaan vernieuwt niet de API-succestijd.
Er worden geen bodies, sleutels, volledige URL's of oorspronkelijke exception-
causes gelogd of in checkpoints bewaard. Geen debugprints.

## Migratie, rechten en herstel

V11 wordt bij een toekomstige deployment ook met import uitgeschakeld gemigreerd,
maar de seedrij `{}` is nog **niet geactiveerd**. V1–V10 blijven onveranderd.
Runtime heeft SELECT en UPDATE nodig op de nieuwe controletabel; INSERT is
alleen voor de migratie nodig. De al gedocumenteerde beperkte #83-writergrants
blijven eveneens nodig. Geen grants automatisch toekennen.

Neem de controletabel mee in de coherente volledige backup, naast weather-data,
conflicten, raw/derived BME680-historie, identities, revisies en Flyway.
Een restore van een oude checkpoint kan oud werk opnieuw laten zien; beoordeel
daarom gecontroleerde hervatting, verstreken leases, budget en de activeringsgrens.
Geen schema-downgrade, blinde live restore of lease-/checkpointreset.

## Verificatie

Tests gebruiken testklokken, mockclient, loopback-HTTP-server en disposable MariaDB,
geen echte API-key of live KNMI-data. Ze toetsen planning/vensters, geen historie
vóór activering, twintig-per-uurgrens, lokale skip, opslagfout/replay,
overlap/stop, persistente backoff/authstop, restart en leasetoken-fencing.
De gerichte migratie-/opslagregressie omvat ook de bestaande BME680- en
backfillcases.

Gerichte run op 2026-12-14:

```sh
DOCKER_HOST=unix:///run/user/1000/podman/podman.sock mvn -B \
  '-Dtest=WeatherImport*Test,WeatherArchitectureTest,Knmi*Test,WeatherSnapshotCodecTest,MeasurementArchitectureTest' \
  -Dit.test=WeatherImportIT,WeatherStoreIT,MeasurementStoreIT,AirPropertiesBackfillIT verify
```

**71 tests geslaagd** (43 unit/architectuur, 28 MariaDB-integratie), nul
failures/errors/skips en nul Checkstyle-overtredingen; **2:42 min**.
De integratierun omvat acht importcontrolecases, negen weather-opslagcases,
tien bestaande BME680-opslagcases en één bestaande backfill/startupcase.
Ook 171 lokale Markdown-bestandsverwijzingen gecontroleerd, geen ontbrekende
doelen; geen anker-/externe-linkclaim.

Geen echte beperkte runtime-accountgrants, live import, nieuwe deployment,
volledige regressie-/browser-/loadsuite of hosted CI beproefd.
