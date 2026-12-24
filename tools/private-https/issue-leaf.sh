#!/usr/bin/env bash
# Interactive operator helper: creates a candidate only, never activates services.
set -euo pipefail
set +x
export PATH=/usr/sbin:/usr/bin:/sbin:/bin
umask 077
ulimit -c 0

readonly CA_DIR=/etc/bijhouden/pki
readonly CA_CERT="$CA_DIR/ca.pem"
readonly CA_KEY="$CA_DIR/ca-key.pem"
readonly BASE=/etc/home-monitor-https
readonly EXPECTED_CA_SHA256=2AFF893CD5CE1F99C7E79C2267CDBDA1F5E476A6C7467C3E5F89982CB44259FA

fail() { printf '%s\n' "$*" >&2; exit 1; }
[[ $# -eq 0 || ( $# -eq 1 && $1 == --check ) ]] ||
    fail "Usage: sudo bash tools/private-https/issue-leaf.sh [--check]"
[[ $EUID -eq 0 ]] || fail "Run as the trusted operator with sudo."

require_directory() {
    local directory=$1 permissions
    [[ -d "$directory" && ! -L "$directory" ]] || fail "Expected a real protected directory: $directory"
    [[ $(stat -c %u "$directory") == 0 ]] || fail "Unexpected directory owner: $directory"
    permissions=$(stat -c %a "$directory")
    (( (8#$permissions & 0022) == 0 )) || fail "Unsafe directory write permissions: $directory"
}

require_directory /etc
require_directory /etc/bijhouden
require_directory "$CA_DIR"
for file in "$CA_CERT" "$CA_KEY"; do
    [[ -f "$file" && ! -L "$file" ]] || fail "Expected a regular protected CA file: $file"
    [[ $(stat -c %u "$file") == 0 && $(stat -c %h "$file") == 1 ]] ||
        fail "Unexpected CA owner/link count: $file"
    permissions=$(stat -c %a "$file")
    (( (8#$permissions & 0022) == 0 )) || fail "Unsafe CA file write permissions: $file"
done
[[ $(stat -c %a "$CA_KEY") == 600 ]] || fail "CA-key permissions differ from the accepted 0600 layout."
fingerprint=$(openssl x509 -in "$CA_CERT" -noout -fingerprint -sha256)
fingerprint=${fingerprint#*=}
fingerprint=${fingerprint//:/}
[[ $fingerprint == "$EXPECTED_CA_SHA256" ]] || fail "CA fingerprint differs; stop for operator review."
openssl x509 -in "$CA_CERT" -checkend 7776000 -noout
[[ $(timedatectl show -p NTPSynchronized --value) == yes ]] || fail "Confirm synchronized host time before issuance."
if [[ -e "$BASE" || -L "$BASE" ]]; then
    require_directory "$BASE"
fi

if [[ ${1:-} == --check ]]; then
    printf '%s\n' "Read-only preflight passed: expected CA, protected paths, remaining validity and synchronized time."
    exit 0
fi
[[ -t 0 && -t 1 ]] || fail "Issuance requires an interactive terminal; never provide the CA passphrase through chat, arguments or environment."
if [[ ! -d "$BASE" ]]; then
    mkdir -m 0750 "$BASE"
fi
candidate=$(mktemp -d "$BASE/.tls-candidate-XXXXXXXX")
trap 'printf "Issuance stopped. Private candidate retained for operator review: %s\n" "$candidate" >&2' ERR

openssl genpkey -algorithm RSA -pkeyopt rsa_keygen_bits:3072 -out "$candidate/pai01.home.key"
openssl req -new -key "$candidate/pai01.home.key" -subj /CN=pai01.home -out "$candidate/pai01.home.csr"
cat > "$candidate/server.ext" <<'EOF'
basicConstraints=critical,CA:FALSE
keyUsage=critical,digitalSignature,keyEncipherment
extendedKeyUsage=serverAuth
subjectAltName=DNS:pai01.home
subjectKeyIdentifier=hash
authorityKeyIdentifier=keyid,issuer
EOF
serial=$(openssl rand -hex 16)
printf '%s\n' "Enter the EXISTING CA passphrase only at OpenSSL's hidden terminal prompt."
# No -CAcreateserial, no copy/export of CA/Bij-Houden keys, no saved passphrase.
openssl x509 -req -in "$candidate/pai01.home.csr" -CA "$CA_CERT" -CAkey "$CA_KEY" \
    -set_serial "0x$serial" -days 90 -sha256 -extfile "$candidate/server.ext" \
    -out "$candidate/pai01.home.fullchain.pem"
openssl verify -CAfile "$CA_CERT" -purpose sslserver -verify_hostname pai01.home \
    "$candidate/pai01.home.fullchain.pem"
openssl x509 -in "$candidate/pai01.home.fullchain.pem" -pubkey -noout > "$candidate/certificate-public.pem"
openssl pkey -in "$candidate/pai01.home.key" -pubout > "$candidate/key-public.pem"
cmp "$candidate/certificate-public.pem" "$candidate/key-public.pem"
openssl x509 -in "$candidate/pai01.home.fullchain.pem" -noout -subject -issuer -dates -ext subjectAltName
printf 'Verified candidate (root-only, not installed): %s\n' "$candidate"
printf '%s\n' "No active certificate, CA serial, service, truststore or Bij-Houden file was changed."
