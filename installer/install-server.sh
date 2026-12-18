#!/usr/bin/env bash
# MedStore Pro: installs the cloud server on an Ubuntu or Debian VPS.
#
#   curl -fsSLO https://github.com/LuckyKrishnani/medstore-pro/releases/latest/download/install-server.sh
#   sudo bash install-server.sh
#
# It installs Docker if needed, downloads the server from GitHub, writes a .env file with
# random passwords, and starts MySQL + the MedStore API + Caddy (automatic HTTPS).
# Running it again upgrades the server to the latest release and keeps the data and .env.
set -euo pipefail

REPO="LuckyKrishnani/medstore-pro"
DIR="${MEDSTORE_DIR:-/opt/medstore}"
BUNDLE_URL="${MEDSTORE_BUNDLE_URL:-https://github.com/$REPO/releases/latest/download/medstore-server.tar.gz}"

say()  { printf '\n\033[1m%s\033[0m\n' "$*"; }
fail() { printf '\nError: %s\n' "$*" >&2; exit 1; }
ask()  { local v; read -r -p "$1" v < /dev/tty; printf '%s' "$v"; }
random() {   # letters and digits only, so the value is safe in .env and YAML
  local s=""
  while [ "${#s}" -lt "$1" ]; do s="$s$(head -c 48 /dev/urandom | base64 | tr -dc 'A-Za-z0-9')"; done
  printf '%s' "${s:0:$1}"
}

[ "$(id -u)" -eq 0 ] || fail "run it with sudo:  sudo bash install-server.sh"

say "1/5  Docker"
if ! command -v docker >/dev/null 2>&1; then
  command -v curl >/dev/null 2>&1 || { apt-get update -q && apt-get install -y -q curl; }
  curl -fsSL https://get.docker.com | sh
fi
docker compose version >/dev/null 2>&1 || fail "Docker Compose is missing (install the docker-compose-plugin package)"
echo "Docker is ready."

say "2/5  Downloading MedStore Pro server"
mkdir -p "$DIR"
TMP="$(mktemp -d)"
trap 'rm -rf "$TMP"' EXIT
curl -fsSL "$BUNDLE_URL" -o "$TMP/server.tar.gz" || fail "cannot download $BUNDLE_URL"
tar -xzf "$TMP/server.tar.gz" -C "$TMP"
# Program files are replaced; .env, backups, bill photos and releases are kept.
cp -f "$TMP"/medstore-server/Dockerfile "$TMP"/medstore-server/docker-compose.yml \
      "$TMP"/medstore-server/.env.example "$TMP"/medstore-server/DEPLOY-CLOUD.md "$DIR/"
mkdir -p "$DIR/target" "$DIR/releases" "$DIR/backups" "$DIR/bill-scans"
cp -f "$TMP"/medstore-server/target/medstore-server.jar "$DIR/target/"
chown 10001 "$DIR/bill-scans"   # the API runs as user 10001 inside its container
echo "Installed in $DIR"

say "3/5  Settings"
if [ -f "$DIR/.env" ]; then
  echo "Keeping the existing $DIR/.env"
else
  echo "The domain must already point at this server's IP address (an A record)."
  DOMAIN="$(ask 'Domain for the server (e.g. medstore.yourshop.com): ')"
  [ -n "$DOMAIN" ] || fail "a domain is needed for HTTPS"
  BRANCH_NAME="$(ask 'Name of the main branch [Head Office]: ')"
  TZ_NAME="$(ask 'Time zone [Asia/Karachi]: ')"
  while :; do
    read -r -s -p "First password for the ADMIN user (8+ characters): " ADMIN_PW < /dev/tty; echo
    [ "${#ADMIN_PW}" -ge 8 ] && break
    echo "Too short, try again."
  done
  umask 077
  cat > "$DIR/.env" <<ENV
DOMAIN=$DOMAIN
DB_PASSWORD=$(random 32)
MYSQL_ROOT_PASSWORD=$(random 32)
JWT_SECRET=$(random 64)
MAIN_BRANCH=BR001
MAIN_BRANCH_NAME=${BRANCH_NAME:-Head Office}
STORE_TIMEZONE=${TZ_NAME:-Asia/Karachi}
# Used only while the database has no users. Remove it after the first sign-in.
ADMIN_INITIAL_PASSWORD=$ADMIN_PW

# Optional: "Scan bill" (automatic purchase entry from bill photos) - a Claude API key, server only.
BILL_SCAN_API_KEY=
BILL_SCAN_BACKUP_MODEL=
ENV
  chmod 600 "$DIR/.env"
  echo "Wrote $DIR/.env (random database and login-token passwords)."
fi

say "4/5  Starting"
cd "$DIR"
docker compose up -d --build

say "5/5  Checking"
DOMAIN="$(sed -n 's/^DOMAIN=//p' .env | head -1)"
for i in $(seq 1 60); do
  if docker compose exec -T api bash -c 'exec 3<>/dev/tcp/127.0.0.1/8080' >/dev/null 2>&1; then
    echo "The MedStore API is running."
    break
  fi
  [ "$i" -eq 60 ] && fail "the API did not start; see:  cd $DIR && docker compose logs api"
  sleep 5
done

cat <<DONE

MedStore Pro server is installed.

  Address for the counter PCs:  https://$DOMAIN
  Health check:                  https://$DOMAIN/api/health   (shows {"status":"ok"})

Next:
  1. On each counter PC install "MedStore-Pro-Setup" from
     https://github.com/$REPO/releases/latest
  2. Start it, enter https://$DOMAIN, and sign in as ADMIN with the password you chose.
  3. Change the ADMIN password in Settings, then delete the ADMIN_INITIAL_PASSWORD line
     from $DIR/.env

The HTTPS certificate can take a minute after the first start.
Upgrade later by running this script again. Backups: see $DIR/DEPLOY-CLOUD.md
DONE
