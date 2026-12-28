# Hosting Ershein on a VPS (Contabo) with a free DuckDNS domain

One container runs the app; Caddy sits in front of it and gets the HTTPS certificate by itself.

## Before you start
1. On [duckdns.org](https://www.duckdns.org), sign in, add the subdomain (e.g. `ershein`) and keep the page open: the token is at the top.
2. Open Railway → the service → **Variables** in another tab: you will paste these values on the server.

## Install (about 5 minutes)
SSH into the server (`ssh root@SERVER_IP`) and run:

```bash
curl -fsSL https://raw.githubusercontent.com/omarahmedgooda-arch/Ershein-Banking-Transaction-System-and-Money-Coach/main/deploy/vps/setup.sh | sudo bash -s ershein
```

The script installs Docker, points `ershein.duckdns.org` at the server, asks for the DuckDNS token, opens the secrets
file for the Railway values, starts the app with HTTPS, and sets up:

| What | When | Script |
| --- | --- | --- |
| Deploy every new commit on `main` | every 5 minutes | `/opt/ershein/update.sh` |
| Refresh the DuckDNS address | every 10 minutes | `/opt/ershein/duckdns.sh` |
| Copy the database to `/opt/ershein/backups` (14 days kept) | daily 03:30 | `/opt/ershein/backup.sh` |

## After the install
- **Telegram:** a bot answers on one server only. Remove `TELEGRAM_BOT_TOKEN` on Railway (or stop the Railway service) once the new site works.
- **Turnstile:** add the new domain to the widget's hostnames in Cloudflare, or the robot check will fail.
- **Changed a secret?** Edit `/opt/ershein/.env`, then run `/opt/ershein/restart.sh`.

## Where things are
| Path | |
| --- | --- |
| `/opt/ershein/app` | The code (a clone of `main`) |
| `/opt/ershein/data/ershein.db` | The database |
| `/opt/ershein/.env` | Secrets (only on the server) |
| `docker logs ershein-app` | App log |
| `docker logs ershein-caddy` | HTTPS / domain log |
