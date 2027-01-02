#!/bin/bash
# Builds and starts the container with the test servers. Needs Docker.
#   ./run.sh            starts it and waits until the servers answer
#   ./run.sh nextcloud  starts a Nextcloud in a container of its own (a download of 500 MB)
#   ./run.sh stop       removes both
set -eu
cd "$(dirname "$0")"
NAME=thor-files-servers
CLOUD=thor-files-nextcloud

if [ "${1:-}" = nextcloud ]; then
  docker rm -f "$CLOUD" >/dev/null 2>&1 || true
  docker run -d --name "$CLOUD" -p 8085:80 -e SQLITE_DATABASE=cloud -e NEXTCLOUD_ADMIN_USER=tester \
    -e NEXTCLOUD_ADMIN_PASSWORD='Blue kite 7ü#' -e NEXTCLOUD_TRUSTED_DOMAINS='localhost 127.0.0.1' nextcloud:stable >/dev/null
  for i in $(seq 120); do
    if docker exec "$CLOUD" curl -s localhost/status.php 2>/dev/null | grep -q '"installed":true'; then
      echo "Nextcloud runs."
      exit 0
    fi
    sleep 1
  done
  docker logs "$CLOUD"
  exit 1
fi

docker rm -f "$NAME" >/dev/null 2>&1 || true
if [ "${1:-}" = stop ]; then
  docker rm -f "$CLOUD" >/dev/null 2>&1 || true
  exit 0
fi
docker build -q -t "$NAME" . >/dev/null
docker run -d --name "$NAME" --cap-add SYS_NICE --cap-add DAC_READ_SEARCH --cap-add SYS_PTRACE -v "$(pwd)/keys:/keys:ro" \
  -p 2121-2123:2121-2123 -p 2131-2133:2131-2133 -p 2141:2141 -p 2222:2222 -p 4445-4446:4445-4446 \
  -p 8081-8083:8081-8083 -p 8444:8444 -p 30000-30139:30000-30139 "$NAME" >/dev/null
for i in $(seq 60); do
  if docker logs "$NAME" 2>&1 | grep -q '^ready$'; then echo "The test servers run."; exit 0; fi
  sleep 1
done
docker logs "$NAME"
exit 1
