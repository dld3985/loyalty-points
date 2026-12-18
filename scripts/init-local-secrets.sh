#!/bin/sh
# Generates random local-only secrets into ./secrets (git-ignored): the three database
# passwords and the key for the customer reference in logs.
# Each file is named for the setting it holds, and has that one name everywhere: on disk, in
# compose.yaml, inside the container and in the application.
# Existing files are left untouched, so running this twice is safe.
set -eu
dir="$(dirname "$0")/../secrets"
mkdir -p "$dir"
# The directory is closed to other users of this machine. The files inside are readable,
# because each is mounted into a container that runs as a different user and must read it.
chmod 700 "$dir"
for name in loyalty.db.superuser-password loyalty.db.owner-password loyalty.db.app-password loyalty.logging.customer-ref-key; do
    path="$dir/$name"
    if [ -f "$path" ]; then
        echo "kept     $name"
    else
        LC_ALL=C tr -dc 'A-HJ-NP-Za-km-z2-9' < /dev/urandom | head -c 40 > "$path"
        echo "created  $name"
    fi
    chmod 644 "$path"
done
