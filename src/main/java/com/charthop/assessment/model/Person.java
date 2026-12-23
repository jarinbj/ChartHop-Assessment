package com.charthop.assessment.model;

import com.google.gson.annotations.SerializedName;

import java.time.Instant;

public record Person(
        @SerializedName("_id") String id,
        Name name,
        Instant createAt
) {
    public String fullName() {
        return name != null ? name.fullName() : "";
    }
}
