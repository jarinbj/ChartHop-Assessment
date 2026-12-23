# Notes

## Setup steps
I used https://start.spring.io/ to quickly generate a Maven project layout and wrapper, then stripped out Spring Boot so the project runs as plain Java 25 with Gson (`2.12.1`) and JUnit 5 (`5.11.4`).

### Running the project
- **Prerequisites**: JDK 25+. The Maven Wrapper (`./mvnw` / `.\mvnw.cmd`) is bundled, so Maven does not need to be installed globally.
- **Run the test suite**:
  ```bash
  # macOS / Linux
  ./mvnw test

  # Windows (PowerShell)
  .\mvnw.cmd test
  ```
  Compiles the project and runs all 36 JUnit 5 tests, including unit tests, edge-case tests, and verification-question tests against `src/test/resources/changes.json` and `persons.json`.
- **Run the interactive CLI**:
  - Open the repo in **IntelliJ IDEA** as a Maven project (`pom.xml` syncs automatically).
  - Run `main()` in `src/main/java/com/charthop/assessment/AssessmentApplication.java`.
  - Pass `<changes.json> <persons.json>` as program arguments (e.g., `src/test/resources/changes.json src/test/resources/persons.json`), or run with no arguments and enter the paths when prompted (pressing Enter auto-detects `changes.json` and `persons.json` in the working directory, its parent, or `src/test/resources/`).
  - The CLI keeps the loaded dataset in memory across menu options so you can run all 5 core methods, check data quality issues, or reload files without restarting.

## Time spent
~4 hours in one block (reading through the JSON data, building and testing the service and CLI, auditing edge cases, and writing up these notes).

## Data model understanding, questions, and assumptions

### Data model overview
Instead of storing static current-state records, the dataset models an org chart as a log of timestamped changes:
- **`changes.json`** is an append-only list of job events (`CREATE`, `UPDATE`, `HIRE`, `DEPART`, `DELETE`), each tied to a `jobId` and an effective `date`. To see what a job looks like on any date, you replay its active events in order up through that date.
- **`persons.json`** maps each person's `_id` to their name.
- **Jobs and people have separate lifecycles**: a job starts as an open seat (`personId == null`), gets filled on a `HIRE`, goes back to open on a `DEPART` (without deleting the seat or breaking reporting lines underneath it), and only disappears on a `DELETE`.

I did not email questions during the assessment and instead documented my assumptions below. In a real project, the two product questions I would confirm first are whether compensation rollups should exclude open seats (actual payroll vs. budgeted headcount) and how multi-currency orgs should handle conversion.

### Assumptions
- **Fixed enums for `ChangeType` and `ChangeStatus`**: Assumed `type` (`CREATE`, `UPDATE`, `HIRE`, `DEPART`, `DELETE`) and `status` (`ACTIVE`, `INACTIVE`) are closed sets. Because Gson turns unknown enum strings into `null`, `OrgService` logs a `DataQualityIssue(ERROR)` and skips any change with a `null` `type`, and ignores any non-`ACTIVE` record.
- **Compensation number types**: Used `BigDecimal` for `base` so currency math stays exact, and `Long` for `grantShares` (assuming whole share counts).
- **Flexible custom `fields`**: Stored `data.fields` as `Map<String, Object>` so it works for any custom keys, not just `managerNotes`.
- **Date and timestamp formats**: Treated `date` and `announceDate` as plain calendar dates without timezones (`LocalDate`), and normalized `createAt` / `statusAt` offsets (`+0000`, `+00:00`, or `Z`) to `Instant`.
- **Optional fields and empty input**: Treated `data` (missing on `DELETE`), `announceDate`, `statusAt`, and all subfields inside `ChangeData`/`Compensation` as optional. Unknown JSON keys are ignored, and empty/`null` JSON input returns an empty `List`.
- **Compensation rollup counts filled jobs only**: Assumed `getCompensationRollup` sums `comp.base` only for **filled** jobs (`personId != null`) so it reflects actual payroll rather than open budgets, while still walking *through* open manager seats so filled employees underneath them aren't dropped. (On `2018-06-15`, the CEO rollup is `$926,000` across 7 filled jobs; adding the 2 open seats adds `$185,000` for `$1,111,000`.)
- **Single currency per rollup**: Assumed all jobs in a rollup subtree use the same currency (`USD` in the sample data). If mixed currencies show up, `getCompensationRollup` throws `IllegalStateException` instead of silently adding different currencies together.
- **Event metadata vs. job state**: Treated `promotionType`, `departType`, and `announceDate` as details of individual events rather than permanent fields on a job. `promotionType` and `departType` are included in the `ChangeEvent` list returned by `getChangesBetweenDates` (while `announceDate` stays on the raw `Change` record) rather than sticking on `JobSnapshot`.
- **Date boundaries for `getChangesBetweenDates`**: Treated `getChangesBetweenDates(jobId, dateA, dateB)` as comparing end-of-day state on `dateA` against end-of-day state on `dateB`. Changes effective *on* `dateA` are part of the "before" state; changes strictly after `dateA` up through `dateB` (`(dateA, dateB]`) show up in the diff and event list.

## Answers to verification questions
1. **What is the base salary of the job with ID `5a13d80dcfed7957fe6c04a5` on May 5th, 2019?**
   - **Answer**: **$210,000 USD**
   - *Notes*: Updated to `$210,000` on `2019-04-26` (`ACTIVE`). The `2019-05-01` `$200,000` record (`5cc9f65577f0910801c9d287`) is `INACTIVE` and skipped, and the `$250,000` raise does not take effect until `2019-05-30`.
2. **What does Samson Oren's job look like on April 30th, 2019?**
   - **Answer**: Job `5a13d80fcfed7957fe6c0511` — **Title**: `CFO`, **Person**: `Samson Oren` (`5a13d80dcfed7957fe6c049d`), **Manager**: `5a13d80dcfed7957fe6c04a2` (CEO, Rose Radu), **Compensation**: `$450,000 USD` base + `50,000` `ISO` grant shares (preserved from `CREATE`), **Fields**: `managerNotes = "Above average performance"`.
   - *Notes*: Two active `UPDATE`s land on `2019-04-30` (`$400,000` at `.167Z` and `$450,000` at `.168Z`); breaking the tie by `createAt` gives `$450,000`.
3. **How many open jobs exist on March 4th, 2018?**
   - **Answer**: **2 open jobs** (out of 7 active jobs on that date):
     - `604fb79923bb744ef905b07a` — Senior Accountant (created `2018-01-01`, never filled)
     - `5fa45867b70e39710762adc5` — Junior Accountant (created `2018-03-01`; Gabriele Barber is hired the next day on `2018-03-05`)
4. **How many people and jobs report up to Samson Oren on June 15th, 2018?**
   - **Answer**: **6 jobs and 4 people** (not counting Samson Oren's own CFO job):
     - **Filled (4)**: Jane Smith (Senior Accountant), Gabriele Barber (Junior Accountant), Essie Karlie (Junior Accountant), Devi Dardani (Accounting Intern — still reachable through the open Junior Accountant seat)
     - **Open (2)**: Senior Accountant (`604fb79923bb744ef905b07a`, never filled) and Junior Accountant (`5cdc34b777f091381f10d8b7`, Tabb Osswald departed `2018-06-02`)
5. **What is the total base compensation rolling up to the CEO on June 15th, 2018?**
   - **Answer**: **$926,000 USD** (filled jobs only, walking through open manager seats).
   - *Breakdown*: CEO `$300,000` + CTO `$175,000` + CFO `$180,000` + Senior Accountant (Jane Smith) `$125,000` + Junior Accountant (Gabriele Barber) `$65,000` + Junior Accountant (Essie Karlie) `$56,000` + Accounting Intern (Devi Dardani) `$25,000` = `$926,000`. *(Including the 2 open seats — `$125,000` + `$60,000` — would bring the budgeted total to `$1,111,000`.)*
6. **What changed on the job with ID `5a13d80fcfed7957fe6c0511` between January 1st, 2018 and May 1st, 2019?**
   - **Net field changes**:
     - `title`: `"VP of Finance"` → `"CFO"`
     - `comp.base`: `180000` → `450000`
     - `fields.managerNotes`: `(none)` → `"Above average performance"`
   - **Step-by-step history (4 events in `(2018-01-01, 2019-05-01]`)**:
     - `2018-02-01` (`UPDATE`, `PROMOTION`): `title` `"VP of Finance"` → `"CFO"`
     - `2019-04-29` (`UPDATE`): `fields.managerNotes` `(none)` → `"Above average performance"`
     - `2019-04-30` (`UPDATE`, `.167Z`, `5cc733cb69c8aa4637693b8b`): `comp.base` `180000` → `400000`
     - `2019-04-30` (`UPDATE`, `.168Z`, `5cc733cb69c8aa4637693b8c`): `comp.base` `400000` → `450000`

## Data quality issues found and how they were handled
- **Orphaned `UPDATE` before `CREATE`**: Job `5a13d80fcfed7957fe6c0511` (VP of Finance → CFO) has an active `UPDATE` (`5cc733cb69c8aa4637693d34`) dated `2016-03-21` setting `managerId = 5a13d80dcfed7957fe6c04a5` (CTO) — over 18 months before the job was created (`2017-10-01`) and 7 months before the CTO job existed (`2016-11-01`).
  - *Handling*: Any change dated before a job's first `CREATE` (as well as changes after `DELETE`, or jobs with no `CREATE` at all) is ignored during replay and logged as a `DataQualityIssue` warning so bad history doesn't corrupt job state.
- **Unsorted records and same-day updates**: `changes.json` is out of chronological order, and the CFO job has two active `UPDATE`s on `2019-04-30` logged 1ms apart (`$400,000` at `.167` and `$450,000` at `.168`).
  - *Handling*: Changes for each job are sorted by `(date, lifecycleRank, createAt, id)`. That guarantees `CREATE` runs first and `DELETE` runs last on the same day, and later-logged updates win (`$450,000`). Date queries always filter on effective `date`, never `createAt` (which can be backfilled or entered early).
- **`INACTIVE` change record**: CTO (`5a13d80dcfed7957fe6c04a5`) has an `INACTIVE` update (`5cc9f65577f0910801c9d287`, `date = 2019-05-01`, `statusAt = 2020-04-26`, `base = 200000`).
  - *Handling*: Skipped on load so only `ACTIVE` records apply. `statusAt` is treated as an audit timestamp for when the record was voided; queries return the true state for that date rather than what the system thought before April 2020.
- **Deleted manager with living direct reports**: CFO (`5a13d80fcfed7957fe6c0511`) is `DELETE`d on `2021-02-01` without reassigning its team, leaving a 6-job finance subtree orphaned (the 2 Senior Accountants point directly to the deleted CFO).
  - *Handling*: Flagged at load time in `getDataQualityIssues()` (recording warnings for both directly orphaned Senior Accountants, `5fa4589067ea783ee758efc9` and `604fb79923bb744ef905b07a`). In tree and rollup queries only, orphaned jobs attach to the nearest living manager up the chain (CEO), while `JobSnapshot` keeps the original `managerId`.
- **1-day `managerId == null` gap on new jobs**: Every non-CEO job is created on the 1st of a month and isn't assigned a manager until the 2nd (e.g., on `2016-11-01`, both CEO and CTO have `managerId == null`).
  - *Handling*: The CEO root is picked explicitly (`managerId == null` and title `"CEO"`, falling back to the earliest-created root). Other jobs with a `null` manager temporarily attach under the CEO in tree/rollup logic, with a guard so the CEO never points to itself.
- **`announceDate` earlier than `CREATE` / `HIRE`**: CFO's `HIRE` (`5a13d80fcfed7957fe6c0514`) has `date = 2017-10-03` and `announceDate = 2017-09-02`.
  - *Handling*: Always filter on effective `date`; keep `announceDate` strictly as metadata.
- **`person.createAt` later than `HIRE` date**: Jane Smith (`5e66904854547b54be928fa8`) has `person.createAt = 2020-03-09`, more than two years after her `2017-12-03` hire (and several early hires share a `2017-11-21` bulk-import timestamp).
  - *Handling*: Person lookups never filter by `person.createAt`, so historical hires always resolve to a real name.
- **Duplicate person names**: `"John Jones"` appears twice in `persons.json` under different `_id`s (`5d08e3a377f09153b65c5421` and `5d4a06604a72b013e8483a18`).
  - *Handling*: People are always looked up by `_id`, never by name.

## Key design decisions and alternatives considered
- **Re-parent orphans only in reporting/tree logic (don't mutate `JobSnapshot`)**:
  - *Decision*: `JobSnapshot.managerId()` always returns the recorded value. Only tree and rollup operations (`getGraphOnDate`, `getCompensationRollup`, and `effective_manager_job_id` in CSV exports) resolve missing or deleted managers by walking up the manager's last known chain (with cycle protection) to the nearest active ancestor, falling back to CEO.
  - *Trade-off*: Keeps the org chart a single connected tree and keeps CEO compensation rollups accurate without altering historical job records. The downside is that temporary fallback links can inflate a skip-level manager's direct reports until the team is formally reassigned.
  - *Alternative considered*: Returning a separate `orphans` list next to the tree. That avoids synthetic links, but makes the API clunkier and breaks CEO rollups whenever a manager is deleted.
- **Merge partial updates for `Compensation` and custom `fields`**:
  - *Decision*: Non-null fields in newer `UPDATE`s overwrite old values while omitted (`null`) fields carry forward. That way the CFO's `2019-04-30` salary raise keeps `grantShares = 50000` and `grantType = "ISO"` from `CREATE`, and `fields` merges key-by-key.
  - *Alternative considered*: Replacing the entire `comp` or `fields` object on every update, which would silently wipe out equity grants or manager notes on unrelated edits.
- **Count filled jobs only in `getCompensationRollup`, but still walk through open seats**:
  - *Decision*: Only adds `comp.base` when `personId != null`, while still traversing beneath open manager seats so filled reports underneath them (like Accounting Intern Devi Dardani under a vacated Junior Accountant seat) are included. Returns `Optional<BigDecimal>` so callers can tell a missing/deleted job (`Optional.empty()`) apart from an active open leaf (`Optional.of(0)`).
  - *Alternative considered*: Summing budgeted comp on open jobs too (useful for headcount planning, less accurate for current payroll).
- **Pre-order CSV export with both raw and effective manager columns (`exportOrgOnDate`)**:
  - *Decision*: Writes RFC 4180 CSV with columns `job_id,title,person_name,manager_job_id,effective_manager_job_id,base_compensation,currency`, ordered top-down from the CEO so managers always appear before their reports. Giving both manager columns lets an importing system see the true source data and still build a valid tree.
  - *Alternative considered*: Emitting only one manager column, which forces either dangling deleted-manager IDs or hiding the real data behind synthetic links.
- **Return both a net diff and individual events in `getChangesBetweenDates`**:
  - *Decision*: `JobDiff` returns (1) `changes` — a net before/after summary between `dateA` and `dateB` (comparing `BigDecimal` numerically so `180000` and `180000.00` match) plus a `LifecycleTransition` (`UNCHANGED_ACTIVE`, `CREATED`, `DELETED`, `CREATED_AND_DELETED`, `NOT_EXISTENT`), and (2) `events` — each active change in `(dateA, dateB]` with its step-by-step deltas and metadata (`promotionType`, `departType`). This keeps the summary readable without hiding intermediate steps like the CFO's `$180k → $400k → $450k` updates on `2019-04-30`.
  - *Alternative considered*: Net snapshot diff only (simpler, but hides intermediate same-day changes and `HIRE`+`DEPART` round-trips) or raw events only (makes callers compute net before/after state themselves).

## Complexity analysis and scaling discussion

### Current complexity
Let `C` = total changes, `A` = active jobs on the query date, and `D` = deleted jobs:
- **`getGraphOnDate(date)`**: **`O(C + A log A)` time**, **`O(A)` space**. On every call, it replays all jobs' changes up to `date` (`O(C)`), resolves effective managers, builds the tree, and sorts each manager's direct reports (`O(A log A)`). Memory grows linearly with the active jobs on that date (`O(A)`).
- **`getCompensationRollup(jobId, date)`**: **`O(C + A log A)` time**, **`O(A)` space**. Right now it builds the entire company's org chart on `date` before summing the target manager's subtree, so checking a 1-person team costs the same as checking the CEO.
- **Other methods (for context)**: `getJobOnDate` and `getChangesBetweenDates` only replay the changes for that one job (`O(C_j)`). Startup (`new OrgService`) currently has a hidden `O(D * C)` bottleneck because `detectDeletedManagerOrphans()` runs a full active-org replay once for every deleted job.

### Scaling to 50,000 jobs and 500,000 changes
At 50,000 jobs and 500,000 changes (~10 changes per job), memory isn't the first thing that breaks — 500k change objects only take around 200–350 MB of heap. The real bottlenecks are the startup orphan check and replaying the whole history from day 1 on every query. Four practical changes I would make:
1. **Fix the startup orphan scan**: Replace the per-deletion full replay in `detectDeletedManagerOrphans()` with a single chronological pass that tracks active jobs and direct reports as it goes, cutting startup from `O(D * C)` down to `O(C log C)`.
2. **Periodic snapshots + delta replay**: Save materialized org snapshots at regular intervals (for example, monthly) so a query only replays changes since the nearest prior snapshot instead of starting from day 1. *Trade-off*: extra memory/storage and rebuilding affected snapshots when backdated changes arrive.
3. **Date-bucketed LRU caching**: An org chart only changes on dates that actually have a `Change` record. Snapping any query date back to the most recent change date (`TreeSet.floor(date)`) and using that date as the key in a bounded LRU cache gives high cache hit rates even across arbitrary dates. *Trade-off*: cache memory limits and invalidating cached entries on or after date `T` whenever a backdated change arrives.
4. **Move to an indexed database (e.g., PostgreSQL)**: Once durability, live writes, or multiple companies (multi-tenancy) are needed, keep `changes` as the append-only audit log and maintain an indexed `job_versions(job_id, valid_from, valid_to, ...)` table. Queries then fetch only the rows alive on `date`, and `getCompensationRollup` can query just that manager's subtree (e.g., with a recursive SQL query) instead of loading the whole org — and skip sorting since order doesn't change a sum. *Trade-off*: extra write work to update derived version rows when backdated edits or manager moves happen.

## AI usage
- **Tools used & purpose**: I used **Google Gemini** inside IntelliJ IDEA (via the Antigravity agent) to help set up the Maven build, generate the data models and Gson loader, implement `OrgService`, the CSV exporter, and the interactive CLI, write JUnit tests, and audit the code (exported in `ai-sessions/`). I also used a separate Gemini web chat (which does not have a built-in session export) as a sounding board to double-check the verification answers against the raw JSON, unpack the scaling analysis into plain English, and tighten the wording in `NOTES.md`.
- **Decisions I made vs. delegated**: I worked through the assessment PDF section by section and made the core stack and domain calls myself — stripping Spring Boot down to plain Java + Gson + JUnit 5, keeping Git commits local and incremental, defining the domain rules (logic-only orphan re-parenting, filled-only comp rollups, partial comp/field merging, `(dateA, dateB]` diff boundaries), and deciding what to keep out of scope. I delegated the Java record classes, the custom Gson date/timestamp adapters, the interactive CLI menu and its test harness, the unit/integration test scaffolding, and formalizing the Big-O notation.
- **Where AI was most and least helpful**:
  - *Most helpful*: Writing the custom Gson `Instant` adapter to handle the `+0000` timestamp offsets in the JSON files and running a quick script to confirm every key across all 41 changes and 43 persons was mapped; building out the interactive CLI menu (`AssessmentApplication`) and simulated-input test much faster than typing it by hand; and flagging concrete edge cases during code review — specifically the hidden `O(D * C)` scaling issue in `detectDeletedManagerOrphans()`, same-day `CREATE`/`DELETE` ordering, and the `CREATED_AND_DELETED` lifecycle case.
  - *Least helpful*: Initially building `getChangesBetweenDates` to return only net diffs, which hid the CFO's intermediate `$400,000 → $450,000` same-day raise on Verification Question 6 until I caught it; suggesting extra defensive checks for anomalies that don't appear in the dataset; and dumping a dense, textbook-heavy scaling response (interval trees, tree DP, closure tables, CQRS) when I asked how to optimize `getGraphOnDate` and `getCompensationRollup`.
- **Cases where I corrected or overrode AI output**:
  - Had the agent strip out the `start.spring.io` Spring Boot dependencies to keep the project plain Java, and chose to keep Git initialized locally first rather than creating a remote right away.
  - Stopped right after the JSON loader was built to explicitly tell the agent to surface its assumptions to me as we went so I could review and document them in `NOTES.md`.
  - Updated `getChangesBetweenDates` to return step-by-step `ChangeEvent` history alongside the net diff after checking Verification Question 6.
  - Accepted the real bug fixes from the code review (same-day `CREATE`/`DELETE` ordering, `CREATED_AND_DELETED`, and surfacing deleted-manager orphans), but intentionally skipped adding speculative double-`HIRE`/mismatched-`DEPART` warnings and multi-currency CLI symbols.
  - Pushed back on the overwhelming scaling breakdown and condensed it down to the four practical improvements above.

## Other assumptions and tradeoffs
- **Java 25 & immutable records**: Targeted Java 25 (matching my local JDK) and modeled parsed JSON records and snapshots as immutable Java `record`s so read state stays predictable and safe.
- **Skipped speculative checks**: Left out load-time warnings for double-`HIRE` / mismatched-`DEPART` sequences and multi-currency CLI symbols since neither appears in this dataset; both would be easy to add later for messier inputs.
- **Multi-job headcount edge case**: In this dataset each person holds at most one job at a time, so counting filled seats under a manager matches the distinct headcount (4 for Q4). If a dataset allowed one person to hold multiple concurrent jobs, counting distinct `personId`s would be safer than counting filled seats.
