#!/usr/bin/env bash
# Shows or changes who the admins are. Nothing else on the site changes.
set -euo pipefail
umask 077
dir=/opt/ershein
[ "$(id -u)" = 0 ] && [ -f $dir/.env ] || { echo "  Run it as root on the Ershein server"; exit 1; }
now="$(sed -n 's/^ERSHEIN_STAFF_EMAILS=//p' $dir/.env)"
echo; echo "  Admins now:"; printf '%s\n' "${now:-(none)}" | tr ',' '\n' | sed 's/^/    /'
echo; echo "  + name@gmail.com  adds one       - name@gmail.com  removes one       Enter  leaves"
while read -r -p "  > " op mail && [ -n "$op" ]; do
  case "$op" in [+-]?*) mail="${op:1}"; op="${op:0:1}";; esac
  mail="$(printf %s "$mail" | tr -d '[:space:]' | tr 'A-Z' 'a-z')"
  [[ "$mail" =~ ^[a-z0-9._%+-]+@[a-z0-9.-]+\.[a-z]{2,}$ ]] || { echo "    Not a correct e-mail"; continue; }
  list="$(printf '%s' "$now" | tr ',' '\n' | grep -vxF "$mail" || true)"
  case "$op" in
    +) now="$(printf '%s\n%s' "$list" "$mail" | grep . | paste -sd,)"; echo "    Added";;
    -) now="$(printf '%s\n' "$list" | grep . | paste -sd, || true)"; echo "    Removed";;
    *) echo "    Start with + or -";;
  esac
done
[ -n "$now" ] || { echo "  The list can't be empty. Nothing was changed."; exit 1; }
[ "$now" != "$(sed -n 's/^ERSHEIN_STAFF_EMAILS=//p' $dir/.env)" ] || { echo "  Nothing changed."; exit 0; }
exec 8>/var/lock/ershein-publish.lock; flock -w 120 8
{ grep -v '^ERSHEIN_STAFF_EMAILS=' $dir/.env; echo "ERSHEIN_STAFF_EMAILS=$now"; } > $dir/.env.new; mv $dir/.env.new $dir/.env
echo "  Restarting Ershein ..."; $dir/start.sh && echo "  Done. Admins: $(printf '%s' "$now" | tr ',' '\n' | grep -c .)"
