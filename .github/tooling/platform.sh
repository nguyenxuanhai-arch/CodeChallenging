#!/usr/bin/env bash
set -euo pipefail
cd infrastructure/docker/platform
export POSTGRES_SUPERUSER_PASSWORD="$(openssl rand -hex 24)"
export RABBITMQ_ADMIN_PASSWORD="$(openssl rand -hex 24)"
compose() { docker compose -p "cc124-$GITHUB_RUN_ID" --env-file .env.example "$@"; }
trap 'compose down -v' EXIT
compose config --quiet
compose up -d --wait --wait-timeout 150
compose exec -T postgres psql -U postgres -c 'SELECT 1'
compose exec -T rabbitmq rabbitmq-diagnostics -q check_port_connectivity
curl --retry 5 --retry-connrefused -fsS http://127.0.0.1:8025/readyz
python3 -m unittest discover -p test_platform.py
