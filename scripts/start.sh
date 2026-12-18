#!/bin/sh
# Builds and starts the whole stack, waits until it is healthy, and shows where everything is.
# Needs only Docker (with Compose v2). No JDK, no build step of your own.
#
#   sh scripts/start.sh               start, then open the Swagger UI page in a browser
#   sh scripts/start.sh --no-browser  start without opening a browser
#
# Safe to run again: secrets are created once, and a container is replaced only if its image or
# settings changed. Data is kept either way.
set -eu
cd "$(dirname "$0")/.."

open_browser=yes
if [ "${1:-}" = "--no-browser" ]; then
    open_browser=no
fi

fail() {
    echo "start: $1" >&2
    exit 1
}
command -v docker >/dev/null 2>&1 || fail "Docker is required. See https://docs.docker.com/get-docker/"
docker compose version >/dev/null 2>&1 || fail "Docker Compose v2 is required (the 'docker compose' command)."
docker info >/dev/null 2>&1 || fail "Docker is installed but not running, or this user is not allowed to use it."

sh scripts/init-local-secrets.sh
# Without this the builder attaches a build record to the image, the image id changes on every
# build, and Compose restarts the service each time even when nothing has changed.
BUILDX_NO_DEFAULT_ATTESTATIONS=1 docker compose up --build -d --wait

# Ask Compose where the ports ended up, so an override in .env is reported correctly.
address() {
    docker compose port "$1" "$2" 2>/dev/null | head -n 1
}
api="http://$(address app 8080)"
page="http://$(address proxy 8081)"
tls="https://localhost:$(address proxy 8443 | sed 's/.*://')"

cat <<EOF

The stack is up.

  Try it in a browser    $page
                         Swagger UI. Press Execute on each operation, top to bottom.
  Sample customers       sample-ava  sample-ben  sample-cara  sample-dev  sample-eli
                         Already recorded, to look at. Listed under Customers on that page.
  API, plain HTTP        $api
  API, TLS               $tls   (certificate from the stack's own authority)
  Developer console      Press F12 on that page. The calls to paste are in docs/demo.md
  Stop, keep the data    docker compose down
  Stop, delete the data  docker compose down -v
  Everything else        README.md

EOF

if [ "$open_browser" = yes ]; then
    # Best effort: a machine without a desktop simply does not open anything.
    if [ "$(uname -s)" = Darwin ]; then
        open "$page" >/dev/null 2>&1 || true
    elif command -v xdg-open >/dev/null 2>&1; then
        xdg-open "$page" >/dev/null 2>&1 || true
    elif command -v wslview >/dev/null 2>&1; then
        wslview "$page" >/dev/null 2>&1 || true
    else
        echo "No browser opener found here; open $page yourself."
    fi
fi
