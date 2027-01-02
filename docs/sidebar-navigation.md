# Linker menubalk en compactere dashboardtegels (#190)

De gedeelde browsernavigatie staat links en is standaard **ingeklapt**,
op desktop én mobiel. Openen en sluiten gebruikt een native `details`/
`summary`: ook zonder JavaScript blijven alle links en de POST-uitlogactie
bruikbaar. Met JavaScript onthoudt `sessionStorage` uitsluitend de
menu-openstand binnen het tabblad. Geen accountgegevens, filters of
credentials worden daarin opgeslagen. Als browseropslag niet beschikbaar
is, blijft het menu werken zonder geheugen tussen pagina's.

Op desktop schuift de inhoud naast de geopende balk; op kleinere schermen
staat het geopende menu boven de inhoud. Er is geen overlay, focusval of
nieuwe dialoog. Met JavaScript sluit Escape het menu en keert focus terug
naar de menuknop. De bestaande skiplink blijft beschikbaar.

## Indeling en bevestigde keuzes

- **Home**: gezamenlijk overzicht.
- **Sensors**: direct naar het meetdashboard van iedere sensor.
- **KNMI**, **Remeha**, **Verwarmingsanalyse**: de bestaande bron-/analysepagina's.
- **Grafieken**: KNMI-historie, Remeha numerieke historie en een
  **sensorkeuze** met links naar bestaande sensorhistorie.
- **Beheer**: alleen voor ADMIN, boven **Mijn passkeys**. Bestaande
  beheersubnavigatie en rechten blijven behouden.
- **Mijn passkeys** en **Afmelden**: bestaande pagina en beveiligde
  POST-uitlogactie met CSRF.

De sensorlijst combineert, op expliciete bevestiging van de eigenaar,
alle geregistreerde MQTT-apparaten (ook zonder metingen) met bestaande
meetbronnen, inclusief HTTP-sensoren. Ontdubbelen gebeurt op device-ID;
MQTT-serviceaccounts worden niet getoond. Het label komt uit de laatste
bronmeting, met device-ID als fallback en herkenbare linkidentiteit.
Een MQTT-apparaat zonder metingen krijgt een leeg meetdashboard, geen
verzonnen nulmeting of online-status. De grafiekenkeuze toont bij zo'n
sensor **Nog geen metingen**, zonder dode historielink. Een historievenster
van een sensor met bestaande metingen kan uiteraard wel leeg zijn.

`JpaSensorDirectory` leest alleen device-ID, label en aanwezigheid van metingen in één read-only
query met een timeout van vijf seconden. Een volledige USER-browserpagina
krijgt deze extra metadataread; bestaande live-/historiefragmentrefreshes
laden het menu niet opnieuw. Er is geen meetpayload, query per menu-item,
providerrequest, nieuwe pollingloop, cache of schemawijziging.
Een leesfout wordt gelogd en zichtbaar gemeld zonder andere bronnen te
verbergen. Een eerste live-refresh van een apparaat zonder metingen
controleert wel de registratie, om onbekende bronnen geen leeg
succesdashboard te geven.

De Remeha-historie heeft apparaatgebonden routes. De nieuwe ingang
`/dashboard/remeha/history` biedt daarom een apparaatkeuze naar de
bestaande numerieke historie; er wordt geen nieuwe grafiek of
historieopslag toegevoegd. De sensorhistoriekeuze staat op
`/dashboard/sensors/history`. Beide vallen onder de bestaande USER-
autorisatie en veilige loginbestemmingen.

## Tegelteksten

Op het overzicht verdwijnen `Geen luchtkwaliteitsscore`, `Berekend`,
`Richting waaruit wind komt` en `Providerwaarde`. Lege toelichtingen
worden niet gerenderd. Het IAQ-label is **IAQ** en de beschikbare waarde
krijgt de ondertekst **lager is beter**. Ontbreekredenen blijven staan.
De detailpagina behoudt uitleg over het indicatieve/relatieve karakter;
rekenmodel en kleurbetekenis veranderen niet.

Alleen de getoonde Remeha-statuswaarden **Modus** en **Warmtevraag**
krijgen een spatie vóór elke hoofdletter na de eerste letter:
`CentralHeating` → `Central Heating`. Providerwaarden, opslag, IDs,
eenheden, brontijden en stale-/foutwaarschuwingen blijven ongewijzigd.

## Verificatie

Gerichte unitchecks dekken tekstpresentatie, ontbreekredenen,
statusformattering, menu-readselectie, foutisolatie en lege geregistreerde
sensoren. De bestaande server-/browsertests worden aangepast aan de nieuwe
navigatielabels en actuele-locatiemarkering. De nieuwe sidebarbrowsertest
controleert native bediening, standaard gesloten, behoud binnen het tabblad,
registratie/historie-ontdubbeling, HTTP-sensoren, serviceaccountuitsluiting,
lege sensordashboards en historie-ingangen, desktop/mobiel en uitloggen met
en zonder JavaScript.

### Resultaat op 2 januari 2027

`mvn -Ppodman clean verify` is geslaagd: **446 unit-/architectuurtests
en 256 integratie-/browsertests**, nul failures/errors/skips. Checkstyle,
de Maven Java-/JavaScript-coveragerapportage en `git diff --check` slagen.
De gewone `mvn clean verify` slaagde eerst voor alle units maar stopte bij
de hostcontrole omdat deze machine geen standaard Docker-socket heeft;
het bestaande Podman-profiel is daarom gebruikt, zonder hostservices of
runtimeconfiguratie te wijzigen.

De eerste integratierun wees nog op oude browserinteracties die het nu
ingeklapte menu niet openden en verwachtingen voor verwijderde tegeltekst.
Deze tests gebruiken nu de echte menuknop. De grafiekenkeuze toont
geregistreerde sensoren zonder metingen zonder onbruikbare historielink.
De bestaande begrenzing tot 25 overzichtstegels blijft getest, los van
de complete sensorlijst in het menu.

Zes synthetische screenshots staan lokaal in `target/ui-review/sidebar190/`
(1440, 390 en 320 px, met/zonder JavaScript). Desktop met JavaScript en
320 px zonder JavaScript zijn ook visueel bekeken: geen overlap of
horizontale paginaoverflow; de desktopbalk kan zelfstandig scrollen en
het mobiele menu staat boven de inhoud. Dit is geen volledige
schermlezer-/toegankelijkheidsaudit.

Geen live deployment of live account-/credentialmutaties uitgevoerd.

## Geautoriseerde dev-uitrol — 2 januari 2027

De eigenaar heeft vervolgens deployment naar `home-monitor-dev` gevraagd.
De bestaande code-only wrapper is uitgevoerd vanuit deze ongecommitte
featurebranch; geen commit, push of merge is gedaan.

- Status **verified**, voltooid om **13:02:25 UTC**.
- Verse geïsoleerde deploybuild: **446 unit-/architectuurtests + 256
  integratie-/browsertests**, nul failures/errors/skips.
- Image: `localhost/home-monitor:dev-20270102t124309.231663z-7e56c38ae97c`.
- JAR SHA-256:
  `7e56c38ae97ce6f303ba463aa52c3aa47a9269f56b1564bf4f6efe76d173fc3a`.
- Behouden rollbackcontainer:
  `home-monitor-dev-before-20270102t124309.231663z`.
- Beschermde databasebackup, uitrolrecord, logs en deploytestrapporten:
  `~/.local/state/home-monitor/dev-deploy/20270102T124309.231663Z/`.

De wrapper bevestigde graceful drain, een versleutelde backup met
geslaagde decryptiecontrole, byte-identieke migraties en behoud van vaste
tabellen en bestaande meetrijen. De build bleef binnen het bestaande
resourcebudget; nul OOM-/OOM-kill-events.

Na beëindiging van de launcher is onafhankelijk bevestigd dat de
verwachte container draait, nul herstarts heeft, de geïnstalleerde JAR
de verwachte checksum heeft en de vorige container gestopt behouden is.
HTTPS `/login` geeft **200** met de bestaande vertrouwde CA; TLS-verificatie
is niet uitgeschakeld. Een ingelogde live-browsercontrole is niet uitgevoerd:
de herstart beëindigt bestaande sessies; de eigenaar moet opnieuw aanmelden.
Geen live account-/credentialmutaties uitgevoerd.
