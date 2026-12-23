# Notes

## Setup steps
used https://start.spring.io/ to get a project up and running with a pom and folder structure, even though I don't think this will end up actually using Spring.

## Time spent

## Data model understanding, questions, and assumptions
### Initial JSON & Data Model Assumptions (to revisit)
- **Closed enums for `ChangeType` and `ChangeStatus`**: Assumed `type` (`CREATE`, `UPDATE`, `HIRE`, `DEPART`, `DELETE`) and `status` (`ACTIVE`, `INACTIVE`) are fixed sets. Under Gson's default behavior, unknown enum values in another dataset would deserialize as `null`.
- **Compensation numeric types**: Modeled `base` as `BigDecimal` (exact decimal arithmetic for currency values) and `grantShares` as `Long` (assumes whole share counts rather than fractional shares).
- **Custom `fields` map**: Assumed `data.fields` can hold arbitrary key/value pairs (`Map<String, Object>`) rather than a fixed schema limited to `managerNotes`.
- **Date & timestamp formats**: Assumed `date` and `announceDate` are timezone-less ISO-8601 calendar dates (`yyyy-MM-dd` -> `LocalDate`), and `createAt` / `statusAt` always include an offset (`+0000`, `+00:00`, or `Z`) and can be normalized to `Instant`.
- **Optional fields & unknown JSON keys**: Assumed `data` (omitted on `DELETE`), `announceDate`, `statusAt`, and all subfields of `ChangeData`/`Compensation` are optional; unknown JSON properties are silently ignored by Gson by default.
- **Empty JSON input**: Assumed `null` or empty JSON input returns an empty `List` rather than `null`.
- **Compensation rollup excludes open jobs (filled payroll run-rate)**: Assumed `getCompensationRollup` sums `comp.base` for **filled** jobs only (`personId != null`) rather than budgeted compensation on open requisitions, while still traversing *through* open manager positions so filled reports beneath them are included (e.g., on `2018-06-15`, CEO rollup is `$926,000` across the 7 filled jobs; including the 2 open jobs would add `$125,000 + $60,000 = $185,000` for `$1,111,000`).
- **Single-currency rollup**: Assumed all jobs in a rollup subtree share a single currency (`USD` in the sample dataset); `getCompensationRollup` throws `IllegalStateException` if mixed currencies are encountered rather than silently summing incompatible currencies.

## Answers to verification questions

## Data quality issues found and how they were handled
- **Pre-`CREATE` orphaned `UPDATE`**: Job `5a13d80fcfed7957fe6c0511` (VP of Finance → CFO) has an active `UPDATE` (`5cc733cb69c8aa4637693d34`) dated `2016-03-21` setting `managerId = 5a13d80dcfed7957fe6c04a5` (CTO) — 18+ months before the job's own `CREATE` (`2017-10-01`) and 7+ months before the CTO job itself was created (`2016-11-01`).
  - *Handling*: Changes dated strictly before a job's earliest active `CREATE` (as well as changes after `DELETE` or jobs with no `CREATE`) are ignored during replay and recorded as structured `DataQualityIssue` warnings + logged via `java.util.logging`.
- **Unsorted records & same-day changes**: Input records in `changes.json` are not chronologically ordered, and CFO (`5a13d80fcfed7957fe6c0511`) has two active `UPDATE`s on `2019-04-30` (`5cc733cb69c8aa4637693b8b` `$400,000` at `.167` vs `5cc733cb69c8aa4637693b8c` `$450,000` at `.168`).
  - *Handling*: Changes per job are sorted deterministically by `(date ASC, createAt ASC, id ASC)` so later-created same-day updates win (`$450,000`). Effective `date` is always used for point-in-time filtering (never `createAt`, which can be backfilled or scheduled ahead).
- **`INACTIVE` change record**: CTO (`5a13d80dcfed7957fe6c04a5`) has an `INACTIVE` update (`5cc9f65577f0910801c9d287`, `date = 2019-05-01`, `statusAt = 2020-04-26`, `base = 200000`).
  - *Handling*: Only `status == ACTIVE` changes are applied; `INACTIVE` records are excluded at ingestion.
- **Deleted manager with living direct reports**: CFO (`5a13d80fcfed7957fe6c0511`) is `DELETE`d on `2021-02-01` with no reassignment `UPDATE` for its reports, leaving 6 active jobs (2 Senior Accountants, 3 Junior Accountants, 1 Accounting Intern) pointing to a deleted manager.
  - *Handling*: Re-parented in reporting logic only to the nearest living ancestor (CEO), preserving the real recorded `managerId` in `JobSnapshot` and `JobDiff`.
- **Temporary 1-day `managerId == null` window**: Every non-CEO job is created on the 1st of a month and only assigned its `managerId` on the 2nd (e.g., on `2016-11-01`, both CEO and CTO have `managerId == null`).
  - *Handling*: Identified the CEO root explicitly (`managerId == null` and title `"CEO"`, with fallback to earliest-created root) and defaulted non-CEO null-manager jobs to the CEO in reporting logic only (with an explicit guard so CEO never self-parents).
- **`announceDate` earlier than `CREATE` / `HIRE`**: CFO's `HIRE` (`5a13d80fcfed7957fe6c0514`) has `date = 2017-10-03` and `announceDate = 2017-09-02`.
  - *Handling*: Used effective `date` (`2017-10-03`) for all point-in-time queries; `announceDate` is stored as metadata only.
- **Duplicate person names**: `"John Jones"` appears twice in `persons.json` under different `_id`s (`5d08e3a377f09153b65c5421`, `5d4a06604a72b013e8483a18`).
  - *Handling*: Persons are always indexed and referenced strictly by `_id`, never by name.

## Key design decisions and alternatives considered
- **Logic-only skip-level re-parenting for deleted/missing managers (with CEO fallback & self-parenting guard)**:
  - *Decision*: `JobSnapshot.managerId()` never mutates recorded data. Instead, `OrgService` computes effective reporting managers strictly in query/reporting logic (`getGraphOnDate`, `getCompensationRollup`, and `effective_manager_job_id` in `exportOrgOnDate`). For an inactive/deleted manager, we walk up that manager's last known `managerId` chain (with cycle protection) to the nearest active ancestor, falling back to CEO; non-CEO jobs with `managerId == null` also default to CEO, while CEO always resolves to `null` (never self-parents).
  - *Trade-offs*: Keeps the org chart a single connected tree rooted at CEO, preserves complete CEO compensation rollups, and gives CSV importers a valid tree reference while keeping the real `manager_job_id` intact. Trade-off is that synthetic reporting lines can temporarily inflate an ancestor's span-of-control/rollup if reports were meant to move laterally, and callers must distinguish recorded vs. effective managers.
  - *Alternative considered*: Returning strict literal `managerId` with a separate `orphans` list (`OrgGraph(root, orphans)`), which avoids synthetic links at the cost of a more complex API and disconnected CEO rollups.
- **Partial update merging for `Compensation` and custom `fields`**:
  - *Decision*: Non-null fields in newer `UPDATE`s overwrite prior values while omitted (`null`) fields preserve earlier values (e.g., CFO's `2019-04-30` `$450k` update preserves `grantShares = 50000, grantType = "ISO"` from `CREATE`; `data.fields` merges key-by-key).
  - *Alternative considered*: Full object replacement on each `comp` or `fields` update, which would silently erase equity grants or prior custom notes on unrelated salary raises.
- **Filled-only `getCompensationRollup` traversing through Open positions**:
  - *Decision*: Sums `comp.base` for filled jobs only (`personId != null`), while always traversing *through* Open/vacant manager positions so filled reports beneath them (e.g., Accounting Intern Devi Dardani under vacated Junior Accountant `5cdc34b777f091381f10d8b7`, or Finance team under vacated CFO in Jan 2021) are still included. Returns `Optional<BigDecimal>` to distinguish a non-existent/deleted job (`Optional.empty()`) from an active Open leaf job (`Optional.of(0)`).
  - *Alternative considered*: Summing budgeted compensation for Open jobs as well (useful for budget/headcount planning rather than actual payroll run-rate).
- **CSV export columns & pre-order traversal (`exportOrgOnDate`)**:
  - *Decision*: RFC 4180 CSV with columns `job_id,title,person_name,manager_job_id,effective_manager_job_id,base_compensation,currency`, emitted in pre-order DFS from CEO so managers precede direct reports and importers receive both source-of-truth and resolved tree references.
  - *Alternative considered*: Emitting only `manager_job_id` (either raw with dangling deleted IDs or overwritten with synthetic IDs).
- **Net snapshot diff + chronological event history for `getChangesBetweenDates`**:
  - *Decision*: `JobDiff` returns both (1) `changes` — a net field-level before/after summary comparing the `JobSnapshot` on `dateA` vs `dateB` (using `BigDecimal.compareTo` for numeric equality) with a `LifecycleTransition` (`UNCHANGED_ACTIVE`, `CREATED`, `DELETED`, `NOT_EXISTENT`), and (2) `events` (`List<ChangeEvent>`) — the chronological sequence of individual active changes applied in `(dateA, dateB]` with their per-step before/after field deltas and event metadata (`promotionType`, `departType`). This ensures intermediate transitions (such as CFO's same-day `$180,000 -> $400,000 -> $450,000` updates on `2019-04-30`, promotion metadata on `2018-02-01`, or a `HIRE` + `DEPART` round-trip within the window) are preserved alongside the concise net diff.
  - *Alternative considered*: Net snapshot diff only (simpler output, but hides intermediate steps like `$400,000 -> $450,000` and round-trip changes) or raw event list only (forces callers to compute net before/after state themselves).

## Complexity analysis and scaling discussion

## AI usage

## Other assumptions and tradeoffs
- **Java 25 & immutable records**: Targeted Java 25 (matching the local JDK) and modeled parsed JSON entities as immutable Java `record`s.
