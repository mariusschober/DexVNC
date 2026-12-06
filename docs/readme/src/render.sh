#!/usr/bin/env bash
# Renders the README art (docs/readme/*.png) from the HTML here with headless Chrome at 2x.
# Uses a throwaway Chrome profile, never yours. Usage: docs/readme/src/render.sh
set -euo pipefail
here="$(cd "$(dirname "$0")" && pwd)"
chrome="${CHROME:-/Applications/Google Chrome.app/Contents/MacOS/Google Chrome}"
profile="$(mktemp -d)"
trap 'rm -rf "$profile"' EXIT

render() { # name width height [query]
  "$chrome" --headless=new --user-data-dir="$profile" --no-first-run --disable-gpu --hide-scrollbars \
    --force-device-scale-factor=2 --default-background-color=00000000 --window-size="$2,$3" \
    --screenshot="$here/../$1.png" "file://$here/${1%%-*}.html${4:-}" 2>/dev/null
  echo "docs/readme/$1.png"
}

render hero 1280 640
render steps-dark 1280 380 "?theme=dark"
render steps-light 1280 380 "?theme=light"
