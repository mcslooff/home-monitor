# Private HTTPS voor pai01.home voorbereiden (#114)

**Status: niet geactiveerd.** Dit runbook en de voorbeelden bereiden stap 02
van #112 voor op basis van het [contract uit #113](passkey-contract.md).
Ze wijzigen geen live resolver, CA, truststore, certificaat, applicatie of
proxyservice. #114 blijft open totdat afzonderlijk goedgekeurde inrichting en
representatieve clientacceptatie zijn vastgelegd. Passkeys zelf blijven uit.

## Vast netwerkcontract

| Onderdeel | Beoogde instelling |
| --- | --- |
| Browserorigin | `https://pai01.home`, HTTPS **443**, applicatiepad `/` |
| RP ID | Exact `pai01.home`; geen `home`, wildcard, IP of alternatieve naam |
| DNS | Bestaande interne resolver: A `pai01.home` → `192.168.1.92`, TTL 300 |
| TLS-terminatie | Eén on-host Nginx-proxy op **192.168.1.92:443**, geen IPv6/public bind |
| Upstream | Bestaande app op `192.168.1.92:8180`, expliciete proxybron eveneens `192.168.1.92` |
| Vertrouwde proxy | Alleen exact `192.168.1.92`, geen brede interne-IP-/CIDR-regel |
| Bestaande clients | Directe LAN-HTTP/Basic/JSON/SENSOR-toegang op **8180** behouden; MQTT **1883** onveranderd |

De read-only inventarisatie hieronder bevestigt adres en applicatiebind.
Voor activering moeten ook de daadwerkelijke proxy-peer, resolverwerking op
doelclients en blijvende beschikbaarheid van 443 worden bevestigd.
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
- Er is op het controlemoment geen TCP-listener op **443**. Dat bewijst geen
  blijvende beschikbaarheid, firewall-/routerbeleid of bevoegdheid voor bind.
- Een bestaande Nginx-defaultsite luistert al op **80** op IPv4/IPv6 en serveert
  `/var/www/html`. Deze service/site wordt **niet vervangen of herladen** voor
  Home Monitor. Er komt een afzonderlijke instantie met eigen PID/config/logs.
- De lookup op deze host bewijst geen DNS-/trustwerking op desktop/mobiel.
  AAAA-/IPv6- en router/firewallbeleid zijn niet hiermee volledig geïnventariseerd.

De bestaande Nginx-port-80-binding is geen nieuw door deze voorbereiding geopend
publiek endpoint. Er is niets aan die binding of site gewijzigd.

Geen `listen 443` zonder adres, `0.0.0.0`, `[::]`, publieke DNS, router-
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
- `home-monitor-https.service.example`: **niet geïnstalleerde** aparte systemd-
  instantie, met een eigen onprivileged serviceaccount en uitsluitend
  `CAP_NET_BIND_SERVICE` voor 443. Geen globale sysctl-verruiming nodig.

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
beperken. Geen CA-private sleutel op deze applicatiehost.

Het servicevoorbeeld gebruikt `RuntimeDirectory`, `StateDirectory` en
`LogsDirectory` voor de eigen schrijfbare paden en draait Nginx op de voorgrond
onder dat account. `ProtectSystem=strict`, `ProtectHome` en `NoNewPrivileges`
laten de overige hostinrichting ongemoeid. Serviceaccount, keyrechten en
capability worden **niet** door een gewone applicatiebuild aangemaakt/toegekend.
Bevestig pakketpad en systemd-ondersteuning vóór installatie.

Na aparte toestemming mag uitsluitend de nieuwe
`home-monitor-https.service` gestart/herladen/gestopt worden. Gebruik nooit een
los `nginx -s reload` zonder expliciete instanceconfig, `systemctl restart nginx`
of een vervanging van `/etc/nginx/nginx.conf`: dat zou de bestaande port-80-
dienst raken. De voorbeeldunit gebruikt overal de expliciete eigen config.

## DNS- en CA-plan vóór enige wijziging

1. Leg vast welke interne resolver en welk beheermechanisme desktop en mobiele
   clients werkelijk gebruiken. Controleer ook VPN, browser-DoH en mobiele
   private-DNS-instellingen. Een DNS-record toevoegen aan een ongebruikte
   resolver bewijst geen clientwerking.
2. Controleer de huidige A/AAAA-antwoorden en het private hostadres. Plan uitsluitend
   het concrete A-record; geen onverwachte AAAA of zoekdomein-/wildcardwijziging.
   Leg de oorspronkelijke resolverinstelling vast voor rollback.
3. Kies een beheerde **interne CA**. De rootprivate sleutel blijft versleuteld
   offline/beperkt beschikbaar; uitgifte kan via een aparte intermediate.
   Gebruik een bestaand CA-proces als dat al beschikbaar is, geen ad-hoc
   zelfondertekend servercertificaat als vervanging voor clienttrust.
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
   Certificaten, sleutels en trustinstallatie worden pas na aparte toestemming
   werkelijk aangemaakt/geïnstalleerd.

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
  niet poortgebonden: geen andere app onder dezelfde hostnaam mee publiceren.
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

**Geen van deze mutatiestappen is door dit document uitgevoerd.**

1. Review/merge van #113 en van deze voorbereiding; bevestig IP/proxy-peer,
   resolver, pakket/servicekeuze, 443-beschikbaarheid en representatieve clients.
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
`window.isSecureContext === true` op **https://pai01.home**. Markeer ontbrekende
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
  een disposable **loopback/high-port**-bind in plaats van LAN/443.
  Geen proxydaemon gestart, CA geïnstalleerd of live certificaat vervangen;
  wegwerpsleutel/-certificaat na de check verwijderd.
  De onprivileged check met de echte 443-bind gaf een permissiefout:
  rechten/beschikbaarheid van de echte private poort zijn dus **niet bewezen**.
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
  CA-trust zijn verwijderd. De live listeners op 80/8180 bleven ongewijzigd;
  er is geen live 443-listener gestart.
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

## Concreet goedkeuringspunt vóór live vervolg

DNS op deze host staat al goed. Eerst nog door de eigenaar te bevestigen:

1. Welke bestaande interne CA moet worden gebruikt, of mag een nieuwe,
   afzonderlijk beheerde interne CA worden voorbereid? Waar wordt de private
   CA-/uitgifteadministratie veilig beheerd?
2. Mag op deze host de **nieuwe** `home-monitor-https.service`, met eigen
   serviceaccount, beperkte keyrechten en `CAP_NET_BIND_SERVICE`, worden ingericht
   op alleen **192.168.1.92:443**, zonder de bestaande Nginx-dienst te wijzigen?
3. Mag de externe Secure-cookie-/proxy-overlay via de bestaande releaseprocedure
   worden geactiveerd, inclusief applicatieherstart en opnieuw inloggen voor
   browsergebruikers? Directe API-/SENSOR-/MQTT-bereikbaarheid blijft behouden.
4. Welke desktop-/mobiele OS-/browsercombinaties moeten voor de daadwerkelijke
   CA-trust en secure-contextacceptatie worden gebruikt? Trustinstallatie op die
   apparaten gebeurt uitsluitend met toestemming van de eigenaar/gebruiker.

Totdat dit is bevestigd wordt de live configuratie niet veranderd en blijft
#114 open.
