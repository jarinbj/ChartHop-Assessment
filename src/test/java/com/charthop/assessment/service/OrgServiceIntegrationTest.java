package com.charthop.assessment.service;

import com.charthop.assessment.io.JsonDataLoader;
import com.charthop.assessment.model.Change;
import com.charthop.assessment.model.DataQualityIssue;
import com.charthop.assessment.model.FieldChange;
import com.charthop.assessment.model.JobDiff;
import com.charthop.assessment.model.JobDiff.LifecycleTransition;
import com.charthop.assessment.model.JobSnapshot;
import com.charthop.assessment.model.OrgNode;
import com.charthop.assessment.model.Person;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.io.InputStreamReader;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.List;
import java.util.Objects;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class OrgServiceIntegrationTest {

    private static final String CEO_JOB_ID = "5a13d80dcfed7957fe6c04a2";
    private static final String CTO_JOB_ID = "5a13d80dcfed7957fe6c04a5";
    private static final String CFO_JOB_ID = "5a13d80fcfed7957fe6c0511";
    private static final String SR_ACC_1_JOB_ID = "5fa4589067ea783ee758efc9";
    private static final String SR_ACC_2_OPEN_JOB_ID = "604fb79923bb744ef905b07a";
    private static final String JR_ACC_1_JOB_ID = "5cdc34b777f091381f10d8b7";
    private static final String INTERN_JOB_ID = "60346b34c9bcdc4e7dec3c38";

    private static OrgService orgService;

    @BeforeAll
    static void setUp() {
        JsonDataLoader loader = new JsonDataLoader();
        List<Change> changes = loader.loadChanges(new InputStreamReader(
                Objects.requireNonNull(OrgServiceIntegrationTest.class.getResourceAsStream("/changes.json")),
                StandardCharsets.UTF_8));
        List<Person> persons = loader.loadPersons(new InputStreamReader(
                Objects.requireNonNull(OrgServiceIntegrationTest.class.getResourceAsStream("/persons.json")),
                StandardCharsets.UTF_8));
        orgService = new OrgService(changes, persons);
    }

    @Test
    void recordsPreCreateAndDeletedManagerOrphanDataQualityIssues() {
        List<DataQualityIssue> issues = orgService.getDataQualityIssues();
        assertEquals(3, issues.size());

        assertTrue(issues.stream().anyMatch(i ->
                CFO_JOB_ID.equals(i.jobId())
                        && "5cc733cb69c8aa4637693d34".equals(i.changeId())
                        && LocalDate.of(2016, 3, 21).equals(i.date())));

        assertTrue(issues.stream().anyMatch(i ->
                SR_ACC_1_JOB_ID.equals(i.jobId())
                        && "5aea72efaa13f14226f53e64".equals(i.changeId())
                        && LocalDate.of(2021, 2, 1).equals(i.date())));

        assertTrue(issues.stream().anyMatch(i ->
                SR_ACC_2_OPEN_JOB_ID.equals(i.jobId())
                        && "5aea72efaa13f14226f53e64".equals(i.changeId())
                        && LocalDate.of(2021, 2, 1).equals(i.date())));
    }

    @Test
    void dayOneHasCeoAndUnassignedCtoBothOpenWithCtoDefaultingUnderCeo() {
        LocalDate date = LocalDate.of(2016, 11, 1);

        OrgNode root = orgService.getGraphOnDate(date).orElseThrow();
        assertEquals(CEO_JOB_ID, root.jobId());
        assertTrue(root.open());
        assertEquals(1, root.directReports().size());
        assertEquals(CTO_JOB_ID, root.directReports().getFirst().jobId());

        // Real managerId on CTO is still null until 2016-11-02
        assertNull(orgService.getJobOnDate(CTO_JOB_ID, date).orElseThrow().managerId());

        // Both CEO and CTO are Open on 2016-11-01 -> filled rollup is $0
        assertEquals(0, BigDecimal.ZERO.compareTo(
                orgService.getCompensationRollup(CEO_JOB_ID, date).orElseThrow()));
    }

    @Test
    void announceDateDoesNotHireEarlyAndPreCreateUpdateIsIgnored() {
        // Pre-create date: job does not exist
        assertTrue(orgService.getJobOnDate(CFO_JOB_ID, LocalDate.of(2017, 9, 15)).isEmpty());

        // CREATE date 2017-10-01: managerId is null (pre-create CTO manager update ignored), still Open despite 2017-09-02 announceDate
        JobSnapshot oct1 = orgService.getJobOnDate(CFO_JOB_ID, LocalDate.of(2017, 10, 1)).orElseThrow();
        assertEquals("VP of Finance", oct1.title());
        assertNull(oct1.managerId());
        assertTrue(oct1.isOpen());

        // 2017-10-02: manager set to CEO, still Open
        JobSnapshot oct2 = orgService.getJobOnDate(CFO_JOB_ID, LocalDate.of(2017, 10, 2)).orElseThrow();
        assertEquals(CEO_JOB_ID, oct2.managerId());
        assertTrue(oct2.isOpen());

        // 2017-10-03: Samson Oren hired
        JobSnapshot oct3 = orgService.getJobOnDate(CFO_JOB_ID, LocalDate.of(2017, 10, 3)).orElseThrow();
        assertFalse(oct3.isOpen());
        assertEquals("Samson Oren", oct3.personName());
    }

    @Test
    void cfoSameDayUpdatesTieBreakByCreateAtAndPreserveEquityGrant() {
        JobSnapshot cfo = orgService.getJobOnDate(CFO_JOB_ID, LocalDate.of(2019, 4, 30)).orElseThrow();
        assertEquals("CFO", cfo.title());
        assertEquals(0, BigDecimal.valueOf(450000).compareTo(cfo.comp().base()));
        assertEquals(50000L, cfo.comp().grantShares());
        assertEquals("ISO", cfo.comp().grantType());
        assertEquals("Above average performance", cfo.fields().get("managerNotes"));
    }

    @Test
    void ctoInactiveCompUpdateIsIgnored() {
        JobSnapshot ctoMay15 = orgService.getJobOnDate(CTO_JOB_ID, LocalDate.of(2019, 5, 15)).orElseThrow();
        assertEquals(0, BigDecimal.valueOf(210000).compareTo(ctoMay15.comp().base()));

        JobSnapshot ctoMay30 = orgService.getJobOnDate(CTO_JOB_ID, LocalDate.of(2019, 5, 30)).orElseThrow();
        assertEquals(0, BigDecimal.valueOf(250000).compareTo(ctoMay30.comp().base()));
    }

    @Test
    void filledCompensationRollupBeforeAndAfterJrAccountantDeparture() {
        // 2018-06-01: 8 filled jobs ($986k total), Sr Accountant 2 is Open ($0)
        LocalDate june1 = LocalDate.of(2018, 6, 1);
        assertEquals(0, BigDecimal.valueOf(986000).compareTo(
                orgService.getCompensationRollup(CEO_JOB_ID, june1).orElseThrow()));

        // 2018-06-02: Tabb Osswald departs Jr Accountant 1 ($60k -> Open), but Devi Dardani ($25k) still reports to it
        LocalDate june2 = LocalDate.of(2018, 6, 2);
        JobSnapshot jr1 = orgService.getJobOnDate(JR_ACC_1_JOB_ID, june2).orElseThrow();
        assertTrue(jr1.isOpen());
        assertEquals(0, BigDecimal.valueOf(25000).compareTo(
                orgService.getCompensationRollup(JR_ACC_1_JOB_ID, june2).orElseThrow()));
        assertEquals(0, BigDecimal.valueOf(926000).compareTo(
                orgService.getCompensationRollup(CEO_JOB_ID, june2).orElseThrow()));

        // Open Sr Accountant 2 leaf has $0 filled rollup
        assertEquals(0, BigDecimal.ZERO.compareTo(
                orgService.getCompensationRollup(SR_ACC_2_OPEN_JOB_ID, june2).orElseThrow()));
    }

    @Test
    void cfoDepartThenDeleteReparentsFinanceSubtreeToCeoInLogicOnly() {
        // Jan 15, 2021: CFO departed (Open), still exists in org chart -> CEO filled rollup = $821,000
        LocalDate jan15 = LocalDate.of(2021, 1, 15);
        JobSnapshot cfoOpen = orgService.getJobOnDate(CFO_JOB_ID, jan15).orElseThrow();
        assertTrue(cfoOpen.isOpen());
        assertEquals(0, BigDecimal.valueOf(821000).compareTo(
                orgService.getCompensationRollup(CEO_JOB_ID, jan15).orElseThrow()));

        // Feb 1, 2021: CFO deleted -> 2 Senior Accountants re-parent to CEO in logic, real managerId stays CFO
        LocalDate feb1 = LocalDate.of(2021, 2, 1);
        assertTrue(orgService.getJobOnDate(CFO_JOB_ID, feb1).isEmpty());
        assertTrue(orgService.getCompensationRollup(CFO_JOB_ID, feb1).isEmpty());

        JobSnapshot sr1 = orgService.getJobOnDate(SR_ACC_1_JOB_ID, feb1).orElseThrow();
        assertEquals(CFO_JOB_ID, sr1.managerId(), "Real managerId preserved in JobSnapshot");

        OrgNode root = orgService.getGraphOnDate(feb1).orElseThrow();
        assertEquals(CEO_JOB_ID, root.jobId());
        // Direct reports of CEO: CTO + re-parented Sr Acc 1 + re-parented Sr Acc 2
        assertEquals(3, root.directReports().size());
        assertEquals(List.of(CTO_JOB_ID, SR_ACC_1_JOB_ID, SR_ACC_2_OPEN_JOB_ID),
                root.directReports().stream().map(OrgNode::jobId).toList());

        // Total filled compensation across org stays $821,000 (all 5 active filled finance/accounting + CEO + CTO)
        assertEquals(0, BigDecimal.valueOf(821000).compareTo(
                orgService.getCompensationRollup(CEO_JOB_ID, feb1).orElseThrow()));

        // CSV export contains header + 8 active jobs (CFO omitted), with real + effective manager columns
        String csv = orgService.exportOrgOnDate(feb1);
        String[] lines = csv.split("\n");
        assertEquals(9, lines.length);
        assertTrue(csv.contains(SR_ACC_1_JOB_ID + ",Senior Accountant,Jane Smith," + CFO_JOB_ID + "," + CEO_JOB_ID + ",125000,USD"));
        assertTrue(csv.contains(SR_ACC_2_OPEN_JOB_ID + ",Senior Accountant,Open," + CFO_JOB_ID + "," + CEO_JOB_ID + ",125000,USD"));
        assertTrue(csv.contains(INTERN_JOB_ID + ",Accounting Intern,Devi Dardani," + JR_ACC_1_JOB_ID + "," + JR_ACC_1_JOB_ID + ",25000,USD"));
    }

    @Test
    void getChangesBetweenDatesSummarizesCfoPromotionNotesAndCompRaise() {
        JobDiff diff = orgService.getChangesBetweenDates(
                CFO_JOB_ID, LocalDate.of(2017, 10, 3), LocalDate.of(2019, 4, 30));

        assertEquals(LifecycleTransition.UNCHANGED_ACTIVE, diff.lifecycle());
        assertTrue(diff.hasChanges());
        assertEquals(3, diff.changes().size());
        assertTrue(diff.changes().contains(new FieldChange("title", "VP of Finance", "CFO")));
        assertTrue(diff.changes().contains(
                new FieldChange("comp.base", BigDecimal.valueOf(180000), BigDecimal.valueOf(450000))));
        assertTrue(diff.changes().contains(
                new FieldChange("fields.managerNotes", null, "Above average performance")));
    }
}
