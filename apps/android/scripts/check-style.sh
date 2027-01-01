#!/usr/bin/env bash
# The style guard (PLAN §3): no colour, font family or radius defined in app code outside
# ui/theme, and the light palette in Tokens.kt matches the web app's src/app/globals.css.
# Run from anywhere.
set -euo pipefail
here=$(cd "$(dirname "$0")/.." && pwd)
repo=$(cd "$here/../.." && pwd)
bad=$(grep -rnE 'Color\(0x|Color\.(Red|Blue|Green|Black|White|Gray|Yellow|Cyan|Magenta)\b|"#[0-9A-Fa-f]{6}"|FontFamily\(|RoundedCornerShape\([1-9]|CircleShape|shadow\(|Brush\.(linear|radial|sweep)Gradient' \
  "$here/app/src" --include='*.kt' | grep -v "/ui/theme/" || true)
if [ -n "$bad" ]; then
  echo "Colour/font/radius defined outside ui/theme:"; echo "$bad"; exit 1
fi
css="$repo/src/app/globals.css"
if [ -f "$css" ]; then
  light=$(sed -n '/val Light = Palette(/,/^    )/p' "$here/app/src/main/java/dev/nullsect0r/logbook/ui/theme/Tokens.kt")
  for name in paper raised ink muted rule signal signalBright business personal gas service info; do
    var=$(case $name in raised) echo paper-raised;; muted) echo ink-muted;; signalBright) echo signal-bright;;
      business|personal|gas|service|info) echo "cat-$name";; *) echo "$name";; esac)
    web=$(grep -oE -- "--$var: *#[0-9a-fA-F]{6}" "$css" | head -1 | grep -oE '[0-9a-fA-F]{6}$' | tr a-f A-F)
    app=$(echo "$light" | grep -oE "\b$name = Color\(0xFF[0-9A-Fa-f]{6}\)" | grep -oE '[0-9A-Fa-f]{6}\)$' | tr -d ')' | tr a-f A-F)
    if [ -z "$web" ] || [ "$web" != "$app" ]; then echo "Tokens.kt $name=#$app but globals.css --$var=#$web"; exit 1; fi
  done
fi
echo "style guard: ok"
