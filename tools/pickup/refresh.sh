#!/bin/bash
set -euo pipefail
umask 077
cd /var/lib/figura-pickup
source_url=https://download.geofabrik.de/asia/taiwan-latest.osm.pbf
tmp=$(mktemp -d ./tw.XXXXXXXX)
trap 'rm -f "$tmp/tw.osm.pbf" "$tmp/check"; rmdir "$tmp"' EXIT
curl --proto '=https' --proto-redir '=https' -fsSL --retry 2 --max-time 900 --max-filesize 850000000 "$source_url" -o "$tmp/tw.osm.pbf"
curl --proto '=https' --proto-redir '=https' -fsSL --retry 2 --max-time 60 --max-filesize 1024 "$source_url.md5" -o "$tmp/check"
# Geofabrik's sidecar checks for incomplete transfers. Both requests require TLS.
test "$(cut -c1-32 "$tmp/check")" = "$(md5sum "$tmp/tw.osm.pbf" | cut -c1-32)"
/home/swaggy/.local/share/figura-pickup/venv/bin/python /usr/local/lib/figura-pickup/extract.py "$tmp/tw.osm.pbf" catalog.json
