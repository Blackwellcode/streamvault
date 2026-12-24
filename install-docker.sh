#!/usr/bin/env bash
# Sets up StreamVault from the published Docker image: writes a folder with
# docker-compose.yml and .env (random password and secret key) and starts it.
#   ./install-docker.sh [folder]     default folder: ~/streamvault
# Running it again keeps the existing .env and data and only starts the container.
set -euo pipefail

RAW_URL="https://raw.githubusercontent.com/Blackwellcode/streamvault/main/docker-compose.image.yml"
TARGET="${1:-$HOME/streamvault}"
SOURCE="$(cd "$(dirname "${BASH_SOURCE[0]:-.}")" && pwd)/docker-compose.image.yml"

fail() { echo "[ERROR] $*" >&2; exit 1; }
random_hex() { od -An -N"$1" -tx1 /dev/urandom | tr -d ' \n'; }

command -v docker >/dev/null || fail "Docker is not installed: https://docs.docker.com/engine/install/"
docker compose version >/dev/null 2>&1 || fail "The Docker Compose plugin is missing: https://docs.docker.com/compose/install/"
docker info >/dev/null 2>&1 || fail "Docker is not running, or this user may not use it (try sudo, or add the user to the docker group)."

mkdir -p "$TARGET/data"
cd "$TARGET"

if [[ ! -f docker-compose.yml ]]; then
    if [[ -f "$SOURCE" ]]; then
        cp "$SOURCE" docker-compose.yml
    else
        curl -fsSL "$RAW_URL" -o docker-compose.yml.part || fail "Could not download docker-compose.image.yml."
        mv docker-compose.yml.part docker-compose.yml
    fi
fi

if [[ ! -f .env ]]; then
    (
        umask 077
        # The container writes ./data as this user; root is not possible there.
        uid="${SUDO_UID:-$(id -u)}"
        [[ "$uid" = 0 ]] && uid=1000
        {
            echo "VOD_USER=vaultadmin"
            echo "VOD_PASS=$(random_hex 12)"
            echo "VOD_SECRET_KEY=$(random_hex 32)"
            echo "APP_UID=$uid"
        } > .env
    )
fi
if [[ $EUID -eq 0 ]]; then
    owner="$(sed -n 's/^APP_UID=//p' .env | tail -n 1)"
    chown "${owner:-1000}" data
fi

docker compose up -d

for _ in $(seq 1 60); do
    if curl -sf http://127.0.0.1:8090/login >/dev/null; then
        echo
        echo "StreamVault is running: http://localhost:8090"
        echo "User:     vaultadmin"
        echo "Password: ${SUDO_USER:+sudo }sed -n 's/^VOD_PASS=//p' '$TARGET/.env'"
        echo
        echo "Update:   cd '$TARGET' && docker compose pull && docker compose up -d"
        echo "Stop:     cd '$TARGET' && docker compose down"
        exit 0
    fi
    sleep 1
done
fail "StreamVault did not answer within a minute. See: cd '$TARGET' && docker compose logs"
