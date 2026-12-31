# Herbruikbare uitrol naar home-monitor-dev

Entrypoint: `tools/dev-deploy/deploy-home-monitor-dev.sh` (Bash, met een Python
stdlib-helper voor veilige JSON-/configuratieverwerking). Het script commit,
pusht of merget niets en doet geen Remeha-login of enable/disable-actie.
Het uitvoeren onderbreekt alle actieve Home Monitor-browsersessies.

## Gebruik

Voer uit als de bestaande **rootless Podman-eigenaar**, niet met sudo.
De huidige `home-monitor-dev` moet gezond draaien. Benodigd: Bash, Python 3,
flock, Podman, Maven, Java, Node/npm, MariaDB-client/dump, GPG, curl, git,
systemd-user en cgroup v2 met gedelegeerde CPU-/geheugencontrollers;
ook de bestaande Maven/browser-/container-testprerequisites blijven gelden.

Gebruik de vertrouwde **publieke** CA en de bestaande sterke **databasebackup-
passphrasefile** (één regel van minstens 32 bytes, eigenaar huidige gebruiker,
rechten 0600). De Remeha-keyring is geen backuppassphrase. Maak of vervang
sleutels niet impliciet tijdens een uitrol.

```sh
# Alleen controles; geen build, containerwijzigingen of downtime.
tools/dev-deploy/deploy-home-monitor-dev.sh --check \
  --ca-file /pad/naar/publieke-ca.pem \
  --backup-key-file /pad/naar/bestaande-backuppassphrase

# Volledige build en uitrol, ook mogelijk met nog ongecommitte wijzigingen.
tools/dev-deploy/deploy-home-monitor-dev.sh --deploy \
  --ca-file /pad/naar/publieke-ca.pem \
  --backup-key-file /pad/naar/bestaande-backuppassphrase
```

De huidige private origin blijft `https://pai01.home:8443`, via
`192.168.1.92`; nooit TLS-verificatie uitschakelen. Vertrouw de CA vooraf via
het [HTTPS-runbook](private-https.md), niet op basis van een willekeurige PEM.
Er wordt geen globale trust geïnstalleerd of private TLS-sleutel gelezen.

## Volgorde en herstel

1. Neem een exclusieve uitrollock. Bewaar onder
   `${XDG_STATE_HOME:-$HOME/.local/state}/home-monitor/dev-deploy/<UTC-tijdstempel>/`
   de originele containerinspectie en vorige JAR. Dit begint de containerbackup;
   de bestaande app blijft tijdens het bouwen online.
2. Voer een **nieuwe volledige `mvn clean verify`** uit, zonder testskip,
   testselectie of doorgegeven Maven-argumenten. Dit gebeurt in een tijdelijke,
   hashgecontroleerde bronkopie, niet in de gedeelde `target` van de checkout.
   Zo kan een Eclipse-autobuild geen Maven-classfiles wissen/vervangen.
   Een buildfout stopt vóór downtime. De bronhashes moeten tijdens de build
   gelijk blijven, inclusief nieuwe/ongetrackte bronbestanden. Niet tegelijkertijd
   bronnen editen. IDE-instellingen en bestaande buildoutput worden niet gekopieerd.
3. Bouw met de geverifieerde JAR een lokaal image op de **bestaande immutable
   runtime-image-ID**, zonder pull/netwerk tijdens imagebouw. De bestaande
   numerieke gebruiker blijft behouden. Geen tweede Maven-build in Docker.
4. Maak een **gestopte** kandidaat met de oorspronkelijke expliciete
   creatieopties en een exacte environmentkopie. Vergelijk gebruiker,
   usernamespace/ID-mapping, hostnetwerk, mounts, command, limieten en policies.
   Mounts worden op unieke absolute bestemming vergeleken: de arrayvolgorde
   in inspectie-uitvoer kan verschillen. Alle velden per mount, inclusief
   bron, read-only-status, opties en propagation, moeten exact overeenkomen.
   Gebruik niet blind `podman container clone`: eerdere praktijkproeven lieten
   daarbij afwijkende image-user/netwerkdefaults zien.
5. Weiger omschakeling zolang een Remeha-validatielease actief is. Stop daarna
   graceful en bevestig `drained=true pending=0`. Maak een verse versleutelde
   databasebackup en controleer decryptie/integriteit, zonder plaintextbestand.
   Bewaar fingerprints van vaste tabellen en reeds bestaande meetrijen.
6. Hernoem de oude container naar `home-monitor-dev-before-<UTC-tijdstempel>`,
   hernoem/start de kandidaat als `home-monitor-dev`. De oude container wordt
   **niet verwijderd**, ook niet na succes.
7. Controleer vertrouwde HTTPS-`/login`, geïnstalleerde JAR-checksum, vaste
   tabellen (ook Remeha/passkeyinstellingen) en bestaande meetrijen. Normale
   nieuwe meet-/weerdata mogen binnenkomen. Log in de browser zelf opnieuw in
   en test de gewijzigde functionaliteit.

Bij fouten na de stop, SIGINT of SIGTERM probeert het script automatisch de
vorige container terug te hernoemen/starten en HTTPS te controleren. Het
herstelt **alleen de binary/container**, nooit blind de live database. Een
mislukte kandidaat wordt behouden; de uitkomst staat in `deployment.json`.
SIGKILL, stroomuitval en een defecte Podman-host kunnen niet automatisch
worden afgehandeld.

**Schemawijzigingen worden vóór downtime geweigerd:** alle migratiebestanden
in oude en nieuwe JAR moeten byte-identiek zijn, inclusief dezelfde set.
Een uitrol met nieuwe migraties vraagt een afzonderlijk compatibiliteits-,
restore- en rollbackplan; er is bewust geen bypassflag.

## Bewaring en beperkingen

### Resourcebudget voor build en tests

Na een vastgelopen Pi tijdens de eerste volledige build is het zware buildpad
begrensd. Er wordt vóór de build minimaal **4 GiB beschikbaar geheugen** vereist.
Een tijdelijke, unieke **user-slice** omvat Maven, forked test-JVM's, browsers,
packaged testapplicaties én de disposable MariaDB-testcontainers:

- **CPUQuota 150%**: samen maximaal anderhalve CPU-core.
- **MemoryHigh 2304 MiB**, **MemoryMax 3 GiB**, **MemorySwapMax 0**.
- Maximaal **1024 processen/threads**.
- Maven-heap maximaal **384 MiB**, Java-test-/childheap standaard maximaal
  **768 MiB** met twee zichtbare processors; het gezamenlijke cgroupbudget
  blijft de harde grens, ook voor native/browsergeheugen.
- Per disposable database aanvullend **512 MiB** RAM en **0,5 CPU-core**.
  Deze lokale caps gelden ook buiten het uitrolscript; de gezamenlijke slice
  geldt voor een scriptbuild. Na database-start wordt de werkelijke host-cgroup
  gecontroleerd: buiten de opgegeven slice starten de applicatietests niet.

Het script controleert de effectieve kernelbestanden voor CPU/geheugen/swap/
tasks en doet een **kleine, netwerkloze proces-/containerproef**, zonder
stress-/OOM-proef. Bij ontbrekende delegatie of mislukte begrenzing stopt het
script: nooit een onbeperkte fallback. Limieten en piek-/OOM-/CPU-tellers staan
in `deployment.json`. De tijdelijke slice wordt na de build gestopt/verwijderd,
ook bij fouten; dit raakt geen bestaande app- of andere servicecgroups.

Dit is een begrenzing van de build, geen bewezen diagnose van de eerdere
vastloper. De bestaande devcontainer en overige diensten krijgen geen nieuwe
runtime-limieten. Bij limietoverschrijding kan de build falen vóór downtime,
in plaats van de hele host te laten swappen. Externe `_JAVA_OPTIONS`-overrides
worden geweigerd. Geen globale systemd-/swap-/IDE-configuratieaanpassingen.

### Bewaarde bestanden en herstelgrenzen

- De tijdgestempelde originele container, vorige en geverifieerde nieuwe JAR, versleutelde databasebackup,
  checksums, bronhashes/basecommit en beschermde logs blijven behouden.
  Een dirty build wordt als zodanig in het record vastgelegd; geen fictieve commit.
- Containerinspectie en logs kunnen geheimen bevatten: directoryrechten **0700**,
  bestanden **0600**. Deel ze niet ongefilterd. Tijdelijke env-/database-
  credentialkopieën en de imagebouwcontext worden na afloop verwijderd.
- Maven-test-/browsercoveragerapporten blijven in de beschermde map `verification`
  bewaard. De tijdelijke bronkopie wordt opgeruimd; de checkout-`target` wordt
  niet gebruikt voor deze uitrol.
- Buildoutput wordt direct naar `commands.log` gestreamd, zodat een proces- of
  serverherstart niet alle nog lopende buildlogging verloren laat gaan.
- `commands.log` bevat build-/tooloutput; commandargumenten en SQL-resultaatrijen
  worden niet gelogd. Backupdump en decryptie komen nooit als plaintext op schijf.
- De databasebackup is op exitstatus en decryptie gecontroleerd, **niet bij iedere
  code-only uitrol opnieuw op een geïsoleerde database hersteld**. Test periodiek
  het volledige restorepad. Bewaar de recovery-passphrase en externe applicatie-
  keys onafhankelijk; de databasebackup bevat die bestanden niet.
- De containerbackup is een **lokale rollbackvoorziening**, geen portable/off-host
  disaster-recoveryarchief. De bestaande runtime-image en externe mounts moeten
  beschikbaar blijven. Er is geen automatische retentie/prune of oude-backupverwijdering.
- Alleen de huidige private host-networkconfiguratie, UID/GID `1000:1000`,
  `/app/app.jar`, secret-mount en lokale `homemonitor`-database worden ondersteund.
  Afwijkingen geven een fout in plaats van verzonnen defaults.
- De tests gebruiken disposable databases. Externe `TEST_DATABASE_*`-overrides en
  `MAVEN_ARGS` worden geweigerd. De rootless Podman-socket wordt als standaard
  `DOCKER_HOST` gebruikt wanneer die nog niet is ingesteld.

Bij handmatig herstel: raadpleeg het beschermde record, stop de kandidaat als
die nog draait, maak de naam `home-monitor-dev` vrij door hem te hernoemen, en
hernoem/start de vastgelegde vorige container. Verifieer HTTPS voordat je
opnieuw acties uitvoert. Gebruik geen `rm -f`, database-downgrade of ongetoetste
restore als eerste herstelactie.

## Offline scriptcontroles

Deze controles bouwen/deployen niets en gebruiken geen echte credentials:

```sh
bash -n tools/dev-deploy/deploy-home-monitor-dev.sh
python3 -B -m unittest discover -s tools/dev-deploy -p 'test_*.py' -v
tools/dev-deploy/deploy-home-monitor-dev.sh --help
```

De tests bewaken de creatie-/configuratiecontracten, schemaweigeringsregel,
bronhashes en uitrolvolgorde: buildfalen zonder downtime, herstel na startfout/
onderbreking en rollback met immutable container-ID's. Ook bewaken ze dat een
dump- of decryptiefout nooit als een geldige backup wordt gepubliceerd. Ze zijn geen bewijs
van een werkelijk uitgevoerde uitrol of een echte restore.
