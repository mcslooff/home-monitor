# Remeha-periodefilters (#166)

Historie biedt expliciete snelle keuzes voor de laatste 24 uur, 7 dagen en
31 dagen. Energie biedt passende keuzes binnen de bestaande limieten van
de geselecteerde providercategorie: DAILY maximaal 7 dagen, MONTHLY 370
dagen en YEARLY 1100 dagen. Langere categorieën bieden aanvullend 31/180
en, waar toegestaan, 730 dagen. De bestaande beginselecties blijven gelijk:
historie 24 uur, energie 3/180/730 dagen.

Snelle keuzes zijn gewone GET-submitknoppen en vervangen uitdrukkelijk de
ingevulde datums door de aangegeven verstreken periode tot nu. Een normale
submit behoudt de ingevulde datums, ook bij het wisselen van categorie. Bij
een te groot venster volgt **geen stilzwijgende verkorting**, maar een
veldgebonden fout op hetzelfde scherm met behoud van categorie en datums.
De gebruiker kan de datums aanpassen of een passende snelle keuze gebruiken.

## Tijdconversie en validatie

- De aanvullende datum-/tijdvelden gebruiken `datetime-local` in
  **Europe/Amsterdam**, niet de toevallige tijdzone van browser of server.
  Een begin telt mee; het einde niet. De opslagvensters blijven halfopen.
- Alle maxima zijn verstreken dagen van 24 uur. Een lokale kalenderdag bij
  de zomertijdwisseling kan 23 of 25 uur duren. Het limiet wordt op de echte
  tijdsduur gecontroleerd, niet op het aantal lokale datumlabels.
- Een niet-bestaande lokale tijd tijdens de voorjaarswisseling wordt
  afgewezen. Bij een dubbele tijd in het najaar moet de gebruiker expliciet
  kiezen tussen UTC+02:00 en UTC+01:00 via native uitklapbare tijdkeuzes.
  Een gewone datum selecteert zelf de unieke Amsterdam-offset. Een eerder
  ingevulde offset voor een andere datum verschuift die unieke tijd niet.
- Bestaande `from`/`to`-links met ISO-8601-offsets blijven werken, inclusief
  nanoseconden en de gekozen instantie van een dubbele lokale tijd.
  Een vervolglink houdt de exacte oorspronkelijke UTC-grenzen vast.
  Een bewaarde submillisecondegrens wordt als lokale tekst met precisiehulp
  getoond: native datumkiezers kunnen die precisie niet behouden. Ook hierbij
  hoeft geen offsetsyntax te worden getypt; er wordt niet stilzwijgend afgerond.
- Lokale datumselectie voor energie filtert de oorspronkelijke
  provider-timestamps. Dit interpreteert de providerlabels **niet** opnieuw
  als Nederlandse kalenderdagen, maanden of jaren.
- Ongeldige filters leveren HTTP 400 met hetzelfde filterformulier,
  zichtbare foutfeedback, een alert en `aria-invalid`/veldverwijzingen.
  Er wordt geen historie-/energiepagina uit opslag voor zo'n selectie
  opgevraagd en er wordt geen lege dataset als geldig resultaat gepresenteerd.
  Dubbele filterparameters en ongeldige vervolgcursors worden afgewezen.
  Ongeldige routekeys blijven via de bestaande veilige foutafhandeling lopen.
- De toepassingslaag controleert nog steeds de exacte grenzen en limieten.
  De weblaag deelt energie-limieten en standaardlengtes met die laag.

## Apparaat- en zonecontext

De meetwaardeselectie combineert scope, meetwaarde en zone-identiteit in één
keuze. Alle toegestane numerieke apparaatwaarden en alle klimaat- en
warmwaterzones uit de laatste opgeslagen collectie zijn beschikbaar. Er
wordt geen eerste of hoofdzone gekozen bij het wisselen van scope. De
periode blijft staan bij wisselen via het formulier.

Een bewaarde link naar een inmiddels ontbrekende zone blijft bruikbaar
voor historie. Die selectie is expliciet als afwezig in de laatste
collectie aangeduid; er wordt geen oude zonenaam als actuele naam getoond.
Dezelfde historische zone kan nog tussen haar relevante meetwaarden
wisselen. Historierijen tonen de zonecontext uit hun eigen collectie.
Ontbrekende metingen worden niet aangevuld.

Vervolglinks houden apparaat, metric/zone of energiecategorie en exacte
grenzen vast. De expliciete veilige GET-returnpolicy ondersteunt ook de
gecombineerde selectie, lokale offsetkeuzes en energiepresets. Bestaande
lengtegrenzen, duplicaatcontroles en de uitsluiting van geheime parameters
blijven behouden. Alles werkt zonder JavaScript; er zijn geen nieuwe
scripts, cloudrequests, loginacties, backfills of polling toegevoegd.

## Verificatie

Gerichte unit-, echte sessie/template/opslag- en browserregressies dekken
presets, custom grenzen, 23/25-uursdagen, gaten en dubbelzinnige tijden,
legacy-offsetprecisie, limieten, categoriewissel, zonekeuze, ontbrekende zone
en vervolgcontext. De browserflow gebruikt uitsluitend synthetische
opslaggegevens en controleert met én zonder JavaScript de filtercorrectie,
toetsenbord-submit, login-return en desktop-/mobielweergave.

De eerste geïsoleerde momentopname slaagde met 23 gerichte unittests en acht
integratietests. In een daaropvolgende uitgebreidere momentopname slaagden
dezelfde 23 unittests, elf integratietests en de browserflow; de nieuwe
energiepagineringsfixture werd terecht afgewezen doordat zij 65 perioden in
één antwoord probeerde te bewaren. Die fixture is verdeeld over twee
toegestane opslagbeurten; de limiet van 64 perioden per antwoord is niet
verruimd. Deze tussentijdse runs zijn geen bewijs voor de definitieve bronnen.

De definitieve geïsoleerde `clean verify` is geslaagd: **349
unit-/architectuur-/policytests en 237 integratie-/browsertests**, nul
failures/errors/skips; BUILD SUCCESS in **14:52**. Dit bevat ook de
precisie-/wintertijd-browserregressie en foutlinks naar de betreffende velden.
Checkstyle en brongecontroleerde JavaScript-browsercoverage voor alle vijf
applicatiescripts zijn geslaagd.

Bronmanifest ongewijzigd tijdens de run; bewijs:
`/tmp/opencode/remeha166-4c72151a7950469e92640c8557bb7497/`.
Het gezamenlijke budget bleef 150% CPU / 3 GiB / geen swap, met
2417639424 bytes piek en 84 MemoryHigh-events; geen hardlimiet-/OOM-events.
Screenshots voor historie en een herstelbare categoriefout zijn op
1440/390/320 pixels bewaard onder `target/ui-review/remeha166`. Mobiele
beelden zijn bekeken. Toetsenbord-submit is browserautomatisering, geen
afzonderlijke schermlezer- of echt mobiel toetsenbordvalidatie.

## Geautoriseerde devuitrol

De eigenaar heeft expliciet om uitrol naar `home-monitor-dev` gevraagd
(en de typefout `devt` gecorrigeerd). De eerste preflight tijdens en direct
na de verificatie weigerde terecht een zware build wegens minder dan 4 GiB
beschikbaar geheugen. Na sluiten van de tijdelijke agent-testbrowser
slaagde preflight, zonder andere processen of geheugenlimieten te wijzigen.
Het bestaande script heeft opnieuw volledige verificatie uitgevoerd vóór
back-up en omschakeling: **349 unit-/architectuur-/policytests en 237
integratie-/browsertests**, nul failures/errors/skips.

De uitrol is geverifieerd op **30 december 2026, 21:47:52 UTC**:

- Geïnstalleerde JAR SHA-256:
  `33b0f2b61e3e9921cd6057e09928e13120f9a42b23b2bca88998d07ea03cedbe`.
- De buildbronnen komen overeen met het vastgelegde bronmanifest.
  Container draait en vertrouwde HTTPS-`/login` geeft 200.
- Runtimeconfiguratie en vaste tabellen, inclusief accounts, rollen,
  passkeyinstellingen en Remeha-toestemming, zijn behouden. Geen
  schemawijziging; migraties byte-identiek.
- Graceful measurement-drain bevestigd. Verse versleutelde databasebackup
  met geslaagde decryptiecontrole. Bestaande meetrijen tot en met ID
  **188672** zijn ongewijzigd gecontroleerd; dit is geen rijentelling.
- Rollbackcontainer behouden:
  `home-monitor-dev-before-20261230t213213.757450z`.
- Beschermde backups, logs en deploymentrecord:
  `~/.local/state/home-monitor/dev-deploy/20261230T213213.757450Z/`.
  Containerinspectie en logs niet ongefilterd publiceren.

Tijdens de uitrol is niet gecommit of gepusht. Geen echte login of live
accountmutaties door de agent voor #166 uitgevoerd. De lokale
rollbackvoorziening is geen nieuwe volledige restore-/off-host
disaster-recoveryproef.

## Eigenaarsacceptatie

Na de devuitrol heeft de eigenaar het resultaat goedgekeurd en expliciet
opdracht gegeven voor commit, push en een PR. De gebruikte
browser-/apparaatcombinaties zijn niet gespecificeerd; dit akkoord is geen
afzonderlijk bewijs voor schermlezer- of echt mobiel toetsenbordgedrag.
