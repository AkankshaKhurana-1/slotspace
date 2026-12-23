#!/usr/bin/env bash
# Saves the database and the uploaded files together, and keeps the last 14.
#   deploy/backup.sh /somewhere/safe
# Run it daily from cron, and copy the folder to another machine: a backup on
# the server it protects is lost with that server.
set -euo pipefail
cd "$(dirname "$0")/.."
to="${1:?Say which folder to save to}"
keep="${KEEP:-14}"
stamp="$(date +%Y-%m-%dT%H%M%S)"
work="$to/.unfinished-$stamp"
umask 077
mkdir -p "$work"
trap 'rm -rf "$work"' EXIT
# The database first: a file uploaded in between is then extra, never missing.
docker compose exec -T db pg_dump -U slotspace -d slotspace --format=custom > "$work/database.dump"
docker compose exec -T app tar -C /data/files -cf - . | gzip > "$work/files.tar.gz"
docker compose exec -T db pg_restore --list < "$work/database.dump" > /dev/null
gzip -t "$work/files.tar.gz"
mv "$work" "$to/slotspace-$stamp"
trap - EXIT
find "$to" -maxdepth 1 -type d -name 'slotspace-20*' | sort -r | tail -n +"$((keep + 1))" | xargs -r rm -rf --
echo "Saved $to/slotspace-$stamp"
