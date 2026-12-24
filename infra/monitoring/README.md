# Production monitoring (`ah-prod-monitoring`)

One private `t4g.small` running Prometheus and Grafana. The local version of this stack is
`src/main/docker/monitoring.yml`.

```
backend task (ECS) :8080/management/prometheus ◄── Prometheus ◄── Grafana ◄── SSM port forwarding ◄── you
CloudWatch (Lambda AI, ALB, ECS, RDS, Valkey, logs) ◄──────────────┘
```

- Prometheus asks ECS for the address of the backend tasks, so nothing has to change after a deploy.
- Nobody can reach the instance from the internet: private subnet, security group without inbound rules.
- No Loki or Alloy: Grafana reads the logs that are already in CloudWatch.

## Files

| File | Purpose |
|---|---|
| `stack.yml` | CloudFormation: instance, IAM role, security group, config bucket, and one new rule on `ah-prod-sg-app` (8080 from this instance) |
| `deploy.sh` | `check`, `up`, `config`, `open` |
| `config/docker-compose.yml` | Prometheus and Grafana, same versions as local |
| `config/prometheus/prometheus.yml` | What to scrape; data is kept 30 days, at most 8 GB |
| `config/grafana/provisioning/` | Data sources, and the `AuctionHub - Hạ tầng AWS` dashboard |
| `config/apply.sh` | Runs on the instance every 5 minutes, after copying the config from S3 |

The overview dashboard is not duplicated here: `deploy.sh` copies the local `AuctionHub.json` without its Loki panels.

## First deployment

1. Deploy the backend with `management.prometheus.metrics.export.enabled: true` (`application-prod.yml`).
2. In **Systems Manager → Parameter Store**, create the SecureString `/auctionhub/monitoring/GRAFANA_ADMIN_PASSWORD`.
3. Run `infra/monitoring/deploy.sh check`, then `infra/monitoring/deploy.sh up`.
4. Install the [Session Manager plugin](https://docs.aws.amazon.com/systems-manager/latest/userguide/session-manager-working-with-install-plugin.html)
   on your computer, run `infra/monitoring/deploy.sh open` and go to <http://localhost:3002> (user `admin`).
   The first start takes up to 10 minutes.

## Changes

- Dashboards and Prometheus: edit, then `deploy.sh config`. Applied within 5 minutes.
- Grafana data sources: also restart Grafana on the instance (`docker restart monitoring-grafana-1`).
- Grafana password: it is only read on the first start. Change it later in Grafana itself.

## Cost (ap-southeast-1)

| Item | USD/month |
|---|---|
| `t4g.small`, 0.0212/hour × 730 h | 15.5 |
| gp3 20 GB, 0.096/GB | 1.9 |
| CloudWatch requests from Grafana | depends on use; the AWS dashboard does not refresh by itself |
| **Total** | **about 17.5** |

CPU credits are set to `standard`, so a busy instance slows down instead of costing more. This spending counts towards
the 70 USD budget `ah-prod-usage-monthly` (see `infra/ops-notify`).

## Remove

Empty the bucket `ah-prod-monitoring-<account id>`, then delete the stack `ah-prod-monitoring`. This deletes the stored
metrics too. The backend is not affected.
