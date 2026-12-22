#!/usr/bin/env bash
# Builds everything and deploys it to AWS with CDK.
#
#   scripts/deploy.sh --profile my-profile            deploy
#   scripts/deploy.sh --profile my-profile -c cdn=true   deploy with the CloudFront CDN in front
#
# Extra arguments are passed to "cdk deploy". The first deploy of an AWS account/Region needs
# "npx cdk bootstrap" once (see README).
set -euo pipefail
cd "$(dirname "$0")/.."

scripts/build.sh

echo "==> Deploying"
cd infra
[ -d node_modules ] || npm ci --no-audit --no-fund
npx cdk deploy GroceryStore --require-approval never --outputs-file outputs.json "$@"

echo
echo "Shop address:"
node -e 'console.log("  " + require("./outputs.json").GroceryStore.SiteUrl)'
