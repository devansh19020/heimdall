#!/usr/bin/env bash
# Runs one service locally against the hosted demo infrastructure (TiDB Cloud, Aiven Kafka,
# MongoDB Atlas), with the same settings Render will use, to catch problems before deploying.
#
#   scripts/preflight.sh <secrets-dir> <management|gateway|analytics>
#
# <secrets-dir> must be OUTSIDE the repository and hold:
#   preflight.env   shell-style KEY=value lines (see docs/08-deploying-the-live-demo.md)
#   ca.pem, service.cert, service.key   downloaded from the Aiven Kafka service
#
# Real environment variables beat the repo's .env, so the hosted values win; anything not set
# here (e.g. Redis) still comes from your local .env and local docker compose.
set -euo pipefail

if [ $# -ne 2 ]; then
  echo "usage: $0 <secrets-dir> <management|gateway|analytics>" >&2
  exit 2
fi

secrets_dir=$(cd "$1" && pwd)
repo_dir=$(cd "$(dirname "$0")/.." && pwd)
case "$secrets_dir/" in
  "$repo_dir"/*) echo "Keep the secrets directory outside the repository." >&2; exit 2 ;;
esac

case "$2" in
  management) service=api-management-service ;;
  gateway) service=smart-gateway-service ;;
  analytics) service=analytics-service ;;
  *) echo "unknown service: $2" >&2; exit 2 ;;
esac

for file in preflight.env ca.pem service.cert service.key; do
  [ -f "$secrets_dir/$file" ] || { echo "missing $secrets_dir/$file" >&2; exit 2; }
done

set -a
# shellcheck disable=SC1091
. "$secrets_dir/preflight.env"
set +a

export SPRING_KAFKA_SECURITY_PROTOCOL=SSL
export SPRING_KAFKA_SSL_TRUST_STORE_TYPE=PEM
export SPRING_KAFKA_SSL_KEY_STORE_TYPE=PEM
export SPRING_KAFKA_SSL_TRUST_STORE_CERTIFICATES="$(cat "$secrets_dir/ca.pem")"
export SPRING_KAFKA_SSL_KEY_STORE_CERTIFICATE_CHAIN="$(cat "$secrets_dir/service.cert")"
export SPRING_KAFKA_SSL_KEY_STORE_KEY="$(cat "$secrets_dir/service.key")"
export SPRING_KAFKA_ADMIN_AUTO_CREATE=false

cd "$repo_dir/$service"
exec ./mvnw -q spring-boot:run
