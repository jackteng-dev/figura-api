#!/usr/bin/env bash
# Commerce V3 P11 §11.7: local dependency report for the three Figura repos.
# Read-only: lists dependencies and known advisories. Does not upgrade anything or change lock files.
# Usage: scripts/security/dependency-report.sh [api_dir] [web_dir] [app_dir]
set -u
API=${1:-.}; WEB=${2:-../figura-web}; APP=${3:-../figura-app}

echo "== API (Maven, offline dependency list) =="
if [ -f "$API/pom.xml" ]; then
  (cd "$API" && mvn -q dependency:list -DoutputFile=/dev/stdout -DincludeScope=runtime 2>/dev/null | sed "s/^ *//" | grep ":jar:" | sort -u | grep .) \
    || echo "dependency:list unavailable offline; run once with network or use OSV-Scanner (see SECURITY_REVIEW.md)."
else echo "skip: $API/pom.xml not found"; fi

echo; echo "== Web (npm audit, production dependencies) =="
if [ -f "$WEB/package.json" ]; then
  (cd "$WEB" && npm audit --omit=dev 2>/dev/null | tail -n 25) || true
  echo "-- including dev dependencies --"
  (cd "$WEB" && npm audit 2>/dev/null | grep -E "vulnerabilit|Severity|^[a-z@]" | head -n 30) || true
else echo "skip: $WEB/package.json not found"; fi

echo; echo "== App (pub outdated) =="
if [ -f "$APP/pubspec.yaml" ]; then
  FLUTTER="$APP/work/flutter/bin/flutter"; [ -x "$FLUTTER" ] || FLUTTER=flutter
  (cd "$APP" && "$FLUTTER" pub outdated --no-dev-dependencies 2>/dev/null | head -n 60) || echo "pub outdated unavailable offline."
else echo "skip: $APP/pubspec.yaml not found"; fi

cat <<'NOTE'

Advisory databases (free; enable manually, not automated here):
- OSV-Scanner: osv-scanner --recursive <repo>   (covers Maven, npm and pub lock files)
- GitHub Dependabot alerts: repository Settings > Code security (does not change .github/ deploy workflows)
NOTE
