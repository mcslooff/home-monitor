# Begrijpelijke energiepresentatie (#169)

De eigenaar heeft **Verwarming — verbruikt** als standaardreeks gekozen,
met **tabel én grafiek** om opgeslagen periodeverschillen en uitschieters
te kunnen zien. Alle zes providerreeksen blijven afzonderlijk selecteerbaar.
Dit is een gerichte presentatieverbetering, geen nieuw rapportagesysteem.

## Namen en contractgrenzen

De categorieën heten **Uurgegevens (DAILY)**, **Daggegevens (MONTHLY)** en
**Maandgegevens (YEARLY)**, overeenkomstig de bestaande indeling uit
[`remeha-scheduling.md`](remeha-scheduling.md). Het oorspronkelijke
contractbewijs en de onzekerheden uit
[`remeha-energy.md`](remeha-energy.md#contractbewijs-en-expliciete-onzekerheden)
blijven gelden. Er wordt niet beweerd dat de provider Nederlandse
kalenderperioden of een onafhankelijk geverifieerde tijdzone gebruikt.

De reeksnamen verwijzen rechtstreeks naar afzonderlijke opgeslagen velden:

| UI | Providerwaarde |
|---|---|
| Verwarming — verbruikt | `heatingEnergyConsumed` |
| Warm water — verbruikt | `hotWaterEnergyConsumed` |
| Koeling — verbruikt | `coolingEnergyConsumed` |
| Verwarming — geleverd | `heatingEnergyDelivered` |
| Warm water — geleverd | `hotWaterEnergyDelivered` |
| Koeling — geleverd | `coolingEnergyDelivered` |

Verbruikt en geleverd zijn providerlabels, geen zelf berekend gasvolume,
rendement, COP, kosten of tarief. Eenheid **kWh** komt uit het beschikbare
integratiecontract; de providerberekening is niet onafhankelijk bewezen.

## Eén bestaande filterflow

De datum-/tijdkeuze, presets, maximale vensters en lokale veldfouten uit
[#166](remeha-filters.md) blijven ongewijzigd. Daar komt één expliciet
toegestane `series`-keuze bij. Ontbrekend betekent de standaardreeks;
ongeldige of dubbele invoer levert een herstelbare 400 op hetzelfde scherm.
Geldige categorie en periode blijven bij zo'n fout behouden.

Paginering houdt apparaat, categorie, reeks en exacte halfopen grenzen
vast. Wisselen van reeks via het formulier reset de cursor en behoudt
het gekozen venster. De expliciete veilige GET-returnpolicy ondersteunt
`series` zodat de selectie na login behouden blijft. Een categorie met
een kleiner maximum verkort een venster niet stilzwijgend.

## Compacte tabel en technische details

De hoofdtabel heeft twee kolommen: het **originele provider-tijdlabel**
en de gekozen **energie in kWh**. De laatste opgeslagen revisie per
providersleutel blijft de enige getoonde versie. Er is geen optelling van
herhaalde polls, revisies, reeksen of granulariteiten.

Onder een native uitklapbaar blok staan voor **dezelfde perioden** het
originele tijdlabel, lokale revisie en laatste ophaaltijd. Technische
metadata gaat niet verloren en hoeft niet standaard zes reeksen plus drie
technische kolommen breed te worden weergegeven. Alle zes reeksen zijn
via de selector bereikbaar, ook als een reeks uitsluitend ontbrekende
waarden bevat.

MISSING, NULL en numeriek nul blijven onderscheiden. De tabel behoudt de
bestaande opgeslagen decimale precisie; de grafiek rondt geen meetwaarden
af voor opslag of tabel. Een lege periodeselectie is geen nulverbruik.
Een energie-ophaalfout blijft zichtbaar na een dashboardsucces. De
oorspronkelijke aparte energie-uitkomst, ophaaltijd en planning blijven
beschikbaar; een recente dashboardcollectie maakt energie niet opnieuw vers.

## Begrensde grafiek

De eenvoudige balkgrafiek gebruikt **exact dezelfde maximaal 64 perioden**
van de huidige tabelpagina. Er is geen extra query, backfill, providerrequest,
periode-aggregatie of wijziging van de opslag. Een vervolglink kan een
andere dataset tonen; de grafiek claimt niet het hele gekozen venster.

- Losse balken tonen de gekozen providerwaarde per opgeslagen periode;
  er zijn geen verbindingslijnen of interpolatie.
- De horizontale as is **categorisch, op gelijke afstand**. Balkbreedte
  suggereert geen echte periodeduur. De grafiek reconstrueert geen
  ontbrekende kalenderuren, dagen of maanden op basis van onbewezen
  providersemantiek.
- Een kruis markeert een aanwezige periode zonder waarde voor de gekozen
  reeks; dit is geen nul. Werkelijk nul krijgt een stip op de nullijn.
  Een volledig lege/niet-numerieke reeks krijgt geen verzonnen grafiek.
- De schaal bevat nul en ondersteunt ook eventueel negatief aangeleverde
  waarden, zonder energiebetekenis af te leiden uit het teken.
- Originele tijdlabels blijven volledig in de tabel en tooltip staan.
  Lange aslabels kunnen alleen visueel worden afgekort. Toekomstige
  labels kunnen placeholders zijn en zijn geen bevestigd toekomstig verbruik.

De grafiek heeft een benoemde, toetsenbord-bereikbare scrollregio en
verwijst naar de toegankelijke tabel. De compacte hoofdtabel wordt op
320/390/1440 pixels op overflow gecontroleerd. Metadata mag binnen het
aanvullende blok horizontaal verschuifbaar zijn. Native details,
formulieren en tabel blijven zonder JavaScript bruikbaar.

## Verificatie

Gerichte tests controleren categorieën en alle veldkoppelingen, nul,
ontbrekend/null, precieze decimalen, negatieve/extreme waarden, lege
reeksen, revisies, energie-ophaalfouten bij dashboardsucces, paginering,
lokale filterfouten en veilige login-return.

Een browserflow draait op dezelfde disposable opslag-/providerstubcontext,
met echte USER-sessie en uitsluitend synthetische energieperioden. Deze
controleert reekswissel, categorieën, grafiek/tabelrelatie, technische
details, toetsenbordscroll, login-return en desktop-/mobielweergave,
met én zonder JavaScript. Er is geen echte cloudlogin of live accountmutatie.

De eerste geïsoleerde run had **29 geslaagde unittests** en **15 van 16
geslaagde integratie-/browserchecks**. De nieuwe browsercheck stopte bij
toetsenbordscrollen. Inspectie van de 320px-screenshot en de bestaande
`style-src 'self'`-policy wees op de dynamische inline-breedte: deze werd
geblokkeerd en de grafiek werd te klein geschaald. Dit is gecorrigeerd met
statische stylesheetklassen, niet door CSP of browserbeveiliging te
versoepelen. Een regressiecheck bewaakt minimaal 800 pixels grafiekbreedte
en het ontbreken van een inline `style`-attribuut.

Bewijs van die eerste run:
`/tmp/opencode/remeha169-b174ddee87fb4b818feb08705b570927/`.
Een gerichte herhaling controleert de correctie en de resterende
browserflow. Een aanvullende tekst maakt expliciet dat de bovenaan
getoonde ophaalouderdom apparaatwaarden betreft, niet de energieperioden.
De gerichte herhaling is geslaagd: **14 unit-/filtertests en 15
opslag-/HTTP-/browserchecks**, nul failures/errors/skips en nul
Checkstyle-overtredingen. Bronmanifest bleef ongewijzigd. Bewijs:
`/tmp/opencode/remeha169-0d065d74b41b451fb91e7f3c062a76f4/`.
De desktop- en 320px-weergave zonder JavaScript zijn bekeken. De
hoofdtabel past zonder horizontale overflow; de grafiek blijft breed
genoeg voor leesbare assen en ondersteunt toetsenbordscrollen.

Daarna is alleen de visuele afkorting van lange aslabels aangescherpt en
expliciete dekking toegevoegd voor een volledig numerieke 64-puntenpagina
en de brede grafiekklasse. Originele tabel-/tooltiplabels en waarden zijn
niet aangepast. De definitieve volledige geïsoleerde `clean verify`
bevat deze laatste wijzigingen.

De volledige geïsoleerde `clean verify` is geslaagd: **367 unit-/
architectuur-/policytests en 242 integratie-/browsertests**, nul failures/
errors/skips, BUILD SUCCESS in **16:10**. Checkstyle en de bestaande
brongecontroleerde JavaScript-browsercoverage voor alle vijf applicatie-
scripts zijn geslaagd; er is geen nieuw browserscript toegevoegd.
Bronmanifest bleef ongewijzigd. Bewijs:
`/tmp/opencode/remeha169-4b61baa5721c42698c855ab12adc8c84/`.
Het gezamenlijke budget bleef 150% CPU / 3 GiB / geen swap, met
2416967680 bytes piek, 83 MemoryHigh-events en geen hardlimiet-/OOM-events.

Bij inspectie van de definitieve daggegevens-screenshot met drie balken
bleken de tijdlabels nog te overlappen. Alleen die asweergave is daarna
aangepast naar twee regels (originele datum en tijd), met behoud van de
volledige oorspronkelijke tabel-/tooltiplabels. Een browserassertie
controleert nu de werkelijke SVG-labelboundingboxes op overlap voor alle
drie categorieën en alle geteste schermbreedtes. De gerichte herhaling
voor die laatste weergavecorrectie is geslaagd: **6 presentatie-unittests
en 15 opslag-/HTTP-/browserchecks**, nul failures/errors/skips en nul
Checkstyle-overtredingen. Bronmanifest bleef ongewijzigd. De nieuwe
desktop-screenshot is bekeken: datum en tijd staan leesbaar op twee
regels zonder overlap. Bewijs:
`/tmp/opencode/remeha169-f05349acb79d4cb6a5c6c46a309b9539/`.
De volledige groene suite hierboven was vóór deze laatste
asweergavecorrectie; de gerichte herhaling dekt de gewijzigde presentatie.

## Geautoriseerde dev-uitrol

Na akkoord van de eigenaar is #169 uitgerold naar `home-monitor-dev`.
Het bestaande deployscript heeft opnieuw de volledige `clean verify`
uitgevoerd op de definitieve bronnen: **367 unit-/architectuur-/policytests
en 242 integratie-/browsertests**, nul failures/errors/skips.
Daarna zijn de versleutelde databasebackup, HTTPS, geïnstalleerde
JAR-checksum en gegevensintegriteit geverifieerd.

Uitrolrecord:
`~/.local/state/home-monitor/dev-deploy/20261231T141032.430866Z/`.
Geïnstalleerde JAR SHA-256:
`b8a377630a5c50207bdb59ce95f7a32e00ae1f69d0728a799d5177202d71fc48`.
De rollbackcontainer
`home-monitor-dev-before-20261231t141032.430866z` is behouden.
De eigenaar heeft de uitrol goedgekeurd en vervolgens publicatie via
commit, branch en PR geautoriseerd.
