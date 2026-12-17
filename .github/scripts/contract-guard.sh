#!/usr/bin/env bash
# Contract guard (Doc 2, A0.10 and Section 5).
# Input: the PR's changed paths on stdin, one per line, and its title in PR_TITLE.
# Exit 0: no guarded path changed, or the title carries [CONTRACT CHANGE].
# Exit 1: a guarded path changed and the title lacks [CONTRACT CHANGE].
# Exit 2: the guard itself failed, so the check fails closed.
# A path can't tell Tier 1 from Tier 2, nor spot a Tier 1 change inside code (an update
# expression, a status code, a timeout): those stay the reviewer's call.
set -euo pipefail

if [[ -z ${PR_TITLE+set} ]]; then
  echo "::error title=Contract guard::PR_TITLE is not set"
  exit 2
fi

# Tier 1 and Tier 2 paths (Doc 2, Section 5). Files that don't exist yet are listed now,
# so the PR that creates them is caught too.
guarded=(
  '^contracts/'                                 # T2 golden samples, optional fields; T1 schemaVersion 2
  '^billing/src/main/resources/db/migration/'   # T1 beyond V1 and V2, which need both sign-offs
  '(^|/)(Edge|Billing)ArchitectureTest\.java$'  # T1 ArchUnit rules
  '^pom\.xml$'                                  # T1 Boot, Java and non-BOM library versions
  '^mvnw(\.cmd)?$'                              # T1 pinned Maven wrapper
  '^\.mvn/'                                     # T1 pinned Maven version
  '^scripts/admin/requirements\.txt$'           # T1 pinned Python libraries
  '^infra/package\.json$'                       # T1 pinned CDK version
  '^compose\.yaml$'                             # T2 services; T1 image versions and topics
  '^CLAUDE\.md$'                                # T2
  '^\.github/'                                  # T2 CI workflows, this guard, the PR template
)
pattern=$(IFS='|'; printf '%s' "${guarded[*]}")

# grep exits 0 on a match, 1 on none and 2 on an error, which must not pass as "none".
status=0
touched=$(grep -E -e "$pattern") || status=$?
case $status in
  0) ;;
  1) echo "No Tier 1 or Tier 2 path changed."; exit 0 ;;
  *) echo "::error title=Contract guard::grep failed with status $status"; exit 2 ;;
esac

echo "Tier 1 or Tier 2 paths changed:"
sed 's/^/  /' <<< "$touched"
if [[ $PR_TITLE == *'[CONTRACT CHANGE]'* ]]; then
  echo "The title carries [CONTRACT CHANGE]."
  exit 0
fi
echo "::error title=Contract guard::Add [CONTRACT CHANGE] to the PR title: it changes the Tier 1 or Tier 2 paths listed above (Doc 2, Section 5)."
exit 1
