#!/usr/bin/env bash
# Starts Ershein again with an empty database, and sets who the team is.
# The old data goes into one last backup, which deletes itself after 14 days like the daily ones.
set -euo pipefail
umask 077
dir=/opt/ershein; uid=10001; old=https://ershein-production.up.railway.app/
log=$dir/fresh.log; : > "$log"
say()  { echo "  $*"; echo "$*" >> "$log"; }
stop() { say "STOPPED: $*"; exit 1; }
[ "$(id -u)" = 0 ] && [ -f $dir/domain ] || stop "Run it as root on the Ershein server"
site="https://$(cat $dir/domain)"

$dir/update.sh || true
sleep 3
for _ in $(seq 20); do curl -fsS -m 10 "$site/api/config" 2>/dev/null | grep -q passwordLogin && break; sleep 3; done
curl -fsS -m 10 "$site/api/config" | grep -q passwordLogin || stop "The new version is not online yet. Merge the pull request, wait 5 minutes, and start again."

echo
echo "  Type the Google e-mails of the admins (you and your team), with a comma between them:"
read -r -p "  > " emails
emails="$(printf %s "$emails" | tr -d '[:space:]' | tr 'A-Z' 'a-z')"
[[ "$emails" =~ ^[a-z0-9._%+-]+@[a-z0-9.-]+\.[a-z]{2,}(,[a-z0-9._%+-]+@[a-z0-9.-]+\.[a-z]{2,})*$ ]] || stop "The e-mails are not written correctly. Nothing was changed."
echo
echo "  Admins:"; printf '%s\n' "$emails" | tr ',' '\n' | sed 's/^/    /'
echo
echo "  EVERY account and ALL its data will be deleted from the site, also the ready-made accounts (exam, qa)."
read -r -p "  Type DELETE to go on: " ok
[ "$ok" = DELETE ] || stop "Nothing was changed."

exec 8>/var/lock/ershein-publish.lock
flock -w 120 8 || stop "Another update is running. Start again in a minute."
$dir/backup.sh || stop "The last backup did not work, so nothing was deleted."
last="$(ls -t $dir/backups/ershein-*.tar.gz | head -1)"
tar tzf "$last" >/dev/null || stop "The last backup can't be read, so nothing was deleted."
say "Last backup: $(basename "$last")"

cp $dir/.env $dir/.env.before
grep -vE '^(ERSHEIN|ERSHAK)_(STAFF_EMAILS|QA_USERS|DEMO_DATA|ADMIN_PASSWORD|TEAM_PASSWORD|DEMO_PIN)=|^MAIL_|^BREVO_' $dir/.env.before > $dir/.env.new || true
{ echo "ERSHEIN_DEMO_DATA=false"; echo "ERSHEIN_STAFF_EMAILS=$emails"; } >> $dir/.env.new
mv $dir/.env.new $dir/.env
docker stop -t 20 ershein-app >/dev/null 2>&1 || true
mv $dir/data $dir/data.old
install -d -m 700 -o $uid -g $uid $dir/data
# The bot can only run in one place: it comes here once the old address only forwards.
if [ "$(curl -s -o /dev/null -m 20 -w '%{http_code}' "$old" || true)" = 301 ] || [ "$(curl -s -o /dev/null -m 20 -w '%{http_code}' "$old" || true)" = 404 ]; then
  touch $dir/telegram-on; say "Telegram bot: ON here"
else
  say "Telegram bot: still off here (the old site is running)"
fi
if ! $dir/start.sh; then
  docker stop ershein-app >/dev/null 2>&1 || true
  rm -rf $dir/data; mv $dir/data.old $dir/data; mv $dir/.env.before $dir/.env; $dir/start.sh || true
  stop "The empty site did not start, so the old data is back."
fi
rm -rf $dir/data.old $dir/.env.before
left="$(cd $dir/data && setpriv --reuid=$uid --regid=$uid --clear-groups python3 -I -c 'import sqlite3,sys; print(sqlite3.connect(sys.argv[1]).execute("SELECT count(*) FROM users").fetchone()[0])' "$(cat $dir/db-name)")"
say "Accounts in the new database: $left"
say "Admins set: $(printf '%s' "$emails" | tr ',' '\n' | grep -c .)"
sleep 32
curl -fsS -m 20 "$site/api/health" | grep -q '"ok"' && say "ONLINE: $site"
say "FINISHED"
