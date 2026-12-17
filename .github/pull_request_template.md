<!-- Title: task ID first, e.g. "A0.2 compose stack". Tier 1 or Tier 2 change (Doc 2, Section 5): prefix "[CONTRACT CHANGE] ". -->

## Author fills in

### What and why
<!-- Two to four sentences, with the Doc 1 section or ADR this implements. -->

### AI provenance
<!-- Which files or blocks an assistant drafted, and what you changed in them. -->

### Failure modes
| Failure mode | Test that covers it, or "not applicable" with a reason |
|---|---|
| Timeout | |
| Retry | |
| Crash between writes | |
| Duplicate delivery | |
| Concurrent writer | |

### Invariants touched
<!-- Which of Doc 1's five invariants (or none), and the test name that proves each one still holds. -->
| Invariant (Doc 1) | Touched? | Proving test |
|---|---|---|
| For every customer, available + held + spent = limit after every write, where held is the sum of open holds. | | |
| Every completed AI call reaches Kafka at least once, and billing counts it exactly once. | | |
| Dedup keys are kept at least as long as the maximum accepted lateness. | | |
| Each app owns one datastore, and Kafka is the only link between the apps. | | |
| Hold liveness (ADR-008): every open hold belongs to a live attempt, meaning its usage item is `IN_PROGRESS` with that `attemptId`, or `COMPLETED` and still pending. | | |

### Conditional writes (DynamoDB)
<!-- The condition expression, what ALL_OLD returns when it fails, which branch handles that, and why a retry is safe. Or "not applicable". -->

### Transactions (PostgreSQL)
<!-- What commits together, which locks are taken in what order, and how each SQLSTATE class is handled. Or "not applicable". -->

### Conventions
- [ ] Nano-dollar `long` for money, no `double`
- [ ] UTC everywhere
- [ ] Boot 4 habits from `CLAUDE.md`: `tools.jackson`, `@MockitoBean`, JUnit 6
- [ ] No `Thread.sleep` in tests

### Observability
<!-- Any new metric or span, named — or "none" with a reason. -->

### Actual hours spent
<!-- e.g. 3.5 -->

## Reviewer confirms
- [ ] **Explain-back:** I wrote a five-line summary of the change in my own words, in this PR.
- [ ] **Two cold questions:** I picked two lines and asked the author what breaks if each line is removed or reordered. The answers are in the PR thread, given without an assistant open.
- [ ] **Run it:** I checked out the branch and ran the new tests locally, and one failed as expected when I broke the code on purpose.
- [ ] ArchUnit is green, and no dependency was added outside Tier 1.

> **Synchronous explain-back:** for `edge.call`, `edge.store`, `billing.consumer`, the close path in `billing.invoicing`, and lease code, the two cold questions happen on a 15-minute call. The author answers with the assistant closed.
>
> Not passed yet? Apply the `mastery: not yet` label — it blocks the merge.
