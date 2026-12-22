#!/usr/bin/env bash
# Builds the website, then packages it together with the API into backend/target/grocery-api.jar.
# Needs: Node.js 20+, Java 21+, Maven.
set -euo pipefail
cd "$(dirname "$0")/.."

echo "==> Testing and building the website"
(cd frontend && { [ -d node_modules ] || npm ci --no-audit --no-fund; } && npm test && npm run build)

echo "==> Testing and packaging the backend"
(cd backend && mvn -B -q package)

ls -lh backend/target/grocery-api.jar
