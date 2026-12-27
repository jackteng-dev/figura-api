#!/bin/bash
# Copy ONLY the validated public catalog into the running API's volatile /tmp.
# No secrets, database, container settings, image or release state are accessed.
set -euo pipefail
export PATH=/usr/bin:/bin
cache=/var/lib/figura-pickup/catalog.json
container=sandbox-figura-api-1
target=/tmp/figura-pickup-v1.json
test -f "$cache" || exit 0
id=$(docker inspect --format '{{if .State.Running}}{{.Id}}{{end}}' "$container" 2>/dev/null) || exit 0
[[ "$id" =~ ^[0-9a-f]{64}$ ]] || exit 0
# Read as the unprivileged publisher, never follow a user-controlled path as root.
read_data() { /usr/bin/setpriv --reuid=swaggy --regid=swaggy --clear-groups head -c 10000001 "$cache"; }
hash=$(read_data | sha256sum | cut -d' ' -f1)
active=$(docker exec --user 10001:10001 "$id" /busybox sha256sum "$target" 2>/dev/null || true)
[[ "${active%% *}" != "$hash" ]] || exit 0
read_data | docker exec -i --user 10001:10001 "$id" /busybox sh -ec '
  file=$(/busybox mktemp /tmp/figura-import.XXXXXX)
  trap "/busybox rm -f $file" EXIT
  /busybox cat > "$file"
  test "$(/busybox stat -c %s "$file")" -le 10000000
  test "$(/busybox sha256sum "$file" | /busybox cut -d" " -f1)" = "$1"
  /busybox mv -f "$file" /tmp/figura-pickup-v1.json
' sh "$hash"
echo "Updated Figura pickup snapshot ${hash:0:12}"
