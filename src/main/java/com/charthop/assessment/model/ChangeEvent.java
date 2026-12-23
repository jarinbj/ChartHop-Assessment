package com.charthop.assessment.model;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

public record ChangeEvent(
        String changeId,
        LocalDate date,
        Instant createAt,
        ChangeType type,
        String promotionType,
        String departType,
        List<FieldChange> fieldChanges
) {
    public ChangeEvent {
        fieldChanges = fieldChanges == null ? List.of() : List.copyOf(fieldChanges);
    }
}
