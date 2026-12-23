package com.charthop.assessment.model;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

public record JobSnapshot(
        String jobId,
        String title,
        String personId,
        String personName,
        String managerId,
        Compensation comp,
        Map<String, Object> fields
) {
    public JobSnapshot {
        fields = fields == null || fields.isEmpty()
                ? Collections.emptyMap()
                : Collections.unmodifiableMap(new LinkedHashMap<>(fields));
    }

    public boolean isOpen() {
        return personId == null;
    }

    public String displayPersonName() {
        return isOpen() ? "Open" : personName;
    }
}
