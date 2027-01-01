# Meetdashboard: overdracht en uitrolplan (#67)

**Status: documentatie voorbereid voor review.** #60–#66 zijn gerealiseerd en
gemerged; deze handoff rondt de documentatie van roadmapitem 4 inhoudelijk af,
maar sluit #59/#67 niet automatisch en verleent geen deploymenttoestemming.
Deze wijziging voert geen live login, account-/credentialmutatie, loadtest,
migratie of restore uit. Alleen Markdown; geen nieuwe Maven-/browsersuite nodig.

## Bedieningsstartpunt en gerealiseerde scope

Begin bij [dagelijks meetdashboard](operations.md#dagelijks-meetdashboard).
Voor beheer blijft [dagelijks browserbeheer](operations.md#dagelijks-browserbeheer)
leidend. Gebruik de bedoelde private-LAN-/loopback-omgeving; een URL of groene
build bewijst geen vertrouwd netwerk.

| Onderdeel | Gerealiseerd en afbakening |
| --- | --- |
| #60, contract D1–D5 | USER-only meettoegang, één gedeelde browserlogin, UTC/halfopen grenzen, begrensde reads, zeven periodetypen en gelijk gewogen samplegemiddelde |
| #61/#62, leeslaag | Bronlijst/latest/backend-history, automatische grafiekresolutie, kalenderaggregatie/afronding/gaten; geen publieke historie-API |
| #63/#64, browser en actueel | Login/logout, actuele account-/rol-/revisiecontrole, 25 bronnen/pagina (vanaf #180), detail, stale/future en begrensde polling/fallback |
| #65, historie en periodes | Rapportage venster, meetwaarde, grafiek en expliciet aggregatie niveau. Op later verzoek geen losse meetrijtabel meer; periodestatistieken en backend-history behouden |
| #75/#76, afzonderlijke opslaguitbreiding | Negen berekeningen bij ingestie, additief V9 en historische backfill; dashboard leest DB-resultaten. Eenheden achter waarden en pijlen sinds vorige geslaagde verversing |
| #66, verificatie | 208 tests, bestaande MariaDB-/browserfixtures, query-/response-/concurrencybewijs en expliciete gaten; geen runtimefunctionaliteit toegevoegd |
| #67, deze handoff | Bedieningsrunbook, gescheiden register en goedkeurings-/rooktestplan gereed voor review; nog geen afrondingsclaim namens GitHub/eigenaar |
| Roadmap 5/6 | Remeha, weer, slimme meter, meerdere bronnen samen vergelijken en correlaties: nog gepland, niet als neveneffect gerealiseerd |

Het oorspronkelijke planningsissue #59 bevat voorstellen die door de
goedgekeurde D1–D5 en latere eigenaarverzoeken zijn vervangen. **ADMIN alleen
geeft geen meettoegang.** USER+ADMIN geeft beide interfaces; SENSOR is uitsluitend
een aparte machine-ingestiebevoegdheid. MQTT-identiteiten zijn geen browseraccounts.
Geen per-bron-ACL: USER kan alle opgeslagen bronnen lezen.

## Wat de operator moet kunnen uitleggen

- **Actueel is opgeslagen, niet online:** latest is de hoogste meettijd,
  niet de hoogste ontvangsttijd of insert-ID. Late backlog verjongt de kaart
  niet; ontvangsttijd is geen laatste brokercontact. Verwijderde/disabled
  identities laten bron-ID, naamsnapshots en historie intact.
- **Verversing is geen meting:** één zichtbare view, tien seconden na afronding,
  20/40/80 s foutbackoff, verborgen tab gepauzeerd. **Niet ververst** kan de
  laatste goede waarden laten staan, zonder ze opnieuw te bevestigen.
  Stale is standaard strikt ouder dan vijf minuten; future krijgt kloklabel
  en ouderdom 0. De grens is instelbaar, niet een online-indicator.
- **Sessies hebben gedeelde gevolgen:** USER-dashboard en ADMIN-beheer delen
  de rootcookie en logout. Zichtbare polling houdt ook ADMIN actief.
  Dertig minuten idle zonder sessieverzoeken, restart en echte status-/rol-/
  passwordrevisiewijzigingen trekken sessies in. Lock→unlock herstelt een oude
  sessie niet. Browsercookie/HX verleent geen Basic/SENSOR-API-toegang.
- **Historie versus periode:** historie toont één meetwaardeverloop met
  automatisch passend grafiekinterval; periodes laten zelf minuut/uur/dag/week/
  maand/kwartaal/jaar kiezen, met aantal/min/max/gemiddelde voor alle vijf ruwe
  meetwaarden. Geen ruwe meetrijtabel, export, verbruiks- of luchtkwaliteitsscore.
- **Tijd en ontbrekend:** UTC-opslag, `[van, tot)`, expliciete offsets,
  Europe/Amsterdam-weergave en 23/25-uurskalenderdagen. Ieder sample telt even
  zwaar, HALF_EVEN na berekening. Gaten/lege buckets zijn niet nul; gedeeltelijk
  is grensclipping, geen volledigheidspercentage.
- **Afgeleid is een modelresultaat:** actuele kaarten lezen negen opgeslagen
  berekeningen van dezelfde rij. Humidex is een index, WBGT een indicatieve
  schaduwschatting, geen veiligheidsadvies. NULL-resultaat bij versie 1 is
  **Niet berekenbaar**; NULL-versie is **Nog niet berekend**. Geen runtimefallback.
  Pijlen vergelijken getoonde decimalen sinds vorige geslaagde refresh;
  eerste/ontbrekende waarde en JS-loze navigatie hebben geen pijl.

Routes, filters, foutcodes en getalslimieten staan in het
[runbook](operations.md#dagelijks-meetdashboard), met technische details in
[live/polling](dashboard-live.md), [historie/periodes](dashboard-history.md) en
[opgeslagen berekeningen](stored-air-values.md).

## Fouten, assets en diagnostiek

400: controleer filters/offsets en verklein het venster; 404: kies een opgeslagen
bron; 503: DB-/accountcontrole-/query-/capaciteitsfout, geen leeg succes.
Bij loginredirect/HX 401 opnieuw normaal aanmelden; bij 403 de juiste bestaande
accountbevoegdheid laten beoordelen, niet zelf rechten verbreden. Aanhoudende
DB-druk: onnodige dashboardtabs sluiten en bevoegde operator inschakelen,
geen nieuwe retries/limieten/pools of live belastingsproef.

De actuele grenzen zijn 25 bronnen per pagina, 600 punten/buckets, 366 verstreken dagen,
50.000 UI-samples en twee gedeelde readpermits zonder queue. De interne ruwe
backend-history heeft 100 rijen plus lookahead en 200.000 samples. Live gebruikt
één, historie/periodes maximaal drie meetqueries. De 2 s SQL-/transactietarget
is geen harde end-to-endlimiet; HX 15 s verruimt DB-grenzen niet.

Thymeleaf, HTMX **2.0.8** (vaste WebJar), eigen JS/CSS en server-rendered SVG
worden lokaal geleverd via `/dashboard/assets/` en `/admin/ui/assets/`.
Geen CDN, frontend-/Node-build of browser-MQTT. Playwright Java 1.57.0 met zijn
vastgezette Chromium is test-only; geen systeembrowserfallback of stille skip.
PR #69 met HTMX-major-upgrade blijft buiten deze handoff.

No-store, uitgeschakelde HX-historysnapshots, bfcache-herladen en CSP blijven
gelden. Zonder JS werken gewone GET-formulieren en POST-login/logout.
Geen meetgegevens in local/session storage. Bij oude/weigerende cookie:
bedoelde host, rootpad `/`, verlopen oud `/admin/ui`-pad, eventuele hostbrede
`JSESSIONID`-botsing en Secure/proxy-inrichting laten beoordelen; verzwak CSRF/
cookiebeleid niet. Cookies zijn niet poortgebonden. LAN-HTTP versleutelt niet.

Deel alleen veilige metadata: tijd, route zonder gevoelige context, statuscode,
artifact/commit en geaggregeerde tijden/aantallen. Geen credentials, hashes,
cookie-inhoud, SQL-diagnostiek, meetpayloads of screenshots/traces/HAR/video/
storage-state van echte accounts/huisdata. `target/` en `/tmp/opencode` zijn
tijdelijk, geen duurzame bewijs- of back-upbewaring. CI-meetartifacts hebben
zeven dagen retentie; behoud noodzakelijk bewijs via de goedgekeurde procedure.

## Verificatieregister

### A. Disposable tests en hosted CI

| Bewijs | Resultaat en grens |
| --- | --- |
| #66 lokale volledige suite | **208 tests** (115 unit/architectuur + 93 integratie), nul fouten/skips/Checkstyle-overtredingen; **9:31 min.** |
| Coverage | Bestaande samenvatting uitgevoerd: regels 94,7%, branches 84,4%, methoden 97,2%, instructies 95,8%; geen nieuwe drempel of JS/CSS/HTML-coverageclaim |
| Browser/security/compatibiliteit | Vaste Java/Chromium-cases, full/HX/JS-loos, rolmatrix/intrekking, gedeelde login/logout, fout-/oude responses; bestaande Basic/SENSOR/MQTT/store/replay/packaged-restartregressies groen |
| Query-/responsebewijs | Miljoen rijen, twintig ongelijke bronnen, echte indexkeuze en statementbudgetten. Bij twee reads + write + identitylookup: read-p95 maximaal **449,67 ms**, store **14,66 ms**, lookup **4,82 ms**. Derde read vóór SQL afgewezen |
| Gemeten maximale UI-aantallen | Full/HX: 100 bronnen **355.051/352.960 bytes**, 600 grafiekpunten **59.903/58.036**, 600 periodes **845.863/843.996**. 601 periodes is veilige 400; geen nieuw absoluut bytebudget |
| Hosted CI van #66 | [PR #77](https://github.com/mcslooff/home-monitor/pull/77), head `82fec9728c9ff486c07edce92a45ea25cc235baa`: [PR-build](https://github.com/mcslooff/home-monitor/actions/runs/49138118004/job/151156543974) en [Dependency review](https://github.com/mcslooff/home-monitor/actions/runs/49138118004/job/151156543976) geslaagd. Dependency submission op PR overgeslagen, niet mislukt |
| Merge/basis #67 | #77 is gemerged; deze documentatie vertrekt van `5a8c822`. Geen claim over een niet gecontroleerde main-build of nieuwe #67-build |

De [volledige bewijsmatrix en meetopzet](dashboard-verification.md) bevatten
testnamen, alle tijden, dataset/JVM/pool, artifactpaden en precisiegrenzen.
Warm p95 voldoet lokaal aan de referentiestreefwaarde van 1 s; writes/lookups
worden onder gemengde druk wel trager. Eerste observatie is **niet bewezen
cold-cache**. Geen claim voor andere hardware, maximale acht writers,
onbeperkte clients, langdurige fairness of de hele BCrypt-/HTTP-authketen.

### B. Eerder afzonderlijk goedgekeurde devuitrollen

Dit is een verwijzing naar **reeds uitgevoerde** opdrachten, geen nieuwe
uitvoering of doorlopende toestemming. Voor #67 is niet live ingelogd,
geen container geïnspecteerd/herstart en geen database geraadpleegd.

| Uitvoering | Bestaand bewijs |
| --- | --- |
| #75 opslag/migratie | V8-backup geïsoleerd hersteld; V9/backfill gerepeteerd. Eerste live batch faalde veilig op UPDATE-rechten; eigenaar voerde beperkte kolomgrants uit. Daarna 42.332 historische rijen verwerkt en resultaten vergeleken; [V9-register](stored-air-values.md#goedgekeurde-lokale-uitrol--afgerond) |
| Latere tekst-/pijlenuitrollen | Schema/config/berekeningsbytecode en raw/derived/identitygegevens behouden; aparte [tekstuitrol](dashboard-history.md#afzonderlijk-goedgekeurde-uitrol-van-de-tekstopschoning) en [pijlenregister](dashboard-live.md#waarderichting-en-eenheden) |
| Laatste geregistreerde #66-uitrol | `localhost/home-monitor:verify66-46c79859a9a5`; lokale 208-test-JAR hergebruikt zonder regressierun/herbouw, zoals apart opgedragen. Runtimeclasses/templates/assets/migraties/config bytegelijk aan vorige functionele release |
| Bewaring bij die uitrol | Versleutelde backup geïsoleerd hersteld/vergeleken; 43.118 bestaande raw/derived-rijen plus identities/grants/reservaties/locks/Flyway/backfillcheckpoint behouden; normale nieuwe sensormetingen bevestigd, graceful drain |
| Live rooktest | Bestaande ADMIN-only account, beheer/assets/gedeelde sessie/logout, cookie-only API 401 en dashboard/historie/periodes 403 zonder meetdata. **Geen live USER-weergave**, geen tweede-ADMIN-login of accountmutatie |

Het beschermde laatste uitvoeringsrecord is
`/home/pixy/.local/state/home-monitor/backups/deployment-verify66-20261213T165353Z.json`;
zie ook [#66-deploymentbewijs](dashboard-verification.md#afzonderlijk-goedgekeurde-lokale-deployment).
Artifact-, backup- en sleutelverwijzingen blijven buiten Git; sleutels en
credentials worden niet in dit register gekopieerd.

### C. Overblijvende operatorbeslissingen en gaten

- Beschikbare onafhankelijke USER- en tweede ADMIN-toegang/secretopslag niet
  door #67 aangemaakt of getest. Ontbrekende USER-login vraagt afzonderlijk
  toegestane inrichting, geen tijdelijke rolelevation voor een vinkje.
- Andere browsers, volledige toegankelijkheid, echte dertigminuten-idle,
  TLS/proxy/custom-context, fysieke cold-cache en disk-/stroomherstel onbewezen.
- Alleen eerder normale `living-room`-ingestie bevestigd, geen tweede fysieke
  node, nieuwe firmwaremigratie, alle LAN-clients of lossless delivery.
- Geïsoleerde restore is geen aangetoonde off-host/key-retentie of disaster
  recovery. Een live restore, dataterugzetting of reconciliatie vergt eigen besluit.
- Moquette 0.17 blijft ongewijzigd: last wills buiten normale policy, bestaande
  subscriptions niet per aflevering opnieuw gecontroleerd. Geen volledige
  topicisolatie, publieke geschiktheid of uitgesloten brokerproeven.

## Goedkeurings- en rooktestplan voor een volgende uitrol

**Plan, niet uitgevoerd door #67.** Voor uitsluitend deze Markdown-wijziging
is geen runtimevervanging nodig.

1. **Besluit:** eigenaar autoriseert exact commit/JAR/image, omgeving,
   onderhoudsvenster en acties. Noteer CI voor dat commit, artifactchecksums,
   bronmanifest en verschillen in schema/config/listeners/cookiebeleid.
   Een lokale build is geen CI-artifact. Account-/secretmutaties en live restore
   vragen aparte toestemming; een merge is geen uitrolbesluit.
2. **Compatibiliteit en bewaring:** inventariseer één actieve writer, HTTP/MQTT-
   bindings, SERVICE-topics/client-ID, UID/GID/keep-id en readonly secretmount.
   Maak via de goedgekeurde procedure een coherente versleutelde volledige
   backup, inclusief identity én raw/derived-history, revisies/reserveringen,
   Flyway en backfillcheckpoint; herstel eerst geïsoleerd en vergelijk.
   Bewaar vorige kandidaat/config en beoordeel [V9-compatibiliteit](operations.md#schema-en-rollbackcompatibiliteit-van-beheer).
3. **Alleen bij werkelijk nieuwe migratie/index:** review uitsluitend nieuwe
   additive bestanden, rechten en schrijversemantiek. V8→V9 vereist beperkte
   UPDATE op afgeleide kolommen en checkpoint, geen UPDATE op raw historie.
   Laat een DBA dit vooraf afzonderlijk regelen. Stop oude writers en accepteer
   pas bij complete backfill; geen ongerichte `repair`/downgrade.
4. **Toegang vooraf:** bevestig beschikbare normale USER- en ADMIN-logins
   en, voor ingrijpende beheerwijzigingen, de onafhankelijke tweede ADMIN.
   Ontbreekt USER: dat rooktestonderdeel is geblokkeerd; vraag afzonderlijke
   inrichting of expliciet eigenaarsbesluit over het verificatiegat. Maak
   geen account en verbreed geen rol binnen deze read-only rooktest.
5. **Omschakeling:** kondig sessieverlies/MQTT-onderbreking aan. Stop graceful,
   controleer `drained=true pending=0`; start één compatibele versie. Controleer
   Flyway/checkpoint, artifact, listeners, cookiepad `/`/oude-cookie-expiry en
   settings zonder secrets te tonen. Geen firmware- of grantmutatie.
6. **Korte read-only rooktest:** meld normaal aan met beschikbare USER:
   overzicht/detail, meet-/ontvangsttijd/stale, eenheden/afgeleiden/pijlen,
   historie-/periodefilter, vaste link en fout/empty volgens bestaande data.
   Controleer als ADMIN beheer en, zonder USER, dashboard 403. Controleer
   gedeelde logout, lokale assets en JS-loze GET-flow; geen screenshots of
   account-/meetmutaties. Gebruik disposable #66-bewijs voor randgevallen.
7. **Bewaring en ingestie:** vergelijk bestaande sleutels, raw/derived-waarden,
   UTC-tijden, identities/rollen/grants/revisies/reserveringen en checkpoint met
   de snapshot. Observeer normale nieuwe gecommitte sensorrijen binnen het
   geïnventariseerde interval; PUBACK/login/logregel bewijst geen opslag.
   Geen synthetische live data of belastingsproef.
8. **Stop en registreer:** bij verkeerde toegang/listeners, dataverschil,
   incomplete migratie/backfill, secrets, aanhoudende 503/DB-druk of ontbrekende
   verwachte ingestie: pauzeer/onderzoek, zo nodig listeners isoleren.
   Geen rollen/limieten verruimen, oude writer blind starten of backup over
   nieuwe waardevolle data terugzetten. Houd nieuwe data intact; forward-fix
   of afzonderlijk goedgekeurd herstel. Noteer uitkomsten/gaten/artifact en
   private backupreferenties apart van het testregister.

Een vorige compatibele V9-container kan een beoordeelde herstelkandidaat zijn.
Een pre-V9-writer schrijft echter onverwerkte nieuwe rijen achter een compleet
checkpoint; oude identity-writers kunnen revisies/reserveringen negeren.
Het stoppen van sessies maakt zulke writers niet veilig. Geen automatische
schema-downgrade, herstel van oude toegang of verlies van latere meetgeschiedenis.

## Documentatiecontrole #67

- README/runbook/handoff vergeleken met browser-/Basic-security, controllers,
  filter- en leesbeleid, V9/backfill, pollingcode en de vastgezette dependencies.
  Verouderde claims over geplande dashboardfuncties, USER zonder meettoegang,
  een historische meetrijtabel en V8 als actuele baseline zijn gecorrigeerd.
- **162 lokale Markdown-links/ankers** gecontroleerd; vier bestaande
  CI-wijzigingsfiltertests en `git diff --check` slagen.
- Uitsluitend README, runbook en deze handoff gewijzigd. Geen nieuwe brede
  regressie-/browserrun; de 208 tests en CI hierboven zijn bestaand #66-bewijs.
- Geen nieuwe deployment, live login, account-/credential-/grantmutatie,
  database-inspectie, restore of loadtest voor deze documentatie uitgevoerd.
