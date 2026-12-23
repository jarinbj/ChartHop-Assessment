package com.charthop.assessment.model;

import java.time.LocalDate;
import java.util.List;

public record JobDiff(
        String jobId,
        LocalDate fromDate,
        LocalDate toDate,
        LifecycleTransition lifecycle,
        List<FieldChange> changes,
        List<ChangeEvent> events
) {
    public enum LifecycleTransition {
        UNCHANGED_ACTIVE,
        CREATED,
        DELETED,
        CREATED_AND_DELETED,
        NOT_EXISTENT
    }

    public JobDiff {
        changes = changes == null ? List.of() : List.copyOf(changes);
        events = events == null ? List.of() : List.copyOf(events);
    }

    public boolean hasChanges() {
        return lifecycle == LifecycleTransition.CREATED
                || lifecycle == LifecycleTransition.DELETED
                || lifecycle == LifecycleTransition.CREATED_AND_DELETED
                || !changes.isEmpty()
                || !events.isEmpty();
    }
}
