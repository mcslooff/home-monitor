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

## Alleen eigen opslag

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
