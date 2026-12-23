#!/usr/bin/env bash
# Puts a backup back. EVERYTHING on the site now is replaced by it.
#   deploy/restore.sh /somewhere/safe/slotspace-2026-12-24T030000
set -euo pipefail
cd "$(dirname "$0")/.."
from="${1:?Say which backup folder to restore}"
test -s "$from/database.dump" && test -s "$from/files.tar.gz"
if [ "${YES:-}" != "replace" ]; then
  read -r -p "This replaces the whole database and every uploaded file. Type replace to go on: " answer
  [ "$answer" = "replace" ] || { echo "Nothing was changed."; exit 1; }
fi
docker compose stop web app
docker compose exec -T db psql -q -U slotspace -d postgres -c 'DROP DATABASE IF EXISTS slotspace WITH (FORCE)'
docker compose exec -T db createdb -U slotspace --maintenance-db=postgres slotspace
docker compose exec -T db pg_restore -U slotspace -d slotspace --exit-on-error < "$from/database.dump"
docker compose run --rm -T --no-deps --entrypoint bash app -c 'find /data/files -mindepth 1 -delete && tar -C /data/files -xzf -' < "$from/files.tar.gz"
docker compose up -d
echo "Restored $from"
