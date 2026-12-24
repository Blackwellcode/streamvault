#!/bin/sh
# Starts the all-in-one container. supervisord stays root so it can drop
# privileges; every StreamVault program runs as the user "streamvault".
set -eu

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
    VOD_PASS="$(stored_secret password 16)"
    echo "StreamVault: sign in as \"$VOD_USER\" with the generated password. Show it with:"
    echo "  docker exec streamvault cat $CONFIG_DIR/password"
fi
export VOD_USER VOD_PASS VOD_SECRET_KEY
umask 022

case "$APP_UID" in
    '' | *[!0-9]* | 0)
        echo "StreamVault: APP_UID must be a number above 0." >&2
        exit 64
        ;;
esac
if [ "$(id -u streamvault)" != "$APP_UID" ]; then
    usermod --non-unique --uid "$APP_UID" streamvault
    chown -R streamvault:streamvault /home/streamvault
fi
# Only the top directories: archives can be large, and their files already
# belong to the same user on a second start.
install -d -o streamvault -g streamvault /app/data /app/.hls_live
exec /usr/bin/supervisord -c /etc/supervisor/conf.d/supervisord.conf
