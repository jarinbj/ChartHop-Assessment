package com.charthop.assessment.model;

import com.google.gson.annotations.SerializedName;

import java.time.Instant;
import java.time.LocalDate;

public record Change(
        @SerializedName("_id") String id,
        String jobId,
        ChangeType type,
        LocalDate date,
        LocalDate announceDate,
        ChangeStatus status,
        ChangeData data,
        Instant createAt,
        Instant statusAt
) {
}
