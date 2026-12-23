package com.charthop.assessment.model;

import java.util.Map;

public record ChangeData(
        String title,
        String promotionType,
        String managerId,
        String personId,
        String departType,
        Compensation comp,
        Map<String, Object> fields
) {
}
