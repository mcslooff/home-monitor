"""Opt-in positive TLS/proxy fixture: loopback only, no live app or global trust changes."""
import argparse
import http.server
import json
import os
from pathlib import Path
import socket
import subprocess
import threading
import tempfile

arguments = argparse.ArgumentParser(description=__doc__)
arguments.add_argument("--classpath", required=True, type=Path)
args = arguments.parse_args()
classpath = args.classpath.resolve().read_text().strip()
os.umask(0o077)
temporary_root = Path("/tmp/opencode")
temporary_root.mkdir(exist_ok=True)
work = Path(tempfile.mkdtemp(prefix="home-monitor-https-probe-", dir=temporary_root))
repository = Path(__file__).resolve().parents[2]
source = repository / "config/private-https"
home = work / "isolated-home"
nss = home / ".pki/nssdb"
nss.mkdir(parents=True, exist_ok=True)
for name in ("run", "log", "client-body", "proxy"):
    (work / name).mkdir(exist_ok=True)
events = []

class Probe(http.server.BaseHTTPRequestHandler):
    def do_GET(self):
        events.append({"host": self.headers.get("Host"), "proto": self.headers.get("X-Forwarded-Proto"),
                       "port": self.headers.get("X-Forwarded-Port"), "peer": self.client_address[0]})
        body = b"private-https-probe"
        self.send_response(200)
        self.send_header("Content-Type", "text/plain")
        self.send_header("Content-Length", str(len(body)))
        self.end_headers()
        self.wfile.write(body)

    def log_message(self, *_):
        pass

def command(args):
    with (work / "commands.log").open("ab") as log:
        subprocess.run(args, check=True, stdout=log, stderr=log)

server = http.server.ThreadingHTTPServer(("127.0.0.1", 0), Probe)
thread = threading.Thread(target=server.serve_forever, daemon=True)
thread.start()
with socket.socket() as reserve:
    reserve.bind(("127.0.0.1", 0))
    tls_port = reserve.getsockname()[1]
started = False
try:
    command(["openssl", "req", "-x509", "-newkey", "rsa:2048", "-nodes", "-days", "1",
             "-subj", "/CN=Home Monitor disposable test CA", "-addext", "basicConstraints=critical,CA:TRUE",
             "-keyout", str(work / "ca.key"), "-out", str(work / "ca.pem")])
    command(["openssl", "req", "-new", "-newkey", "rsa:2048", "-nodes",
             "-subj", "/CN=pai01.home", "-keyout", str(work / "leaf.key"), "-out", str(work / "leaf.csr")])
    (work / "leaf.ext").write_text("subjectAltName=DNS:pai01.home\nbasicConstraints=critical,CA:FALSE\n"
                                  "keyUsage=critical,digitalSignature,keyEncipherment\nextendedKeyUsage=serverAuth\n")
    command(["openssl", "x509", "-req", "-in", str(work / "leaf.csr"), "-CA", str(work / "ca.pem"),
             "-CAkey", str(work / "ca.key"), "-CAcreateserial", "-days", "1", "-extfile", str(work / "leaf.ext"),
             "-out", str(work / "leaf.pem")])
    command(["openssl", "verify", "-CAfile", str(work / "ca.pem"), "-verify_hostname", "pai01.home", str(work / "leaf.pem")])
    command(["certutil", "-N", "-d", "sql:" + str(nss), "--empty-password"])
    command(["certutil", "-A", "-d", "sql:" + str(nss), "-n", "disposable-home-monitor-ca", "-t", "C,,", "-i", str(work / "ca.pem")])
    config = (source / "nginx.conf.example").read_text()
    replacements = {
        "192.168.1.92:8443": "127.0.0.1:" + str(tls_port),
        "/run/home-monitor-https": str(work / "run"),
        "/var/log/home-monitor-https": str(work / "log"),
        "/var/lib/home-monitor-https/client-body": str(work / "client-body"),
        "/var/lib/home-monitor-https/proxy": str(work / "proxy"),
        "/etc/home-monitor-https/tls/pai01.home.fullchain.pem": str(work / "leaf.pem"),
        "/etc/home-monitor-https/tls/pai01.home.key": str(work / "leaf.key"),
        "/etc/home-monitor-https/proxy-headers.conf": str(work / "proxy-headers.conf"),
    }
    for before, after in replacements.items():
        if before not in config:
            raise RuntimeError("Nginx example changed; review fixture mapping before continuing")
        config = config.replace(before, after)
    headers = (source / "proxy-headers.conf.example").read_text()
    headers = headers.replace("192.168.1.92:8180", "127.0.0.1:" + str(server.server_port))
    headers = headers.replace("192.168.1.92", "127.0.0.1").replace("X-Forwarded-Port 8443", "X-Forwarded-Port " + str(tls_port))
    if "192.168.1.92" in config + headers or "/etc/home-monitor-https" in config:
        raise RuntimeError("Fixture must never use live addresses/configuration paths")
    (work / "nginx.conf").write_text(config)
    (work / "proxy-headers.conf").write_text(headers)
    nginx = ["nginx", "-p", str(work) + "/", "-c", str(work / "nginx.conf"), "-e", str(work / "log/error.log")]
    command(nginx + ["-t"])
    command(nginx)
    started = True
    base = "https://pai01.home:" + str(tls_port)
    url = base + "/probe"
    root = subprocess.run(["curl", "--silent", "--show-error", "--noproxy", "*",
                           "--cacert", str(work / "ca.pem"), "--resolve", "pai01.home:" + str(tls_port) + ":127.0.0.1",
                           "--output", "/dev/null", "--write-out", "%{http_code} %{redirect_url}", base + "/"],
                          check=True, capture_output=True, text=True)
    assert root.stdout == "302 " + base + "/login", "Browser root must redirect to the form login, not Basic"
    icon = subprocess.run(["curl", "--silent", "--show-error", "--noproxy", "*",
                           "--cacert", str(work / "ca.pem"), "--resolve", "pai01.home:" + str(tls_port) + ":127.0.0.1",
                           "--output", "/dev/null", "--write-out", "%{http_code}", base + "/favicon.ico"],
                          check=True, capture_output=True, text=True)
    assert icon.stdout == "204", "Browser favicon must not trigger the Basic API"
    print("Browser entry: root redirects to the HTTPS form login; favicon returns local 204 without a Basic challenge.")
    result = subprocess.run(["curl", "--silent", "--show-error", "--fail", "--noproxy", "*",
                             "--cacert", str(work / "ca.pem"), "--resolve", "pai01.home:" + str(tls_port) + ":127.0.0.1",
                             url], check=True, capture_output=True, text=True)
    assert result.stdout == "private-https-probe"
    print("curl: explicit test-CA trust and hostname/chain validation passed.")
    subprocess.run(["java", "-cp", classpath, str(Path(__file__).with_name("BrowserTlsProbe.java")), str(home), url], check=True)
    assert events and all(event == {"host": "pai01.home", "proto": "https", "port": str(tls_port), "peer": "127.0.0.1"} for event in events)
    print("Normal proxy requests: canonical host/proto/port and bound upstream peer confirmed on isolated fixture.")
    (work / "result.json").write_text(json.dumps({"tls_chain": True, "browser_secure_context": True,
                                                "proxy_normal_request": True, "live_client_acceptance": False}, indent=2))
    print("Non-secret fixture evidence:", work)
finally:
    if started:
        command(nginx + ["-s", "quit"])
    server.shutdown()
    server.server_close()
    # Delete only this fixture's credentials/trust database; never touch user/global truststores.
    for name in ("ca.key", "ca.pem", "ca.srl", "leaf.key", "leaf.pem", "leaf.csr"):
        (work / name).unlink(missing_ok=True)
    for path in nss.iterdir():
        if path.is_file():
            path.unlink()
    print("Disposable services stopped and test keys/CA trust removed; live DNS, truststores and app unchanged.")
