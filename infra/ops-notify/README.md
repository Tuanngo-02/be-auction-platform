# Ops alerts → Telegram (`ah-prod-ops-notify`)

Sends operational alerts for the production stack to the Telegram group **Awsmain** (`-1005948590928`),
using the same bot as the daily cost report (`infra/cost-report`). The bot token stays in SSM
`/auctionhub/prod/TELEGRAM_BOT_TOKEN`; nothing secret lives in the repo or in GitHub.

## Flow

```
CloudWatch alarms ─┐
AWS Budgets ───────┼─► SNS ah-prod-ops-alerts ─► Lambda ah-prod-ops-notify ─► Telegram
EventBridge (ECS) ─────────────────────────────►┘
GitHub Actions (be + fe, job "notify") ── OIDC role ah-prod-github-deploy ─► SSM token ─► Telegram
```

## What is watched

| Name | Source | Fires when |
|---|---|---|
| `ah-prod-api-no-healthy-target` | ALB `HealthyHostCount` (min, 1 min × 3) | no healthy backend task for 3 minutes (site returns 503); missing data counts as breaching |
| `ah-prod-api-5xx` | ALB `HTTPCode_Target_5XX_Count` (sum, 5 min) | ≥ 10 backend 5xx responses in 5 minutes |
| `ah-prod-rds-low-storage` | RDS `FreeStorageSpace` | < 2 GB free (of 20 GB) |
| `ah-prod-rds-high-cpu` | RDS `CPUUtilization` (avg, 5 min × 3) | > 80 % for 15 minutes |
| `ah-prod-ai-image-errors` | Lambda `Errors` of `ah-prod-ai-image` | ≥ 3 errors in 5 minutes |
| `ah-prod-ai-recommend-errors` | Lambda `Errors` of `ah-prod-ai-recommend` | ≥ 3 errors in 5 minutes |
| `ah-prod-ecs-task-crashed` (EventBridge rule) | ECS task state change | an `ah-prod-api-svc` task stops with `EssentialContainerExited` / `TaskFailedToStart` |
| `ah-prod-ecs-deploy-failed` (EventBridge rule) | ECS deployment state change | `SERVICE_DEPLOYMENT_FAILED` (circuit breaker rolled back) |
| Budget `ah-prod-usage-monthly` | AWS Budgets, 70 USD/month, **credits excluded** | actual > 80 % (56 USD) or forecast > 100 % |
| Budget `ah-prod-credit-exhausted` | AWS Budgets, 1 USD/month, **after credits** | the bill after credits exceeds 1 USD, i.e. credits no longer cover usage |

Alarms send both `ALARM` (🚨) and recovery (✅). The Lambda drops `INSUFFICIENT_DATA` and an `OK` that does not follow
an `ALARM` (a new alarm goes `INSUFFICIENT_DATA → OK`). The alarm's `AlarmDescription` (Vietnamese) is the headline.
Budgets e-mail-free: they only notify the SNS topic. The older budget `alarm-budget` (100 USD) was left as it was.

## Resources

| Resource | Name |
|---|---|
| Lambda (Python 3.12, arm64, 128 MB, 30 s) | `ah-prod-ops-notify` |
| IAM role | `ah-prod-ops-notify` (`AWSLambdaBasicExecutionRole` + `ssm:GetParameter` on the token) |
| SNS topic | `ah-prod-ops-alerts` (policy lets `cloudwatch.amazonaws.com` and `budgets.amazonaws.com` publish) |
| Deploy role addition | `ah-prod-github-deploy` may `ssm:GetParameter` the token (for the GitHub `notify` job) |

## Commands

```bash
# update the code
zip fn.zip lambda_function.py
aws lambda update-function-code --function-name ah-prod-ops-notify --zip-file fileb://fn.zip

# send a test message
aws lambda invoke --function-name ah-prod-ops-notify --payload '{"test":true}' --cli-binary-format raw-in-base64-out out.json

# fake an alarm (then set it back to OK)
aws cloudwatch set-alarm-state --alarm-name ah-prod-ai-image-errors --state-value ALARM --state-reason "test"
aws cloudwatch set-alarm-state --alarm-name ah-prod-ai-image-errors --state-value OK --state-reason "test done"
```

## Cost (ap-southeast-1)

| Item | Price | Here |
|---|---|---|
| CloudWatch standard alarms | 0.10 USD/alarm/month (first 10 free in the free tier) | 6 alarms → 0–0.60 USD |
| EventBridge rules on AWS events | free | 0 |
| SNS → Lambda | free | 0 |
| Lambda | 1 M requests + 400 000 GB-s free per month | ≈ 0 |
| AWS Budgets | budgets without actions: free (only action-enabled budgets beyond 2 are billed); worst case on the older price list 0.02 USD/budget/day from the 3rd | 3 budgets, no actions → 0 (≤ 0.62 USD/month worst case) |
| GitHub Actions `notify` job | public repo: free | 0 |
