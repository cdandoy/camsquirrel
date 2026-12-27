#!/bin/bash
# Installs the package on this computer, starts CamSquirrel, stops it and removes the package. For the build on GitHub.
set -euo pipefail
export CAMSQUIRREL_DATA_DIR; CAMSQUIRREL_DATA_DIR=$(mktemp -d)
app=/opt/camsquirrel/bin/CamSquirrel
start() {
    env -u DISPLAY $app --background &
    for _ in $(seq 60); do
        if curl -sf http://127.0.0.1:5480/ | grep -qi '<html'; then return; fi
        sleep 1
    done
    echo "CamSquirrel does not answer"; cat "$CAMSQUIRREL_DATA_DIR"/logs/*.log; exit 1
}
ended() {
    for _ in $(seq 20); do
        if ! pgrep -f '^/opt/camsquirrel/' > /dev/null; then return; fi
        sleep 1
    done
    echo "Still running:"; pgrep -af '^/opt/camsquirrel/'; exit 1
}

sudo apt-get update -q
sudo apt-get install -y -q "$(realpath "$1")"
/opt/camsquirrel/lib/app/ffmpeg -hide_banner -version | head -1
start
sleep 5
pgrep -af /opt/camsquirrel/lib/app/mediamtx
$app --stop
ended
start
sudo apt-get remove -y -q camsquirrel # Also stops it.
ended
if grep -E ' (ERROR|WARN) ' "$CAMSQUIRREL_DATA_DIR"/logs/*.log; then echo "See the warnings above"; fi
test ! -e /opt/camsquirrel
test -e "$CAMSQUIRREL_DATA_DIR/camsquirrel.db"
echo "The package works"
