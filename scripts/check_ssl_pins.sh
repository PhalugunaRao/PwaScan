#!/usr/bin/env bash
# Verifies the SSL pins shipped in the app still match the live servers, and that the
# pin-set expiration is not close. Run before every release / in CI (fails with exit 1).
# Pins live in: app/src/main/res/xml/network_security_config.xml and com.ekincare.sec.PinGuard.PINS
set -euo pipefail
cd "$(dirname "$0")/.."

NSC=app/src/main/res/xml/network_security_config.xml
HOSTS=(app.ekincare.com app-test.ekincare.com staging.ekincare.com)
WARN_DAYS=90

PINS=$(grep -o '<pin digest="SHA-256">[^<]*' "$NSC" | sed 's/.*>//')
fail=0

for h in "${HOSTS[@]}"; do
  chain=$(echo | openssl s_client -connect "$h:443" -servername "$h" -showcerts 2>/dev/null \
    | awk '/BEGIN CERT/{c=""} {c=c $0 "\n"} /END CERT/{printf "%s\x1e", c}')
  matched=""
  while IFS= read -r -d $'\x1e' cert; do
    spki=$(printf "%b" "$cert" | openssl x509 -pubkey -noout | openssl pkey -pubin -outform der \
      | openssl dgst -sha256 -binary | base64)
    grep -qxF "$spki" <<<"$PINS" && matched="$spki"
  done <<<"$chain"
  if [[ -n $matched ]]; then echo "OK   $h  (matches $matched)"; else echo "FAIL $h  no pinned key in served chain"; fail=1; fi
done

exp=$(grep -o 'expiration="[^"]*"' "$NSC" | head -1 | cut -d'"' -f2)
days=$(( ( $(date -j -f %Y-%m-%d "$exp" +%s 2>/dev/null || date -d "$exp" +%s) - $(date +%s) ) / 86400 ))
if (( days < WARN_DAYS )); then echo "FAIL pin-set expiration $exp is in $days days - bump it"; fail=1; else echo "OK   pin-set expires $exp ($days days)"; fi

exit $fail
