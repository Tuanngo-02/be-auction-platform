#!/usr/bin/env bash
# Production monitoring. Run from the repository root:
#
#   infra/monitoring/deploy.sh check    validate everything, changes nothing on AWS
#   infra/monitoring/deploy.sh up       create or update the instance, then upload the config
#   infra/monitoring/deploy.sh config   only upload the config (applied within 5 minutes)
#   infra/monitoring/deploy.sh open     open Grafana on http://localhost:3002 (needs the Session Manager plugin)
set -euo pipefail
export AWS_PAGER="" AWS_DEFAULT_REGION=ap-southeast-1
export MSYS_NO_PATHCONV=1 # Git Bash would rewrite /auctionhub/... into a Windows path

stack=ah-prod-monitoring
here=infra/monitoring
build=target/monitoring
password=/auctionhub/monitoring/GRAFANA_ADMIN_PASSWORD

output() {
  aws cloudformation describe-stacks --stack-name "$stack" \
    --query "Stacks[0].Outputs[?OutputKey=='$1'].OutputValue" --output text
}

# The overview dashboard is the local one without its log panels: production logs are in CloudWatch, not Loki.
build_config() {
  rm -rf "$build" && mkdir -p "$build"
  cp -r "$here/config/." "$build/"
  python - "$build/grafana/provisioning/dashboards/AuctionHub.json" <<'PY'
import json, sys
with open('src/main/docker/grafana/provisioning/dashboards/AuctionHub.json', encoding='utf-8') as f:
    dashboard = json.load(f)
dashboard['panels'] = [p for p in dashboard['panels'] if (p.get('datasource') or {}).get('uid') != 'loki' and p['title'] != 'Log']
dashboard['refresh'] = '30s'
with open(sys.argv[1], 'w', encoding='utf-8', newline='\n') as f:
    json.dump(dashboard, f, ensure_ascii=False, indent=2)
PY
}

upload_config() {
  build_config
  aws s3 sync "$build" "s3://$(output ConfigBucket)" --delete
}

case "${1:-}" in
  check)
    aws cloudformation validate-template --template-body "file://$here/stack.yml" > /dev/null
    build_config
    echo "OK, built $build"
    ;;
  up)
    if ! aws ssm describe-parameters --parameter-filters "Key=Name,Values=$password" --query 'Parameters[0].Name' --output text | grep -q "$password"; then
      echo "Create the SecureString parameter $password first (see README)." >&2
      exit 1
    fi
    params=()
    if ! aws cloudformation describe-stacks --stack-name "$stack" > /dev/null 2>&1; then
      ami=$(aws ssm get-parameter --name /aws/service/ami-amazon-linux-latest/al2023-ami-kernel-default-arm64 --query Parameter.Value --output text)
      params=(--parameter-overrides "AmiId=$ami")
    fi
    aws cloudformation deploy --stack-name "$stack" --template-file "$here/stack.yml" \
      --capabilities CAPABILITY_NAMED_IAM --no-fail-on-empty-changeset \
      --tags Project=auctionhub Env=prod "${params[@]}"
    upload_config
    ;;
  config)
    upload_config
    ;;
  open)
    aws ssm start-session --target "$(output InstanceId)" \
      --document-name AWS-StartPortForwardingSession --parameters 'portNumber=3000,localPortNumber=3002'
    ;;
  *)
    sed -n '2,7p' "$0"
    exit 1
    ;;
esac
