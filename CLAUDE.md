# CLAUDE.md

Usage metering, spend limits and billing for an AI API. Two Spring Boot apps share nothing but Kafka:
`edge` (DynamoDB, the spend-limited hot path) and `billing` (PostgreSQL, profiles `consumer` and `api`).

## The spec
- **Doc 1 is the spec; if your suggestion contradicts it, stop and say so.** Doc 1 is *Usage Metering & Spend
  Limits — Architecture Decision Log*. Tab 1, "Decision log", holds ADR-001 to ADR-011 (accepted), ADR-012
  (proposed) and the five invariants; tab 2, "Step 3 · Architecture (locked)", holds the schemas, update
  expressions, topics, REST contracts and package rules. Anything it fixes changes only through a new ADR.
- Doc 2, *Team Ownership & Workload Split Plan*, sets package owners, task IDs, the Git workflow and the Mastery Gate.
- Neither doc is in this repo. Never rebuild an update expression, schema, setting, status code or timeout from
  memory: ask for the Doc 1 excerpt.
- Implementing a value exactly as Doc 1 states it is not a change; changing it is (see Change tiers).

## Pinned stack (ADR-006)
- Java 25 on Amazon Corretto 25 · Spring Boot 4.2.x on Spring Framework 7.1 · Maven wrapper, one reactor:
  `contracts`, `edge`, `billing`
- Kafka 4.4 in KRaft mode (`apache/kafka-native` locally and in tests) with Spring for Apache Kafka
- PostgreSQL 18 · Hibernate ORM 7 via JPA · `JdbcClient` on the hot path · Flyway owns the schema, Hibernate only
  validates it
- DynamoDB through AWS SDK for Java v2's low-level `DynamoDbClient` on `Apache5HttpClient` · DynamoDB Local 3.x ·
  Caffeine in edge
- Tests: JUnit 6, AssertJ, Mockito through `@MockitoBean`, Testcontainers 2, Awaitility, jqwik, ArchUnit
- Outside the reactor: CDK v2 in TypeScript (`infra/`), JMeter 5.6.3 (`loadtest/`), Python 3 with `boto3` and
  `requests` pinned in `requirements.txt` (`scripts/admin/`)
- **Library versions come from the Spring Boot 4.2 BOM.** Never write a `<version>` for a BOM-managed artifact. An
  ADR-006 library the BOM doesn't manage gets one version property in the parent `pom.xml`. A new library or a
  version change is Tier 1: propose it, don't add it.
- `contracts` has zero dependencies, not even test-scoped (Enforcer `bannedDependencies`): plain Java 25 records,
  no annotations.

## Boot 4 habits
Most public Spring code predates Boot 4. Check generated code against the Boot 4.2 and Framework 7.1 reference docs.

| Do | Not |
|---|---|
| Jackson 3 (`tools.jackson.*`): inject Boot's auto-configured `JsonMapper`; customize it with `spring.jackson.*` or a `JsonMapperBuilderCustomizer` bean, setting unknown-field handling and date format explicitly. `JsonMapper.builder()` only for a mapper outside Spring | Your own `JsonMapper` or `ObjectMapper` `@Bean` (Boot's mapper backs off), `new ObjectMapper()`, `com.fasterxml.jackson.databind` or `.core`, trusting defaults |
| `@MockitoBean`, `@MockitoSpyBean` | `@MockBean`, `@SpyBean` (removed in Boot 4) |
| JUnit 6 (`org.junit.jupiter`) | JUnit 4, `@RunWith`, the vintage engine |
| Modular starters: the technology's own starter plus its `-test` starter (e.g. `spring-boot-starter-webmvc`, `spring-boot-starter-flyway`) | `spring-boot-starter-web`; expecting auto-configuration from a bare library jar |
| `RestClient` for outbound HTTP | `RestTemplate`, `WebClient`, WebFlux |
| Spring 7 `@Retryable` (`org.springframework.resilience.annotation`, enabled by `@EnableResilientMethods`); Resilience4j core, configured in code, only for the model's circuit breaker | Spring Retry (`org.springframework.retry`), Resilience4j starters or annotations |
| A `Semaphore` per edge endpoint, short `tryAcquire` timeout, 429 on failure | `@ConcurrencyLimit` (it makes callers wait) |
| Spring MVC on virtual threads | Reactive types, hand-sized thread pools |
| Testcontainers 2 with `@ServiceConnection` | Hand-written connection properties for a supported service |
| Spring's `@Transactional` (`org.springframework.transaction.annotation`) | `jakarta.transaction.Transactional` |

- Every JSON read or write uses the app's `JsonMapper`, Kafka records included: a serializer that builds its own
  mapper skips the unknown-field setting. Tests that check JSON (golden samples, problem details) use it too, from
  the context or a builder with the same customizer applied.

## Package rules (Doc 1, word for word)
Every Java package sits under `dev.usagemetering`. Each app has one ArchUnit test class that enforces the rules below and checks that its packages are free of cycles; each package configures its own clients, so no shared configuration package breaks a rule.

| Module | Package | Holds | ArchUnit rule |
|---|---|---|---|
| contracts | `contracts` | `UsageEvent`, `UsageLine`, the schema and golden samples | Depends on the JDK only |
| edge | `edge.api` | Controllers for `/v1/ai/complete`, `/v1/usage` and `/v1/spend` | No AWS SDK or Kafka classes |
| edge | `edge.call` | Claim, Reserve, Record, Settle, release, and the sweeper | Reaches AWS only through `edge.store` and `edge.model` |
| edge | `edge.store` | DynamoDB items, every conditional write, the Caffeine cache | The only package that imports the DynamoDB SDK |
| edge | `edge.model` | The Bedrock Converse client, circuit breaker and semaphore | The only package that imports the Bedrock SDK |
| edge | `edge.events` | The Kafka producer and the republisher | The only edge package that imports the Kafka client |
| edge | `edge.ingest` | `/v1/usage` validation and sending | Sends only through `edge.events` |
| billing | `billing.consumer` | The Kafka listener, the batch transaction, dead-lettering | Never imports `jakarta.persistence`; the only billing package that imports the Kafka client |
| billing | `billing.catalog` | Customers, meters, plans and subscriptions, in JPA | Never imports `billing.consumer` |
| billing | `billing.invoicing` | Period close, rating and invoices, in JPA | Never imports `billing.consumer` |
| billing | `billing.api` | Controllers for the billing API | Calls only `billing.catalog` and `billing.invoicing` |

- The classes are `EdgeArchitectureTest` and `BillingArchitectureTest`. Adding a test is Same-day; changing a rule
  needs an ADR and both sign-offs.
- ADR-005 adds: no PostgreSQL or JPA classes in edge, and no JPA in the consumer's packages. Billing never touches
  DynamoDB.
- So there is no shared `config`, `common` or `util` package. A client's `@Configuration` lives in the package
  that owns the client.
- Shared beans that aren't clients, the `Clock` and the `JsonMapperBuilderCustomizer`, sit beside each app's
  `@SpringBootApplication` class. Subpackages inject `java.time.Clock` and `JsonMapper` and never import the root
  class, so ArchUnit and the cycle check stay green.

## Invariants (Doc 1): every change must keep all five
- For every customer, available + held + spent = limit after every write, where held is the sum of open holds.
- Every completed AI call reaches Kafka at least once, and billing counts it exactly once.
- Dedup keys are kept at least as long as the maximum accepted lateness.
- Each app owns one datastore, and Kafka is the only link between the apps.
- Hold liveness (ADR-008): every open hold belongs to a live attempt, meaning its usage item is `IN_PROGRESS` with
  that `attemptId`, or `COMPLETED` and still pending.

## Conventions
- **Money:** every amount is a `long` count of nano-dollars (10⁻⁹ USD): `bigint` in PostgreSQL, a number in
  DynamoDB, an integer in JSON. Use `Math.addExact` and `Math.multiplyExact`. An invoice rounds once, half-even, to
  cents (10⁷ nanos) when it is issued, and nowhere else.
- **Time:** UTC everywhere: `Instant` in Java, epoch milliseconds in DynamoDB, `timestamptz` in PostgreSQL,
  RFC 3339 strings in JSON. TTL attributes are epoch **seconds**. A billing period is a calendar month in UTC.
  Event time (an AI call's claim time) picks the month, the budget item and the dedup partition; arrival time
  picks nothing. Read the time from an injected `java.time.Clock`.
- **IDs:** database keys are UUIDv7 (PostgreSQL 18 `uuidv7()` or the app), never `UUID.randomUUID()`. `rid` is
  the first 128 bits of SHA-256 over the customer ID and the Idempotency-Key, written as a UUID. A `/v1/usage`
  event ID hashes the calling service, the customer ID and the caller's event ID the same way. `attemptId` is 64
  random bits in base64url, 11 characters.
- **Windows:** ingest accepts events up to 48 h late and 5 min early. Idempotency keys live 7 days, stored
  responses 24 h, dedup rows 10 days.

### Pin UTC however the JVM starts
PgJDBC sends the JVM's default time zone as the PostgreSQL session `TimeZone` when it connects, overriding the
server's UTC default. Our laptops default to `Asia/Kolkata`, so an unpinned run, including a test launched from the
IDE, gets IST sessions, and `current_date`, `::date`, `date_trunc` and `extract` shift by 5 h 30 (V2's partition
job uses `current_date`).
- **Session, whatever the JVM:** billing sets `spring.datasource.hikari.connection-init-sql: SET TIME ZONE 'UTC'`.
  Flyway and `@ServiceConnection` tests use the same pool. A test asserts `SHOW TimeZone` returns `UTC` through the
  app's `DataSource`.
- **JVM default:** each app's `main` calls `TimeZone.setDefault(TimeZone.getTimeZone(ZoneOffset.UTC))` before
  `SpringApplication.run`. The `edge` and `billing` tests register a JUnit `LauncherSessionListener`
  (`META-INF/services`; `junit-platform-launcher` in test scope, never in `contracts`) that does the same, so Maven
  and IntelliJ runs both start in UTC. Surefire and Failsafe `-Duser.timezone=UTC` is a backstop.
- **Java never asks for the default:** inject a `Clock.systemUTC()` bean (a fixed `Clock` in tests) and convert with
  `ZoneOffset.UTC` (`LocalDate.ofInstant(t, ZoneOffset.UTC)`), never `ZoneId.systemDefault()`. Map `timestamptz`
  to `Instant` or `OffsetDateTime`, never `LocalDateTime` or `Timestamp.toLocalDateTime()`. Use `LocalDate` only
  for a UTC month or `event_date`.
- JPA also sets `spring.jpa.properties.hibernate.jdbc.time_zone=UTC`. SQL that turns a `timestamptz` into a date or
  an hour says `AT TIME ZONE 'UTC'`.

## Rules on the money and data paths
- **DynamoDB:** every write sets `ReturnValuesOnConditionCheckFailure=ALL_OLD` and passes every attribute name
  through `ExpressionAttributeNames`. Update expressions and conditions are Doc 1's, character for character.
  Every SDK client sets `apiCallAttemptTimeout` and `apiCallTimeout`.
  - On a failed condition, branch on the item ALL_OLD returned. Never re-read that same item to learn why: a later
    read costs a read unit and can show a newer state.
  - The reads Doc 1 prescribes stay: the stored response `resp#<rid>#<attemptId>` for a replay; `cust#<customerId>`,
    read directly and never from the cache, when a Reserve or the sweeper's `Fence` finds no budget item and
    creates it; and the sweeper's and republisher's strongly consistent `GetItem` before they act.
  - Apart from a month's first call, an AI call on a warm cache makes no DynamoDB reads before Bedrock, only the
    Claim and Reserve writes.
- **edge** answers the client only after Record commits. It publishes to Kafka and acknowledges only after Settle
  succeeds.
- **billing.consumer:** `enable.auto.commit=false`. Dedup keys, `usage_hourly` and the offset commit in one
  PostgreSQL transaction per poll. The offset never moves backwards, and each partition seeks to `next_offset` on
  assignment. SQLSTATE class 23 replays the poll one record per transaction and dead-letters the bad record;
  08, 40001 and 40P01 retry with backoff and never dead-letter.
- **Schema:** `V1__core.sql` and `V2__late_data.sql` are Doc 1's text verbatim, and Hibernate runs with
  `ddl-auto=validate`. Map unique-key races from SQLSTATE 23505, never check-then-insert.

## ADR-008 to ADR-010 rules (Doc 1, accepted)
**ADR-008, spend path**
- Judge every failed conditional write by its `ALL_OLD` item. If `ALL_OLD` shows the caller's own write already
  applied, that is success.
- Before `Record` is sent, an unknown Bedrock outcome (`unknownOutcome`) still releases the hold and answers 504
  or 502. Once `Record` is sent, never release the hold: if `Record` gets no response after the SDK's 3 attempts,
  write nothing more and answer 503 `outcome_unknown`. The sweeper or the republisher finishes the attempt.
- Echo `Idempotency-Key` on every response, errors included.
- Budget items carry `fencedThrough`. `Fence` is guarded by `attribute_exists(pk)`, so it never upserts by
  accident. A budget item with no `limitNanos` answers 503 `budget_unavailable`.
- When the budget item is missing, the sweeper creates it in one write: a `PutItem` with `attribute_not_exists(pk)`
  that already carries `fencedThrough`. It retries the guarded `Fence` only if a live call's Create wins that race.
- The sweeper is resumable and handles `EXPIRED` items in `open-by-due`.
- TTL is on `expiresAt` in both tables.
- Slice 4 adds the `budgets-by-month` GSI and a 5-minute hold audit with a 4.5-minute alarm.

**ADR-009, dedup**
- A `/v1/usage` event's identity is its `event_id` alone, for 10 days.
- `usage_dedup` has `PRIMARY KEY (event_id, event_date)` in V1 and V2. V1 adds the `usage_dedup_event_date`
  index; V2 renames `usage_dedup_pkey` to `usage_dedup_plain_pkey`.
- Consumer Step 1 deduplicates within the poll, then probes `usage_dedup` across live partitions, then inserts.

**ADR-010, producer and catalog**
- Producer: `request.timeout.ms=10000`, `delivery.timeout.ms=30000`, `linger.ms=5`,
  `bootstrap.resolve.timeout.ms=0`.
- Startup runs a fatal, broker-free check: a throwaway producer with `bootstrap.servers=127.0.0.1:9`, closed with
  `Duration.ZERO`. The real producer is created lazily, and Kafka is excluded from readiness.
- The republisher republishes attempts pending longer than 45 s.
- Spend limits cap AI calls only.
- All 5 catalog endpoints run the tier-vs-list-price check, answering 422, under meter locks (`FOR UPDATE` /
  `SELECT ... FOR SHARE`). The `FOR SHARE` endpoints compare tiers against the `list_price_nanos` that their
  `SELECT ... FOR SHARE` returned, never an earlier read.
- Subscription `PUT` takes `planCode`.

## Observability (ADR-006; Doc 2 A0.4, B0.4)
- `spring-boot-starter-opentelemetry` (Micrometer over OTLP). Apps send OTLP to `localhost:4318` everywhere: the
  Grafana LGTM container locally, the ADOT collector sidecar on AWS. Logs go to stdout.
- OTLP export is **off by default** and on only under the Spring profile `obs` (`application-obs.yaml`), so runs and
  tests without LGTM don't log connection-refused errors. Never turn export on in `application.yaml` or in tests.
  Take the Boot 4.2 property keys from the reference docs, not from Boot 3 examples.
- Two switches share the name: `docker compose --profile obs up -d` starts LGTM, and the Spring profile `obs`
  makes an app export to it. Locally you need both. On AWS the task sets `SPRING_PROFILES_ACTIVE=obs` (billing:
  `consumer,obs` or `api,obs`).
- Name every new metric or span in the PR's Observability section.

## REST errors
RFC 9457 problem details (`application/problem+json`) with a stable `code`. Clients and tests branch on `code`,
never on status alone: 403 has two codes. `code` is a top-level member of the problem JSON (an RFC 9457 extension
member set with `ProblemDetail.setProperty`), and a test asserts it, so a mapper change can't nest it under
`properties`.

**ADR-011** (auth and plans, accepted in Doc 1):
- `ai` keys call `/v1/ai/complete` and `/v1/spend`; `usage:write` keys call `/v1/usage`. A valid key used
  outside its scope gets 403 `insufficient_scope`, checked before 403 `customer_suspended`. 401 `unauthorized`
  stays for a missing, unknown or revoked key.
- `POST /v1/plans` with a duplicate `plan.code` gets 409 `plan_already_exists`, mapped from SQLSTATE 23505.

## Banned
- Lombok (Enforcer fails the build)
- Spring AI on the hot path
- `double` or `float` for money
- DynamoDB transactions on budget items (ADR-004)
- `Thread.sleep` in tests: use Awaitility or latches
- `com.fasterxml.jackson` imports. Jackson 3 keeps only `jackson-annotations` there
  (`com.fasterxml.jackson.annotation`); we plan none, because records map by component name. If you think you need
  one, raise it in review.
- Also not used (ADR-003, ADR-006): Redpanda, Kinesis, SQS, Lambda on the hot path, the DynamoDB Enhanced Client.
  No lease code before ADR-012 is accepted.

## Change tiers (Doc 2, Section 5): stop and flag before touching
- **Tier 1, ADR + both sign-offs:** DynamoDB keys, attributes, update expressions, conditions and GSIs; Flyway
  migrations beyond V1 and V2 as written; topic names, partitions, retention and Doc 1's producer and consumer
  settings; `schemaVersion` 2; REST paths, status codes and error codes; ArchUnit rules; the timeouts table; pinned
  versions or any library the Boot BOM doesn't manage; security groups, IAM and the network layout; anything on
  ADR-001's out-of-scope list (tax, multiple currencies, proration, coupons, prepaid commitments, collecting
  payment).
- **Tier 2, both sign-offs, Same-day:** seam interfaces; an additive optional `schemaVersion` 1 field with its
  golden sample; a new golden sample; `compose.yaml` services; `CLAUDE.md`; CI workflows; the PR template.
- For an envelope change, the consumer learns the new shape in one PR, and producers start sending it in a second.

## Git and the Mastery Gate
- Branch from an up-to-date `develop` as `roopak/…`, `himanshu/…`, `joint/…` or `adr/NNN-…`. One task ID per
  branch; at most 3 days old; rebase on `develop` daily.
- Conventional Commits with the package as scope: `feat(edge.store): reserve with ALL_OLD branches`.
- The PR title starts with the task ID (`A2.2 budget writes`). Tier 1 and Tier 2 also take the
  `[CONTRACT CHANGE]` prefix and label. At most 400 changed lines of main code. Squash merge; nobody merges their
  own PR.
- Fill every author section of `.github/pull_request_template.md` (Doc 2, Section 5). Under **AI provenance**,
  list what the assistant drafted. Never tick reviewer boxes.
- The reviewer explains the change and asks two cold questions, which the author answers without an assistant.
  For `edge.call`, `edge.store`, `billing.consumer`, the close path in `billing.invoicing` and lease code, that
  happens on a call. Keep diffs small, and explain every conditional write, lock and transaction boundary as you
  write it.

## Commands
- `./mvnw verify` builds and tests the reactor; Testcontainers needs Docker running.
- `docker compose up -d` starts Kafka, PostgreSQL 18 and DynamoDB Local on 127.0.0.1. Add `--profile obs` for
  Grafana LGTM (OTLP on 4318). Testcontainers tests don't use Compose.
- Work inside WSL (`~/code/usage-metering`), never under `/mnt/c`.
