package com.charthop.assessment.service;

import com.charthop.assessment.model.Change;
import com.charthop.assessment.model.ChangeData;
import com.charthop.assessment.model.ChangeEvent;
import com.charthop.assessment.model.ChangeStatus;
import com.charthop.assessment.model.ChangeType;
import com.charthop.assessment.model.Compensation;
import com.charthop.assessment.model.DataQualityIssue;
import com.charthop.assessment.model.DataQualityIssue.Severity;
import com.charthop.assessment.model.FieldChange;
import com.charthop.assessment.model.JobDiff;
import com.charthop.assessment.model.JobDiff.LifecycleTransition;
import com.charthop.assessment.model.JobSnapshot;
import com.charthop.assessment.model.OrgNode;
import com.charthop.assessment.model.Person;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import java.util.logging.Logger;

public class OrgService {

    private static final Logger LOGGER = Logger.getLogger(OrgService.class.getName());

    private static final Comparator<Change> CHANGE_ORDER = Comparator
            .comparing(Change::date, Comparator.nullsLast(Comparator.naturalOrder()))
            .thenComparingInt(OrgService::lifecycleRank)
            .thenComparing(Change::createAt, Comparator.nullsLast(Comparator.naturalOrder()))
            .thenComparing(Change::id, Comparator.nullsLast(Comparator.naturalOrder()));

    private static int lifecycleRank(Change change) {
        if (change == null || change.type() == null) {
            return 1;
        }
        return switch (change.type()) {
            case CREATE -> 0;
            case DELETE -> 2;
            case UPDATE, HIRE, DEPART -> 1;
        };
    }

    private final Map<String, Person> personsById;
    private final Map<String, List<Change>> validChangesByJobId;
    private final Map<String, LocalDate> createDateByJobId;
    private final List<DataQualityIssue> dataQualityIssues;

    public OrgService(List<Change> changes, List<Person> persons) {
        Objects.requireNonNull(changes, "changes must not be null");
        Objects.requireNonNull(persons, "persons must not be null");

        List<DataQualityIssue> issues = new ArrayList<>();
        this.personsById = indexPersons(persons, issues);

        Map<String, List<Change>> grouped = new LinkedHashMap<>();
        for (Change change : changes) {
            if (change == null) {
                recordIssue(issues, Severity.WARNING, null, null, null, "Encountered null change entry; skipped");
                continue;
            }
            if (change.status() != ChangeStatus.ACTIVE) {
                continue;
            }
            if (change.jobId() == null || change.date() == null || change.type() == null) {
                recordIssue(issues, Severity.ERROR, change.jobId(), change.id(), change.date(),
                        "Active change is missing required jobId, date, or type; skipped");
                continue;
            }
            grouped.computeIfAbsent(change.jobId(), k -> new ArrayList<>()).add(change);
        }

        Map<String, List<Change>> sanitizedByJob = new LinkedHashMap<>();
        Map<String, LocalDate> createDates = new HashMap<>();

        for (Map.Entry<String, List<Change>> entry : grouped.entrySet()) {
            String jobId = entry.getKey();
            List<Change> jobChanges = entry.getValue();
            jobChanges.sort(CHANGE_ORDER);

            int firstCreateIdx = -1;
            for (int i = 0; i < jobChanges.size(); i++) {
                if (jobChanges.get(i).type() == ChangeType.CREATE) {
                    firstCreateIdx = i;
                    break;
                }
            }

            if (firstCreateIdx == -1) {
                recordIssue(issues, Severity.WARNING, jobId, null, jobChanges.getFirst().date(),
                        "Job has no active CREATE change; all " + jobChanges.size() + " change(s) ignored");
                continue;
            }

            LocalDate createDate = jobChanges.get(firstCreateIdx).date();
            List<Change> valid = new ArrayList<>();
            LocalDate deletedDate = null;

            for (int i = 0; i < jobChanges.size(); i++) {
                Change change = jobChanges.get(i);
                if (i < firstCreateIdx) {
                    recordIssue(issues, Severity.WARNING, jobId, change.id(), change.date(),
                            "Change of type " + change.type() + " occurs before job CREATE date "
                                    + createDate + "; ignored");
                    continue;
                }
                if (deletedDate != null) {
                    recordIssue(issues, Severity.WARNING, jobId, change.id(), change.date(),
                            "Change of type " + change.type() + " occurs after job DELETE date "
                                    + deletedDate + "; ignored");
                    continue;
                }
                valid.add(change);
                if (change.type() == ChangeType.DELETE) {
                    deletedDate = change.date();
                }
            }

            sanitizedByJob.put(jobId, List.copyOf(valid));
            createDates.put(jobId, createDate);
        }

        this.validChangesByJobId = Collections.unmodifiableMap(sanitizedByJob);
        this.createDateByJobId = Collections.unmodifiableMap(createDates);
        detectDeletedManagerOrphans(issues);
        this.dataQualityIssues = List.copyOf(issues);
    }

    private void detectDeletedManagerOrphans(List<DataQualityIssue> issues) {
        for (Map.Entry<String, List<Change>> entry : validChangesByJobId.entrySet()) {
            String deletedJobId = entry.getKey();
            List<Change> jobChanges = entry.getValue();
            Change deleteChange = jobChanges.getLast();
            if (deleteChange.type() != ChangeType.DELETE) {
                continue;
            }
            LocalDate deleteDate = deleteChange.date();
            Map<String, JobSnapshot> activeOnDelete = getActiveJobsOnDate(deleteDate);
            for (JobSnapshot activeJob : activeOnDelete.values()) {
                if (deletedJobId.equals(activeJob.managerId())) {
                    recordIssue(issues, Severity.WARNING, activeJob.jobId(), deleteChange.id(), deleteDate,
                            "Manager job " + deletedJobId + " was deleted on " + deleteDate
                                    + " while job " + activeJob.jobId()
                                    + " still reports to it; re-parented to nearest living ancestor in reporting logic");
                }
            }
        }
    }

    public List<DataQualityIssue> getDataQualityIssues() {
        return dataQualityIssues;
    }

    public Optional<JobSnapshot> getJobOnDate(String jobId, LocalDate date) {
        Objects.requireNonNull(jobId, "jobId must not be null");
        Objects.requireNonNull(date, "date must not be null");

        List<Change> jobChanges = validChangesByJobId.get(jobId);
        if (jobChanges == null || jobChanges.isEmpty()) {
            return Optional.empty();
        }
        return replayJob(jobId, jobChanges, date);
    }

    public Optional<OrgNode> getGraphOnDate(LocalDate date) {
        Objects.requireNonNull(date, "date must not be null");

        Map<String, JobSnapshot> activeJobs = getActiveJobsOnDate(date);
        if (activeJobs.isEmpty()) {
            return Optional.empty();
        }

        String ceoId = findCeoRootId(activeJobs);
        if (ceoId == null) {
            return Optional.empty();
        }

        Map<String, String> effectiveManagers = resolveEffectiveManagers(activeJobs, ceoId, date);
        Map<String, List<String>> childrenByManager = buildChildrenIndex(activeJobs, effectiveManagers);

        Set<String> visited = new HashSet<>();
        return Optional.of(buildOrgNode(ceoId, activeJobs, childrenByManager, visited));
    }

    public JobDiff getChangesBetweenDates(String jobId, LocalDate dateA, LocalDate dateB) {
        Objects.requireNonNull(jobId, "jobId must not be null");
        Objects.requireNonNull(dateA, "dateA must not be null");
        Objects.requireNonNull(dateB, "dateB must not be null");
        if (dateA.isAfter(dateB)) {
            throw new IllegalArgumentException(
                    "dateA (" + dateA + ") must not be after dateB (" + dateB + ")");
        }

        List<Change> jobChanges = validChangesByJobId.get(jobId);
        if (jobChanges == null || jobChanges.isEmpty()) {
            return new JobDiff(jobId, dateA, dateB, LifecycleTransition.NOT_EXISTENT, List.of(), List.of());
        }

        MutableJobState state = new MutableJobState();
        JobSnapshot beforeSnapshot = null;
        boolean capturedBefore = false;
        List<ChangeEvent> events = new ArrayList<>();

        for (Change change : jobChanges) {
            if (change.date().isAfter(dateB)) {
                break;
            }
            if (!capturedBefore && change.date().isAfter(dateA)) {
                beforeSnapshot = state.toSnapshot(jobId, this::resolvePersonName);
                capturedBefore = true;
            }

            if (!capturedBefore) {
                state.apply(change);
            } else {
                JobSnapshot stepBefore = state.toSnapshot(jobId, this::resolvePersonName);
                state.apply(change);
                JobSnapshot stepAfter = state.toSnapshot(jobId, this::resolvePersonName);
                List<FieldChange> stepChanges = computeFieldChanges(stepBefore, stepAfter);
                ChangeData data = change.data();
                events.add(new ChangeEvent(
                        change.id(),
                        change.date(),
                        change.createAt(),
                        change.type(),
                        data != null ? data.promotionType() : null,
                        data != null ? data.departType() : null,
                        stepChanges
                ));
            }
        }

        if (!capturedBefore) {
            beforeSnapshot = state.toSnapshot(jobId, this::resolvePersonName);
        }
        JobSnapshot afterSnapshot = state.toSnapshot(jobId, this::resolvePersonName);

        if (beforeSnapshot == null && afterSnapshot == null) {
            LifecycleTransition lifecycle = events.isEmpty()
                    ? LifecycleTransition.NOT_EXISTENT
                    : LifecycleTransition.CREATED_AND_DELETED;
            return new JobDiff(jobId, dateA, dateB, lifecycle, List.of(), events);
        }

        LifecycleTransition lifecycle;
        if (beforeSnapshot == null) {
            lifecycle = LifecycleTransition.CREATED;
        } else if (afterSnapshot == null) {
            lifecycle = LifecycleTransition.DELETED;
        } else {
            lifecycle = LifecycleTransition.UNCHANGED_ACTIVE;
        }

        List<FieldChange> netChanges = computeFieldChanges(beforeSnapshot, afterSnapshot);
        return new JobDiff(jobId, dateA, dateB, lifecycle, netChanges, events);
    }

    public Optional<BigDecimal> getCompensationRollup(String jobId, LocalDate date) {
        Objects.requireNonNull(jobId, "jobId must not be null");
        Objects.requireNonNull(date, "date must not be null");

        Map<String, JobSnapshot> activeJobs = getActiveJobsOnDate(date);
        if (!activeJobs.containsKey(jobId)) {
            return Optional.empty();
        }

        String ceoId = findCeoRootId(activeJobs);
        Map<String, String> effectiveManagers = resolveEffectiveManagers(activeJobs, ceoId, date);
        Map<String, List<String>> childrenByManager = buildChildrenIndex(activeJobs, effectiveManagers);

        BigDecimal total = BigDecimal.ZERO;
        String expectedCurrency = null;
        Set<String> visited = new HashSet<>();
        Deque<String> queue = new ArrayDeque<>();
        queue.add(jobId);

        while (!queue.isEmpty()) {
            String currentId = queue.poll();
            if (!visited.add(currentId)) {
                continue;
            }
            JobSnapshot snapshot = activeJobs.get(currentId);
            if (snapshot == null) {
                continue;
            }

            if (!snapshot.isOpen() && snapshot.comp() != null && snapshot.comp().base() != null) {
                String currency = snapshot.comp().currency();
                if (currency != null) {
                    if (expectedCurrency == null) {
                        expectedCurrency = currency;
                    } else if (!expectedCurrency.equals(currency)) {
                        throw new IllegalStateException(
                                "Mixed currencies encountered in compensation rollup: "
                                        + expectedCurrency + " and " + currency);
                    }
                }
                total = total.add(snapshot.comp().base());
            }

            // Always traverse through Open positions so filled reports beneath them are included
            for (String childId : childrenByManager.getOrDefault(currentId, List.of())) {
                if (!visited.contains(childId)) {
                    queue.add(childId);
                }
            }
        }

        return Optional.of(total);
    }

    public String exportOrgOnDate(LocalDate date) {
        Objects.requireNonNull(date, "date must not be null");

        Map<String, JobSnapshot> activeJobs = getActiveJobsOnDate(date);
        if (activeJobs.isEmpty()) {
            return OrgCsvExporter.HEADER;
        }

        String ceoId = findCeoRootId(activeJobs);
        Map<String, String> effectiveManagers = resolveEffectiveManagers(activeJobs, ceoId, date);
        Map<String, List<String>> childrenByManager = buildChildrenIndex(activeJobs, effectiveManagers);

        List<JobSnapshot> ordered = new ArrayList<>(activeJobs.size());
        Set<String> visited = new HashSet<>();

        if (ceoId != null) {
            collectPreOrder(ceoId, activeJobs, childrenByManager, visited, ordered);
        }

        // Defensive fallback for any disconnected nodes (e.g., pathological cycles without a root)
        List<String> remaining = new ArrayList<>();
        for (String jobId : activeJobs.keySet()) {
            if (!visited.contains(jobId)) {
                remaining.add(jobId);
            }
        }
        Collections.sort(remaining);
        for (String jobId : remaining) {
            collectPreOrder(jobId, activeJobs, childrenByManager, visited, ordered);
        }

        return OrgCsvExporter.export(ordered, effectiveManagers);
    }

    private Map<String, Person> indexPersons(List<Person> persons, List<DataQualityIssue> issues) {
        Map<String, Person> index = new HashMap<>();
        for (Person person : persons) {
            if (person == null || person.id() == null) {
                recordIssue(issues, Severity.WARNING, null, null, null,
                        "Encountered null person or person without _id; skipped");
                continue;
            }
            if (index.containsKey(person.id())) {
                recordIssue(issues, Severity.WARNING, null, person.id(), null,
                        "Duplicate person _id encountered; keeping latest record");
            }
            index.put(person.id(), person);
        }
        return Collections.unmodifiableMap(index);
    }

    private Optional<JobSnapshot> replayJob(String jobId, List<Change> jobChanges, LocalDate date) {
        MutableJobState state = new MutableJobState();
        for (Change change : jobChanges) {
            if (change.date().isAfter(date)) {
                break;
            }
            state.apply(change);
            if (state.deleted) {
                return Optional.empty();
            }
        }
        return Optional.ofNullable(state.toSnapshot(jobId, this::resolvePersonName));
    }

    private static final class MutableJobState {
        private boolean created;
        private boolean deleted;
        private String title;
        private String personId;
        private String managerId;
        private Compensation comp;
        private final Map<String, Object> fields = new LinkedHashMap<>();

        private void apply(Change change) {
            switch (change.type()) {
                case CREATE -> {
                    created = true;
                    ChangeData data = change.data();
                    if (data != null) {
                        if (data.title() != null) {
                            title = data.title();
                        }
                        if (data.managerId() != null) {
                            managerId = data.managerId();
                        }
                        if (data.personId() != null) {
                            personId = data.personId();
                        }
                        comp = mergeCompensation(comp, data.comp());
                        mergeFields(fields, data.fields());
                    }
                }
                case UPDATE -> {
                    ChangeData data = change.data();
                    if (data != null) {
                        if (data.title() != null) {
                            title = data.title();
                        }
                        if (data.managerId() != null) {
                            managerId = data.managerId();
                        }
                        comp = mergeCompensation(comp, data.comp());
                        mergeFields(fields, data.fields());
                    }
                }
                case HIRE -> {
                    ChangeData data = change.data();
                    if (data != null && data.personId() != null) {
                        personId = data.personId();
                    }
                }
                case DEPART -> personId = null;
                case DELETE -> deleted = true;
            }
        }

        private JobSnapshot toSnapshot(String jobId, java.util.function.Function<String, String> personNameResolver) {
            if (!created || deleted) {
                return null;
            }
            return new JobSnapshot(jobId, title, personId, personNameResolver.apply(personId), managerId, comp, fields);
        }
    }

    private String resolvePersonName(String personId) {
        if (personId == null) {
            return null;
        }
        Person person = personsById.get(personId);
        if (person == null) {
            LOGGER.warning("Referenced personId " + personId + " not found in persons data");
            return "Unknown (" + personId + ")";
        }
        return person.fullName();
    }

    private Map<String, JobSnapshot> getActiveJobsOnDate(LocalDate date) {
        Map<String, JobSnapshot> active = new LinkedHashMap<>();
        for (Map.Entry<String, List<Change>> entry : validChangesByJobId.entrySet()) {
            replayJob(entry.getKey(), entry.getValue(), date)
                    .ifPresent(snapshot -> active.put(entry.getKey(), snapshot));
        }
        return active;
    }

    private String findCeoRootId(Map<String, JobSnapshot> activeJobs) {
        if (activeJobs.isEmpty()) {
            return null;
        }

        Comparator<JobSnapshot> rootOrder = Comparator
                .comparing((JobSnapshot j) -> createDateByJobId.getOrDefault(j.jobId(), LocalDate.MAX))
                .thenComparing(JobSnapshot::jobId);

        // 1. Prefer active job with managerId == null and title == "CEO"
        Optional<JobSnapshot> explicitCeo = activeJobs.values().stream()
                .filter(j -> j.managerId() == null && "CEO".equalsIgnoreCase(j.title()))
                .min(rootOrder);
        if (explicitCeo.isPresent()) {
            return explicitCeo.get().jobId();
        }

        // 2. Fallback: earliest-created active job with managerId == null
        Optional<JobSnapshot> earliestRoot = activeJobs.values().stream()
                .filter(j -> j.managerId() == null)
                .min(rootOrder);
        if (earliestRoot.isPresent()) {
            return earliestRoot.get().jobId();
        }

        // 3. Pathological fallback: active job titled CEO, or earliest-created active job
        return activeJobs.values().stream()
                .filter(j -> "CEO".equalsIgnoreCase(j.title()))
                .min(rootOrder)
                .or(() -> activeJobs.values().stream().min(rootOrder))
                .map(JobSnapshot::jobId)
                .orElse(null);
    }

    /**
     * Resolves effective reporting managers purely in query/reporting logic without mutating JobSnapshot data.
     * - The CEO root always resolves to null (explicitly prevented from self-parenting).
     * - Non-CEO jobs with null managerId default to the CEO root.
     * - Non-CEO jobs whose manager was deleted/inactive walk up the manager's last known ancestor chain
     *   to the nearest living ancestor, falling back to the CEO root if none is found.
     */
    private Map<String, String> resolveEffectiveManagers(
            Map<String, JobSnapshot> activeJobs,
            String ceoId,
            LocalDate date
    ) {
        Map<String, String> effectiveManagers = new HashMap<>();

        for (JobSnapshot job : activeJobs.values()) {
            String jobId = job.jobId();
            if (jobId.equals(ceoId)) {
                effectiveManagers.put(jobId, null);
                continue;
            }

            String recordedManagerId = job.managerId();
            if (recordedManagerId == null) {
                effectiveManagers.put(jobId, ceoId);
                continue;
            }

            if (activeJobs.containsKey(recordedManagerId) && !recordedManagerId.equals(jobId)) {
                effectiveManagers.put(jobId, recordedManagerId);
                continue;
            }

            // Walk up last known manager chain to find nearest living ancestor
            String resolved = findNearestLivingAncestor(jobId, recordedManagerId, activeJobs, date);
            if (resolved == null || resolved.equals(jobId)) {
                resolved = ceoId;
            }
            LOGGER.fine("Re-parented job " + jobId + " on " + date + " from inactive/missing manager "
                    + recordedManagerId + " to effective manager " + resolved);
            effectiveManagers.put(jobId, resolved);
        }

        return effectiveManagers;
    }

    private String findNearestLivingAncestor(
            String originJobId,
            String startManagerId,
            Map<String, JobSnapshot> activeJobs,
            LocalDate date
    ) {
        Set<String> visited = new HashSet<>();
        visited.add(originJobId);
        String current = startManagerId;

        while (current != null && visited.add(current)) {
            if (activeJobs.containsKey(current)) {
                return current;
            }
            current = findLastKnownManagerId(current, date);
        }
        return null;
    }

    private String findLastKnownManagerId(String jobId, LocalDate date) {
        List<Change> jobChanges = validChangesByJobId.get(jobId);
        if (jobChanges == null) {
            return null;
        }
        String managerId = null;
        for (Change change : jobChanges) {
            if (change.date().isAfter(date)) {
                break;
            }
            if ((change.type() == ChangeType.CREATE || change.type() == ChangeType.UPDATE)
                    && change.data() != null
                    && change.data().managerId() != null) {
                managerId = change.data().managerId();
            }
        }
        return managerId;
    }

    private Map<String, List<String>> buildChildrenIndex(
            Map<String, JobSnapshot> activeJobs,
            Map<String, String> effectiveManagers
    ) {
        Map<String, List<String>> children = new HashMap<>();
        for (String jobId : activeJobs.keySet()) {
            String managerId = effectiveManagers.get(jobId);
            if (managerId != null && !managerId.equals(jobId) && activeJobs.containsKey(managerId)) {
                children.computeIfAbsent(managerId, k -> new ArrayList<>()).add(jobId);
            }
        }
        for (List<String> list : children.values()) {
            Collections.sort(list);
        }
        return children;
    }

    private OrgNode buildOrgNode(
            String jobId,
            Map<String, JobSnapshot> activeJobs,
            Map<String, List<String>> childrenByManager,
            Set<String> visited
    ) {
        visited.add(jobId);
        JobSnapshot job = activeJobs.get(jobId);
        List<OrgNode> directReports = new ArrayList<>();
        for (String childId : childrenByManager.getOrDefault(jobId, List.of())) {
            if (!visited.contains(childId)) {
                directReports.add(buildOrgNode(childId, activeJobs, childrenByManager, visited));
            }
        }
        return new OrgNode(
                job.jobId(),
                job.title(),
                job.personId(),
                job.displayPersonName(),
                job.isOpen(),
                directReports
        );
    }

    private void collectPreOrder(
            String jobId,
            Map<String, JobSnapshot> activeJobs,
            Map<String, List<String>> childrenByManager,
            Set<String> visited,
            List<JobSnapshot> result
    ) {
        if (!visited.add(jobId)) {
            return;
        }
        JobSnapshot job = activeJobs.get(jobId);
        if (job != null) {
            result.add(job);
        }
        for (String childId : childrenByManager.getOrDefault(jobId, List.of())) {
            collectPreOrder(childId, activeJobs, childrenByManager, visited, result);
        }
    }

    private static Compensation mergeCompensation(Compensation current, Compensation update) {
        if (update == null) {
            return current;
        }
        if (current == null) {
            return update;
        }
        return new Compensation(
                update.currency() != null ? update.currency() : current.currency(),
                update.base() != null ? update.base() : current.base(),
                update.grantShares() != null ? update.grantShares() : current.grantShares(),
                update.grantType() != null ? update.grantType() : current.grantType()
        );
    }

    private static void mergeFields(Map<String, Object> target, Map<String, Object> update) {
        if (update != null) {
            target.putAll(update);
        }
    }

    private static List<FieldChange> computeFieldChanges(JobSnapshot before, JobSnapshot after) {
        List<FieldChange> changes = new ArrayList<>();

        addIfChanged(changes, "title",
                before != null ? before.title() : null,
                after != null ? after.title() : null);
        addIfChanged(changes, "personId",
                before != null ? before.personId() : null,
                after != null ? after.personId() : null);
        addIfChanged(changes, "personName",
                before != null ? before.displayPersonName() : null,
                after != null ? after.displayPersonName() : null);
        addIfChanged(changes, "managerId",
                before != null ? before.managerId() : null,
                after != null ? after.managerId() : null);

        Compensation beforeComp = before != null ? before.comp() : null;
        Compensation afterComp = after != null ? after.comp() : null;

        addIfChanged(changes, "comp.currency",
                beforeComp != null ? beforeComp.currency() : null,
                afterComp != null ? afterComp.currency() : null);
        addBigDecimalIfChanged(changes, "comp.base",
                beforeComp != null ? beforeComp.base() : null,
                afterComp != null ? afterComp.base() : null);
        addIfChanged(changes, "comp.grantShares",
                beforeComp != null ? beforeComp.grantShares() : null,
                afterComp != null ? afterComp.grantShares() : null);
        addIfChanged(changes, "comp.grantType",
                beforeComp != null ? beforeComp.grantType() : null,
                afterComp != null ? afterComp.grantType() : null);

        Map<String, Object> beforeFields = before != null ? before.fields() : Collections.emptyMap();
        Map<String, Object> afterFields = after != null ? after.fields() : Collections.emptyMap();
        Set<String> allFieldKeys = new TreeSet<>();
        allFieldKeys.addAll(beforeFields.keySet());
        allFieldKeys.addAll(afterFields.keySet());
        for (String key : allFieldKeys) {
            addIfChanged(changes, "fields." + key, beforeFields.get(key), afterFields.get(key));
        }

        return changes;
    }

    private static void addIfChanged(List<FieldChange> changes, String field, Object before, Object after) {
        if (!Objects.equals(before, after)) {
            changes.add(new FieldChange(field, before, after));
        }
    }

    private static void addBigDecimalIfChanged(
            List<FieldChange> changes,
            String field,
            BigDecimal before,
            BigDecimal after
    ) {
        boolean equal = (before == null && after == null)
                || (before != null && after != null && before.compareTo(after) == 0);
        if (!equal) {
            changes.add(new FieldChange(field, before, after));
        }
    }

    private static void recordIssue(
            List<DataQualityIssue> issues,
            Severity severity,
            String jobId,
            String changeId,
            LocalDate date,
            String message
    ) {
        issues.add(new DataQualityIssue(severity, jobId, changeId, date, message));
        if (severity == Severity.ERROR) {
            LOGGER.severe("[DataQuality] job=" + jobId + " change=" + changeId + " date=" + date + ": " + message);
        } else {
            LOGGER.warning("[DataQuality] job=" + jobId + " change=" + changeId + " date=" + date + ": " + message);
        }
    }
}
