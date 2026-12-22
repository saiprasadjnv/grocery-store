#!/usr/bin/env bash
# Turns on continuous deployment: after this, every push to the main branch that passes its tests
# is deployed to AWS by GitHub Actions. No AWS keys are stored in GitHub.
#
#   scripts/setup-cd.sh --profile my-profile
#
# Run it once, from a clone of your GitHub repository, after the first scripts/deploy.sh. It
#   1. creates an IAM role in your AWS account that only this repository's main branch can use, and
#   2. saves the role's ARN and the Region as GitHub repository variables, which switch the
#      workflow's deploy job on.
# Extra arguments are passed to "cdk deploy". Needs the AWS CLI and the GitHub CLI (gh), signed in.
#
# To turn it off again:
#   gh variable delete AWS_DEPLOY_ROLE_ARN
#   aws cloudformation delete-stack --stack-name GroceryStoreDeployAccess --profile my-profile
set -euo pipefail
cd "$(dirname "$0")/.."

repo=$(gh repo view --json nameWithOwner --jq .nameWithOwner)
branch=$(gh repo view --json defaultBranchRef --jq .defaultBranchRef.name)

# GitHub tells AWS which repository and branch a workflow run belongs to in a "subject".
# Repositories created after July 2026 include permanent ID numbers in it, so ask GitHub for
# this repository's form instead of assuming one.
read -r uses_default prefix < <(gh api "repos/$repo/actions/oidc/customization/sub" \
  --jq '"\(.use_default) \(.sub_claim_prefix // "")"')
if [ "$uses_default" != "true" ]; then
  echo "This repository uses a customized OIDC subject, which this script can't work out." >&2
  echo "Deploy the role yourself: (cd infra && npx cdk deploy GroceryStoreDeployAccess -c githubSubject=<subject>)" >&2
  exit 1
fi
subject="${prefix:-repo:$repo}:ref:refs/heads/$branch"

[ -f backend/target/grocery-api.jar ] || scripts/build.sh

echo "==> Creating the deploy role for $subject"
outputs=$(mktemp)
trap 'rm -f "$outputs"' EXIT
(
  cd infra
  [ -d node_modules ] || npm ci --no-audit --no-fund
  npx cdk deploy GroceryStoreDeployAccess -c "githubSubject=$subject" \
    --require-approval never --outputs-file "$outputs" "$@"
)

echo "==> Saving the role and Region as GitHub repository variables"
output() { node -p 'JSON.parse(require("fs").readFileSync(process.argv[1], "utf8")).GroceryStoreDeployAccess[process.argv[2]]' "$outputs" "$1"; }
gh variable set AWS_DEPLOY_ROLE_ARN --body "$(output DeployRoleArn)"
gh variable set AWS_REGION --body "$(output Region)"

echo
echo "Done. The next push to $branch of $repo deploys to AWS once its tests pass."
