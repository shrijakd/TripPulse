#!/bin/sh
# Runs once, on first start of an empty Postgres volume.
#
# Database per service: each service owns its schema and its Flyway migrations, and cannot
# read another service's tables. Locally they share one Postgres instance to save memory.
# In Kubernetes each can point at its own instance without any code change.
set -eu

PASSWORD="${SERVICE_DB_PASSWORD:-trippulse}"

for svc in orchestrator comms ops; do
  echo "Creating role and database for ${svc}"
  psql -v ON_ERROR_STOP=1 --username "$POSTGRES_USER" --dbname "$POSTGRES_DB" <<SQL
CREATE ROLE trippulse_${svc} LOGIN PASSWORD '${PASSWORD}';
CREATE DATABASE trippulse_${svc} OWNER trippulse_${svc};
REVOKE ALL ON DATABASE trippulse_${svc} FROM PUBLIC;
SQL
done
