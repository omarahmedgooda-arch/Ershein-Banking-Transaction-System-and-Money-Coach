#!/usr/bin/env bash
# Runs inside a throwaway container (see publish.sh). Copies the Railway volume and the
# service's variables to /out. The Railway sign-in and the SSH key vanish with the container.
set -euo pipefail
umask 077
echo "  Installing the Railway tool (about a minute) ..."
apt-get update -qq >/dev/null && apt-get install -y -qq openssh-client ca-certificates >/dev/null 2>&1
npm install -g --silent @railway/cli >/dev/null 2>&1

echo
echo "  SIGN IN: open the link below in your browser and approve the code."
echo
for try in 1 2 3 4 5 6; do
  railway login --browserless && break
  [ "$try" -lt 6 ] || exit 1
  echo; echo "  The code expired. Here is a NEW one, use this one:"; echo
done
echo
echo "  Now choose the Ershein project, the production environment and the Ershein service."
echo
cd /tmp
railway link

mkdir -p ~/.ssh
ssh-keygen -q -t ed25519 -N '' -C ershein-move -f ~/.ssh/id_ed25519
fingerprint="$(ssh-keygen -lf ~/.ssh/id_ed25519.pub | awk '{print $2}')"
clean() {
  railway ssh keys remove "$fingerprint" >/dev/null 2>&1 || echo "  Note: remove the key 'ershein-move' in Railway > Account > SSH keys"
  railway logout >/dev/null 2>&1 || true
}
trap clean EXIT
railway ssh keys add --key ~/.ssh/id_ed25519.pub --name ershein-move

echo "  Copying the settings ..."
railway variable list --json > /out/variables.json
echo "  Copying the database ..."
rm -rf /out/data
railway volume files download / /out/data --overwrite
echo "  Copied."
