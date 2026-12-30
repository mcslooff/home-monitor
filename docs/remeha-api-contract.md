# Remeha Home-responscontract (#142)

Deze eerste stap van [#140](https://github.com/mcslooff/home-monitor/issues/140)
levert uitsluitend immutable Java-records en een begrensde, lokaal aangeroepen
responsdecoder. Er zijn **geen** HTTP-client, login, credentials, database,
scheduler, configuratieflags of schermen toegevoegd. De applicatie activeert
de decoder niet automatisch. Er is geen nieuwe dependency of Home Assistant
runtime nodig.

## Herkomst en hergebruik

Referentie:
[msvisser/remeha_home, revision `691f0c5f12666c1f0b618e252ceb9255c0ec4690`](https://github.com/msvisser/remeha_home/tree/691f0c5f12666c1f0b618e252ceb9255c0ec4690).
Geraadpleegd:

- `documentation/api.md`: dashboard- en daily/monthly/yearly-energierespons.
- `custom_components/remeha_home/api.py`: read-endpoints, technische metadata
  en de bestaande login-/refreshflow als context voor de volgende stap.
- `custom_components/remeha_home/coordinator.py`: appliances/zones, technische
  gatewayvelden en ophaalintervallen.
- `custom_components/remeha_home/const.py`: sensornamen en gerapporteerde eenheden.

De upstreamdocumentatie is afgeleid van appverkeer, niet van een gegarandeerd
officieel providerschema. De repositoryroot bevat op deze revision geen
licentiebestand. Daarom is **geen implementatiecode overgenomen**: de decoder is
zelfstandig geschreven op basis van de beschreven wirevelden. De fixtures zijn
zelfstandig gemaakte, synthetische voorbeelden met fictieve identifiers,
namen en waarden; geen accountgegevens of onderschept privéverkeer.
Een toekomstige codekopie vraagt een afzonderlijke licentiecontrole.

De eigenaar gebruikt de Remeha Home-app al. Merk-/modelonderzoek en een lokale
gateway zijn geen voorwaarden voor deze cloudintegratie.

## Modellen en veldbetekenis

Package: `nl.tufa.poc.bme680.remeha.domain.model`.

| Model | Wirevelden / betekenis |
|---|---|
| `RemehaDashboard` | Verplichte `appliances`-lijst; daarnaast expliciete lokale `collectedAt`, niet afkomstig uit de JSON |
| `Appliance` | `applianceId`, online/connection/pairing/error/thermal/operating-status, naam/type, optionele bronklok, druk, capabilities, outdoor/holiday/autofilling en de twee zonelijsten |
| `ClimateZone` | Eigen `climateZoneId` en parent `applianceId`, naam/type/icon, demand/mode/strategy, fireplace, temperaturen/setpoints, volgende wisseltijd, capabilities, preheat en tijdelijke override |
| `HotWaterZone` | Eigen `hotWaterZoneId` en parent `applianceId`, naam/type/mode/status, temperatuur/setpoints/ranges, boost, capabilities, volgende wissel en programmanummer |
| `OutdoorTemperature` | Afzonderlijke appliance-/internet-/cloudtemperatuur, bron, gebruiksflags en weerstatus; niet samengevoegd tot één lokale buitentemperatuur |
| `RemehaTechnicalDetails` | Alleen de door upstream gebruikte `applianceName` en `internetConnectedGateways` met `name`, `hardwareVersion`, `softwareVersion` |
| `RemehaEnergyResponse` | `startDateTimeUsed`, `endDateTimeUsed`, verplichte `data`-lijst van perioden met `timeStamp` en zes afzonderlijke consumed/delivered-waarden |

Componentnamen volgen de casegevoelige upstreamnamen, inclusief
`comfortSetPoint`, `currentScheduleSetPoint`, `nextSetpoint` en upstreamspelling
`activeDwhTimeProgramNumber`. Numerieke metadata zoals icon/programmanummer wordt
zonder onbewezen integerconversie behouden als `BigDecimal`.

Statussen zijn open strings: een nieuwe code wordt niet automatisch `Idle`,
`Off`, gezond of fout. Velden met prefix `capability` worden als een immutable
map met oorspronkelijke sleutel en booleanveld bewaard, inclusief nieuwe
booleanflags. Een ontbrekende sleutel in deze map betekent **ontbrekend**, niet
`false`; een aanwezige nullflag blijft expliciet NULL. Een niet-boolean
capability wijst deze versie van de respons af.

De nog ongedocumenteerde inhoud van `solarThermals` en overige onbekende
properties wordt genegeerd; er wordt geen solarcontract of volledig
technicaldetails-schema geclaimd. Bekende velden met een verkeerd JSON-type
worden niet stilzwijgend genegeerd of naar strings/getallen geconverteerd.

### Ontbrekend, null en leeg

Ieder optioneel getypeerd veld gebruikt `RemehaField<T>`:

- `MISSING`: property niet aangeleverd.
- `NULL`: property expliciet JSON-null.
- `PRESENT`: werkelijke waarde, inclusief nul, `false` of een lege lijst.

Rootlijsten `appliances` en `data` moeten bestaan en arrays zijn; een ontbrekende
of nullrootlijst is geen geslaagde lege respons. Zonelijsten en gatewaymetadata
zijn optioneel en behouden deze drie toestanden. Een snapshot wordt nooit met
oudere goede waarden aangevuld. Modellen geven geen mutabele Jackson-nodes door;
lijsten en maps worden defensief gekopieerd.

### Tijd en identiteit voor vervolgwerk

- Een timestamp behoudt de oorspronkelijke ISO-offsetstring én de equivalente
  UTC-`Instant`, inclusief subseconden. Geen offsetloze lokale klok accepteren
  en vervolgens als UTC labelen.
- Het upstream jaar-één-patroon (`0001-01-01T00:00:00Z`) wordt conservatief als
  sentinel herkend voor timestamps met jaar 1. De bronstring blijft behouden;
  `sentinel=true`, `instant=null`. Dit is geen historische meting.
- `currentTimestamp` kan NULL/ontbrekend/sentinel zijn. `collectedAt` is apart
  verplicht en is nooit bewijs van de daadwerkelijke meettijd of versheid
  bij de ketel. Holiday-/schedule-/overrideklokken zijn geen meettijden.
- Root-appliances hebben unieke, niet-lege IDs. Elke zone heeft een eigen ID en
  moet naar de omvattende appliance verwijzen. Zone-IDs zijn uniek per
  appliance/zonetype. De decoder vereist geen UUID-syntax die upstream niet
  als harde garantie documenteert.
- #148 concretiseert de snapshotsleutel als `(sourceId, collectedAt)` voor het
  **hele dashboard**, inclusief alle appliance-/zone-identiteiten. Zo worden
  verdwenen entiteiten niet met oudere waarden aangevuld. Een collectie krijgt
  één vaste ophaaltijd; opslagretry hergebruikt die tijd en inhoud.
  Zone-identiteit blijft `(applianceId, zonetype, zoneId)`. Een nieuwe poll met
  dezelfde waarden blijft een nieuwe collectie, geen bewezen nieuwe bronmeting.
  Zie [snapshotopslag](remeha-snapshots.md) voor precisie, bronafbakening,
  idempotentie/commitonzekerheid en begrensde leespoorten.
- Een energieperiode vereist een echte, offsetdragende `timeStamp`, geen
  missing/null/sentinel. Gelijke UTC-periode-instants binnen één respons zijn
  ongeldig, ook bij verschillende offsetspelling. De decoder sorteert niet en
  verzint geen ontbrekende perioden.
- Voor #150 is de periodensleutel
  `(integration/source, applianceId, granularity, timeStamp.instant)`.
  Appliance en `DAILY`/`MONTHLY`/`YEARLY` komen uit de requestcontext, niet uit
  de responsebody. Dezelfde periode kan bij een volgende fetch wijzigen.
  Een nieuwe ontvangst is geen extra verbruik en geen snapshotconflict.
  Eerst providergrenzen/tijdzone verifiëren voordat perioden kalenderlabels
  krijgen of maand-/jaarwaarden met dagwaarden worden vergeleken.

### Eenheden en nog onbewezen semantiek

Temperaturen zijn °C en `waterPressure` bar volgens upstreamsensoren.
Upstream labelt de zes energievelden als kWh:
`heatingEnergyConsumed`, `hotWaterEnergyConsumed`, `coolingEnergyConsumed`,
`heatingEnergyDelivered`, `hotWaterEnergyDelivered`, `coolingEnergyDelivered`.
De decoder bewaart deze waarden afzonderlijk als exacte `BigDecimal`, zonder
afronding, sommering, monotoniciteitsclaim of ontbrekend-naar-nul-fallback.
Decimale **waarde** blijft behouden; oorspronkelijke lexicale schaal/spelling
van een getal is geen contract.

De [energiecollectie uit #150](remeha-energy.md) gebruikt begrensde UTC-requests
en herzienbare periodesleutels. De precieze providerberekening, tijdzone,
dag-/maand-/jaargrenzen, inclusiviteit van `startDateTimeUsed`/`endDateTimeUsed`
en eventuele schatting/verbruiksreferentie blijven zonder aanvullend
providerbewijs expliciet **ongeverifieerd**. Geen
gasvolume uit kWh of `gasCalorificValue` afleiden. De eenheid van
`gasCalorificValue` is hier niet vastgesteld; `boostDuration` is in het voorbeeld
null en wordt voorlopig als optioneel getal gemodelleerd zonder duur-eenheid.
Aanvoer-/retourtemperatuur staat niet in de aangetoonde respons en wordt niet
beloofd.

## Begrensde decoder

`RemehaResponseReader` heeft drie expliciete ingangen:
`dashboard(byte[], Instant)`, `energy(byte[])`, `technicalDetails(byte[])`.
Grenzen zijn **lokale veiligheids-/capaciteitskeuzes**, geen providerquota:

| Grens | Maximum |
|---|---:|
| Volledige UTF-8-respons | 1.048.576 bytes |
| Appliances per dashboard | 32 |
| Zones per appliance, per type | 32 |
| Gatewaymetadata-items | 32 |
| Energieperioden per respons | 400 |
| JSON-nesting | 24 |
| Stringwaarde | 4.096 tekens |
| Propertynaam | 256 tekens |
| ID | 128 tekens, niet leeg/blank |
| Numerieke token / significante cijfers | 100 |
| Absolute `BigDecimal`-schaal van bekende numerieke velden | 1.000 |

Dubbele JSON-keys, trailing JSON-documenten, verkeerd getypeerde bekende
velden, inconsistente IDs en overschrijdingen wijzen de **hele respons** af:
geen gedeeltelijke geslaagde collectie. Onbekende properties worden alleen
binnen dezelfde JSON-/bytegrenzen toegelaten.
Een veilige `InvalidRemehaResponseException` bevat geen bronbody, veldwaarde
of oorspronkelijke parser-/datumexception.

De toekomstige HTTP-client moet de bytegrens al tijdens het lezen afdwingen,
vóór onbeperkte buffering. Deze decoder begrenst uitsluitend reeds aangeleverde
bytes en doet geen HTTP, datumvenster-/rate-limitbeheer of retries.
Er wordt geen globale Jackson-configuratie aangepast.

## Verificatie en vervolgstappen

```sh
mvn -B -Dtest=RemehaResponseReaderTest test
```

Fixtures onder `src/test/resources/remeha/` zijn synthetisch. Tests dekken
meerdere appliances/zones, onbekende codes/velden, capabilityverschillen,
exacte decimalen, missing/null/false/zero/leeg, offset/sentinel, energieperioden,
optionele gatewaymetadata, immutable collecties en fout-/budgetgrenzen.
Ongeldige en oversized invoer wordt lokaal in tests gemaakt, niet via
netwerkverzoeken.

Het administratorcontract blijft leidend voor #143/#141: één expliciete
validatiepoging, niets opslaan bij mislukking, account en versleuteld wachtwoord
pas opslaan na succes, daarna afzonderlijk inschakelen. Pollingauthenticatiefouten
moeten duurzaam pauzeren zonder eindeloze loginpogingen, ook na herstart.
Deze contractstap implementeert of activeert dat nog niet.

Lokale verificatie op 28 december 2026:

- `mvn -B test`: **260 tests geslaagd**, geen failures/errors/skips; daaronder
  tien Remeha-decodertests en twee Remeha-architectuurtests.
- Checkstyle: nul overtredingen.
- `git diff --check`: geslaagd.
- Geen volledige integratie-/browsersuite, CI of Sonar-scan uitgevoerd voor
  deze contractstap. Geen live Remeha-login, API-read of deployment uitgevoerd.
