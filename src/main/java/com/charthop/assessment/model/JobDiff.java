package com.charthop.assessment.model;

import java.time.LocalDate;
import java.util.List;

public record JobDiff(
        String jobId,
        LocalDate fromDate,
        LocalDate toDate,
        LifecycleTransition lifecycle,
        List<FieldChange> changes
) {
    public enum LifecycleTransition {
        UNCHANGED_ACTIVE,
        CREATED,
        DELETED,
        NOT_EXISTENT
    }

    public JobDiff {
        changes = changes == null ? List.of() : List.copyOf(changes);
    }

    public boolean hasChanges() {
        return lifecycle == LifecycleTransition.CREATED
                || lifecycle == LifecycleTransition.DELETED
                || !changes.isEmpty();
    }
}
