#!/usr/bin/env bash
# Discover FireTV Prometheus Exporter instances via mDNS and emit Prometheus file_sd JSON.
# Usage: ./scripts/discover.sh [output_file]
set -euo pipefail

OUT_FILE="${1:-firetv_targets.json}"
TMP_FILE="$(mktemp)"

targets=()

if command -v avahi-browse >/dev/null 2>&1; then
  while IFS=';' read -r iface proto name type domain host addr port txt; do
    [[ -n "${addr:-}" && -n "${port:-}" ]] || continue
    targets+=("{\"targets\":[\"${addr}:${port}\"],\"labels\":{\"mdns_name\":\"${name}\",\"host\":\"${host}\"}}")
  done < <(avahi-browse -rtkp _firetv-exporter._tcp 2>/dev/null | awk -F';' '$1=="=" && $3=="IPv4" {print $0}')
elif command -v dns-sd >/dev/null 2>&1; then
  echo "Use avahi-browse on Linux or inspect dns-sd -B _firetv-exporter._tcp local. on macOS." >&2
fi

if [[ ${#targets[@]} -eq 0 ]]; then
  echo "[]" > "$TMP_FILE"
else
  printf '[%s]\n' "$(IFS=,; echo "${targets[*]}")" > "$TMP_FILE"
fi

mv "$TMP_FILE" "$OUT_FILE"
