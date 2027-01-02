# KNMI EDR-client (#82)

De backendclient volgt het [goedgekeurde contract uit #81](https://github.com/mcslooff/home-monitor/issues/81#issuecomment-7679544073)
en het [eigenaarsakkoord](https://github.com/mcslooff/home-monitor/issues/81#issuecomment-7679629313).
De implementatie staat in `weather/domain` en `weather/infrastructure/knmi`.
Dit document beschrijft de client; [opslag](weather-storage.md) en
[periodieke import](knmi-import.md) hebben eigen grenzen en bewijs.
De eigenaar heeft voor #84 het totale budget verhoogd tot maximaal twintig
applicatieaanvragen per voortschrijdend uur; UI en activering blijven afzonderlijk werk.

## Beleefd gebruik, geen quotum als streefwaarde

- Eén gerichte aanvraag voor **alle 16 velden samen**, uitsluitend Rotterdam
  Airport (`0-20000-0-06344`) in de gekozen tienminutencollectie.
- Minimaal **drie minuten tussen applicatieaanvragen**. Ook mislukte pogingen
  reserveren capaciteit; geen onmiddellijke applicatieretries en geen wachtrij.
  Een tweede gelijktijdige aanroep krijgt `BUSY`, zonder netwerkverzoek.
- Na succes gaat de drieminutenpauze vanaf voltooiing in. Een vooruitspringende
  systeemklok omzeilt de monotone timer niet; een teruglopende klok geeft geen
  extra capaciteit.
- Normale actuele import heeft een tienminutencadans. Herstel deelt het
  totaalplafond van **twintig applicatieaanvragen per uur**, niet 1000.
  Het KNMI-plafond van **1000 calls/uur per sleutel** blijft het externe plafond.
- 429, 5xx, overige HTTP-fouten, onbruikbare responses en transportfouten:
  pauze **20/40/80 minuten** bij opeenvolgende fouten. Een langer `Retry-After`
  (seconden of HTTP-datum) verlengt de pauze; ongeldige headers verkorten haar niet.
  Een extreem grote geldige wachttijd mag niet door overflow worden ingekort.
- 401/403 blokkeert verdere aanvragen vanuit deze clientinstantie. Eerst de
  sleutel/toegang door de eigenaar laten herstellen; pas daarna de client
  gecontroleerd opnieuw starten. Niet voortdurend herstarten om de blokkade
  of backoff te omzeilen.
- Bij een ontvangen HTTP-fout blijft de veilige statuscode beschikbaar in
  `WeatherReadFailure` en als gecontroleerde foutmetadata, bijvoorbeeld
  `REMOTE_HTTP_406`. De UI toont die code zonder responsebody, key/header of
  volledige URL te loggen. De oude categorie `REMOTE` blijft leesbaar; een
  vroegere niet-bewaarde status wordt niet achteraf ingevuld.

**Beperking:** de transportpoort op zichzelf is proces-/instantiegebonden.
Een restart reset de timer. Andere toepassingen met dezelfde sleutel delen
KNMI's quota maar niet deze limiter. Geen globale quotum- of
“nooit geblokkeerd”-garantie. De importer uit #84 voegt een persistente
reservering/lease en backoff toe. Gebruik één actieve importclient voor deze sleutel.
De client pollt niet zelf,
ook niet bij starten of dashboardverversing.

## Grenzen en configuratie

| Onderdeel | Grens |
| --- | --- |
| Productie-URL | Vaste HTTPS KNMI EDR-locatie; niet configureerbaar |
| Redirects | Niet volgen; Authorization niet doorsturen |
| Connecttimeout | 2 seconden |
| Totale HTTP-deadline | 10 seconden, inclusief responsebody; afbreken bij overschrijding |
| Responsebody | Maximaal 1 MiB, streaming begrensd vóór volledige buffering |
| Venster | Niet leeg, maximaal 24 verstreken uren per aanvraag |
| Resultaat | Maximaal 145 bronpunten inclusief mogelijke bovengrens; lokaal `[van, tot)` |
| Sleutelbestand | Maximaal 4096 bytes, één niet-lege ASCII-tokenregel |

Standaard `KNMI_ENABLED=false`; `KNMI_EDR_API_KEY_FILE` is leeg.
Zonder activering doet de client geen aanvragen en leest hij geen sleutel.
Een ontbrekende/onbruikbare sleutel geeft bij een expliciete aanroep
`UNCONFIGURED`, zonder netwerkverzoek. De Spring-configuratie voert geen
startup-probe of credentialregistratie uit.

Bij later afzonderlijk goedgekeurde activatie verwijst
`KNMI_EDR_API_KEY_FILE` naar een door de eigenaar ingericht secretbestand
buiten Git, alleen leesbaar voor de bedoelde runtimegebruiker (bijvoorbeeld
mode 600 of een passende readonly secretmount). Het bestaande privébestand
wordt niet automatisch gevonden, gekopieerd of ingelezen voor tests.
Een Docker-/Podman-secret moet in de container een eigen expliciet pad krijgen.
Alleen `KNMI_ENABLED=true` start geen import; ook `KNMI_IMPORT_ENABLED=true`
moet afzonderlijk zijn toegestaan en ingesteld.

De sleutel staat uitsluitend in de Authorization-header. Geen responsebody,
sleutel, request-URL of oorspronkelijke transport-/JSON-exceptie in de naar
callers doorgegeven fout. Die bevat alleen een vaste reden en zo nodig
`retryAt`. De client voegt geen logging, metricslabels met meetdata of debugprints
toe. Zet ook externe HTTP-wire-/headerdebugging niet aan bij echte credentials.

## CoverageJSON en gegevensbehoud

De parser controleert collectie-/coveragetype, station-ID, de huidige
stationcoördinaten, geografische/tijdreferentie, tijdas, dimensies/axisvolgorde
en de eenheid, methode en duur van ieder teruggeleverd geselecteerd veld.
Een stationsverplaatsing of contractwijziging vraagt review, geen stille acceptatie.
Onverwachte velden worden niet opgeslagen of als vervanging gebruikt.

Alleen de gekozen velden worden vertaald naar onveranderlijke waarnemingen met
KNMI-meettijd en afzonderlijke ontvangsttijd. Exacte decimalen blijven behouden,
geen presentatieafronding of formulefallback. De parser onderscheidt:

- `PRESENT`: bruikbare bronwaarde, inclusief geldige nul;
- `MISSING_PARAMETER`: veld geheel niet geleverd;
- `NULL_VALUE`: veld wel geleverd, waarde ontbreekt;
- `INVALID`: onbruikbare cel, eventueel met ontvangen numerieke waarde;
- `UNKNOWN_CODE`: ontvangen numerieke code zonder overeengekomen interpretatie.

Onbekende neerslagcodes en bijzondere windrichtingswaarden blijven numeriek
bewaard, zonder omzetting naar droog weer, windstilte of een modulohoek.
De eigenaar heeft op 2 januari 2027 `dd=0` als noord bevestigd: 0° en 360°
zijn beide geldige noordrichtingen. `pwc=87` wordt niet herschreven.
Negatieve straling wordt niet stilzwijgend op nul gezet. Een gedeeltelijke
meting behoudt bruikbare andere velden; corrupte structuur of gewijzigde
metadata geeft een veilige responsefout. Een lege geldige collectie is wel
een leeg resultaat, geen fictieve nulmeting.

De parser sommeert geen overlappende `R1H`-waarden, berekent geen hoekgemiddelden
en maakt geen grafiek-/retentiebeslissingen. Late aanvullingen, conflicten
tussen geldige waarden en checkpoints horen bij #83/#84.

## Verificatie en resterende grenzen

Lokale tests gebruiken uitsluitend een **synthetische** CoverageJSON-fixture,
een loopback-mockserver en een testklok; geen echte KNMI-sleutel of live requests.
Ze toetsen onder meer exacte decimalen, alle 16 velden, as-/tijdmapping,
halfopen grenzen, NULL/nul/ontbrekend/onbekend, ongeldige metadata,
drieminutenpacing/twintig-per-uurgrens, klokverspringing, concurrency, 429/5xx/backoff/Retry-After,
authstop, redirects, responsegrootte, langzame responsebody en standaard
uitgeschakelde Spring-configuratie.

De fixture gebruikt de publieke KNMI-metadata-/responsevorm, maar geen echte
meetwaarden uit het #81-onderzoek. Architectuurtests bewaken de frameworkvrije
domain/port en dat bestaande ingestie/dashboardpaden deze adapter niet aanroepen.
De gerichte uitvoering van
`mvn -B -Dtest=KnmiCoverageReaderTest,KnmiEdrClientTest,WeatherArchitectureTest,MeasurementArchitectureTest test`
slaagt: **26 tests, nul fouten/skips en nul Checkstyle-overtredingen**.
De 16 eenheid-/methode-/intervaldefinities van de synthetische fixture zijn
offline vergeleken met de eerder vastgelegde #81-metadata; geen nieuwe
KNMI-aanvragen. Dit is lokale verificatie, geen hosted-CI- of deploymentbewijs.
Geen claim over live TLS/proxy, alle KNMI-schemawijzigingen, de hele applicatie,
duurbelasting, globale sleutelquota of de nog niet gebouwde importketen.

Officiële achtergrond: [EDR-documentatie](https://developer.dataplatform.knmi.nl/edr-api),
[fair use](https://developer.dataplatform.knmi.nl/fair-use) en
[tienminutendefinities](https://dataplatform.knmi.nl/dataset/docs/10-minute-in-situ-meteorological-observations-1-0).
