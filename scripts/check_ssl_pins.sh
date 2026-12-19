#!/usr/bin/env bash
# Verifies the SSL pins shipped in the app still match the live servers, on a per-host basis.
# Run before every release / in CI (fails with exit 1).
# Pins live in: app/src/main/res/xml/network_security_config.xml and com.ekincare.sec.PinGuard.hostPins
set -euo pipefail
cd "$(dirname "$0")/.."

NSC=app/src/main/res/xml/network_security_config.xml
HOSTS=$(sed -n 's/.*<domain includeSubdomains="[^"]*">\([^<]*\)<.*/\1/p' "$NSC")
[[ -n "$HOSTS" ]] || exit 1
if grep -q '<pin-set expiration=' "$NSC"; then echo "FAIL: expiring pins"; exit 1; fi

fail=0
for h in $HOSTS; do
  PINS=$(awk -v name=">$h<" 'index($0,name){found=1} /<\/domain-config>/{found=0} found && /<pin digest=/{print}' "$NSC" | sed 's/.*">//;s/<.*//')
  # Check the leaf + intermediate pins (first two) match the live chain: early warning before a renewal.
  # The app also accepts Amazon roots (backup), so a mismatch here means "refresh pins", not an outage.
  if [[ "$h" != "static.ekincare.com" ]]; then
    PINS=$(head -2 <<<"$PINS")
  fi
  if ! chain=$(echo | openssl s_client -connect "$h:443" -servername "$h" -showcerts 2>/dev/null \
    | awk '/BEGIN CERT/{c=""} {c=c $0 "\n"} /END CERT/{printf "%s%c", c, 30}'); then
    echo "FAIL $h  could not retrieve certificate chain"; fail=1; continue
  fi
  matched=""
  while IFS= read -r -d $'\x1e' cert; do
    spki=$(printf "%b" "$cert" | openssl x509 -pubkey -noout | openssl pkey -pubin -outform der \
      | openssl dgst -sha256 -binary | base64)
    grep -qxF "$spki" <<<"$PINS" && matched="$spki"
  done <<<"$chain"
  if [[ -n $matched ]]; then echo "OK   $h  (matches $matched)"; else echo "FAIL $h  no pinned key in served chain"; fail=1; fi
done

exit $fail
