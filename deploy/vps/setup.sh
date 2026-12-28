#!/usr/bin/env bash
# One-time setup of Ershein on a fresh Ubuntu/Debian VPS (e.g. Contabo), with a free DuckDNS domain and HTTPS.
#
#   curl -fsSL https://raw.githubusercontent.com/omarahmedgooda-arch/Ershein-Banking-Transaction-System-and-Money-Coach/main/deploy/vps/setup.sh | sudo bash -s ershein
#
# "ershein" = your DuckDNS subdomain (ershein.duckdns.org). Safe to run again: it keeps the data, the secrets and the token.
set -euo pipefail

SUB="${1:-ershein}"
DOMAIN="${SUB}.duckdns.org"
BASE=/opt/ershein
REPO=https://github.com/omarahmedgooda-arch/Ershein-Banking-Transaction-System-and-Money-Coach.git
TTY=/dev/tty

say()  { printf '\n\033[1;36m==> %s\033[0m\n' "$*"; }
fail() { printf '\n\033[1;31m!! %s\033[0m\n' "$*"; exit 1; }

[ "$(id -u)" -eq 0 ] || fail "Run it as root (sudo)."
command -v apt-get >/dev/null || fail "This script is for Ubuntu or Debian."

say "1/8 Packages"
export DEBIAN_FRONTEND=noninteractive
apt-get update -qq
apt-get install -y -qq git curl ca-certificates nano sqlite3 cron >/dev/null
if ! command -v docker >/dev/null; then
  curl -fsSL https://get.docker.com | sh >/dev/null
fi
systemctl enable --now docker cron >/dev/null 2>&1 || true

say "2/8 Code"
mkdir -p "$BASE"/{data,backups,caddy-data,caddy-config}
if [ -d "$BASE/app/.git" ]; then
  git -C "$BASE/app" fetch -q origin main && git -C "$BASE/app" reset -q --hard origin/main
else
  git clone -q "$REPO" "$BASE/app"
fi
echo "DOMAIN=$DOMAIN" > "$BASE/domain.env"

say "3/8 DuckDNS ($DOMAIN)"
if [ ! -s "$BASE/duckdns.env" ]; then
  printf 'Paste your DuckDNS token (from duckdns.org, top of the page) and press Enter: ' > $TTY
  read -r -s TOKEN < $TTY; echo > $TTY
  [ -n "$TOKEN" ] || fail "No token given."
  printf 'SUB=%s\nTOKEN=%s\n' "$SUB" "$TOKEN" > "$BASE/duckdns.env"
  chmod 600 "$BASE/duckdns.env"
fi
cat > "$BASE/duckdns.sh" <<'EOS'
#!/usr/bin/env bash
. /opt/ershein/duckdns.env
curl -fsS "https://www.duckdns.org/update?domains=${SUB}&token=${TOKEN}&ip=" -o /opt/ershein/duckdns.last
EOS
chmod 700 "$BASE/duckdns.sh"
"$BASE/duckdns.sh"
[ "$(cat "$BASE/duckdns.last")" = "OK" ] || fail "DuckDNS refused the update. Check the subdomain and the token, then delete $BASE/duckdns.env and run again."

say "4/8 Secrets"
if [ ! -s "$BASE/.env" ]; then
  sed "s#https://YOUR-SUBDOMAIN.duckdns.org#https://$DOMAIN#" "$BASE/app/deploy/vps/env.example" > "$BASE/.env"
  chmod 600 "$BASE/.env"
  printf '\nThe secrets file opens now. Paste the values from Railway > Variables,\nthen save with Ctrl+O, Enter, and close with Ctrl+X.\nPress Enter to open it... ' > $TTY
  read -r _ < $TTY
  nano "$BASE/.env" < $TTY > $TTY
fi

say "5/8 Locking the server down"
apt-get install -y -qq ufw fail2ban unattended-upgrades >/dev/null
# Firewall: only SSH, HTTP and HTTPS reach the server. The app port is never published.
ufw default deny incoming >/dev/null
ufw default allow outgoing >/dev/null
ufw allow 22/tcp >/dev/null; ufw allow 80/tcp >/dev/null; ufw allow 443/tcp >/dev/null
ufw --force enable >/dev/null
# Ban IPs that keep guessing SSH passwords.
cat > /etc/fail2ban/jail.d/ershein.local <<'EOS'
[sshd]
enabled = true
maxretry = 5
findtime = 10m
bantime = 1h
EOS
systemctl enable --now fail2ban >/dev/null 2>&1; systemctl restart fail2ban
# Security updates install themselves.
echo 'APT::Periodic::Update-Package-Lists "1";
APT::Periodic::Unattended-Upgrade "1";' > /etc/apt/apt.conf.d/20auto-upgrades
# SSH: passwords off only when a key is already set up, so nobody gets locked out.
if [ -s /root/.ssh/authorized_keys ] || ls /home/*/.ssh/authorized_keys >/dev/null 2>&1; then
  cat > /etc/ssh/sshd_config.d/10-ershein.conf <<'EOS'
PasswordAuthentication no
KbdInteractiveAuthentication no
PermitRootLogin prohibit-password
MaxAuthTries 4
EOS
  systemctl reload ssh 2>/dev/null || systemctl reload sshd 2>/dev/null || true
  echo "SSH: key login only."
else
  echo "SSH: still allows passwords (no SSH key found). Add a key, then run this script again to switch passwords off."
fi
chmod 700 "$BASE"

say "6/8 Waiting for $DOMAIN to point to this server"
MYIP=$(curl -fsS -4 https://api.ipify.org || true)
for i in $(seq 1 24); do
  DNSIP=$(getent ahostsv4 "$DOMAIN" | awk 'NR==1{print $1}')
  [ -n "$MYIP" ] && [ "$DNSIP" = "$MYIP" ] && break
  sleep 5
done
echo "server $MYIP, $DOMAIN -> ${DNSIP:-nothing yet}"

say "7/8 Starting Ershein"
grep -Ev '^[[:space:]]*(#|$)|^[A-Z_]+=[[:space:]]*$' /opt/ershein/.env > /opt/ershein/.env.run; chmod 600 /opt/ershein/.env.run
cd "$BASE/app/deploy/vps"
docker compose up -d --build

say "8/8 Auto-update, DuckDNS refresh and daily backup"
cat > "$BASE/update.sh" <<'EOS'
#!/usr/bin/env bash
# Deploys every new commit on main (checked every 5 minutes).
cd /opt/ershein/app || exit 1
git fetch -q origin main || exit 0
[ "$(git rev-parse HEAD)" = "$(git rev-parse origin/main)" ] && exit 0
git reset -q --hard origin/main
grep -Ev '^[[:space:]]*(#|$)|^[A-Z_]+=[[:space:]]*$' /opt/ershein/.env > /opt/ershein/.env.run; chmod 600 /opt/ershein/.env.run
cd deploy/vps && docker compose up -d --build >> /opt/ershein/update.log 2>&1
echo "$(date -Is) deployed $(git rev-parse --short HEAD)" >> /opt/ershein/update.log
EOS
cat > "$BASE/backup.sh" <<'EOS'
#!/usr/bin/env bash
# Daily copy of the database; keeps the last 14 days.
[ -f /opt/ershein/data/ershein.db ] || exit 0
sqlite3 /opt/ershein/data/ershein.db ".backup '/opt/ershein/backups/ershein-$(date +%F).db'"
find /opt/ershein/backups -name 'ershein-*.db' -mtime +14 -delete
EOS
cat > "$BASE/restart.sh" <<'EOS'
#!/usr/bin/env bash
# Run after editing /opt/ershein/.env so the app picks up the new values.
grep -Ev '^[[:space:]]*(#|$)|^[A-Z_]+=[[:space:]]*$' /opt/ershein/.env > /opt/ershein/.env.run; chmod 600 /opt/ershein/.env.run
cd /opt/ershein/app/deploy/vps && docker compose up -d --force-recreate app
EOS
chmod 700 "$BASE/update.sh" "$BASE/backup.sh" "$BASE/restart.sh"
( crontab -l 2>/dev/null | grep -v '/opt/ershein/' ; \
  echo "*/5 * * * * /opt/ershein/update.sh >/dev/null 2>&1"; \
  echo "*/10 * * * * /opt/ershein/duckdns.sh >/dev/null 2>&1"; \
  echo "30 3 * * * /opt/ershein/backup.sh >/dev/null 2>&1" ) | crontab -

printf '\nChecking https://%s/api/health ' "$DOMAIN"
for i in $(seq 1 36); do
  if curl -fsS "https://$DOMAIN/api/health" 2>/dev/null | grep -q '"ok"'; then
    printf '\n\n\033[1;32mErshein is live: https://%s\033[0m\n' "$DOMAIN"; exit 0
  fi
  printf '.'; sleep 5
done
printf '\n\nThe app started but HTTPS is not answering yet. Check:\n  docker logs ershein-caddy --tail 30\n  docker logs ershein-app --tail 30\n'
