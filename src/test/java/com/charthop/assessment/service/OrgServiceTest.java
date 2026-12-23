package com.charthop.assessment.service;

import com.charthop.assessment.model.*;
import com.charthop.assessment.model.JobDiff.LifecycleTransition;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class OrgServiceTest {

    private static final Instant T1 = Instant.parse("2020-01-01T10:00:00.000Z");
    private static final Instant T2 = Instant.parse("2020-01-01T10:00:00.001Z");

    private static Person person(String id, String first, String last) {
        return new Person(id, new Name(first, last), T1);
    }

    private static Change createJob(String id, String jobId, String date, String title, Compensation comp) {
        return new Change(id, jobId, ChangeType.CREATE, LocalDate.parse(date), null, ChangeStatus.ACTIVE,
                new ChangeData(title, null, null, null, null, comp, null), T1, null);
    }

    private static Change hire(String id, String jobId, String date, String personId) {
        return new Change(id, jobId, ChangeType.HIRE, LocalDate.parse(date), null, ChangeStatus.ACTIVE,
                new ChangeData(null, null, null, personId, null, null, null), T1, null);
    }

    private static Change depart(String id, String jobId, String date, String personId) {
        return new Change(id, jobId, ChangeType.DEPART, LocalDate.parse(date), null, ChangeStatus.ACTIVE,
                new ChangeData(null, null, null, personId, "VOLUNTARY", null, null), T1, null);
    }

    private static Change deleteJob(String id, String jobId, String date) {
        return new Change(id, jobId, ChangeType.DELETE, LocalDate.parse(date), null, ChangeStatus.ACTIVE,
                null, T1, null);
    }

    private static Change updateManager(String id, String jobId, String date, String managerId) {
        return new Change(id, jobId, ChangeType.UPDATE, LocalDate.parse(date), null, ChangeStatus.ACTIVE,
                new ChangeData(null, null, managerId, null, null, null, null), T1, null);
    }

    private static Compensation usd(long base) {
        return new Compensation("USD", BigDecimal.valueOf(base), null, null);
    }

    @Test
    void sortsOutOfOrderChangesAndTieBreaksSameDayByCreateAt() {
        List<Change> changes = List.of(
                new Change("c3", "j1", ChangeType.UPDATE, LocalDate.of(2020, 5, 1), null, ChangeStatus.ACTIVE,
                        new ChangeData(null, null, null, null, null, usd(450000), null), T2, null),
                new Change("c2", "j1", ChangeType.UPDATE, LocalDate.of(2020, 5, 1), null, ChangeStatus.ACTIVE,
                        new ChangeData(null, null, null, null, null, usd(400000), null), T1, null),
                createJob("c1", "j1", "2020-01-01", "CFO",
                        new Compensation("USD", BigDecimal.valueOf(200000), 50000L, "ISO"))
        );

        OrgService service = new OrgService(changes, List.of());
        JobSnapshot snap = service.getJobOnDate("j1", LocalDate.of(2020, 5, 1)).orElseThrow();

        assertEquals(0, BigDecimal.valueOf(450000).compareTo(snap.comp().base()));
        // Partial comp merge preserves prior grantShares & grantType
        assertEquals(50000L, snap.comp().grantShares());
        assertEquals("ISO", snap.comp().grantType());
    }

    @Test
    void filtersInactiveChanges() {
        List<Change> changes = List.of(
                createJob("c1", "j1", "2020-01-01", "CTO", usd(210000)),
                new Change("c2", "j1", ChangeType.UPDATE, LocalDate.of(2020, 2, 1), null, ChangeStatus.INACTIVE,
                        new ChangeData(null, null, null, null, null, usd(100000), null), T1, T2)
        );

        OrgService service = new OrgService(changes, List.of());
        JobSnapshot snap = service.getJobOnDate("j1", LocalDate.of(2020, 2, 15)).orElseThrow();
        assertEquals(0, BigDecimal.valueOf(210000).compareTo(snap.comp().base()));
    }

    @Test
    void ignoresPreCreateAndPostDeleteChangesAndRecordsDataQualityIssues() {
        List<Change> changes = List.of(
                updateManager("pre", "j1", "2019-01-01", "wrong-mgr"),
                createJob("c1", "j1", "2020-01-01", "VP", usd(180000)),
                deleteJob("del", "j1", "2020-06-01"),
                new Change("post", "j1", ChangeType.UPDATE, LocalDate.of(2020, 7, 1), null, ChangeStatus.ACTIVE,
                        new ChangeData("Zombie Title", null, null, null, null, null, null), T1, null)
        );

        OrgService service = new OrgService(changes, List.of());

        assertTrue(service.getJobOnDate("j1", LocalDate.of(2019, 6, 1)).isEmpty());
        JobSnapshot createdSnap = service.getJobOnDate("j1", LocalDate.of(2020, 1, 1)).orElseThrow();
        assertNull(createdSnap.managerId(), "Pre-CREATE manager update must be ignored");
        assertTrue(service.getJobOnDate("j1", LocalDate.of(2020, 6, 1)).isEmpty());
        assertTrue(service.getJobOnDate("j1", LocalDate.of(2020, 8, 1)).isEmpty());

        List<DataQualityIssue> issues = service.getDataQualityIssues();
        assertEquals(2, issues.size());
        assertTrue(issues.stream().anyMatch(i -> "pre".equals(i.changeId())));
        assertTrue(issues.stream().anyMatch(i -> "post".equals(i.changeId())));
    }

    @Test
    void mergesPartialCustomFieldsAcrossUpdates() {
        List<Change> changes = List.of(
                createJob("c1", "j1", "2020-01-01", "VP", usd(150000)),
                new Change("c2", "j1", ChangeType.UPDATE, LocalDate.of(2020, 2, 1), null, ChangeStatus.ACTIVE,
                        new ChangeData(null, null, null, null, null, null, Map.of("notes", "Initial", "tier", "A")),
                        T1, null),
                new Change("c3", "j1", ChangeType.UPDATE, LocalDate.of(2020, 3, 1), null, ChangeStatus.ACTIVE,
                        new ChangeData(null, null, null, null, null, null, Map.of("notes", "Updated")),
                        T1, null)
        );

        OrgService service = new OrgService(changes, List.of());
        JobSnapshot snap = service.getJobOnDate("j1", LocalDate.of(2020, 3, 1)).orElseThrow();
        assertEquals("Updated", snap.fields().get("notes"));
        assertEquals("A", snap.fields().get("tier"));
    }

    @Test
    void reparentsDeletedManagerInLogicOnlyAndNeverSelfParentsCeo() {
        List<Person> persons = List.of(
                person("p-ceo", "Alice", "CEO"),
                person("p-vp", "Bob", "VP"),
                person("p-ic", "Carol", "IC")
        );
        List<Change> changes = List.of(
                createJob("c1", "ceo", "2020-01-01", "CEO", usd(300000)),
                hire("h1", "ceo", "2020-01-01", "p-ceo"),
                createJob("c2", "vp", "2020-01-01", "VP", usd(200000)),
                updateManager("m2", "vp", "2020-01-02", "ceo"),
                hire("h2", "vp", "2020-01-02", "p-vp"),
                createJob("c3", "ic", "2020-01-01", "Engineer", usd(100000)),
                updateManager("m3", "ic", "2020-01-02", "vp"),
                hire("h3", "ic", "2020-01-02", "p-ic"),
                deleteJob("d2", "vp", "2020-06-01")
        );

        OrgService service = new OrgService(changes, persons);

        // On 2020-01-01, vp and ic have null managerId -> default to CEO in logic, CEO never self-parents
        OrgNode day1Graph = service.getGraphOnDate(LocalDate.of(2020, 1, 1)).orElseThrow();
        assertEquals("ceo", day1Graph.jobId());
        assertEquals(2, day1Graph.directReports().size());
        assertTrue(day1Graph.directReports().stream().noneMatch(n -> "ceo".equals(n.jobId())));
        assertNull(service.getJobOnDate("ic", LocalDate.of(2020, 1, 1)).orElseThrow().managerId());

        // On 2020-06-01, vp is deleted -> ic re-parents to CEO in logic, while JobSnapshot keeps real managerId="vp"
        LocalDate afterDelete = LocalDate.of(2020, 6, 1);
        JobSnapshot icSnap = service.getJobOnDate("ic", afterDelete).orElseThrow();
        assertEquals("vp", icSnap.managerId(), "Real recorded managerId must be preserved in JobSnapshot");

        OrgNode graph = service.getGraphOnDate(afterDelete).orElseThrow();
        assertEquals("ceo", graph.jobId());
        assertEquals(1, graph.directReports().size());
        assertEquals("ic", graph.directReports().getFirst().jobId());

        // Rollup includes CEO + re-parented IC
        assertEquals(0, BigDecimal.valueOf(400000).compareTo(
                service.getCompensationRollup("ceo", afterDelete).orElseThrow()));

        // CSV preserves real manager_job_id="vp" AND resolved effective_manager_job_id="ceo"
        String csv = service.exportOrgOnDate(afterDelete);
        assertTrue(csv.contains("ic,Engineer,Carol IC,vp,ceo,100000,USD"));

        // Deleted-manager orphan is surfaced in data quality issues
        assertTrue(service.getDataQualityIssues().stream()
                .anyMatch(i -> "ic".equals(i.jobId()) && "d2".equals(i.changeId())));
    }

    @Test
    void ordersSameDayCreateFirstAndDeleteLastRegardlessOfCreateAt() {
        List<Change> changes = List.of(
                // UPDATE on same day with EARLIER createAt than CREATE
                new Change("u1", "j1", ChangeType.UPDATE, LocalDate.of(2020, 1, 1), null, ChangeStatus.ACTIVE,
                        new ChangeData(null, null, null, null, null, usd(120000), null), T1, null),
                new Change("c1", "j1", ChangeType.CREATE, LocalDate.of(2020, 1, 1), null, ChangeStatus.ACTIVE,
                        new ChangeData("Engineer", null, null, null, null, usd(100000), null), T2, null),
                // DELETE on same day with EARLIER createAt than UPDATE
                new Change("d1", "j1", ChangeType.DELETE, LocalDate.of(2020, 6, 1), null, ChangeStatus.ACTIVE,
                        null, T1, null),
                new Change("u2", "j1", ChangeType.UPDATE, LocalDate.of(2020, 6, 1), null, ChangeStatus.ACTIVE,
                        new ChangeData("Senior Engineer", null, null, null, null, null, null), T2, null)
        );

        OrgService service = new OrgService(changes, List.of());

        assertTrue(service.getDataQualityIssues().isEmpty(),
                "Same-day CREATE+UPDATE and UPDATE+DELETE should not be flagged as out-of-lifecycle");
        JobSnapshot jan1 = service.getJobOnDate("j1", LocalDate.of(2020, 1, 1)).orElseThrow();
        assertEquals(0, BigDecimal.valueOf(120000).compareTo(jan1.comp().base()));
        assertTrue(service.getJobOnDate("j1", LocalDate.of(2020, 6, 1)).isEmpty());
    }

    @Test
    void getChangesBetweenDatesReportsCreatedAndDeletedLifecycle() {
        List<Change> changes = List.of(
                createJob("c1", "j1", "2020-02-01", "Temp Role", usd(90000)),
                deleteJob("d1", "j1", "2020-03-01")
        );

        OrgService service = new OrgService(changes, List.of());
        JobDiff diff = service.getChangesBetweenDates("j1", LocalDate.of(2020, 1, 1), LocalDate.of(2020, 4, 1));

        assertEquals(LifecycleTransition.CREATED_AND_DELETED, diff.lifecycle());
        assertTrue(diff.hasChanges());
        assertTrue(diff.changes().isEmpty());
        assertEquals(2, diff.events().size());
        assertEquals(ChangeType.CREATE, diff.events().get(0).type());
        assertEquals(ChangeType.DELETE, diff.events().get(1).type());
    }

    @Test
    void compensationRollupCountsFilledOnlyWhileTraversingThroughOpenManagers() {
        List<Person> persons = List.of(
                person("p-ceo", "Alice", "CEO"),
                person("p-mgr", "Bob", "Manager"),
                person("p-intern", "Dana", "Intern")
        );
        List<Change> changes = List.of(
                createJob("c1", "ceo", "2020-01-01", "CEO", usd(300000)),
                hire("h1", "ceo", "2020-01-01", "p-ceo"),
                createJob("c2", "mgr", "2020-01-01", "Manager", usd(150000)),
                updateManager("m2", "mgr", "2020-01-01", "ceo"),
                hire("h2", "mgr", "2020-01-01", "p-mgr"),
                depart("dep2", "mgr", "2020-03-01", "p-mgr"),
                createJob("c3", "open-leaf", "2020-01-01", "Open Role", usd(120000)),
                updateManager("m3", "open-leaf", "2020-01-01", "ceo"),
                createJob("c4", "intern", "2020-01-01", "Intern", usd(40000)),
                updateManager("m4", "intern", "2020-01-01", "mgr"),
                hire("h4", "intern", "2020-01-01", "p-intern")
        );

        OrgService service = new OrgService(changes, persons);
        LocalDate march = LocalDate.of(2020, 3, 15);

        // CEO ($300k) + Open Manager ($0, traversed!) + Filled Intern ($40k) + Open Leaf ($0) = $340k
        assertEquals(0, BigDecimal.valueOf(340000).compareTo(
                service.getCompensationRollup("ceo", march).orElseThrow()));

        // Calling rollup directly on Open Manager still picks up Filled Intern ($40k)
        assertEquals(0, BigDecimal.valueOf(40000).compareTo(
                service.getCompensationRollup("mgr", march).orElseThrow()));

        // Calling rollup on Open leaf returns Optional.of(0)
        assertEquals(0, BigDecimal.ZERO.compareTo(
                service.getCompensationRollup("open-leaf", march).orElseThrow()));

        // Calling rollup on unknown job returns Optional.empty()
        assertTrue(service.getCompensationRollup("missing", march).isEmpty());
    }

    @Test
    void handlesReportingCyclesSafelyWithoutInfiniteRecursion() {
        List<Person> persons = List.of(
                person("p1", "One", "User"),
                person("p2", "Two", "User")
        );
        List<Change> changes = List.of(
                createJob("c1", "j1", "2020-01-01", "CEO", usd(100000)),
                hire("h1", "j1", "2020-01-01", "p1"),
                createJob("c2", "j2", "2020-01-01", "A", usd(50000)),
                hire("h2", "j2", "2020-01-01", "p2"),
                createJob("c3", "j3", "2020-01-01", "B", usd(60000)),
                updateManager("m2", "j2", "2020-01-02", "j3"),
                updateManager("m3", "j3", "2020-01-02", "j2")
        );

        OrgService service = new OrgService(changes, persons);
        LocalDate d = LocalDate.of(2020, 1, 5);

        assertTrue(service.getGraphOnDate(d).isPresent());
        assertEquals(0, BigDecimal.valueOf(50000).compareTo(
                service.getCompensationRollup("j2", d).orElseThrow()));
        String csv = service.exportOrgOnDate(d);
        assertEquals(4, csv.split("\n").length); // header + 3 jobs
    }

    @Test
    void getChangesBetweenDatesHandlesLifecycleAndFieldDiffsAndValidation() {
        List<Person> persons = List.of(person("p1", "Jane", "Doe"));
        List<Change> changes = List.of(
                createJob("c1", "j1", "2020-02-01", "VP", usd(180000)),
                hire("h1", "j1", "2020-02-05", "p1"),
                new Change("u1", "j1", ChangeType.UPDATE, LocalDate.of(2020, 3, 1), null, ChangeStatus.ACTIVE,
                        new ChangeData("SVP", "PROMOTION", null, null, null, usd(220000), null), T1, null),
                deleteJob("d1", "j1", "2020-06-01")
        );

        OrgService service = new OrgService(changes, persons);

        assertThrows(IllegalArgumentException.class, () ->
                service.getChangesBetweenDates("j1", LocalDate.of(2020, 3, 1), LocalDate.of(2020, 2, 1)));

        JobDiff notExistent = service.getChangesBetweenDates("j1", LocalDate.of(2020, 1, 1), LocalDate.of(2020, 1, 15));
        assertEquals(LifecycleTransition.NOT_EXISTENT, notExistent.lifecycle());
        assertFalse(notExistent.hasChanges());

        JobDiff created = service.getChangesBetweenDates("j1", LocalDate.of(2020, 1, 1), LocalDate.of(2020, 2, 1));
        assertEquals(LifecycleTransition.CREATED, created.lifecycle());
        assertTrue(created.hasChanges());

        JobDiff promoted = service.getChangesBetweenDates("j1", LocalDate.of(2020, 2, 1), LocalDate.of(2020, 3, 1));
        assertEquals(LifecycleTransition.UNCHANGED_ACTIVE, promoted.lifecycle());
        assertTrue(promoted.changes().contains(new FieldChange("title", "VP", "SVP")));
        assertTrue(promoted.changes().contains(new FieldChange("personName", "Open", "Jane Doe")));
        assertTrue(promoted.changes().contains(
                new FieldChange("comp.base", BigDecimal.valueOf(180000), BigDecimal.valueOf(220000))));

        JobDiff deleted = service.getChangesBetweenDates("j1", LocalDate.of(2020, 3, 1), LocalDate.of(2020, 6, 1));
        assertEquals(LifecycleTransition.DELETED, deleted.lifecycle());
        assertTrue(deleted.hasChanges());
        assertEquals(1, deleted.events().size());
        assertEquals(ChangeType.DELETE, deleted.events().getFirst().type());
    }

    @Test
    void getChangesBetweenDatesRecordsRoundTripIntermediateEvents() {
        List<Person> persons = List.of(person("p1", "Jane", "Doe"));
        List<Change> changes = List.of(
                createJob("c1", "j1", "2020-01-01", "Analyst", usd(80000)),
                hire("h1", "j1", "2020-02-01", "p1"),
                depart("d1", "j1", "2020-03-01", "p1")
        );

        OrgService service = new OrgService(changes, persons);
        JobDiff diff = service.getChangesBetweenDates("j1", LocalDate.of(2020, 1, 15), LocalDate.of(2020, 3, 15));

        assertEquals(LifecycleTransition.UNCHANGED_ACTIVE, diff.lifecycle());
        assertTrue(diff.changes().isEmpty(), "Net state returned to Open");
        assertEquals(2, diff.events().size(), "Intermediate HIRE and DEPART events are preserved");
        assertEquals(ChangeType.HIRE, diff.events().get(0).type());
        assertEquals(ChangeType.DEPART, diff.events().get(1).type());
        assertEquals("VOLUNTARY", diff.events().get(1).departType());
        assertTrue(diff.hasChanges());
    }

    @Test
    void csvExporterEscapesCommasQuotesAndNewlines() {
        List<Person> persons = List.of(person("p1", "Jane \"J\"", "O'Connor, Jr."));
        List<Change> changes = List.of(
                createJob("c1", "ceo", "2020-01-01", "CEO, Founder\nBoard Chair", usd(250000)),
                hire("h1", "ceo", "2020-01-01", "p1")
        );

        OrgService service = new OrgService(changes, persons);
        String csv = service.exportOrgOnDate(LocalDate.of(2020, 1, 1));

        assertEquals(
                OrgCsvExporter.HEADER + "\n"
                        + "ceo,\"CEO, Founder\nBoard Chair\",\"Jane \"\"J\"\" O'Connor, Jr.\",,,250000,USD",
                csv
        );
    }

    @Test
    void multiHopDeletedManagersReparentToNearestLivingAncestorOrCeo() {
        List<Person> persons = List.of(
                person("p-ceo", "Alice", "CEO"),
                person("p-ic", "Carol", "IC")
        );
        List<Change> changes = List.of(
                createJob("c1", "ceo", "2020-01-01", "CEO", usd(300000)),
                hire("h1", "ceo", "2020-01-01", "p-ceo"),
                createJob("c2", "vp", "2020-01-01", "VP", usd(200000)),
                updateManager("m2", "vp", "2020-01-01", "ceo"),
                createJob("c3", "dir", "2020-01-01", "Director", usd(160000)),
                updateManager("m3", "dir", "2020-01-01", "vp"),
                createJob("c4", "ic", "2020-01-01", "Engineer", usd(100000)),
                updateManager("m4", "ic", "2020-01-01", "dir"),
                hire("h4", "ic", "2020-01-01", "p-ic"),
                // Both Director and VP are deleted; IC must walk 2 hops to reach CEO
                deleteJob("d2", "vp", "2020-06-01"),
                deleteJob("d3", "dir", "2020-06-01")
        );

        OrgService service = new OrgService(changes, persons);
        LocalDate date = LocalDate.of(2020, 6, 15);

        OrgNode root = service.getGraphOnDate(date).orElseThrow();
        assertEquals("ceo", root.jobId());
        assertEquals(1, root.directReports().size());
        assertEquals("ic", root.directReports().getFirst().jobId());
        assertEquals("dir", service.getJobOnDate("ic", date).orElseThrow().managerId());
        assertEquals(0, BigDecimal.valueOf(400000).compareTo(
                service.getCompensationRollup("ceo", date).orElseThrow()));
    }

    @Test
    void compensationRollupThrowsOnMixedCurrencies() {
        List<Person> persons = List.of(
                person("p1", "Alice", "CEO"),
                person("p2", "Hans", "CTO")
        );
        List<Change> changes = List.of(
                createJob("c1", "ceo", "2020-01-01", "CEO", usd(300000)),
                hire("h1", "ceo", "2020-01-01", "p1"),
                createJob("c2", "cto", "2020-01-01", "CTO",
                        new Compensation("EUR", BigDecimal.valueOf(200000), null, null)),
                updateManager("m2", "cto", "2020-01-01", "ceo"),
                hire("h2", "cto", "2020-01-01", "p2")
        );

        OrgService service = new OrgService(changes, persons);
        assertThrows(IllegalStateException.class,
                () -> service.getCompensationRollup("ceo", LocalDate.of(2020, 1, 1)));
    }

    @Test
    void handlesCorruptRecordsMissingCreateMissingPersonAndDuplicatePersonIds() {
        List<Person> persons = List.of(
                person("p1", "Old", "Name"),
                person("p1", "New", "Name")
        );
        List<Change> changes = List.of(
                // Job with no CREATE at all -> ignored with WARNING
                updateManager("no-create", "orphan-job", "2020-01-01", "ceo"),
                // Active change with null type (e.g. unknown enum deserialized by Gson) -> ERROR & skipped
                new Change("bad-enum", "ceo", null, LocalDate.of(2020, 1, 2), null, ChangeStatus.ACTIVE,
                        new ChangeData("Bad", null, null, null, null, null, null), T1, null),
                // Valid job hired to a missing personId -> graceful fallback
                createJob("c1", "ceo", "2020-01-01", "CEO", usd(250000)),
                hire("h1", "ceo", "2020-01-01", "missing-person-id"),
                createJob("c2", "cto", "2020-01-01", "CTO", usd(200000)),
                updateManager("m2", "cto", "2020-01-01", "ceo"),
                hire("h2", "cto", "2020-01-01", "p1")
        );

        OrgService service = new OrgService(changes, persons);
        LocalDate date = LocalDate.of(2020, 1, 5);

        assertTrue(service.getJobOnDate("orphan-job", date).isEmpty());
        assertEquals("Unknown (missing-person-id)",
                service.getJobOnDate("ceo", date).orElseThrow().personName());
        assertEquals("New Name",
                service.getJobOnDate("cto", date).orElseThrow().personName());

        List<DataQualityIssue> issues = service.getDataQualityIssues();
        assertTrue(issues.stream().anyMatch(i ->
                i.severity() == DataQualityIssue.Severity.ERROR && "bad-enum".equals(i.changeId())));
        assertTrue(issues.stream().anyMatch(i -> "orphan-job".equals(i.jobId())));
        assertTrue(issues.stream().anyMatch(i -> "p1".equals(i.changeId())));
    }

    @Test
    void getChangesBetweenDatesEnforcesHalfOpenBoundarySameDateAndBigDecimalScale() {
        List<Change> changes = List.of(
                createJob("c1", "j1", "2020-01-01", "VP",
                        new Compensation("USD", new BigDecimal("100000"), null, null)),
                new Change("u1", "j1", ChangeType.UPDATE, LocalDate.of(2020, 2, 1), null, ChangeStatus.ACTIVE,
                        new ChangeData("SVP", null, null, null, null, null, null), T1, null),
                new Change("u2", "j1", ChangeType.UPDATE, LocalDate.of(2020, 3, 1), null, ChangeStatus.ACTIVE,
                        new ChangeData(null, null, null, null, null,
                                new Compensation("USD", new BigDecimal("100000.00"), null, null), null), T1, null)
        );

        OrgService service = new OrgService(changes, List.of());

        // Same date -> no changes, no events
        JobDiff sameDay = service.getChangesBetweenDates("j1", LocalDate.of(2020, 2, 1), LocalDate.of(2020, 2, 1));
        assertEquals(LifecycleTransition.UNCHANGED_ACTIVE, sameDay.lifecycle());
        assertFalse(sameDay.hasChanges());
        assertTrue(sameDay.events().isEmpty());

        // Half-open (2020-02-01, 2020-03-01]: title change on 2020-02-01 is in "before" state, NOT in diff;
        // 100000 vs 100000.00 is numerically equal so net field changes is empty while event is recorded
        JobDiff halfOpen = service.getChangesBetweenDates("j1", LocalDate.of(2020, 2, 1), LocalDate.of(2020, 3, 1));
        assertTrue(halfOpen.changes().isEmpty(), "Title change on dateA belongs to before state and 100000 == 100000.00");
        assertEquals(1, halfOpen.events().size());
        assertEquals("u2", halfOpen.events().getFirst().changeId());
    }

    @Test
    void returnsEmptyGraphAndHeaderOnlyCsvBeforeAnyJobExists() {
        OrgService service = new OrgService(
                List.of(createJob("c1", "ceo", "2020-05-01", "CEO", usd(250000))),
                List.of()
        );

        LocalDate beforeOrg = LocalDate.of(2019, 1, 1);
        assertTrue(service.getGraphOnDate(beforeOrg).isEmpty());
        assertEquals(OrgCsvExporter.HEADER, service.exportOrgOnDate(beforeOrg));
    }
}
