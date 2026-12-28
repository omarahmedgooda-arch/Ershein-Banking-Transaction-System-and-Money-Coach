#!/usr/bin/env bash
# Puts Ershein on its own domain, on a server where another site (UNSEEN) already owns ports 80 and 443.
#
#   bash publish.sh ershein.duckdns.org [another-name.duckdns.org ...]     the first name that points here is used
#
# Ershein runs in a container of its own with no public port. The other sites' files are not changed:
# their web proxy only gets one extra settings file, which is taken out again if it is not valid.
# Safe to run again: the data and the settings already on this server are kept.
set -euo pipefail
umask 077
other=unseen
dir=/opt/ershein
uid=10001
repo=https://github.com/omarahmedgooda-arch/Ershein-Banking-Transaction-System-and-Money-Coach.git
neighbours=(https://unseenscan.duckdns.org/ https://depscope.duckdns.org/)
here="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"

[ "$(id -u)" = 0 ] || { echo "Run it as root"; exit 1; }
mkdir -p "$dir"; chmod 711 "$dir"
log="$dir/publish.log"; : > "$log"
say()  { echo "  $*"; echo "$*" >> "$log"; }
stop() { say "STOPPED: $*"; exit 1; }
trap 'say "STOPPED at line $LINENO"' ERR
find_one() { docker ps -q --filter "label=com.docker.compose.project=$other" --filter "label=com.docker.compose.service=$1" | head -1; }
code() { curl -s -o /dev/null -m 20 -w '%{http_code}' "$1" || true; }

exec 8>/var/lock/ershein-publish.lock
flock -n 8 || stop "Another start is still working. Wait for it to finish."
command -v docker >/dev/null || stop "Docker was not found"
command -v python3 >/dev/null || stop "python3 was not found"
command -v git >/dev/null || { apt-get install -y -qq git >/dev/null 2>&1 || stop "git could not be installed"; }
proxy="$(find_one proxy)"; certbot="$(find_one certbot)"
[ -n "$proxy" ] && [ -n "$certbot" ] || stop "The web proxy of the other site is not running"
net="$(docker inspect -f '{{range $k, $_ := .NetworkSettings.Networks}}{{println $k}}{{end}}' "$proxy" | grep edge | head -1 || true)"
[ -n "$net" ] || stop "The network of the web proxy was not found"
before=(); for u in "${neighbours[@]}"; do before+=("$(code "$u")"); done
say "Other sites before: ${before[*]}"

# --- the domain -----------------------------------------------------------------------------------
ip="$(curl -4 -fsS -m 15 https://api.ipify.org || hostname -I | awk '{print $1}')"
domain=""
for d in "$@"; do
  [[ "$d" =~ ^[a-z0-9-]+(\.[a-z0-9-]+)+$ ]] || stop "The domain is not valid: $d"
  points="$({ getent ahostsv4 "$d" || true; } | awk 'NR==1{print $1}')"
  say "$d -> ${points:-nothing}"
  if [ -z "$domain" ] && [ "$points" = "$ip" ]; then domain="$d"; fi
done
[ -n "$domain" ] || stop "No domain points to $ip yet. Set it on duckdns.org, wait a minute, and start again."
say "Domain: $domain"

# --- the app file, from the main branch -------------------------------------------------------------
say "Getting the app from GitHub"
if [ -d "$dir/app/.git" ]; then
  git -C "$dir/app" fetch -q --depth 1 origin main && git -C "$dir/app" reset -q --hard FETCH_HEAD
else
  git clone -q --depth 1 --branch main "$repo" "$dir/app"
fi
install -d -m 755 "$dir/release"
install -m 644 "$dir/app/release/ershein.jar" "$dir/release/new.jar"
mv -f "$dir/release/new.jar" "$dir/release/ershein.jar"

# --- data and settings, from Railway (first time only) ----------------------------------------------
if [ ! -f "$dir/.moved" ]; then
  say "Copying from Railway"
  rm -rf "$dir/incoming"; mkdir "$dir/incoming"
  docker run --rm -it -v "$here/pull-from-railway.sh:/pull.sh:ro" -v "$dir/incoming:/out" node:22-slim bash /pull.sh \
    || stop "The copy from Railway did not finish. Nothing was changed."
  python3 -I - "$dir" >> "$log" <<'PY' || { tail -3 "$log"; stop "The copy from Railway is not complete. Start again."; }
import json, os, pathlib, re, sqlite3, sys
base = pathlib.Path(sys.argv[1]); inc = base / "incoming"
v = json.loads((inc / "variables.json").read_text())
url = v.get("ERSHEIN_DB") or v.get("ERSHAK_DB") or "jdbc:sqlite:/data/ershein.db"
name = url.rsplit("/", 1)[-1].split("?")[0]
name = "ershein" + name[6:] if name.startswith("ershak") else name
if not re.fullmatch(r"[\w.-]+\.db", name):
    sys.exit("Unexpected database address on Railway")
names = [name, name.replace("ershein", "ershak", 1)]
found = [p for n in names for p in sorted((inc / "data").rglob(n)) if p.is_file()]
if not found:
    sys.exit("The database file is not in the copy")
db = found[0]
con = sqlite3.connect(db)
state = con.execute("PRAGMA integrity_check").fetchone()[0]
tables = [r[0] for r in con.execute("SELECT name FROM sqlite_master WHERE type='table'")]
rows = sum(con.execute('SELECT count(*) FROM "%s"' % t.replace('"', '""')).fetchone()[0] for t in tables)
con.close()
print(f"Database copy: check={state}, tables={len(tables)}, rows={rows}")
if state != "ok" or not rows:
    sys.exit("The database copy did not pass its check")
drop = {"PORT", "JAVA_TOOL_OPTIONS"} | {p + n for p in ("ERSHEIN_", "ERSHAK_") for n in ("DB", "PUBLIC_URL", "TRUST_PROXY", "TEST_MODE")}
kept, lines = [], []
for k, val in sorted(v.items()):
    val = str(val).strip()
    if not val or k in drop or k.startswith(("RAILWAY_", "NIXPACKS_")) or not re.fullmatch(r"[A-Z][A-Z0-9_]*", k):
        continue
    if "\n" in val or "\r" in val:
        try:
            val = json.dumps(json.loads(val), ensure_ascii=False)
        except ValueError:
            sys.exit(f"The setting {k} has more than one line")
    kept.append(k); lines.append(f"{k}={val}")
(base / ".env").write_text("\n".join(lines) + "\n")
(base / "db-name").write_text(name)
(base / "incoming" / "source").write_text(str(db.parent))
print("Settings copied (names only):", " ".join(kept))
PY
  # Data that is already here (from an earlier try) is kept aside, never deleted.
  docker rm -f ershein-app >/dev/null 2>&1 || true
  [ ! -d "$dir/data" ] || mv "$dir/data" "$dir/data-before-$(date +%F-%H%M%S)"
  mv "$(cat "$dir/incoming/source")" "$dir/data"
  rm -rf "$dir/incoming"
  chmod 600 "$dir/.env"
  touch "$dir/.moved"
fi
chown -R "$uid:$uid" "$dir/data"; chmod -R u=rwX,go= "$dir/data"
echo "$domain" > "$dir/domain"

# --- helper scripts -----------------------------------------------------------------------------------
cat > "$dir/start.sh" <<S
#!/usr/bin/env bash
# (Re)starts Ershein with the settings in $dir/.env. Run it after editing that file.
# The Telegram bot can only run in one place, so it stays off here until $dir/telegram-on exists.
set -euo pipefail
umask 077
domain="\$(cat $dir/domain)"
{ if [ -f $dir/telegram-on ]; then cat $dir/.env; else grep -v '^TELEGRAM_BOT_TOKEN=' $dir/.env; fi
  echo "PORT=7070"
  echo "ERSHEIN_DB=jdbc:sqlite:/data/\$(cat $dir/db-name)"
  echo "ERSHEIN_PUBLIC_URL=https://\$domain"
  echo "ERSHEIN_TRUST_PROXY=true"
  echo "HOME=/tmp"
  echo "JAVA_TOOL_OPTIONS=-Xmx512m -Xss512k -XX:+UseSerialGC -XX:MaxMetaspaceSize=128m --enable-native-access=ALL-UNNAMED"
} > $dir/.env.run
docker network inspect ershein_net >/dev/null 2>&1 || docker network create ershein_net >/dev/null
docker stop -t 20 ershein-app >/dev/null 2>&1 || true
docker rm -f ershein-app >/dev/null 2>&1 || true
docker create --name ershein-app --restart unless-stopped --network ershein_net \\
  --user $uid:$uid --read-only --tmpfs /tmp:rw,exec,nosuid,nodev,size=128m \\
  --cap-drop ALL --security-opt no-new-privileges --memory 1g --pids-limit 512 --cpus 2 \\
  --log-opt max-size=10m --log-opt max-file=3 --env-file $dir/.env.run \\
  -v $dir/data:/data -v $dir/release:/app:ro eclipse-temurin:21-jre java -jar /app/ershein.jar >/dev/null
docker network connect --alias ershein-app $net ershein-app
docker start ershein-app >/dev/null
for _ in \$(seq 60); do
  a="\$(docker inspect -f '{{(index .NetworkSettings.Networks "ershein_net").IPAddress}}' ershein-app)"
  if [ -n "\$a" ] && curl -fsS -m 3 "http://\$a:7070/api/health" 2>/dev/null | grep -q '"ok"'; then exit 0; fi
  sleep 2
done
exit 1
S
cat > "$dir/backup.sh" <<S
#!/usr/bin/env bash
# Safe copy of the live database (and the files next to it). Keeps the last 14 days.
set -euo pipefail
umask 077
mkdir -p $dir/backups
out="$dir/backups/ershein-\$(date +%F-%H%M).tar.gz"
cd $dir/data
setpriv --reuid=$uid --regid=$uid --clear-groups python3 -I - "\$(cat $dir/db-name)" > "\$out.part" <<'P'
import os, pathlib, sqlite3, sys, tarfile, tempfile
name = sys.argv[1]
with tempfile.TemporaryDirectory(dir=".") as t:
    a = sqlite3.connect("file:%s?mode=rw" % name, uri=True); b = sqlite3.connect(t + "/copy.db")
    a.backup(b); ok = b.execute("PRAGMA integrity_check").fetchone()[0]; b.close(); a.close()
    if ok != "ok": sys.exit("backup check failed")
    with tarfile.open(fileobj=sys.stdout.buffer, mode="w|gz") as z:
        z.add(t + "/copy.db", name)
        for f in pathlib.Path(".").glob("*.*"):
            if f.is_file() and not f.is_symlink() and not f.name.startswith(name): z.add(f, f.name)
P
mv "\$out.part" "\$out"
find $dir/backups -name 'ershein-*.tar.gz' -mtime +14 -delete
S
cat > "$dir/update.sh" <<S
#!/usr/bin/env bash
# Puts every new version from the main branch online, like Railway did. If it does not start, the old one returns.
set -euo pipefail
exec 9>/var/lock/ershein-publish.lock
flock -n 9 || exit 0
cd $dir/app
git fetch -q --depth 1 origin main
[ "\$(git rev-parse HEAD)" != "\$(git rev-parse FETCH_HEAD)" ] || exit 0
git reset -q --hard FETCH_HEAD
cmp -s release/ershein.jar $dir/release/ershein.jar && exit 0
$dir/backup.sh
cp -p $dir/release/ershein.jar $dir/previous.jar
install -m 644 release/ershein.jar $dir/release/new.jar && mv -f $dir/release/new.jar $dir/release/ershein.jar
if $dir/start.sh; then echo "\$(date -Is) online: \$(git rev-parse --short HEAD)" >> $dir/update.log
else
  install -m 644 $dir/previous.jar $dir/release/new.jar && mv -f $dir/release/new.jar $dir/release/ershein.jar
  $dir/start.sh || true
  echo "\$(date -Is) FAILED, old version is back: \$(git rev-parse --short HEAD)" >> $dir/update.log
fi
S
cat > "$dir/connect.sh" <<S
#!/usr/bin/env bash
# Adds the Ershein address to the shared web proxy, also after that proxy is made again or the certificate is renewed.
set -eu
p="\$(docker ps -q --filter label=com.docker.compose.project=$other --filter label=com.docker.compose.service=proxy | head -1)"
[ -n "\$p" ] || exit 0
cert="\$(docker exec "\$p" sha256sum /etc/letsencrypt/live/$domain/fullchain.pem | cut -d' ' -f1)"
if docker exec "\$p" cat /etc/nginx/conf.d/ershein.conf 2>/dev/null | cmp -s - $dir/ershein.conf \\
   && [ "\$p \$cert" = "\$(cat $dir/connected 2>/dev/null)" ]; then exit 0; fi
docker cp -q $dir/ershein.conf "\$p:/etc/nginx/conf.d/ershein.conf"
if docker exec "\$p" nginx -t 2>$dir/nginx.log; then
  docker exec "\$p" nginx -s reload 2>/dev/null
  echo "\$p \$cert" > $dir/connected
else
  docker exec "\$p" rm -f /etc/nginx/conf.d/ershein.conf
  cat $dir/nginx.log >&2
  exit 1
fi
S
chmod 700 "$dir"/*.sh

# --- start --------------------------------------------------------------------------------------------
say "Starting Ershein"
"$dir/start.sh" || { docker logs --tail 15 ershein-app 2>&1 | grep -E 'Exception|Error|denied' | cut -c1-200 | tee -a "$log"; stop "Ershein did not become ready. The other sites were not changed."; }
"$dir/backup.sh"
say "Running, first backup made"

if ! docker exec "$certbot" test -f "/etc/letsencrypt/live/$domain/fullchain.pem"; then
  say "Getting the HTTPS certificate"
  docker exec "$certbot" certbot certonly --webroot -w /var/www/certbot -d "$domain" --non-interactive --agree-tos --register-unsafely-without-email \
    || stop "The certificate was not issued. The other sites were not changed."
fi
cat > "$dir/ershein.conf" <<N
server {
    listen 80;
    server_name $domain;
    location /.well-known/acme-challenge/ { root /var/www/certbot; }
    location / { return 301 https://$domain\$request_uri; }
}
server {
    listen 443 ssl;
    http2 on;
    server_name $domain;
    server_tokens off;
    ssl_certificate     /etc/letsencrypt/live/$domain/fullchain.pem;
    ssl_certificate_key /etc/letsencrypt/live/$domain/privkey.pem;
    ssl_protocols TLSv1.2 TLSv1.3;
    client_max_body_size 10m;
    proxy_read_timeout 120s;
    # Looked up on every request, so the proxy starts even when Ershein is off.
    resolver 127.0.0.11 valid=30s;
    location / {
        set \$ershein http://ershein-app:7070;
        proxy_pass \$ershein;
        proxy_set_header Host \$host;
        proxy_set_header X-Forwarded-Host \$host;
        # Only the real address: a visitor must not be able to fake it and dodge the login lockout.
        proxy_set_header X-Forwarded-For \$remote_addr;
        proxy_set_header X-Forwarded-Proto https;
    }
}
N
"$dir/connect.sh" || stop "The web proxy did not accept the new address, so it was taken out again. The other sites were not changed."

timer() { # name, schedule, script
  printf '[Unit]\nDescription=Ershein %s\n[Service]\nType=oneshot\nExecStart=%s\n' "$1" "$dir/$1.sh" > "/etc/systemd/system/ershein-$1.service"
  printf '[Unit]\nDescription=Ershein %s\n[Timer]\n%b\n[Install]\nWantedBy=timers.target\n' "$1" "$2" > "/etc/systemd/system/ershein-$1.timer"
  chmod 644 "/etc/systemd/system/ershein-$1".*
}
timer connect 'OnBootSec=1min\nOnUnitActiveSec=5min'
timer update  'OnBootSec=3min\nOnUnitActiveSec=5min'
timer backup  'OnCalendar=*-*-* 03:30:00\nPersistent=true'
systemctl daemon-reload
systemctl enable --now ershein-connect.timer ershein-update.timer ershein-backup.timer >/dev/null 2>&1

# --- check --------------------------------------------------------------------------------------------
sleep 3
after=(); for u in "${neighbours[@]}"; do after+=("$(code "$u")"); done
say "Other sites after: ${after[*]}"
if [ "${after[*]}" != "${before[*]}" ]; then
  systemctl disable --now ershein-connect.timer >/dev/null 2>&1 || true
  docker exec "$proxy" rm -f /etc/nginx/conf.d/ershein.conf; docker exec "$proxy" nginx -s reload 2>/dev/null || true
  stop "Another site answered differently, so the Ershein address was taken out of the proxy again."
fi
say "Public ports: $(ss -Htln | awk '{print $4}' | grep -Ev '127\.0\.0|\[::1\]' | sed 's/.*://' | sort -un | xargs)"
say "On the proxy network: $(docker network inspect -f '{{range .Containers}}{{.Name}} {{end}}' "$net")"
curl -fsS -m 20 "https://$domain/api/health" | grep -q '"ok"' || stop "Ershein is on, but https://$domain did not answer yet"
say "ONLINE: https://$domain"
[ -f "$dir/telegram-on" ] || say "The Telegram bot is still off here (it runs on Railway)."
