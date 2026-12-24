#!/bin/bash
# Runs on the monitoring instance (monitoring.service), after the config was copied from S3.
set -euo pipefail
cd /opt/monitoring

# Grafana only uses this password when it creates its database, i.e. on the first start.
install -d -m 0755 /etc/monitoring
if [ ! -s /etc/monitoring/grafana_password ]; then
  password=$(aws ssm get-parameter --name /auctionhub/monitoring/GRAFANA_ADMIN_PASSWORD \
    --with-decryption --query Parameter.Value --output text)
  (umask 077 && printf '%s' "$password" > /etc/monitoring/grafana_password)
  chown 472 /etc/monitoring/grafana_password # user of the Grafana container
fi

docker compose up -d --remove-orphans
curl -fsS --retry 10 --retry-connrefused --retry-delay 2 -X POST http://127.0.0.1:9090/-/reload
