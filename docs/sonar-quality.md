# SonarQube en coverage (#132)

De Java/Maven-/Chromium-flow blijft leidend. Maven bereidt de gepinde
Node/npm-testtoolchain en Chromium zelf voor; globale Node/npm/Python zijn
geen voorwaarde voor de applicatiebuild.

## Reproduceren

```sh
mvn -B -ntp -Ppodman clean verify
./.local/bin/sonar-scan.sh
```

Op een standaard Docker-compatibele host vervalt `-Ppodman`.
Eenmalige Linux-hostvoorwaarden: JDK 21, Maven ≥3.9.9, bereikbare containerengine,
Git, OpenSSL, NSS-certutil en Chromium-OS-bibliotheken; zie README.
Een Sonar-server/token en de losse scan zijn geen voorwaarde voor `verify`.

`verify` verzamelt echte V8-blockcoverage van de vijf eigen statische scripts
tijdens de bestaande browserflows. Counters worden bij documentloads en
applicatieverzoeken (document/fetch/xhr) opgeslagen, vóór een vervolgnavigatie
de uitvoeringscontext vernietigt. Alleen assetnaam, SHA-256 van de geteste classpathbron en
functieranges/tellingen gaan naar `target/js-coverage/raw`; geen requestbodies,
cookies, DOM, gebruikersnamen of authenticator-/credentialmateriaal.

Vóór integratietests installeert Maven gepinde devtools vanuit
`tools/js-coverage/package-lock.json` onder `target/js-tools`, met
`npm ci --ignore-scripts` via de eigen vastgezette Node/npm-toolchain.
Versiegebonden tools en browserdownloads blijven buiten `target` onder
`.local/build-tools/`; `-Dbuild.tools.directory` en
`-Dplaywright.browsers.path` zijn optionele absolute cache-overrides.
De rapportagestap verifieert
bronhashes en vereist alle vijf assets voordat LCOV wordt geschreven. De lokale
codec-check test daarnaast beide productie-encoders/decoders met 0–64 bytes;
die geïsoleerde check telt **niet** mee als browsercoverage.
Per countersnapshot begint de conversie met nul hits: ontbrekende ranges mogen
nooit impliciet als uitgevoerd tellen.

Rapporten:

- Java: `target/site/jacoco/`
- Numerieke Java-samenvatting: `target/site/coverage-summary.json`, rechtstreeks
  uit Maven na JaCoCo, zonder Python of verplichte GitHub-omgeving.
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
`mvn test` blijft de snelle Java-unit-/policyroute: geen verplichte Node-download,
containerstart of browserinstallatie. Alleen `verify` levert het volledige bewijs.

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

## Vervolg #178

De ontbrekende coverage is hersteld zonder wijzigingen aan importconfiguratie,
exclusions of gatedrempels. De oorspronkelijke scanlogs zijn niet beschikbaar;
de precieze oorzaak van de eerdere 0%-meting is daarom niet bewezen.

De schone baselineverificatie van revision
`1339d27f4a35367c4c7cf6c01ce6e7917bc59c98` eindigde op 1 januari 2027
om 12:20:36 UTC met `BUILD SUCCESS`: 375 unit-/policytests en
244 integratie-/browsertests, zonder failures, errors of skips.
JaCoCo-XML en brongeverifieerde LCOV voor alle vijf assets zijn gegenereerd.
De daaropvolgende actuele MCP-meting op Sonar-`main` rapporteert
87,6% totale coverage en 86,2% nieuwe-codecoverage, acht open bevindingen
en nul security hotspots. Deze meting bewijst niet zelfstandig welke
SCM-revision de scanner gebruikte.

### Wijzigingen en voorgestelde afhandeling

| Bevinding | Afhandeling en bewijs |
|---|---|
| `java:S1845`, `1a42c873-31b5-478a-bf4c-caf5c1b08701` | Constante hernoemd naar `DEFAULT_PROVIDER_BASE_URI`; waarde, constructor-seam en origincontroles ongewijzigd. Bestaande `RemehaOAuthClientTest` blijft leidend. |
| `javascript:S9383`, `2a1ea0a6-9043-4d5f-a555-9d891e758fc1` | `void prepareAutofill()` verduidelijkt bewust niet-afwachten; bestaande interne foutafhandeling blijft behouden. `login-check.cjs` controleert nu ook geweigerde capability-detectie met bruikbare expliciete login en wachtwoordknop, onder strikte unhandled-rejectionafhandeling. |
| Vier keer `Web:InputWithoutLabelCheck` in `remeha-filters.html` | Voorgesteld: False positive. De dynamische `th:id`/`th:for`-koppelingen blijven intact. `testPeriodLabelsOffsetsErrorLinksAndKeyboardChartsWithAndWithoutJavascript` controleert alle vier input-/selectcontrols op history en energy, unieke IDs, benoemende labels, foutlinks en behouden wintertijdoffsets. De generieke labelcheck in `AdminBrowserIT` omvat nu ook selects en textareas. |
| Twee keer `Web:S6845` in de Remeha-grafieken | Voorgesteld: Accepted. De benoemde scrollregions moeten met Tab bereikbaar blijven. Dezelfde browserregressie controleert echte Tab-bereikbaarheid en ArrowRight-scroll op 390px, met en zonder JavaScript. Ook de bestaande energybrowserflow gebruikt deze strengere check. |

Labelkeys: `1488b22a-cf66-4abe-8edc-c0780407a907`,
`0162b7f6-a314-446e-994c-7aafc2b126e1`,
`2fe52480-2aed-495d-b3c5-09ff8b5b1d28` en
`1427405e-20e1-45b9-94de-c773bf726d4d`.
Scrollkeys: `21aa17a8-4186-4e62-a7d7-b611bb5ae2ae` (history) en
`39d47aa0-59ef-4823-9b11-bb572f81a074` (energy).

Dit zijn nog voorgestelde Sonar-statussen: er zijn geen transities uitgevoerd.
Een bevoegde Sonar-gebruiker moet de zes meldingen gemotiveerd afhandelen;
scannercredentials worden hiervoor niet gebruikt.
De volledige verificatie en scan van de gewijzigde code moeten nog worden
afgerond voordat de twee codefindings als opgelost worden gerapporteerd.

### Duurzame lokale verificatie

Lokale runs voor #178 gebruiken een zelfstandige systemd-userservice zonder
runtimegrens. Logs en diagnostiek staan per run onder
`.local/verification/home-monitor-verify-178-<UTC-tijd>/`, buiten `/tmp` en
`target`; `latest-178.txt` verwijst naar de laatst gestarte run.
Deze lokale hulpmiddelen en logs zijn niet ingecheckt.

De run bewaart bronrevision/status, toolchain, Maven-uitvoer, exitstatus,
periodieke geheugen-/cgroup-/OOM-counters en proceslijsten zonder argumenten.
Een `ExecStopPost` verzamelt ook bij servicefalen de beschikbare rapporten,
serviceresultaten en toegankelijke kernelmeldingen. De map is alleen voor de
eigenaar toegankelijk; er worden geen omgevingsdumps of heapdumps gemaakt.
Bij een hostcrash kunnen de laatste nog niet weggeschreven gegevens ontbreken;
een ontbrekende exitstatus is geen geslaagde run. De tijdelijke logs van de
eerdere afgebroken runs zijn verloren: de serverherstart is vastgesteld, maar
de oorzaak ervan niet.

## Eén Maven-lifecycle (#179): verificatiestatus

De lifecycle bereidt Node 22.22.0/npm 10.9.4 en de gepinde Chromium-headless-shell
voor, installeert JS-tooling vóór integratietests en maakt na JaCoCo ook de
numerieke Java-summary. CI gebruikt dezelfde lifecycle; de lichte
wijzigingsdetectie en haar contracttests gebruiken JavaScript, geen Python.
De afzonderlijke operationele Python-tools en hun tests blijven bestaan.

Op 1 januari 2027 lokaal gecontroleerd op Linux ARM64 / JDK 21 / Maven 3.9.9:

- `mvn -B -ntp test`: 380 unit-/policytests, geen failures/errors/skips;
  geen verplichte browser- of containerstart.
- Zes JS CI-/artifactcontracttests geslaagd, inclusief echte Git-diffs voor
  meercommit-PR's, rename/delete, nieuwe branches en docs-only-selectie.
- Twintig bestaande deploymenttooltests geslaagd, inclusief het bijgewerkte
  bronkopiecontract voor de CI-testbestanden. Dit voert geen deployment uit.
- De afzonderlijk aangeroepen Maven-toolchain-/preflight-executies slaagden:
  download en installatie van de gepinde Linux-ARM64 Node/npm,
  `npm ci --ignore-scripts`, CI-contracttests, Chromium-headless-shell v1260 en
  een echte headless browserstart. Geen gebruikersbrowsercache verwijderd.
  Een begrensde zelfstandige service gebruikte maximaal circa 1 GiB geheugen.
- Ontbrekend socket, ontbrekende Node-executable en ontbrekend JaCoCo-rapport
  geven bij de betreffende Maven-executie elk exitcode 1, geen stil succes.
- Effectieve Maven-configuraties voor Docker en Podman gecontroleerd:
  Ryuk wordt alleen in het opt-inprofiel uitgeschakeld; de gedeelde browsercache
  blijft bij het samenvoegen van exec-/Failsafe-omgevingen behouden.

Na herstel van het beschikbare geheugen (5,58 GiB bij de start) is
`mvn -B -ntp -Ppodman clean verify` op 1 januari 2027 om 13:58:46 UTC
**succesvol afgerond** in 17m41s:

- 380 unit-/policytests, 245 integratie-/browsertests en zes CI-contracttests,
  zonder failures/errors/skips; ook de bestaande JS-regressiechecks geslaagd.
- JAR, Surefire/Failsafe-rapporten, JaCoCo-XML, numerieke Java-summary en beide
  JS-coveragerapporten komen uit deze ene schone build.
- Alle vier Java-summarycounters komen exact overeen met de projectcounters in
  JaCoCo-XML; browsercoverage bevat alle vijf brongeverifieerde assets.
- De manifesten van alle bronbestanden vóór en na de run zijn identiek.
- Build en disposable databases deelden de bestaande 3 GiB-/150%-CPU-grens,
  met circa 2,25 GiB gezamenlijke geheugenpiek en nul OOM-/OOM-kill-events.
  De high-watermark werd tijdelijk geraakt; de harde grens niet.
- Geen testcontainers uit deze run achtergebleven; het tijdelijke
  resourcebudget is opgeruimd. Andere diensten zijn niet gestopt.

**Nog niet bewezen:** een koude disposable bronkopie zonder globale
Node/npm/Python op PATH, de tweede warme volledige run, volledige
fout-/cleanupacceptatie en Linux-amd64-CI. De geslaagde run hierboven bewijst
de normale ARM64/Podman-lifecycle, niet deze resterende acceptatiepunten.

Duurzame lokale logs staan onder `.local/verification/issue-179-*.log` en
`.local/verification/home-monitor-tools-179-20270101T132837Z/`.
De volledige run, rapportkopieën, bronmanifesten en resource-/cleanupgegevens
staan in `.local/verification/home-monitor-verify-179-20270101T134100Z/`.
De losse goals hierboven zijn ontwikkelverificatie van de nieuwe onderdelen,
geen verplichte voorbereidende stappen in het nieuwe gebruikerscontract.
