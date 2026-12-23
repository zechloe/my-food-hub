#!/bin/bash
# Turns the SIGNING_KEY secret and the public certificate beside this file into the key that signs the app.
# The certificate is public: it is inside every copy of the app. The secret is the private half and is never stored here.
set -euo pipefail
K=$(printf %s "${KEY:-}" | LC_ALL=C tr -cd 'A-Fa-f0-9')
[ ${#K} -eq 64 ] || { echo "::error::SIGNING_KEY is ${#K} characters long instead of 64"; exit 1; }
D=$(mktemp -d "${RUNNER_TEMP:-/tmp}/key.XXXX")
trap 'rm -f "$D/key.der" "$D/key.pem"' EXIT
printf "$(printf '30310201010420%sa00a06082a8648ce3d030107' "$K" | sed 's/../\\x&/g')" > "$D/key.der"
openssl ec -inform DER -in "$D/key.der" -out "$D/key.pem" 2>/dev/null
P=$(openssl rand -hex 24)
echo "::add-mask::$P"
openssl pkcs12 -export -inkey "$D/key.pem" -in "$(dirname "$0")/certificate.pem" -name myfoodhub -passout "pass:$P" -out "$D/key.p12" \
  || { echo "::error::SIGNING_KEY doesn't match the certificate"; exit 1; }
if [ -n "${GITHUB_ENV:-}" ]; then
  echo "KEYSTORE_FILE=$D/key.p12" >> "$GITHUB_ENV"
  echo "KEYSTORE_PASSWORD=$P" >> "$GITHUB_ENV"
fi
keytool -list -storetype PKCS12 -keystore "$D/key.p12" -storepass "$P" -alias myfoodhub > /dev/null
echo "The key and certificate match"
