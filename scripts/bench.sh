#!/usr/bin/env bash
# Capture DexVNC/Stats samples for a fixed time and print p50/p95 per metric.
#
#   scripts/bench.sh [seconds]     default 30, between 1 and 3600
#
# Clears the device log buffer, waits, then dumps the DexVNC/Stats lines written
# in that window to out/bench-<timestamp>.jsonl (out/ is git-ignored, one stats
# JSON object per line). Prints p50 and p95 of fps, decodeMs, presentMs,
# rttMs, inputUs and latencyMs across the samples. Uses awk and sort only, no Python.
#
# Start the viewer first: scripts/tunnel.sh agent, then scripts/deploy.sh --connect agent.
# Each metric is read as a plain number from the JSON line, with the names of
# docs/ARCHITECTURE.md section 9.
set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "$0")" && pwd)"
# shellcheck source=lib.sh
. "$SCRIPT_DIR/lib.sh"

usage() {
  cat <<'EOF'
usage: scripts/bench.sh [seconds]   (default 30, 1..3600)

Clears the device log buffer, waits, and writes out/bench-<timestamp>.jsonl
with the DexVNC/Stats samples of that window. Then prints p50/p95 per metric.
EOF
}

case "${1:-}" in
  -h|--help) usage; exit 0 ;;
esac

secs="${1:-30}"
case "$secs" in
  ''|*[!0-9]*) die "seconds must be a whole number, got: $secs" ;;
esac
[ "$secs" -ge 1 ] && [ "$secs" -le 3600 ] || die "seconds must be between 1 and 3600"

need_cmd adb awk sort
need_device

REPO="$(repo_root)"
mkdir -p "$REPO/out"
out="$REPO/out/bench-$(date +%Y%m%d-%H%M%S).jsonl"

# summarise FIELD FILE: one line with n, p50, p95, min and max of a numeric JSON field.
# Nearest-rank percentiles over the sorted samples.
summarise() {
  local field="$1" file="$2"
  awk -v f="$field" '
    {
      # Scalars ("rttMs":64.1) or [p50,p95] pairs ("decodeMs":[0.18,0.73]):
      # the first number is used. Negative values mean "no samples".
      pat = "\"" f "\"[ ]*:[ ]*\\[?[ ]*-?[0-9][0-9.eE+-]*"
      if (match($0, pat)) {
        v = substr($0, RSTART, RLENGTH)
        sub(/^.*:[ ]*\[?[ ]*/, "", v)
        if (v + 0 >= 0) print v
      }
    }' "$file" \
  | sort -g \
  | awk -v f="$field" '
    function pct(p,   i) {
      i = int(p * NR)
      if (p * NR > i) i++
      if (i < 1) i = 1
      if (i > NR) i = NR
      return a[i]
    }
    { a[NR] = $1 }
    END {
      if (NR == 0) {
        printf "%-10s n/a (no numeric samples)\n", f
        exit
      }
      printf "%-10s n=%-5d p50=%-10s p95=%-10s min=%-10s max=%s\n", f, NR, pct(0.5), pct(0.95), a[1], a[NR]
    }'
}

# Never clear the device log: other tools may be reading it. Capture from a
# device-side timestamp instead.
start="$(adbx shell "date '+%m-%d %H:%M:%S.000'" | tr -d '\r')"
log "capturing DexVNC/Stats for ${secs}s"
sleep "$secs"
# -d dumps what is buffered and exits, so nothing is cut off mid-line.
adbx logcat -d -v raw -T "$start" 'DexVNC/Stats:V' '*:S' | grep '^{' > "$out" || true

samples="$(awk 'END { print NR + 0 }' "$out")"
[ "$samples" -gt 0 ] || die "no DexVNC/Stats lines in ${secs}s. Is the viewer connected? (empty file: $out)"

printf 'file: %s (%s samples)\n' "$out" "$samples"
for field in fps decodeMs presentMs rttMs inputUs latencyMs; do
  summarise "$field" "$out"
done
