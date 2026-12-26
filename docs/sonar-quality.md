# SonarQube en coverage (#132)

De Java/Maven-/Chromium-flow blijft leidend. Alleen de test-/rapportageomgeving
heeft aanvullend Node 22 en npm nodig; de applicatie en deployment niet.

## Reproduceren

```sh
export DOCKER_HOST="unix://${XDG_RUNTIME_DIR}/podman/podman.sock"
export TESTCONTAINERS_RYUK_DISABLED=true
mvn -B -ntp clean verify
./.local/bin/sonar-scan.sh
```

`verify` verzamelt echte V8-blockcoverage van de vijf eigen statische scripts
tijdens de bestaande browserflows. Counters worden bij documentloads en
applicatieverzoeken (document/fetch/xhr) opgeslagen, vóór een vervolgnavigatie
de uitvoeringscontext vernietigt. Alleen assetnaam, SHA-256 van de geteste classpathbron en
functieranges/tellingen gaan naar `target/js-coverage/raw`; geen requestbodies,
cookies, DOM, gebruikersnamen of authenticator-/credentialmateriaal.

De rapportagestap installeert gepinde devtools vanuit
`tools/js-coverage/package-lock.json` onder `target/js-tools`. Zij verifieert
bronhashes en vereist alle vijf assets voordat LCOV wordt geschreven. De lokale
codec-check test daarnaast beide productie-encoders/decoders met 0–64 bytes;
die geïsoleerde check telt **niet** mee als browsercoverage.
Per countersnapshot begint de conversie met nul hits: ontbrekende ranges mogen
nooit impliciet als uitgevoerd tellen.

Rapporten:

- Java: `target/site/jacoco/`
- JavaScript: `target/js-coverage/lcov.info` en `coverage-summary.json`

CI bewaart Java onder artifactnaam `coverage`, met `target/site/` als vaste
root. De standaardbranch-workflow `PR coverage report` verwacht daardoor
`coverage-summary.json` direct in de downloadmap. JavaScript gebruikt het
afzonderlijke artifact `javascript-coverage`; voeg geen siblingpaden toe aan
`coverage`, omdat dit de artifactroot en dus het bestaande consumercontract wijzigt.

LCOV-bronpaden zijn relatief aan de checkout, zodat dezelfde rapporten onder de
scannercontainermount `/usr/src` werken. Geen productiecode-exclusions,
baselineverschuiving of verlaagde gatedrempels. Draai een schone volledige suite
vóór een scan: een gerichte testselectie levert geen volledig projectrapport.
`-DskipTests` slaat ook de JS-rapportage over.

## Onderbouwde issuetriage

De inventaris van main op 26 december 2026 11:38 UTC bevatte 53 open issues:

| Regel | Aantal | Afhandeling en bewijs |
|---|---:|---|
| `Web:PageWithoutTitleCheck` | 22 | False positive: Thymeleaf-headfragmenten leveren `<title>`; pure fragmenten zijn geen zelfstandige documenten. Gedeelde titel: `browser/fragments/head.html:7`. |
| `Web:InputWithoutLabelCheck` | 12 | False positive: acht overview-placeholders worden hidden inputs, vier foutvelden hebben overeenkomende dynamische `th:id`/`th:for`. |
| `java:S9351` | 5 | False positive: canonieke `Measurement`-constructor normaliseert alle decimalen naar schaal 6; bestaande normalisatie-/vergelijkingstest. |
| `java:S2119` | 1 | False positive: singleton-beanfactory maakt één `SecureRandom`; opgeslagen handle-supplier hergebruikt die. |
| `Web:S9379` (foutoverzicht) | 1 | Accepted: bewuste focus bij foutcorrectie, ook zonder JS; browsertest controleert activeElement na HTTP 400. |
| `Web:S6845` | 2 | Accepted: benoemde `role=region`-grafiekcontainers moeten met toetsenbord horizontaal kunnen scrollen. |
| `java:S2445` | 3 | Codefix: `HttpSessionMutexListener`-bean plus `WebUtils.getSessionMutex`, met facade-/concurrencyregressie. |
| `javascript:S8786` | 2 | Codefix: begrensde Base64-padding, zonder codeccontract te veranderen. |
| `java:S1845` | 4 | Codefix: onderscheidende constantennamen, ongewijzigde waarden en opslagcontracten. |
| `Web:S9379` (login) | 1 | Codefix: verwijder uitsluitend ongevraagde autofocus op gebruikersnaam. |

Accepted-keys:

- Foutoverzicht: `692e5602-be30-4c1a-8f09-4a4f9e08435d`.
- Sensorgrafiek: `9428464b-a851-43d6-8651-16af0326df4c`.
- KNMI-grafiek: `cbbe901e-29f5-4098-a125-857521f8f9ff`.

De eigenaar heeft de resterende issuetriage handmatig afgehandeld. De bovenstaande
tabel beschrijft de onderbouwing en voorgestelde indeling, niet de historie van
de handmatige statusovergangen. De agent heeft geen commentaren of transities
toegepast: de MCP-verbinding was read-only en de gebruikte scanner-token kreeg
ook na de rechtenwijziging HTTP 403 bij `add_comment`.

## Uitgevoerde verificatie

Codecommit `550afee618605c6674a00efaf18c5dfb1e1e6e83` is volledig geverifieerd:

- `clean verify`: 222 unit-/policytests en 151 integratie-/browsertests,
  zonder failures, errors of skips; Checkstyle en beide JS-regressiechecks groen.
- Scan uitgevoerd met `./.local/bin/sonar-scan.sh`; de scanner bevestigde deze
  SCM-revision en importeerde de verse Java-/JavaScriptcoverage.
- De tien beoogde codefindings verdwenen. Nieuwe-codecoverage steeg van
  **65,0% naar 84,2%**; nieuwe duplicatie bleef **0,0%**.
- De scan eindigde eerst met exitcode 3 wegens de nog open titel-false-positive.
  Na de handmatige issuetriage bevestigt een MCP-controle **0 open issues**,
  **0 nieuwe issues** en Quality Gate **OK**. Dit is geen tweede scan.

De bestaande single-branchscanner registreerde deze featurebranch-snapshot in
Sonar onder `home-monitor` / `main`; dit is geen Git-merge naar main. Deze
documentatie-update verandert de geverifieerde productie- en testcode niet.

Geen live deployment of activering van passkeys hoort bij deze wijziging.
