#!/usr/bin/env bash
# Self-test for contract-guard.sh (A0.10). Each case pipes changed paths and a title into
# the guard and checks its exit code: 0 pass, 1 needs [CONTRACT CHANGE], 2 guard error.
# CI runs this first, so a broken pattern fails the check instead of passing everything.
set -uo pipefail   # no -e: the guard failing is the expected outcome in many cases

guard="$(dirname "$0")/contract-guard.sh"
failures=0

# expect <exit code> <title> [changed path...]
expect() {
  local want=$1 title=$2 got=0
  shift 2
  printf '%s\n' "$@" | PR_TITLE=$title bash "$guard" > /dev/null || got=$?
  if (( got != want )); then
    echo "FAIL: want $want, got $got, title '$title', paths: $*"
    failures=$((failures + 1))
  fi
}

# Every guarded path fails without the prefix and passes with it.
for path in \
  contracts/pom.xml contracts/src/main/resources/samples/ai-call.json \
  billing/src/main/resources/db/migration/V3__example.sql \
  edge/src/test/java/dev/usagemetering/edge/EdgeArchitectureTest.java \
  billing/src/test/java/dev/usagemetering/billing/BillingArchitectureTest.java \
  pom.xml mvnw mvnw.cmd .mvn/wrapper/maven-wrapper.properties \
  scripts/admin/requirements.txt infra/package.json \
  compose.yaml CLAUDE.md .github/workflows/ci.yml .github/pull_request_template.md \
  .github/scripts/contract-guard.sh
do
  expect 1 'A0.0 example' "$path"
  expect 0 '[CONTRACT CHANGE] A0.0 example' "$path"
done

# Ordinary paths pass without it, near-misses of guarded names included.
for path in \
  README.md edge/pom.xml billing/pom.xml \
  edge/src/main/java/dev/usagemetering/edge/store/BudgetStore.java \
  billing/src/main/resources/application.yaml \
  docs/CLAUDE.md compose.yaml.orig contracts.md infra/package-lock.json \
  edge/src/test/java/dev/usagemetering/edge/MyEdgeArchitectureTest.java
do
  expect 0 'A0.0 example' "$path"
done

expect 1 'A0.0 example' README.md compose.yaml edge/pom.xml  # one guarded path is enough
expect 0 'A0.0 example'                                      # no changed paths at all
expect 1 '[contract change] A0.0 example' compose.yaml       # the marker is case-sensitive
expect 1 'CONTRACT CHANGE A0.0 example' compose.yaml         # brackets included

# Without PR_TITLE the guard fails closed, whatever changed.
got=0
printf 'README.md\n' | env -u PR_TITLE bash "$guard" > /dev/null || got=$?
if (( got != 2 )); then
  echo "FAIL: want 2 with PR_TITLE unset, got $got"
  failures=$((failures + 1))
fi

if (( failures > 0 )); then
  echo "::error title=Contract guard self-test::$failures case(s) failed"
  exit 1
fi
echo "Contract guard self-test passed."
