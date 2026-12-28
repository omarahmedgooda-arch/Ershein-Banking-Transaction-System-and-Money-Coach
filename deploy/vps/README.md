# Hosting Ershein on a shared VPS

Ershein runs next to other sites on the same server. Another project's nginx already owns ports 80 and 443,
so Ershein gets a container with no public port, and that nginx gets one extra settings file.

| File | What it does |
|---|---|
| `publish.sh` | Copies the app, the data and the settings to the server, starts Ershein, gets the certificate and checks that the other sites still answer |
| `fresh-start.sh` | Empties the database (after a last backup) and sets who the team is |
| `team.sh` | Shows, adds or removes admins without touching the data |
| `pull-from-railway.sh` | Used once by `publish.sh`, in a throwaway container: signs in to Railway and copies the database and the variables |

```
bash publish.sh ershein.duckdns.org
```

On the server, everything is in `/opt/ershein`:

- `.env`: the settings (root only, never in git). Run `start.sh` after changing it.
- `data/`: the database. `backups/`: a daily copy, kept for 14 days.
- `update.sh`: every 5 minutes, puts a new `release/ershein.jar` from `main` online. If it does not start, the old version returns.
- `telegram-on`: create this empty file and run `start.sh` to turn the Telegram bot on. The bot must run in one place only.

The container runs as an ordinary user with a read-only disk, no extra privileges, and memory and process limits.
