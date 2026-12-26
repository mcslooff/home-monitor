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

**Statuswijzigingen zijn nog niet uitgevoerd:** de MCP-verbinding is read-only
en de scanner-token kreeg HTTP 403 bij de eerste `add_comment`. Er zijn daarbij
geen commentaren of transities toegepast. Gebruik voor de 43 triagebesluiten een
geautoriseerde verbinding met de vereiste issuepermissies. Voeg de bovenstaande
regel-/locatiespecifieke motivatie als commentaar toe vóór een transitie; een
bewuste uitzondering is Accepted, een analysefout False positive.

Geen live deployment of activering van passkeys hoort bij deze wijziging.
