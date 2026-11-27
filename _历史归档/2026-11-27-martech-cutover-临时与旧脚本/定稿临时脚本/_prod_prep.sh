#!/bin/bash
# Run ON prod as deploy. Idempotent prep for go-image cutover.
set -euo pipefail
STACK=/data/stacks/martechmng-be
mkdir -p "$STACK/admob" "$STACK/backup"
cd "$STACK"

echo "==== compose version ===="
docker compose version

echo "==== before ===="
ls -la
docker ps -a --format '{{.Names}} {{.Image}} {{.Status}}' | grep -i martech || true

# backup current image ref if running
if docker inspect martechmng-be >/dev/null 2>&1; then
  docker inspect martechmng-be --format '{{.Config.Image}}' | tee backup/pre-cutover-image.txt
fi

# current-image must be writable by deploy
if [ -e current-image ]; then
  chmod u+rw current-image || true
fi
touch current-image
chmod 600 current-image

# override: host network, reset ports/extra_hosts (Compose 2.24+)
# Do NOT put ports mappings here.
cat > docker-compose.override.yaml <<'YAML'
# 手改；流水线不覆盖。对齐 vega：不要叠加 ports。
services:
  app:
    network_mode: host
    ports: !reset []
    stop_grace_period: 60s
    volumes:
      - /data/stacks/martechmng-be/config.yaml:/app/config.yaml:ro
      - /data/stacks/martechmng-be/admob:/app/pkg/storage/admob:rw
    environment:
      OTEL_SERVICE_VERSION: prod
      OTEL_EXPORTER_OTLP_ENDPOINT: http://127.0.0.1:4318
      OTEL_RESOURCE_ATTRIBUTES: deployment.environment.name=prod
    extra_hosts: !reset []
YAML

# otel.env: keep existing if present; else placeholder that must be filled
if [ ! -f otel.env ]; then
  echo "NO_OTEL_ENV — must copy from secure source before cutover" >&2
  exit 2
fi
chmod 600 otel.env

# config + admob required
test -f config.yaml
test -d admob

# validate override merge syntax (needs a base compose; write a minimal temp if missing)
if [ ! -f docker-compose.yaml ]; then
  cat > docker-compose.yaml <<'YAML'
services:
  app:
    image: placeholder
    env_file: otel.env
    ports:
      - "8082:8082"
YAML
fi

docker compose -f docker-compose.yaml -f docker-compose.override.yaml config >/tmp/martech-compose-config.out
echo "compose config OK"
head -40 /tmp/martech-compose-config.out

# server.port in config
grep -A3 '^server:' config.yaml | head -6

echo PREP_OK
