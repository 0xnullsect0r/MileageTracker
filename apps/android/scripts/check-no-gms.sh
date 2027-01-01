#!/usr/bin/env bash
# The no-GMS guard (from Blindspot): fails if any Google Play Services or Play Core class is in a
# build's dex. Run it on the GitHub flavour only: the Play build uses fused location on purpose.
# Usage: scripts/check-no-gms.sh <apk>...
set -euo pipefail
status=0
for f in "$@"; do
  tmp=$(mktemp -d)
  unzip -q -o "$f" '*.dex' -d "$tmp" 2>/dev/null || true
  hits=$(grep -l -a -E 'Lcom/google/android/(gms|play)/' $(find "$tmp" -name '*.dex') 2>/dev/null || true)
  if [ -n "$hits" ]; then
    echo "FAIL $f contains Google Play Services / Play classes:"
    for d in $hits; do grep -a -o -E 'Lcom/google/android/(gms|play)/[A-Za-z0-9/$_]+' "$d" | sort -u | head -5; done
    status=1
  else
    echo "ok   $f: no com.google.android.gms / com.google.android.play classes"
  fi
  rm -rf "$tmp"
done
exit $status
