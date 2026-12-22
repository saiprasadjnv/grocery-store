#!/usr/bin/env bash
# Invites a shop admin. Cognito emails them a temporary password; they choose their own the first
# time they sign in at <shop address>/admin. This is the only way to become an admin: the admin
# page has no sign-up, and customer accounts live in a separate user pool.
#
#   scripts/create-admin.sh owner@example.com --profile my-profile
set -euo pipefail

email="${1:?Usage: scripts/create-admin.sh <email> [--profile <aws profile>] [--region <region>]}"
shift

pool=$(aws cloudformation describe-stacks --stack-name GroceryStore \
  --query "Stacks[0].Outputs[?OutputKey=='UserPoolId'].OutputValue" --output text "$@")

aws cognito-idp admin-create-user \
  --user-pool-id "$pool" \
  --username "$email" \
  --user-attributes Name=email,Value="$email" Name=email_verified,Value=true \
  --desired-delivery-mediums EMAIL \
  --query 'User.UserStatus' --output text "$@"

site=$(aws cloudformation describe-stacks --stack-name GroceryStore \
  --query "Stacks[0].Outputs[?OutputKey=='SiteUrl'].OutputValue" --output text "$@")

echo "Invitation sent to $email. The temporary password in it is valid for 7 days."
echo "Sign in at ${site%/}/admin"
