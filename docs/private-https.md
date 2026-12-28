# Private HTTPS voor pai01.home voorbereiden (#114)

**Status: live geactiveerd op 24 december 2026 na expliciete toestemming.**
Home Monitor is bereikbaar op **https://pai01.home:8443/login**.
De eigenaar bevestigt werkende login en navigatie op desktop en mobiel.
Dit betreft de historische #114-basis; toen waren exacte OS-/browsercombinaties
niet opgegeven en waren passkeys nog niet geïmplementeerd/geactiveerd.
De latere implementatie en werkelijke Windows-/Androidacceptatie staan bij
[#122](passkey-acceptance.md); de netwerk-/CA-grenzen uit dit runbook blijven gelden.
Bij menselijke controle is een Basic-/formulierloginconflict gevonden; de
[browser-entrycorrectie](#browser-entry-en-csrf-correctie) is getest; de eigenaar
bevestigt na toepassing dat redirect, login en alle navigatie werken.
De eigenaar heeft gekozen voor een eigen
Home Monitor-instantie op **8443**, met een eigen leaf/key onder de **bestaande
Bij-Houden-CA**. Bij-Houden behoudt zijn eigen dienst en poort **443**.
Dit runbook en de voorbeelden bereiden stap 02
van #112 voor op basis van het [contract uit #113](passkey-contract.md).
De voorbeelden activeren op zichzelf niets. De afzonderlijk goedgekeurde
inrichting en het bewijs staan onder [live-activering](#live-activering-en-overdracht).

## Vast netwerkcontract

| Onderdeel | Beoogde instelling |
| --- | --- |
| Browserorigin | `https://pai01.home:8443`, applicatiepad `/` |
| RP ID | Exact `pai01.home`; geen `home`, wildcard, IP of alternatieve naam |
| DNS | Bestaande interne resolver: A `pai01.home` → `192.168.1.92`, TTL 300 |
| TLS-terminatie | Eigen Nginx-proxy op **192.168.1.92:8443**, geen IPv6/public bind; Bij-Houden/443 blijft intact |
| Certificaat | Eigen Home Monitor-leaf/key met SAN `pai01.home`, uitgegeven door de bestaande CA; geen bestaande sleutel delen |
| Upstream | Bestaande app op `192.168.1.92:8180`, expliciete proxybron eveneens `192.168.1.92` |
| Vertrouwde proxy | Alleen exact `192.168.1.92`, geen brede interne-IP-/CIDR-regel |
| Bestaande clients | Directe LAN-HTTP/Basic/JSON/SENSOR-toegang op **8180** behouden; MQTT **1883** onveranderd |

De read-only inventarisatie hieronder bevestigt adres en applicatiebind.
Voor activering moeten ook de daadwerkelijke proxy-peer, resolverwerking op
doelclients en blijvende beschikbaarheid van 8443 worden bevestigd.
Een andere peer vereist gerichte configuratiereview, geen verruiming
naar het hele LAN. Containers/NAT mogen de geobserveerde peer niet stil wijzigen.

### Read-only inventarisatie, 24 december 2026

De vervolgcontrole op de dev-host bevestigt:

- `eth0` heeft `192.168.1.92/24`; de app luistert op dat adres op 8180.
  `home-monitor-dev` gebruikt host networking en heeft geen ingestelde
  forwarded-headerstrategie of expliciete Secure-cookieoverride.
- `/etc/resolv.conf` gebruikt de interne resolver **192.168.1.1**.
  Ook een lookup met uitsluitend NSS **dns** resolveert `pai01.home` al naar
  **192.168.1.92**; dit resultaat komt dus niet uitsluitend uit `/etc/hosts`.
  DNS hoeft niet opnieuw te worden ingericht als dit op de doelclients klopt.
- De eerdere momentopname zonder listener op 443 was geen bewijs dat de poort
  vrijgegeven was. **443 is gereserveerd voor Bij-Houden**, ook als die dienst
  tijdelijk niet draait. De vervolginspectie bevestigt dat `bijhouden-nginx`
  en `bijhouden-fpm` draaien en Bij-Houden op LAN/loopback 443 luistert.
- Bij-Houden beheert `/etc/bijhouden/nginx.conf` met eigen deployment-/opstart-
  controles. Die configuratie, units, applicatiecode, CA en serversleutel worden
  voor Home Monitor **niet gewijzigd, vervangen of herladen**.
- Op het controlemoment luistert niets op 8443. De oude Bij-Houden-stageunit is
  masked/inactief; dit is geen toestemming om die unit te hergebruiken.
  Home Monitor krijgt eigen PID/config/logs, eigen serviceaccount en eigen key.
- De lookup op deze host bewijst geen DNS-/trustwerking op desktop/mobiel.
  AAAA-/IPv6- en router/firewallbeleid zijn niet hiermee volledig geïnventariseerd.

De bestaande diensten/listeners op 80/443 worden niet door deze voorbereiding
gewijzigd. Hun beheer blijft gescheiden van Home Monitor.

Geen `listen 8443` zonder adres, `0.0.0.0`, `[::]`, publieke DNS, router-
forwarding, UPnP-openstelling of cloudtunnel. De private bind vervangt geen
netwerksegmentatie/firewallcontrole. Deze voorbereiding claimt geen publieke
hardening of volledige isolatie van een onbetrouwbaar LAN.

## Voorbeelden en hun grenzen

In [`config/private-https/`](../config/private-https/) staan:

- `dns-record.example`: het gewenste A-record, te vertalen naar de **bestaande**
  resolver. Geen nieuw DNS-platform of automatische `/etc/hosts`-uitrol.
- `nginx.conf.example`: zelfstandige, nog te reviewen Nginx-configuratie met
  private bind, SAN-certificaatpaden, canonieke SNI/Host en geen HTTP-redirect.
- `proxy-headers.conf.example`: gedeeld locationfragment met vaste upstreambron,
  een requestheaderallowlist en vaste proto/host/poort. Een extra proxylaag,
  browserextensie of nieuw applicatieheadercontract vereist review van die lijst.
- `application-private-https.yml.example`: **opt-in externe** Spring-configuratie
  voor exact proxyvertrouwen en Secure/HttpOnly/SameSite=Lax/rootcookies. Geen
  automatische import, profielactivering of wijziging aan `application.yml`.
- `home-monitor-https.service.example`: bronvoorbeeld voor de aparte systemd-
  instantie, met een eigen onprivileged serviceaccount en **geen capabilities**.
  De hoge poort 8443 vereist geen bind-capability of globale sysctl-verruiming.

Plaats na goedkeuring aangepaste bestanden **buiten de repository**:

| Bestand | Voorbeeldbestemming |
| --- | --- |
| Zelfstandige Nginx-configuratie | `/etc/home-monitor-https/nginx.conf` |
| Locationfragment | `/etc/home-monitor-https/proxy-headers.conf` |
| Leaf + eventuele intermediates, zonder root | `/etc/home-monitor-https/tls/pai01.home.fullchain.pem` |
| Private leafsleutel | `/etc/home-monitor-https/tls/pai01.home.key` |
| Externe Spring-overlay | `/etc/home-monitor-https/application-private-https.yml` |

Gebruik het bestaande servicebeheer en een expliciet vastgelegde, ondersteunde
Nginx-packageversie; vervang geen bestaande proxyinstallatie blind. Laat workers
met het afzonderlijke serviceaccount draaien, niet permanent als root. Benodigde run-/
log-/tempdirectories worden alleen na goedkeuring met passende eigenaarschap/
rechten ingericht. De TLS-sleutel is alleen voor de proxyservice leesbaar,
bijvoorbeeld `root:home-monitor-https` met `0640`; directorytoegang eveneens
beperken. Geen CA-private sleutel in de Home Monitor-configuratie kopiëren.

Het servicevoorbeeld gebruikt `RuntimeDirectory`, `StateDirectory` en
`LogsDirectory` voor de eigen schrijfbare paden en draait Nginx op de voorgrond
onder dat account. `ProtectSystem=strict`, `ProtectHome` en `NoNewPrivileges`
laten de overige hostinrichting ongemoeid. Serviceaccount en keyrechten worden
**niet** door een gewone applicatiebuild aangemaakt/toegekend.
Bevestig pakketpad en systemd-ondersteuning vóór installatie.

Na aparte toestemming mag uitsluitend de nieuwe
`home-monitor-https.service` gestart/herladen/gestopt worden. Gebruik nooit een
los `nginx -s reload` zonder expliciete instanceconfig, een restart/reload van
`bijhouden-nginx` of `nginx`, of vervanging van hun configuratie.
De voorbeeldunit gebruikt overal de expliciete eigen config.

## DNS- en CA-plan vóór enige wijziging

1. Leg vast welke interne resolver en welk beheermechanisme desktop en mobiele
   clients werkelijk gebruiken. Controleer ook VPN, browser-DoH en mobiele
   private-DNS-instellingen. Een DNS-record toevoegen aan een ongebruikte
   resolver bewijst geen clientwerking.
2. Controleer de huidige A/AAAA-antwoorden en het private hostadres. Plan uitsluitend
   het concrete A-record; geen onverwachte AAAA of zoekdomein-/wildcardwijziging.
   Leg de oorspronkelijke resolverinstelling vast voor rollback.
3. Gebruik de bestaande **Bijhouden pai01.home Local CA**:
   `/etc/bijhouden/pki/ca.pem`, geldig tot **6 november 2036**.
   Publieke SHA-256-fingerprint:
   `2A:FF:89:3C:D5:CE:1F:99:C7:E7:9C:22:67:CD:BD:A1:F5:E4:76:A6:C7:46:7C:3E:5F:89:98:2C:B4:42:59:FA`.
   De versleutelde CA-key blijft op de Pi op het bestaande beschermde pad.
   Respecteer het bestaande eigenaarsbesluit: geen CA-keyexport/off-Pi backup;
   verlies betekent een nieuwe CA en nieuwe clienttrust. Geen nieuwe root maken,
   CA-key kopiëren of bestaande CA-/Bij-Houden-serverkeyrechten verruimen.
4. Laat een servercertificaat uitgeven met DNS-SAN **pai01.home**, geschikt voor
   TLS-serverauthenticatie en een nieuwe, afgeschermde leafsleutel. Alleen een
   CN of een IP-certificaat volstaat niet. Ga voor deze interne naam niet uit
   van publieke CA-/ACME-uitgifte of benodigde publieke poorten.
5. Leg uitgever, serienummer, SAN, geldigheid en root-/intermediatefingerprints
   vast zonder sleutelmateriaal. Stel als onderhoudsdoel leafgeldigheid **90 dagen**
   en vernieuwing uiterlijk **30 dagen vóór afloop**; bevestig dit met het
   gekozen CA-proces. De CA-geldigheid moet de leafketen dekken.
6. Distributeer alleen de **publieke CA-certificaten**, over een geverifieerd
   beheerkanaal, en vergelijk de SHA-256-fingerprint onafhankelijk.
   Reeds op deze CA vertrouwende clients hoeven voor de eigen nieuwe leaf geen
   nieuwe CA te installeren. Controleer de echte clients alsnog. Wijzig hun
   truststores niet automatisch.

Read-only certificaatchecks na goedgekeurde uitgifte, zonder sleuteloutput:

```sh
openssl x509 -in /secure/path/root-ca.pem -noout -fingerprint -sha256 -dates
openssl x509 -in /secure/path/pai01.home.pem -noout -subject -issuer -dates -ext subjectAltName
openssl verify -CAfile /secure/path/root-ca.pem -untrusted /secure/path/intermediate.pem -verify_hostname pai01.home /secure/path/pai01.home.pem
```

Laat `-untrusted` weg bij een direct door de root uitgegeven leaf zonder
intermediate. Een geslaagde ketencheck op de server bewijst nog niet dat de CA
op alle clientplatforms wordt vertrouwd.

## Trust per client, inclusief verwijderen

Vertrouw **niet** de private key of zomaar een ontvangen rootcertificaat.
Noteer per client OS/browser/credentialprovider en de werkelijk geïnstalleerde
CA-fingerprint. Voor iedere trustwijziging is expliciete toestemming nodig.

| Client | Installatie-/acceptatiepunt | Verwijderen / beperking |
| --- | --- | --- |
| Windows | Gecontroleerde root via passende Current User- of Computer-rootstore; browsertrust verifiëren | Precies die root op fingerprint verwijderen; scope per gebruiker/machine vastleggen |
| macOS | Root in bedoelde Keychain en gerichte trustinstelling; Safari en andere gebruikte browser testen | Toegevoegde root/trust verwijderen, geen algemene trustverruiming behouden |
| iOS/iPadOS | Goedgekeurd CA-profiel; waar vereist ook **Certificate Trust Settings**/volledig vertrouwen instellen | Het specifieke profiel en bijbehorende trust verwijderen; beheerrestricties kunnen installatie blokkeren |
| Android | Gecontroleerde CA-installatie in bedoelde user-/managed store; gebruikte browser én credentialprovider testen | Specifieke user-CA verwijderen; niet iedere app/provider vertrouwt een user-CA |
| Linux / Firefox | Distrotrust en waar nodig afzonderlijke browser-/NSS-store documenteren | Dezelfde anchor/storewijziging terugdraaien; systeemtrust bewijst geen Firefoxtrust |

Een beheerd toestel kan eigen CA's weigeren. Een browser kan TLS vertrouwen
terwijl de credentialprovider andere eisen stelt. Documenteer dat als hiaat;
geen waarschuwingen wegklikken, CA-validatie uitzetten of
`ignoreHTTPSErrors`/onveilige browserflags gebruiken. Wachtwoordlogin blijft
beschikbaar; echte passkeyregistratie hoort pas bij #120 na deze prerequisite.

## Proxy, cookies en bestaande clients

De proxy geeft alleen expliciet toegestane requestheaders door. Inkomende
`Forwarded` en willekeurige `X-Forwarded-*` worden niet doorgelaten;
de gebruikte forwarded headers krijgen uitsluitend vaste serverwaarden of het
echte clientadres. `proxy_bind` maakt de upstreambron expliciet. Tomcat vertrouwt
uitsluitend die peer en interpreteert de gecontroleerde HTTPS-/host-/poortheaders.

Cookie, Authorization, Origin/Referer, Content-Type, CSRF en de huidige HX-headers
staan in de allowlist. Response-HX-headers en Set-Cookie worden niet herschreven.
Zo blijft Basic ook via de nieuwe HTTPS-origin mogelijk, zonder dat een
browsercookie de bestaande stateless API-authenticatie vervangt.

De toekomstige WebAuthn-ceremonieroutes krijgen bij de proxy een bodygrens van
128 KiB. Dit **realiseert nog niet** de benodigde applicatielimieten, ceremonies
of browser-securitychain uit #113; die volgen in #119/#120/#115. Overige proxyroutes
houden de normale Nginx-bodybaseline van 1 MiB. Directe bestaande API-clients op
8180 krijgen geen nieuwe proxy-bodygrens, redirect of brokerwijziging.

Voor de externe Spring-overlay geldt:

- Niet de huidige secret-/configtree-import of runtime-envfile vervangen.
  Een aanvullende configlocatie moet bewust naast de bestaande configuratie
  worden opgenomen; controleer overrides van env-/command-line-instellingen.
- De cookie is host-only, Secure, HttpOnly, SameSite=Lax en pad `/`.
  Geen `Domain=home` of alternatieve cookie voor passkeys. Browsercookies zijn
  niet poortgebonden: Bij-Houden/443 en Home Monitor/8443 delen de hostnaam en
  kunnen elkaars hostcookies ontvangen. Houd verschillende cookienamen
  (`BIJHOUDEN...` versus `JSESSIONID`) en zelfstandige sessies; poorten geven
  **geen cookie-isolatie**. De services zijn operationeel gescheiden, niet
  volledig browser-/hostgeïsoleerd. CSRF/originvalidatie blijft per applicatie;
  passkeys van Home Monitor accepteren uitsluitend de origin met **:8443**.
- Secure-cookieactivering beëindigt praktisch de oude HTTP-browserflow.
  Plan applicatierestart/einde bestaande in-memory sessies en instrueer alle
  browsergebruikers opnieuw via HTTPS in te loggen. De oude `/admin/ui`-
  cookieopruiming en rootcookieafhandeling blijven actief.
- Bestaande HTTP-browserbookmarks niet globaal omleiden ten koste van
  `/bme680` of beheer-JSON. Communiceer de nieuwe HTTPS-browserbookmark.
  Directe HTTP-toegang transporteert nog steeds Basic-credentials onversleuteld
  op het vertrouwde LAN; dit verandert geen geaccepteerd broker-/API-contract
  en is geen claim van end-to-end TLS voor de sensorketen.

## Afzonderlijk goed te keuren uitvoeringsvolgorde

Deze volgorde is na expliciete toestemming uitgevoerd op 24 december 2026;
zie het bewijs hieronder. Een volgende uitrol/herstart vereist opnieuw
toestemming en de gebruikelijke releasecontroles.

1. Review/merge van #113 en van deze voorbereiding; bevestig IP/proxy-peer,
   resolver, pakket/servicekeuze, 8443-beschikbaarheid en representatieve clients.
2. Keur het concrete DNS-/CA-/trust-/proxy-/app-restartplan en rollback apart goed.
   Bewaar vorige configuratie, certificaatketen en huidige applicatiecontainer.
3. Voer uitsluitend de goedgekeurde DNS-/CA-/clienttrustwijzigingen uit. Controleer
   SAN, keten, geldigheid en fingerprint; private keys niet in Git/issues/logs.
4. Test Nginx-configuratie met echte certificatepaths via `nginx -t` vóór enige
   servicestart/reload, in de daarvoor goedgekeurde servicecontext.
   Configuratietests kunnen ook bestanden/sockets controleren; ze starten
   geen proxydaemon en bewijzen geen daadwerkelijke proxy-/clientwerking.
5. Activeer private proxy en opt-in appconfig met geplande sessie-overgang.
   Gebruik bestaande release-/backup-/rollbackprocedure, geen ongecontroleerde
   configuratierestart bovenop live gegevens.
6. Voer de normale toegestane controles hieronder uit. Bij fout stoppen of
   terugrollen; passkeys blijven uit totdat de prerequisite bewezen is.

### Acceptatiebewijs na goedgekeurde inrichting

Bewaar een geschoonde tabel met datum, client/OS/browser, resolverantwoord,
CA-fingerprint, certificaatgeldigheid, TLS zonder waarschuwing en
`window.isSecureContext === true` op **https://pai01.home:8443**. Markeer ontbrekende
clienttypen als onbewezen; noteer welke mobiele/desktopclients de eigenaar
daadwerkelijk wil gebruiken.

Gebruik daarnaast normale login-/GET-/POST-logoutflows met bestaande passende
rollen, zonder accounts/rollen voor de test te verruimen:

- Certificaatketen en SAN kloppen; representatieve desktop én mobiel tonen
  zonder waarschuwing een secure context.
- Een nieuwe browsersessie krijgt Secure/HttpOnly/SameSite=Lax/pad `/`, geen
  Domain; login vernieuwt sessie-ID, gedeelde logout werkt.
- Canonieke/legacy login, dashboard/beheer volgens rollen, gewone HTMX-filters
  en terug/vooruit werken via HTTPS; redirects bevatten geen upstream-HTTP-adres.
- Bestaande bevoegde Basic/JSON-clients en normale SENSOR-/MQTT-opslag blijven
  functioneren via hun bestaande verbindingen. Geen globale redirect of
  MQTT-TLS-/brokerwijziging.
- De werkelijke upstreampeer is exact de geconfigureerde proxy; listener-
  inventarisatie bevestigt alleen de bedoelde private binding.
- Geen verzoek-/responsebodies, Authorization/Cookie/CSRF of credentialpayloads
  in diagnostiek opslaan. Test geen uitgesloten aanvalsstijl-/brokeroperaties;
  header-/originvertrouwensregels kunnen met policy-unitchecks worden getoetst.

Totdat dit bewijs bestaat zijn live DNS, echte CA-trust, proxywerking,
Secure-cookie-overgang en echte WebAuthn-clientgeschiktheid **niet aangetoond**.

## Vernieuwen, sleutelbeveiliging, backup en herstel

- Bewaak server- en CA-verloop ruim vóór de afgesproken vernieuwdatum, met een
  benoemde beheerder en herhaalbaar CA-proces. Een runbook plant zelf geen timer
  en vraagt geen onbeheerde root-CA-beschikbaarheid.
- Genereer een nieuwe leafsleutel/CSR via het gekozen CA-proces; controleer nieuwe
  SAN, keten en geldigheid vóór atomair vervangen van key/chain en proxyreload.
  Behoud de vorige geldige set kort voor rollback. Geen sleutel of passphrase
  als shellargument, Git-bestand, screenshot of issuebijlage.
- Versleutel backups van CA-/intermediatesleutels en uitgifteadministratie;
  bewaar ontsleuteling apart en toegangsbeperkt. Leg ook distributie-/trust-
  inventaris, proxy/appconfig en leafset veilig vast. Test herstel geïsoleerd,
  niet door waardevolle live data of clienttrust te overschrijven.
- Bij gewone leafvernieuwing verandert RP ID/origin niet: passkeys hoeven
  normaal niet opnieuw geregistreerd te worden. Een CA-wissel vereist
  gecontroleerde trustdistributie; verlies/compromittering van een CA vereist
  het CA-herstelproces, niet het uitschakelen van TLS-validatie.
- Rollback: stop alleen de nieuw ingerichte proxyservice, herstel vorige
  appconfig/container en communiceer einde Secure-cookie-/HTTPS-browsersessies.
  Herstel uitsluitend gewijzigde DNS-records. Verwijder alleen de specifiek
  toegevoegde CA-trust/profielen op fingerprint en volgens het goedgekeurde plan.
  De bestaande directe HTTP-/SENSOR-/MQTT-routes moeten behouden blijven.

## Voorbereidingsverificatie

Deze sectie beschrijft uitsluitend voorbereiding; live acceptatie hierboven
blijft een aparte, goed te keuren stap.

- Lokale links en `git diff --check`: geslaagd op 24 december 2026.
- Nginx **1.26.3**: `nginx -t` geslaagd met tijdelijke bestandspaden, een uitsluitend
  voor syntaxcontrole gemaakte, nergens vertrouwde wegwerpcertificaatset en
  een disposable **loopback/high-port**-bind in plaats van de live LAN-bind.
  Geen proxydaemon gestart, CA geïnstalleerd of live certificaat vervangen;
  wegwerpsleutel/-certificaat na de check verwijderd.
  De eerdere onprivileged check met 443 gaf een permissiefout; dit was vóór de
  correctie van het poortplan en is geen activeringsbewijs. 443 wordt niet meer
  getest/gebruikt voor Home Monitor; de gekozen hoge poort is **8443**.
- YAML geparseerd en cookie-/proxywaarden gecontroleerd; alle **12** gebruikte
  propertynamen bestaan in de geresolveerde Boot **4.2.1**-configmetadata.
  Dit is geen bewijs dat de live proxy-peer al klopt.
- De voorbeelden worden niet door de huidige applicatiebuild geladen.
  Bestaande applicatietests bewijzen daarom niet deze nog niet geactiveerde
  infrastructuur. Geen deployment of externe clientacceptatie impliceren.

### Geïsoleerde positieve TLS-/browserproef

De vervolgproef op 24 december 2026 heeft een **tijdelijke** interne test-CA en
leaf met SAN `pai01.home` gebruikt, uitsluitend op loopback met hoge poorten.
De CA werd alleen in een nieuw, privé NSS-profiel voor het testbrowserproces
vertrouwd. Een resolverregel binnen dat browserproces wees de naam naar
loopback; de echte resolver en gebruikers-/systeemtruststores zijn niet aangepast.

Resultaten:

- `curl` valideert keten en hostname met expliciete `--cacert` en `--resolve`;
  geen `-k` of andere TLS-validatie-uitschakeling.
- Chromium valideert TLS met de tijdelijke CA-trust, meldt
  `window.isSecureContext === true` en biedt de WebAuthn-API aan.
  `ignoreHTTPSErrors` staat uit; geen onveilige TLS-/browsersecurityflags.
- Normale GETs door het Nginx-voorbeeld bereiken de fixture-upstream met de
  vaste canonieke host, HTTPS-/poortheaders en de gekozen upstreambron.
- Tijdelijke proxy/upstream zijn gestopt; wegwerpsleutels en de geïsoleerde
  CA-trust zijn verwijderd. Live diensten/listeners bleven ongewijzigd;
  er is geen live Home Monitor-listener gestart.
- Het aparte systemd-servicevoorbeeld slaagt voor `systemd-analyze verify`;
  geen unit of serviceaccount geïnstalleerd en geen capability toegekend.

**Bewijsgrens:** de upstream was een eenvoudige disposable fixture, niet de
Home Monitor-applicatie of live database. Dit bewijst dus geen appcookies,
CSRF/login/rollen, echte LAN-proxy-peer, doelclienttrust of apparaatregistratie.
Ook een groene headless Chromium-check vervangt geen desktop-/mobielacceptatie.

De positieve proef is opt-in reproduceerbaar met
[`tools/private-https-probe/run.py`](../tools/private-https-probe/run.py).
Vereist Linux, Python 3, Java 21, Nginx, OpenSSL, NSS `certutil`, curl en de bij
de Maven-classpath passende geïnstalleerde Playwright Chromium-browser.
Installeer/vervang geen hostpackages automatisch; bevestig die voorbereiding zelf.

```sh
mvn -B -ntp dependency:build-classpath -Dmdep.outputFile=/tmp/opencode/114-probe-classpath.txt
mvn -B exec:java -Dexec.args="install chromium"
python3 tools/private-https-probe/run.py --classpath /tmp/opencode/114-probe-classpath.txt
```

De proef maakt een unieke private directory onder `/tmp/opencode`, start alleen
loopback-fixtures en bewaart na cleanup uitsluitend niet-geheime configuratie/
testlogs en resultaatmetadata. Ze vraagt geen live credentials, implementeert
geen WebAuthn-ceremony en is **geen** productie-CA-/trustinstallatiescript.

## Goedgekeurde keuze en resterende handelingen

De eigenaar heeft het werk gestart voor een eigen Nginx-instantie op
**192.168.1.92:8443** en een **eigen Home Monitor-leaf/key onder de bestaande CA**.
Bij-Houden op 443 blijft operationeel en ongewijzigd. DNS op deze host staat al
goed; geen nieuwe CA of DNS-mutatie nodig.

De bestaande CA-key is versleuteld. Uitgifte moet interactief door de eigenaar/
CA-beheerder gebeuren: geef de CA-passphrase alleen aan OpenSSL's verborgen
terminalprompt, nooit in chat, shellargumenten, een envfile of logs.
De helper [`tools/private-https/issue-leaf.sh`](../tools/private-https/issue-leaf.sh)
controleert de gekozen publieke CA-fingerprint en maakt uitsluitend een eigen
private kandidaatdirectory onder `/etc/home-monitor-https`.
Hij wijzigt geen Bij-Houden-bestand, gedeelde CA-serial, service of truststore.

Voor een toekomstige nieuwe kandidaat/vernieuwing, na review op de Pi:

```sh
sudo bash tools/private-https/issue-leaf.sh --check
sudo bash tools/private-https/issue-leaf.sh
```

De eerste opdracht is read-only. De tweede vereist een interactieve terminal,
genereert een **nieuwe** Home Monitor-key/CSR en laat de bestaande CA de leaf
voor 90 dagen ondertekenen. Hij overschrijft geen actieve certificaten en start/
herlaadt geen services. De kandidaatdirectory blijft root-only; geef pas bij de
latere service-inrichting de Home Monitor-dienst toegang tot **zijn eigen** key.
De CA en Bij-Houden-key blijven root-only op hun bestaande paden.

Daarna volgen gecontroleerde installatie/activering van alleen
`home-monitor-https.service`, bevestiging van de echte upstreampeer en de
Secure-cookie-/app-herstartovergang via de bestaande releaseprocedure.
Voor de app-herstart worden onderhoudsmoment en gevolgen voor browsersessies
eerst concreet afgestemd; directe API/SENSOR/MQTT blijft behouden.
Leg ook de te accepteren desktop-/mobiele OS/browsercombinaties vast. Reeds
bestaande CA-trust niet vervangen en ontbrekende trust niet stil installeren.

De huidige kandidaat is inmiddels door de eigenaar ondertekend en afzonderlijk
geïnstalleerd; de onderstaande live-activering is afgerond. #114 blijft open
totdat ook echte desktop-/mobielacceptatie is aangetoond.

### Verificatie van de 8443-keuze

Op 24 december 2026 zijn de aangepaste Nginx-voorbeelden opnieuw door de
geïsoleerde positieve curl-/Chromium-proef gehaald: geslaagd, inclusief
vertrouwde keten, secure context en canonieke poortheader. De capabilityvrije
voorbeeldunit slaagt voor `systemd-analyze verify`.
`bash -n` op de uitgiftehelper en diens **read-only** `--check` op de echte CA
slaagden bij de voorbereiding. De eigenaar heeft daarna de interactieve
ondertekening uitgevoerd; het resultaat is bij live-activering opnieuw
gecontroleerd.

Beide Bij-Houden-diensten blijven actief. De bestaande beschermde bootguard
meldt `allow_start: true`, `mode: normal`, `services_changed: false`: geen
bijbehorende code-/configidentiteit gewijzigd en geen serviceactie uitgevoerd.

## Live-activering en overdracht

De eigenaar gaf expliciet toestemming voor **nu activeren**, inclusief korte
Home Monitor-herstart en opnieuw inloggen voor browsersessies. Alleen Home
Monitor is omgeschakeld; Bij-Houden, DNS en bestaande clienttruststores zijn niet
gewijzigd.

| Onderdeel | Gecontroleerd bij activering op 24 december 2026 |
| --- | --- |
| Browser | **https://pai01.home:8443/login** |
| Proxy | `home-monitor-https.service`, active en enabled voor opstarten |
| Listener/account | Alleen `192.168.1.92:8443`, `home-monitor-https`, geen capabilities |
| Applicatie | `home-monitor-dev`, dezelfde image `localhost/home-monitor:ui104window-7463489654ad` |
| Runtimewijziging | Alleen `SPRING_APPLICATION_JSON` met de 12 server/proxy/cookie-instellingen uit de overlay |
| Bestaande routes | HTTP/Basic op 8180 en MQTT op 1883 behouden; Bij-Houden/443 blijft apart actief |
| Certificaat | Eigen Home Monitor-leaf/key onder de ongewijzigde bestaande Bij-Houden-CA |
| Leafgeldigheid | 24 december 2026 10:40:03 UTC t/m **24 maart 2027 10:40:03 UTC** |
| Publieke leaf SHA-256 | `78:AA:D1:08:17:16:1C:50:09:1B:64:E6:0D:B7:9A:2B:EF:7B:2D:DE:8F:0D:22:A1:B5:43:59:B9:8C:67:84:AF` |

Op **26 december 2026** is uitsluitend de Home Monitor-applicatie vernieuwd naar
`localhost/home-monitor:passkey115-6b9e962103cc`, met schema V12. Alle twaalf
runtime-instellingen hieronder, de proxy, leaf/key, Bij-Houden en de bestaande
HTTP/MQTT-contracten zijn behouden; passkeyregistratie en -login blijven uit.
Zie het [afzonderlijke deploymentbewijs](passkey-login.md#afzonderlijk-goedgekeurde-lokale-deployment).
De tabel hierboven beschrijft de oorspronkelijke #114-activering, niet het
inmiddels vervangen applicatie-image.

De runtime-JSON is gekozen om de bestaande secret-/configtree-import en alle
mounts/overige environmentwaarden ongewijzigd te laten. De YAML blijft het
reviewbare bronvoorbeeld; er is geen extra YAML-mount nodig. **Behoud deze
runtime-instellingen bij een volgende containervervanging**, naast de bestaande
secrets/configuratie. Alleen een nieuw envvoorbeeld laden kan de HTTPS-inrichting
anders ongedaan maken.

Uitgevoerde controles:

- CA-keten, SAN/hostname, sleutelmatch en geldigheid opnieuw gecontroleerd.
  Eigen TLS-directory/leaf/key zijn alleen toegankelijk voor root en de eigen
  proxygroep. De bestaande CA-/Bij-Houden-privésleutels zijn niet gekopieerd of
  aangepast; ook Bij-Houden-config/units zijn niet gewijzigd.
- Databasebackup versleuteld gemaakt, geïsoleerd teruggezet en exact vergeleken.
  Graceful drain bevestigd; **135716 bestaande meetrijen** en alle identiteit-/
  schema-/checkpointgegevens behouden. Flyway blijft **11**.
- Vijf nieuwe normale sensormetingen na omschakeling bevestigd; dezelfde
  applicatie-JAR, image, bestaande environment, mounts en netwerkbinding behouden.
- Echte HTTPS-browserlogin met bestaand ADMIN-account: vertrouwde TLS en secure
  context, Secure/HttpOnly/SameSite=Lax/root host-only cookie, sessie-ID-vernieuwing,
  canonieke/legacy login, GET-schermen en POST-logout geslaagd.
- Normale Basic-GETs slagen zowel op bestaande HTTP als nieuwe HTTPS;
  browsercookies geven geen Basic-API-toegang. Geen account-/rolmutatie gedaan.
- Beide Bij-Houden-diensten blijven actief; de bestaande beschermde bootguard
  bevestigt een coherente code/configidentiteit zonder servicewijziging.
- Tijdelijke restorecontainer en private browser-NSS-trust zijn opgeruimd.
  De vorige Home Monitor-container en de versleutelde backup zijn behouden.

De eigen proxy gebruikt als bestandsrechten root/eigen proxygroep. Een tijdens
de installatie aangetroffen te strakke TLS-directorymode is vóór activering
gecorrigeerd; syntax-/readabilitycontrole onder het echte serviceaccount slaagt.
Geen rechten aan Bij-Houden-PKI verruimd.

De controlebrowser vertrouwde de **publieke bestaande CA uitsluitend in een
nieuw tijdelijk NSS-profiel**; geen TLS-bypass of globale clienttrustinstallatie.
De aanwezige operator is ADMIN-only: dashboardtoegang blijft 403, zonder
USER-rechten toe te voegen. Echte USER-/desktop-/mobielacceptatie moet de
eigenaar nog uitvoeren. Geen reboottest uitgevoerd; enabled-status is geen
bewijs van de volledige opstartvolgorde na reboot.

### Dagelijks beheer en resterende acceptatie

- Open de nieuwe URL op de bedoelde desktop én telefoon. Vereis TLS zonder
  waarschuwing en normale login met bestaande rollen. Voor dashboardcontrole
  is een bestaand USER-account nodig; ADMIN alleen krijgt geen USER-toegang.
- Als Bij-Houden op dat apparaat al dezelfde CA vertrouwt, is normaal geen
  nieuwe CA-installatie nodig. Bij een waarschuwing stoppen en oorzaak bepalen,
  niet doorklikken of validatie uitschakelen.
- Plan leafvernieuwing **uiterlijk 22 februari 2027** (30 dagen voor verloop).
  Deze uitrol heeft geen automatische vernieuwing/timer ingericht. De CA-
  passphrase blijft uitsluitend voor de interactieve uitgifte nodig.
- Alleen deze proxy beheren met `home-monitor-https.service`; geen
  Bij-Houden-/algemene Nginx-reload voor Home Monitor.
- Het private, duurzame deploymentrecord staat onder
  `~/.local/state/home-monitor/backups/deployment-https114-20261224T104714Z.json`.
  Het bevat backup-/rollbackgegevens; publiceer geen private env/configsnapshots.
  De vorige container heet `home-monitor-dev-before-https114-20261224t104714z`.
  Een rollback stopt alleen de nieuwe proxy en herstelt de oude Home
  Monitor-container/runtime; geen databaseschemadowngrade of Bij-Houden-wijziging.

## Browser-entry en CSRF-correctie

Bij menselijke Chrome/Edge-controle bleek dat het hoofdadres `/` een
HTTP-Basic-pop-up veroorzaakte, terwijl `/login` de bedoelde formulierlogin is.
De hoofdpagina en automatische `/favicon.ico`-aanvragen vielen onbedoeld door
naar de stateless Basic-securitychain. Met door de browser onthouden Basic-
inloggegevens interfereerde het favicon-verzoek met de browsersessie/CSRF-state:
de daaropvolgende gewone formulierlogin kon de gemelde CSRF-403 geven.

Het probleem is met normale, geautoriseerde browserflows gereproduceerd.
Diagnostiek bewaarde alleen methoden/paden/statussen en lokale sessielabels;
geen wachtwoorden, Authorization/Cookie/CSRF-waarden of requestbodies gelogd.

De beperkte correctie in het Nginx-voorbeeld:

- exact `/` geeft een redirect naar `/login`, met behoud van HTTPS/8443;
- exact `/favicon.ico` geeft lokaal 204, zonder Basic-challenge of backendrequest;
- overige routes blijven dezelfde proxyconfiguratie gebruiken, waaronder de
  bestaande Basic-API. CSRF, accountrollen en applicatiecode veranderen niet.

Verificatie vóór live toepassing:

- De geïsoleerde proxyproef controleert expliciet root-redirect en favicon-204,
  naast normale TLS-/secure-context-/proxychecks.
- Een tijdelijke loopback-TLS-proxy met deze correctie is ook tegen de **echte**
  Home Monitor-backend getest: eerst een normale geautoriseerde Basic-API-read,
  daarna tweemaal formulierlogin, navigatie naar HTTP-/MQTT-accountoverzichten
  en logout. Geen CSRF-403 of sessieverlies. Geen account-/rolmutatie uitgevoerd.
- Toepassing op productie vereist
  een gecontroleerde configuratiebackup, vergelijking met de bekende
  live hash, syntaxcontrole als serviceaccount en reload van uitsluitend
  `home-monitor-https.service`. Geen app- of Bij-Houden-herstart nodig.

Omdat sudo-authenticatie niet beschikbaar was voor de agent, is de beperkte,
hash-gepinde operatorhelper aan de eigenaar aangeboden. Bij onbekende live
configuratiewijzigingen stopt hij; bij een reloadfout herstelt hij de vorige
configuratie. De eigenaar bevestigt vervolgens dat het hoofdadres direct naar
de loginpagina leidt en dat login en alle navigatie werken. Daarmee is de
gemelde browser-entry-/CSRF-storing voor deze client opgelost.

De eerdere clientopgave was Chrome/Edge op desktop. De eigenaar bevestigt
vervolgens ook een mobiele test. Functionele desktop- en mobiele praktijkcontrole
zijn daarmee bevestigd; exacte OS-/browsercombinaties zijn niet opgegeven.
Dit is geen passkeyacceptatie.
