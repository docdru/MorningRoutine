#!/usr/bin/env bash
# Install or update the Morning Routine server in /opt/morningroutine.
#
#   sudo ./deploy/install.sh            # from a checkout of the repository
#
# Idempotent: an existing .env and data/ are never overwritten.
set -euo pipefail

PREFIX="${PREFIX:-/opt/morningroutine}"
HERE="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"

if [[ $EUID -ne 0 ]]; then
    echo "Please run as root (sudo)." >&2
    exit 1
fi
docker compose version >/dev/null 2>&1 || { echo "docker with the compose plugin is missing." >&2; exit 1; }

install -d -m 0755 "$PREFIX"
install -m 0644 "$HERE/docker-compose.yml" "$PREFIX/docker-compose.yml"

if [[ ! -f "$PREFIX/.env" ]]; then
    install -m 0600 "$HERE/.env.example" "$PREFIX/.env"
    password="$(head -c 24 /dev/urandom | base64 | tr -d '/+=' | head -c 24)"
    sed -i "s/^ADMIN_PASSWORD=.*/ADMIN_PASSWORD=${password}/" "$PREFIX/.env"
    echo "Created $PREFIX/.env with a random admin password (ADMIN_PASSWORD in that file)."
    echo "Set PUBLIC_URL and TZ there, then run this script again to start the server."
    exit 0
fi

value() { sed -n "s/^$1=//p" "$PREFIX/.env" | tail -n 1; }
uid="$(value MR_UID)"
gid="$(value MR_GID)"
port="$(value MR_PORT)"
install -d -m 0750 -o "${uid:-10001}" -g "${gid:-10001}" "$PREFIX/data"

if [[ -d /etc/nginx/snippets && ! -f /etc/nginx/snippets/morningroutine.conf ]]; then
    install -m 0644 "$HERE/nginx/morningroutine.conf" /etc/nginx/snippets/morningroutine.conf
    echo "Installed /etc/nginx/snippets/morningroutine.conf. Include it in a TLS server block, then: nginx -t && systemctl reload nginx"
fi

cd "$PREFIX"
# MR_SKIP_PULL=1 uses a locally built image.
if [[ "${MR_SKIP_PULL:-0}" != 1 ]]; then
    docker compose pull
fi
echo "Starting, this takes up to a minute."
if ! docker compose up -d --wait --wait-timeout 90; then
    echo "The server doesn't answer. Its log: cd $PREFIX && docker compose logs --tail 50" >&2
    exit 1
fi
echo "The server is running on 127.0.0.1:${port:-8081}."
