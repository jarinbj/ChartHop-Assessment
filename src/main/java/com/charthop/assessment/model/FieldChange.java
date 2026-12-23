package com.charthop.assessment.model;

public record FieldChange(
        String field,
        Object before,
        Object after
) {
}
