# Remeha: opgeslagen waarden, historie en operationele overdracht (#151)

## Schermen en autorisatie

- `/dashboard/remeha`: afzonderlijk Remeha-overzicht, los van sensoren en KNMI.
- `/dashboard/remeha/{key}`: apparaat, klimaatzones en warmwaterzones.
- `.../history`: numerieke historie uit volledige opgeslagen collecties, met
  server-rendered SVG en dezelfde punten in een toegankelijke tabel.
- `.../energy`: laatst opgeslagen revisies van providerperioden en de
  **afzonderlijke** ophaalstatus voor DAILY/MONTHLY/YEARLY.

De bestaande dashboardbeveiliging blijft gelden: een actief sessieaccount met
**USER** mag lezen. ADMIN zonder USER krijgt geen extra dashboardrechten;
configuratie blijft ADMIN-only. SENSOR, MQTT-accounts, anonieme bezoekers en
Basic-auth zonder browsersessie krijgen geen leestoegang. De sessierevisie en
actuele accountstatus worden ook voor HEAD en rechtstreekse HX-verzoeken
opnieuw gecontroleerd. De nieuwe schermen hebben geen muterende routes.

De URL-key is alleen een canonieke URL-safe representatie van de appliance-/zone-ID,
**geen credential of autorisatiegrens**. De leeslaag gebruikt de huidige
collector-source. Gegevens van eerdere sourcegeneraties blijven bewaard maar
worden niet met de huidige bron vermengd; een archiefselector voor oude
sourcegeneraties is geen onderdeel van deze schermen.

## Gegevens eerst (#165)

Overzicht en apparaatdetail tonen de reeds met de eigenaar besproken
kernwaarden als compacte tegels met een lijnicoon, label, waarde en eenheid:
waterdruk en bedrijfsmodus per apparaat; kamertemperatuur, ingestelde
temperatuur en warmtevraag per klimaatzone; gemeten en ingestelde
warmwatertemperatuur per warmwaterzone. **Alle zones blijven herkenbaar
gegroepeerd**, zonder een willekeurige hoofdzone te kiezen. De verdere
bronoverstijgende dashboardinrichting uit #170 wordt hiermee niet
geïmplementeerd; het betreft de bestaande Remeha-routes.

Een ontbrekende of expliciet lege waarde krijgt op de tegel een streepje met
“Niet beschikbaar”, zonder eenheid. Numeriek nul en een daadwerkelijk
aangeleverde status blijven echte waarden. De volledige apparaat-/zonetabel
is op detail via een native uitklapbaar blok beschikbaar, inclusief de
onderscheiden oorspronkelijke ontbrekend/null-weergave en exacte brontijd.
Numerieke tegels linken naar de bestaande historie voor die meetwaarde/zone;
statussen zonder numerieke historie krijgen geen onwerkzame link.

“Opgehaald: 8 minuten geleden” beschrijft de ontvangen snapshot, **niet** de
bronmeting. Ouderdom is berekend bij het openen van de pagina en loopt niet
zonder verversen door. Exacte ophaal-, poging-, succes- en geplande tijden
staan met Europe/Amsterdam en UTC-offset onder **Details over gegevens**.
Die details en de uitleg over meetbetekenis zijn standaard ingeklapt en
werken ook zonder JavaScript.

Uitgeschakeld ophalen, een noodzakelijke nieuwe Remeha-aanmelding,
ophaalfouten, toekomsttijden en verouderde snapshots blijven boven de
gegevens zichtbaar in een korte waarschuwing. Voor een noodzakelijke
beheeractie krijgt USER uitleg om een beheerder te vragen; USER+ADMIN krijgt
een link naar het bestaande Remeha-beheer. Die link wijzigt niets en geeft
geen extra rechten. De aparte online/offline-aanduiding blijft bij het
apparaat en is geen gezondheidsdiagnose.

Historie en energie tonen filters en gegevens vóór uitgebreide
dashboarddiagnostiek. Een fout bij het ophalen van energie blijft afzonderlijk
zichtbaar, ook na een geslaagde dashboardophaalbeurt. Categorieën, vensterlimieten,
revisies, paginering en de grafiekdataset veranderen niet; verdere verbeteringen
daaraan horen bij #166, #167 en #169.

Deze wijziging raakt uitsluitend presentatie en tests. Geen schemawijziging,
nieuwe polling, providerrequests, bediening of deployment. Browserregressies
bewaren uitsluitend synthetische desktop-/mobielvoorbeelden onder
`target/ui-review/remeha165`, buiten Git.

### Verificatie van #165 — 30 december 2026

De geïsoleerde `mvn clean verify`, vóór de laatste CSS-afwerking hieronder,
is geslaagd:

- **341 unit-/architectuur-/policytests en 233 integratie-/browsertests**:
  nul failures/errors/skips; BUILD SUCCESS in **14:46**.
- Nul Checkstyle-overtredingen; brongecontroleerde JavaScript-browsercoverage
  voor alle vijf applicatiescripts geslaagd. Er is geen nieuw browserscript
  of pollingmechanisme toegevoegd.
- Gezamenlijke grens 150% CPU / 3 GiB / geen swap; piek **2416951296 bytes**.
  MemoryHigh werd 34 keer geraakt, zonder hardlimiet- of OOM-events.
- Bronmanifest ongewijzigd tijdens de volledige run. Bewijs:
  `/tmp/opencode/remeha165-c47e85f61ed84be7adfea0731e75159b/`.

Vooraf slaagden 11 gerichte unittests en negen opslag-/render-/browserchecks.
Die herhalingen zijn niet bij de 574 unieke tests opgeteld. De HTTP-fixture
behoudt de echte worker als uitgeschakeld, terwijl een primaire leesprojectie
ook de beschikbare weergavetoestand test. Mock-providerpoorten bewaken nul
interacties; normale, ontbrekende, verouderde, uitgeschakelde, gepauzeerde en
afzonderlijke energie-fouttoestanden hebben gerichte dekking.

De synthetische overview-/detailschermen zijn met en zonder JavaScript op
1440, 390 en 320 pixels gecontroleerd op paginaoverflow en opgeslagen als
screenshots. Desktop- en mobiele beelden zijn daarnaast bekeken. De eerste
visuele controle vond een fragmentnaam die met het HTML-element `summary`
botste en enkele onrustig afgebroken labels/statussen. De fragmentnaam is
uniek gemaakt, een regressiecheck bewaakt één detailkop, en tegellabels en
statusletters zijn compact gehouden. Dit verandert geen bronwaarden.

Geen echte huisgegevens, live accounts of providerrequests gebruikt; geen
deployment, commit of push in deze verificatiefase uitgevoerd. Een nieuwe live validatie en
schermlezer-/echt mobiel toetsenbordgedrag zijn hiermee niet aangetoond.

Na deze volledige suite is uitsluitend de smalle-scherm-CSS aangepast en de
bestaande browserregressie aangescherpt. Op 320 pixels bleken woorden en
eenheden nog onrustig af te breken. Kleinere tegelpadding en passende
waarde-/statuslettergroottes houden de voorbeeldwaarden met hun eenheden op
één regel; de labels en de twee kolommen blijven behouden.

De extra gerichte run van die browserflow is geslaagd: **één test**, met én
zonder JavaScript en op 1440/390/320 pixels, nul failures/errors/skips en nul
Checkstyle-overtredingen. Een nieuwe layoutassertie bewaakt éénregelige
voorbeeldwaarden/statussen/eenheden; de 320px-screenshot is opnieuw bekeken.
Bewijs: `/tmp/opencode/remeha165-da9e9192eac64c47a2eaa4a57ef91f8b/`.
Het bronmanifest komt overeen met deze laatste run. Backend en templates
zijn sinds de volledige suite ongewijzigd; die suite is niet opnieuw
herhaald voor uitsluitend deze CSS-/testafwerking en de herhaalde test is
niet als 575e unieke test geteld.

### Geautoriseerde devuitrol van #165 — 30 december 2026

De eigenaar heeft daarna expliciet opdracht gegeven voor uitrol naar
`home-monitor-dev` om het resultaat te kunnen testen. Het bestaande script
heeft eerst opnieuw een volledige geïsoleerde `clean verify` uitgevoerd:
**341 unit-/architectuur-/policytests en 233 integratie-/browsertests**, nul
failures/errors/skips. Deze volledige run bevat ook de laatste smalle-scherm-CSS
en de aangescherpte layoutassertie.

De uitrol is geverifieerd op **20:23:28 UTC**:

- Geïnstalleerde JAR SHA-256:
  `1c5e336104ab9e0dbb9b3e8ff95dbcb3fec458d046d8d544264b0fb65210d2e5`.
- Runtimeconfiguratie, accounts/rollen/credentials, passkeyinstellingen en
  Remeha-toestemming behouden. Migraties byte-identiek, geen schemawijziging.
- Graceful measurement-drain bevestigd, verse versleutelde databasebackup en
  decryptiecontrole geslaagd. Vaste tabellen en reeds bestaande meetrijen tot
  en met ID **188166** zijn ongewijzigd gecontroleerd; dit ID is geen rijentelling.
- Container draait; vertrouwde HTTPS-`/login` geeft 200. De geserveerde CSS
  komt bytegewijs overeen met de geverifieerde bron.
- Vorige container behouden:
  `home-monitor-dev-before-20261230t200756.433219z`.
- Beschermd bewijs/backups:
  `~/.local/state/home-monitor/dev-deploy/20261230T200756.433219Z/`.
  Containerinspectie en logs niet ongefilterd publiceren.

Geen echte credentials ingevoerd, Remeha-login gestart of toestemming gewijzigd
door de agent. Tijdens de uitrol is niet gecommit of gepusht; dit is geen
nieuwe volledige restore- of off-host disaster-recoveryproef.

### Eigenaarsacceptatie van #165

Na de geautoriseerde devuitrol heeft de eigenaar het resultaat goedgekeurd
en expliciet opdracht gegeven voor commit, push en een PR. De gebruikte
browser-/apparaatcombinaties zijn daarbij niet gespecificeerd; dit akkoord
is geen afzonderlijk bewijs voor schermlezer- of echt mobiel toetsenbordgedrag.

## Alleen eigen opslag

De verdere periode-/zonefilters uit #166 zijn beschreven in
[`remeha-filters.md`](remeha-filters.md).
Het afzonderlijke, begrensde periodeoverzicht en de grafiek uit #167 staan in
[`remeha-history-chart.md`](remeha-history-chart.md).

`ReadRemeha` is frameworkvrij en leest uitsluitend de bestaande snapshot-,
energie-, collectie- en instellingenpoorten. De leeslaag heeft geen
authenticator, vault, collector of providerclient. Pagina openen, filters,
paginering en vernieuwen starten **nooit** een cloudrequest, login of backfill.
Er zijn geen extra periodieke browserpolls toegevoegd. De normale collector en
de instelbare ophaalbudgetten blijven ongewijzigd.

De templates ontvangen alleen presentatieprojections, geen authenticatiestate,
versleutelde secrets, tokens of volledige bronpayloads. Providerteksten worden
met `th:text` ge-escaped, niet als HTML uitgevoerd. De browserpagina's houden
het bestaande no-store-, CSP-, logout- en sessiecontract.
Er is geen nieuwe schemamigratie of aanvullende database-GRANT nodig.

## Vier verschillende tijd-/toestandsclaims

1. **Ophaaltijd** is de collectietijd van de daadwerkelijk getoonde
   dashboardsnapshot. Een later gewijzigde collectiestatus herschrijft die tijd niet.
2. **Brontijd** is uitsluitend de ontvangen `currentTimestamp` indien bruikbaar.
   Missing/null en de jaar-één-sentinel blijven onbekend, nooit vervangen door
   ophaaltijd. Een toekomstige brontijd geeft geen versheidsclaim.
3. **Online/offline** is de aparte nullable providerflag. Geslaagde opslag
   bewijst niet dat een apparaat online of gezond is.
4. **Collector-/auth-/energie-uitkomst** staat los van die apparaatflag.
   Een uitgeschakelde/gepauzeerde collector laat oude opslag zien; een later
   dashboardsucces maskeert geen mislukte energieresponse.

De ouderdom wordt op de server berekend. Ophaalgegevens worden als verouderd
gemarkeerd na het maximum van **30 minuten** en **drie ingestelde
dashboardintervallen**. Dat is een presentatiegrens, geen gezondheidsdiagnose.
Tijden worden getoond in Europe/Amsterdam **met UTC-offset**, inclusief DST.
Filtergrenzen zijn ISO-8601 met expliciete offset en worden als UTC-instants
gelezen, halfopen `[van, tot)`.

## Waarden en ontbrekende gegevens

De detailpagina toont beschikbare apparaat-/buitentemperaturen, waterdruk,
bedrijfs-/thermische modi, klimaatzonetemperaturen en setpoints, warmtevraag en
warmwaterwaarden/modi. Niet-aangeleverde aanvoer-/retourtemperaturen worden
niet uit andere velden afgeleid. Statusstrings blijven providerstrings.

Missing, expliciet null, false en numeriek nul blijven onderscheiden. Een
lege laatste apparatenlijst vervangt de vorige collectie ook in het scherm;
oude apparaten/zones of losse veldwaarden worden niet teruggevuld. Een
bewaarde historielink binnen de huidige source kan nog historische collecties
tonen als een apparaat niet meer in de laatste collectie aanwezig is.

Numerieke dashboardwaarden worden voor weergave afgerond. De historie
gebruikt alleen expliciet geselecteerde numerieke velden, nooit gemiddelde
statuscodes of booleans. De x-as is **ophaaltijd**, niet een verzonnen brontijd.
Gaten door ontbrekende velden/apparaten worden niet met nul gevuld of met een
lijn overbrugd. Iedere pagina tekent uitsluitend haar eigen tabelpunten.

## Lees- en pagineringsbudgetten

- Overzicht/detail lezen één hele laatste snapshot en de kleine status-/
  instellingenrijen; geen query per appliance, zone of veld.
- Numerieke historie: maximaal **31 dagen**, **20 snapshots** per pagina en
  het bestaande snapshot-bytebudget. Exclusieve `before`-cursor, nieuwste eerst;
  de vervolglink houdt de gekozen absolute tijdgrenzen vast.
- Energie: maximaal **64 perioden** per pagina, oudste eerst, exclusieve
  `after`-cursor en dezelfde vaste tijdgrenzen.
- De bestaande energie-queryvensters blijven begrensd: DAILY **7 dagen**,
  MONTHLY **370 dagen**, YEARLY **1100 dagen**. Oudere bewaarde gegevens kunnen
  via een ander gekozen venster worden gelezen; de UI vergroot geen cloudbudget.
- Verkeerde meetwaarde, overlang/ongeldig tijdstip, ongeldige cursor,
  dubbel gekozen filter of te groot venster geeft een vaste veilige **400**.
  Een niet-actueel apparaatdetail geeft **404**. Een onleesbare/corrupte opslag
  geeft **503**, zonder providerfallback of nieuwe versheidsclaim.

De vensterlimiet kapt data niet stilzwijgend af: vervolglinks maken paginering
zichtbaar. Bij een exact volle laatste energiepagina kan een vervolgpagina
leeg zijn; er wordt geen onbeperkte COUNT of volledige historie geladen.

## Energie: geen verborgen aggregatie

Het scherm toont de laatste opgeslagen revisie per
`(source, appliance, granularity, provider timestamp)`, inclusief revisienummer,
laatste ontvangst en de oorspronkelijke provider-timestamp.
Verbruikt/geleverd en verwarming/warm water/koeling blijven gescheiden.
Ontbrekende/lege responsen zijn geen nulverbruik.

Er worden **geen totalen** gevormd uit herhaalde snapshots, verschillende
granulariteiten of veranderlijke providerlabels. kWh is het upstreamlabel;
exacte kalender-/tijdzonebetekenis en providerberekeningen zijn niet
onafhankelijk geverifieerd. Toekomstige labels kunnen placeholders zijn.
Er is geen gasvolumeconversie. Energiedecimalen behouden de opgeslagen
precisie, zo nodig met wetenschappelijke notatie zonder afronding.

## Inrichten, sleutelbeheer en herstel

Zie [authenticatie en sleutels](remeha-authentication.md),
[collectie](remeha-collection.md), [energieopslag](remeha-energy.md),
[instelbare planning](remeha-scheduling.md) en
[veilige diagnostiek](remeha-diagnostics.md).

1. Richt de externe keyfile/keyring in buiten de repository en database.
   Behoud ook benodigde oude sleutels bij rotatie; versleutelde credentials
   zonder bijbehorende sleutel kunnen niet door een nieuwe key worden hersteld.
2. Een ADMIN valideert en bewaart credentials via vertrouwde HTTPS. Alleen
   succes wordt versleuteld opgeslagen; een afgewezen vervanging bewaart geen
   nieuw wachtwoord. De account-hint bestaat alleen binnen de beheersessie.
3. Na succesvolle validatie staat uitlezen uit. ADMIN schakelt toestemming
   afzonderlijk in en kiest zo nodig intervallen/verwerkingsmarge.
4. USER leest de opslag via de nieuwe Remeha-navigatie. Niets aan een
   leesrequest heft een authpauze of ontbrekende toestemming op.
5. Bij authafwijzing: de duurzame pauze blijft over polls en herstarts bestaan.
   Laat een ADMIN de veilige foutcategorie controleren en expliciet hervalideren
   na de wachttijd. Geen loginlus of uit-/inschakelen als blokkade-omweg.
6. Bij transport/providerproblemen: behoud bestaande data en volg backoff/
   Retry-After. Een dagelijkse energietimeout kan pas de volgende dag opnieuw
   gepland staan; de UI toont dat apart van dashboardsucces.
7. Bij storagefout of ontbrekende/verkeerde key: onderzoek eerst de veilige
   diagnostiek en beschermde configuratie/backups. Zet geen HTTP-wire-/body-
   of SQL-bindlogging aan en herstel geen database blind over nieuwe metingen.

Een databasebackup bevat versleutelde secrets, **niet** automatisch de externe
keyring of de aparte backup-passphrase. Bewaar die afzonderlijk beschermd.
De geteste versie en een rollbackcontainer/JAR blijven nodig voor een
afzonderlijk goedgekeurde uitrol. Geen schema-downgrade voor deze UI-wijziging.
Deze implementatie start geen live login, activatie of deployment.

## Verificatie

Gerichte tests dekken storage-only reads, temporele claims, ontbrekende waarden,
lege laatste snapshots, veilige URL-keys, numerieke gaten, query-/pagina-
grenzen, laatst opgeslagen energierevisies en aparte energiefouten.
De integratiesuite gebruikt disposable opslag, echte sessie-/USER-autorisatie,
HEAD/HX, sessie-intrekking, escaping en veilige storagefouten. Alle providerclients
zijn mocks waarvan nul interacties wordt geëist.

De browserregressie doorloopt overzicht, detail, numerieke historie en lege
energie-opslag met én zonder JavaScript, uitsluitend met synthetische fixtures.
De bestaande auth-/collectorregressies blijven het bewijs voor duurzame
authpauze over herstarts en niet-opgeslagen afgewezen credentials. Er zijn geen
nieuwe uitgesloten brokerproeven, live providerrequests of live screenshots.
Uitvoerresultaten worden na de begrensde verificatie vastgelegd.

### Uitgevoerd — 30 december 2026

Volledige geïsoleerde `mvn -B clean verify` geslaagd:

- **333 unittests en 227 integratie-/browsertests**, geen failures/errors/skips.
- Nul Checkstyle-overtredingen; BUILD SUCCESS in **15:16**.
- De nieuwe zes read-use-case-tests, zes echte sessie/template/storage-tests
  en browserflow met én zonder JavaScript zijn groen. Bestaande sensor-, weer-,
  auth-/pauze-/credentialopslag- en navigatieregressies lopen mee.
- Gezamenlijke grens 150% CPU / 3 GiB / geen swap; piek **2378186752 bytes**
  (circa 2,21 GiB), geen MemoryHigh-/hardlimietevents of OOM.
- De eerste gerichte run vond een terecht immutable-snapshotconflict in de
  pagineringsfixture. Die gebruikt nu unieke timestamps; de daaropvolgende
  volledige run is volledig groen.
- Bronmanifest ongewijzigd tijdens de run en bij nacontrole. Bewijs:
  `~/.local/state/home-monitor/verification/remeha-diagnostics-20261230T153616Z/`.

Geen schema-/GRANTwijziging, live login/providerrequest, activatie of uitrol
voor #151 uitgevoerd. Browser- en responscontroles gebruiken uitsluitend
synthetische fixtures; geen live huisdata in browserartefacten.

### Geautoriseerde devuitrol — 30 december 2026

Na afzonderlijk verzoek uitgerold naar `home-monitor-dev`, afgerond
**15:55:21 UTC**. De eerdere vermelding van geen deployment betreft de
implementatie-/verificatiefase vóór dit verzoek.

- Exact de volledig geverifieerde JAR gebruikt na vergelijking van het actuele
  bronmanifest; **333 unit- en 227 integratie-/browsertests groen**.
  Geïnstalleerde SHA-256:
  `b8db0c7ea22f3c26fbf1b760442729ddc5719e115d68e3ba6ca147b039cc6204`.
- Code-only migrationguard geslaagd: migraties identiek aan de vorige binary;
  schema blijft **V18**, geen nieuwe GRANTs of Flyway-migratie.
- Stop in idle-venster met bevestigde measurement-drain; verse versleutelde
  databasebackup gemaakt en decryptie gecontroleerd. De vorige JAR en container
  zijn bewaard voor artifactrollback, zonder schema-downgrade.
- Runtimeconfiguratie, consent, ophaalinstellingen, secretfiles, **186552
  bestaande metingen** en **127 bestaande dashboardsnapshots** behouden.
- Nacontrole **15:56:05 UTC**: trusted HTTPS gereed, acht nieuwe normale
  sensormetingen, anonieme Remeha-overzicht-/historie-/energieroutes verwijzen
  naar login. Consent is aan, nul authfouten, geen authblokkade en geen nieuwe
  veilige Remeha-faalevents sinds de uitrol.
- De laatste dashboardcollectie was vóór de omschakeling succesvol; de
  volgende normale poging stond op **16:01:11 UTC**. Er is geen extra
  providerrequest of login gestart om dit te versnellen.
- Geauthenticeerde live USER-rendering is niet door de agent uitgevoerd:
  daarvoor zijn geen live accounts/sessies gebruikt of accountrollen gewijzigd.
  Rendering en autorisatie zijn met synthetische fixtures volledig getest,
  inclusief echte browserweergave met en zonder JavaScript.
- Leesroute: `/dashboard/remeha`, voor sessieaccounts met **USER**.
  ADMIN zonder USER blijft uitsluitend beheerder, geen impliciete leesrol.
- Rollbackcontainer: `home-monitor-dev-before-ui151-20261230t155428z`.
  Bewijs/backup: `~/.local/state/home-monitor/dev-deploy/ui151-20261230T155428Z/`.
  Nog geen commit of push voor #151 uitgevoerd.
