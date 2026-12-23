package com.charthop.assessment.service;

import com.charthop.assessment.io.JsonDataLoader;
import com.charthop.assessment.model.Change;
import com.charthop.assessment.model.ChangeEvent;
import com.charthop.assessment.model.ChangeType;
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
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class VerificationQuestionsTest {

    private static OrgService orgService;

    @BeforeAll
    static void setUp() {
        JsonDataLoader loader = new JsonDataLoader();
        List<Change> changes = loader.loadChanges(new InputStreamReader(
                Objects.requireNonNull(VerificationQuestionsTest.class.getResourceAsStream("/changes.json")),
                StandardCharsets.UTF_8));
        List<Person> persons = loader.loadPersons(new InputStreamReader(
                Objects.requireNonNull(VerificationQuestionsTest.class.getResourceAsStream("/persons.json")),
                StandardCharsets.UTF_8));
        orgService = new OrgService(changes, persons);
    }

    @Test
    void q1_baseSalaryOfJob5a13d80dcfed7957fe6c04a5OnMay5_2019Is210000() {
        JobSnapshot snapshot = orgService
                .getJobOnDate("5a13d80dcfed7957fe6c04a5", LocalDate.of(2019, 5, 5))
                .orElseThrow();

        assertEquals(0, BigDecimal.valueOf(210000).compareTo(snapshot.comp().base()));
        assertEquals("USD", snapshot.comp().currency());
    }

    @Test
    void q2_samsonOrensJobOnApril30_2019() {
        JobSnapshot snapshot = orgService
                .getJobOnDate("5a13d80fcfed7957fe6c0511", LocalDate.of(2019, 4, 30))
                .orElseThrow();

        assertEquals("5a13d80fcfed7957fe6c0511", snapshot.jobId());
        assertEquals("CFO", snapshot.title());
        assertEquals("5a13d80dcfed7957fe6c049d", snapshot.personId());
        assertEquals("Samson Oren", snapshot.personName());
        assertEquals("5a13d80dcfed7957fe6c04a2", snapshot.managerId());
        assertEquals("USD", snapshot.comp().currency());
        assertEquals(0, BigDecimal.valueOf(450000).compareTo(snapshot.comp().base()));
        assertEquals(50000L, snapshot.comp().grantShares());
        assertEquals("ISO", snapshot.comp().grantType());
        assertEquals("Above average performance", snapshot.fields().get("managerNotes"));
    }

    @Test
    void q3_twoOpenJobsExistOnMarch4_2018() {
        LocalDate date = LocalDate.of(2018, 3, 4);

        OrgNode root = orgService.getGraphOnDate(date).orElseThrow();
        List<OrgNode> openNodes = new ArrayList<>();
        collectOpenNodes(root, openNodes);

        assertEquals(2, openNodes.size());
        assertEquals(
                List.of("5fa45867b70e39710762adc5", "604fb79923bb744ef905b07a"),
                openNodes.stream().map(OrgNode::jobId).sorted().toList()
        );
        assertEquals(
                List.of("Junior Accountant", "Senior Accountant"),
                openNodes.stream().map(OrgNode::title).sorted().toList()
        );

        // Also confirm via direct snapshots and CSV export
        assertTrue(orgService.getJobOnDate("5fa45867b70e39710762adc5", date).orElseThrow().isOpen());
        assertTrue(orgService.getJobOnDate("604fb79923bb744ef905b07a", date).orElseThrow().isOpen());

        long openRowsInCsv = orgService.exportOrgOnDate(date).lines()
                .skip(1)
                .filter(line -> line.contains(",Open,"))
                .count();
        assertEquals(2, openRowsInCsv);
    }

    @Test
    void q4_sixJobsAndFourPeopleReportUpToSamsonOrenOnJune15_2018() {
        LocalDate date = LocalDate.of(2018, 6, 15);

        OrgNode root = orgService.getGraphOnDate(date).orElseThrow();
        OrgNode cfoNode = findNode(root, "5a13d80fcfed7957fe6c0511");
        assertEquals("Samson Oren", cfoNode.personName());

        List<OrgNode> descendants = new ArrayList<>();
        collectDescendants(cfoNode, descendants);

        assertEquals(6, descendants.size());

        List<String> people = descendants.stream()
                .filter(node -> !node.open())
                .map(OrgNode::personName)
                .sorted()
                .toList();
        assertEquals(4, people.size());
        assertEquals(List.of("Devi Dardani", "Essie Karlie", "Gabriele Barber", "Jane Smith"), people);
    }

    @Test
    void q5_ceoCompensationRollupOnJune15_2018Is926000() {
        LocalDate date = LocalDate.of(2018, 6, 15);
        BigDecimal total = orgService
                .getCompensationRollup("5a13d80dcfed7957fe6c04a2", date)
                .orElseThrow();

        assertEquals(0, BigDecimal.valueOf(926000).compareTo(total));
    }

    @Test
    void q6_changesOnJob5a13d80fcfed7957fe6c0511BetweenJan1_2018AndMay1_2019() {
        JobDiff diff = orgService.getChangesBetweenDates(
                "5a13d80fcfed7957fe6c0511",
                LocalDate.of(2018, 1, 1),
                LocalDate.of(2019, 5, 1)
        );

        assertEquals(LifecycleTransition.UNCHANGED_ACTIVE, diff.lifecycle());
        assertTrue(diff.hasChanges());
        assertEquals(3, diff.changes().size());
        assertTrue(diff.changes().contains(new FieldChange("title", "VP of Finance", "CFO")));
        assertTrue(diff.changes().contains(
                new FieldChange("comp.base", BigDecimal.valueOf(180000), BigDecimal.valueOf(450000))));
        assertTrue(diff.changes().contains(
                new FieldChange("fields.managerNotes", null, "Above average performance")));

        // Verify chronological change history captures intermediate 400000 -> 450000 and PROMOTION metadata
        List<ChangeEvent> events = diff.events();
        assertEquals(4, events.size());

        assertEquals(LocalDate.of(2018, 2, 1), events.get(0).date());
        assertEquals(ChangeType.UPDATE, events.get(0).type());
        assertEquals("PROMOTION", events.get(0).promotionType());
        assertTrue(events.get(0).fieldChanges().contains(new FieldChange("title", "VP of Finance", "CFO")));

        assertEquals(LocalDate.of(2019, 4, 29), events.get(1).date());
        assertTrue(events.get(1).fieldChanges().contains(
                new FieldChange("fields.managerNotes", null, "Above average performance")));

        assertEquals(LocalDate.of(2019, 4, 30), events.get(2).date());
        assertEquals("5cc733cb69c8aa4637693b8b", events.get(2).changeId());
        assertTrue(events.get(2).fieldChanges().contains(
                new FieldChange("comp.base", BigDecimal.valueOf(180000), BigDecimal.valueOf(400000))));

        assertEquals(LocalDate.of(2019, 4, 30), events.get(3).date());
        assertEquals("5cc733cb69c8aa4637693b8c", events.get(3).changeId());
        assertTrue(events.get(3).fieldChanges().contains(
                new FieldChange("comp.base", BigDecimal.valueOf(400000), BigDecimal.valueOf(450000))));
    }

    private static OrgNode findNode(OrgNode node, String jobId) {
        if (jobId.equals(node.jobId())) {
            return node;
        }
        for (OrgNode child : node.directReports()) {
            OrgNode found = findNode(child, jobId);
            if (found != null) {
                return found;
            }
        }
        return null;
    }

    private static void collectDescendants(OrgNode node, List<OrgNode> out) {
        for (OrgNode child : node.directReports()) {
            out.add(child);
            collectDescendants(child, out);
        }
    }

    private static void collectOpenNodes(OrgNode node, List<OrgNode> out) {
        if (node.open()) {
            out.add(node);
        }
        for (OrgNode child : node.directReports()) {
            collectOpenNodes(child, out);
        }
    }
}
