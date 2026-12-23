package com.charthop.assessment.model;

import java.time.LocalDate;

public record DataQualityIssue(
        Severity severity,
        String jobId,
        String changeId,
        LocalDate date,
        String message
) {
    public enum Severity {
        WARNING,
        ERROR
    }
}
