#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")"

if [[ -z "${DEEPSEEK_API_KEY:-}" ]]; then
  echo "warning: DEEPSEEK_API_KEY is not set; the service will start, but model calls will fail." >&2
  echo "         export DEEPSEEK_API_KEY=sk-...   then run this script again." >&2
fi

if [[ ! -f target/freehand-java.jar ]]; then
  ./mvnw -DskipTests package
fi

exec java -jar target/freehand-java.jar "$@"
