#!/bin/sh
# Starts the all-in-one container. supervisord stays root so it can drop
# privileges; every StreamVault program runs as the user "streamvault".
set -eu

# Checked before anything is written, so a bad value leaves no trace.
# "00" is a number, but still root: compare the value, not the text.
case "${APP_UID:-}" in
    '' | *[!0-9]*) uid_ok=false ;;
    *) if [ "$APP_UID" -gt 0 ]; then uid_ok=true; else uid_ok=false; fi ;;
esac
if [ "$uid_ok" != true ]; then
    echo "StreamVault: APP_UID must be a number above 0." >&2
    exit 64
fi

# Optional reverse proxy in front of the container: nginx takes the client
# address from its X-Forwarded-For header. Without this, every visitor behind
# the proxy shares one login limit.
REALIP_CONF="${STREAMVAULT_REALIP_CONF:-/etc/nginx/conf.d/00-realip.conf}"
rm -f "$REALIP_CONF"
if [ -n "${TRUSTED_PROXY:-}" ]; then
    case "$TRUSTED_PROXY" in
        *[!0-9a-fA-F.:/,\ ]*)
            echo "StreamVault: TRUSTED_PROXY takes IP addresses or networks, separated by commas." >&2
            exit 64
            ;;
    esac
    {
        for net in $(echo "$TRUSTED_PROXY" | tr ',' ' '); do
            echo "set_real_ip_from $net;"
        done
        echo "real_ip_header X-Forwarded-For;"
        echo "real_ip_recursive on;"
    } > "$REALIP_CONF"
    if ! nginx -t -q; then
        rm -f "$REALIP_CONF"
        echo "StreamVault: nginx rejects TRUSTED_PROXY. It takes IP addresses or networks, separated by commas." >&2
        exit 64
    fi
fi

# Up to version 0.3.0 the database had another name. Take it over before the
# programs start; without this they would begin with an empty one. The database
# file moves last, so an interrupted start simply continues here.
DATA_DIR="${VOD_BASE_DIR:-/app/data}"
if [ -f "$DATA_DIR/streamrecorder.db" ] && [ ! -e "$DATA_DIR/streamvault.db" ]; then
    for suffix in -wal -shm ""; do
        if [ -f "$DATA_DIR/streamrecorder.db$suffix" ]; then
            mv "$DATA_DIR/streamrecorder.db$suffix" "$DATA_DIR/streamvault.db$suffix"
        fi
    done
    echo "StreamVault: database of an earlier version renamed to streamvault.db."
fi

# First start without credentials: generate random ones and keep them in the
# config volume. The directory is readable by root only; the programs get the
# values through their environment.
CONFIG_DIR="${STREAMVAULT_CONFIG_DIR:-/app/config}"
umask 077
mkdir -p "$CONFIG_DIR"
chmod 700 "$CONFIG_DIR"

stored_secret() { # <file name> <number of random bytes>
    if [ ! -s "$CONFIG_DIR/$1" ]; then
        od -An -N"$2" -tx1 /dev/urandom | tr -d ' \n' > "$CONFIG_DIR/$1.tmp"
        [ "$(wc -c < "$CONFIG_DIR/$1.tmp")" -eq $(($2 * 2)) ] || return 1
        mv "$CONFIG_DIR/$1.tmp" "$CONFIG_DIR/$1"
    fi
    cat "$CONFIG_DIR/$1"
}

VOD_USER="${VOD_USER:-vaultadmin}"
if [ -z "${VOD_SECRET_KEY:-}" ]; then
    VOD_SECRET_KEY="$(stored_secret secret_key 32)"
fi
if [ -z "${VOD_PASS:-}" ]; then
    if [ -f "$DATA_DIR/streamvault.db" ] && [ ! -s "$CONFIG_DIR/password" ]; then
        # The accounts live in the database; a new password would not open them.
        # The web interface still needs a value: random, not stored, not shown.
        VOD_PASS="$(od -An -N16 -tx1 /dev/urandom | tr -d ' \n')"
        echo "StreamVault: existing database found. Sign in with the accounts and passwords stored in it."
        echo "  Lost the password? See \"Reset a lost password\" in INSTALL.md."
    else
        VOD_PASS="$(stored_secret password 16)"
        echo "StreamVault: first sign-in as \"$VOD_USER\" with the generated password. Show it with:"
        echo "  docker exec streamvault cat $CONFIG_DIR/password"
    fi
fi
export VOD_USER VOD_PASS VOD_SECRET_KEY
umask 022

if [ "$(id -u streamvault)" -ne "$APP_UID" ]; then
    usermod --non-unique --uid "$APP_UID" streamvault
    chown -R streamvault:streamvault /home/streamvault
fi
# Only the top directories: archives can be large, and their files already
# belong to the same user on a second start.
install -d -o streamvault -g streamvault /app/data /app/.hls_live
exec supervisord -c /etc/supervisor/conf.d/supervisord.conf
