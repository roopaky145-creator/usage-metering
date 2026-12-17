# usage-metering

Usage metering, spend limits and billing backbone for an AI API.
Built by Roopak Yadav and Himanshu Gupta, Dec 7, 2026 – May 9, 2027.

## Spec
- **Doc 1 — Architecture Decision Log** is the gold master spec. Anything it fixes changes only through a new ADR.
- **Doc 2 — Team Ownership & Workload Split Plan** sets ownership, the slice plan and the Git workflow below.

## Stack (ADR-006)
Java 25 on Amazon Corretto 25 · Spring Boot 4.2 on Spring Framework 7.1 · Kafka 4.4 · PostgreSQL 18 ·
DynamoDB Local 3.x · CDK v2 in TypeScript · JMeter 5.6.3 · Maven wrapper, one multi-module repo.
Library versions come from the Spring Boot BOM.

## Repository layout (Doc 1; filled in during Slice 0)
```
usage-metering/
├── pom.xml              parent: Java 25, the Spring Boot 4.2 BOM, plugin versions
├── mvnw, .mvn/          Maven wrapper
├── CLAUDE.md            stack cheat sheet for AI assistants
├── compose.yaml         kafka-native, PostgreSQL 18, DynamoDB Local, Grafana LGTM, WireMock
├── contracts/           Maven module: event records, JSON Schema, golden samples
├── edge/                Maven module: Spring Boot app
├── billing/             Maven module: Spring Boot app with profiles consumer and api
├── infra/               CDK app in TypeScript, with its assertion tests
├── loadtest/            JMeter .jmx plans and the WireMock model's mappings
└── .github/workflows/   verify, cdk synth and tests, deploy behind manual approval
```
Build: `./mvnw verify` (Docker running for Testcontainers). CI runs `./mvnw -B verify` on Corretto 25 for every
pull request (`.github/workflows/ci.yml`).

## Workstation (Doc 2, Section 7)
Windows with WSL2 Ubuntu (`.wslconfig`: 7 GB memory, 4 GB swap), Docker Desktop on the WSL2 backend with
integration for the distro turned on, Corretto 25 via SDKMAN, and the clone under `~/code` in the WSL
filesystem — never under `/mnt/c`.

## Workflow (Doc 2, Section 5)
- `develop` is the default branch. Every change reaches it through a PR the other person approves after the Mastery Gate; squash merge.
- `main` moves only at an integration checkpoint, by a merge from `develop`, then an annotated tag `v0.N.0`.
- Branches: `roopak/...`, `himanshu/...`, `joint/...`, `adr/NNN-...` — at most 3 days old, rebased on `develop` daily, one task ID per branch.
- PR titles start with the task ID (e.g. `A0.2 compose stack`); Tier 1 and Tier 2 changes carry the `[CONTRACT CHANGE]` prefix. The `contract-guard` check fails a PR that changes a guarded path (listed in `.github/scripts/contract-guard.sh`) without it.
- Commits follow Conventional Commits with the package as scope, e.g. `feat(edge.store): reserve with ALL_OLD branches`.
- Nobody merges their own PR.
