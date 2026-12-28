#!/usr/bin/env bash
# Copies everything in Railway's /data volume (database, its -wal/-shm journals, ershein-local.properties)
# into /opt/ershein/data on this server, then restarts the app. Run it on the VPS after setup.sh:
#
#   sudo bash /opt/ershein/app/deploy/vps/migrate-from-railway.sh
#
# You sign in to Railway yourself (it shows a code to approve in the browser). The old data here is kept in a backup.
set -euo pipefail
BASE=/opt/ershein
TTY=/dev/tty
say() { printf '\n\033[1;36m==> %s\033[0m\n' "$*"; }

[ "$(id -u)" -eq 0 ] || { echo "Run it as root (sudo)."; exit 1; }

say "1/5 Railway CLI"
if ! command -v railway >/dev/null; then
  curl -fsSL https://railway.com/install.sh | sh
fi

say "2/5 Sign in (approve the code in your browser)"
railway whoami >/dev/null 2>&1 || railway login --browserless < $TTY > $TTY

say "3/5 Pick the Ershein project and service"
mkdir -p /root/railway-link && cd /root/railway-link
railway link < $TTY > $TTY

say "4/5 Copying /data from Railway"
TMP=$(mktemp -d)
railway ssh "cd /data && tar czf - . | base64 -w0" | tr -d '\r\n ' | base64 -d > "$TMP/data.tgz"
tar tzf "$TMP/data.tgz" | grep -q 'ershein.db' || { echo "No ershein.db in the copy; nothing changed."; exit 1; }

say "5/5 Swapping the data in"
cd "$BASE/app/deploy/vps"
docker compose stop app
[ -n "$(ls -A "$BASE/data" 2>/dev/null)" ] && tar czf "$BASE/backups/before-migration-$(date +%F-%H%M).tgz" -C "$BASE/data" .
find "$BASE/data" -mindepth 1 -delete
tar xzf "$TMP/data.tgz" -C "$BASE/data"
rm -rf "$TMP"
docker compose up -d app
echo
echo "Done. Railway's data is now on this server. Old local data (if any) is in $BASE/backups."
echo "Next: remove TELEGRAM_BOT_TOKEN on Railway (or stop the service there) so the bot answers only from here."
