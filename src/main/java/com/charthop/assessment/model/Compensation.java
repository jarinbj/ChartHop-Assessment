package com.charthop.assessment.model;

import java.math.BigDecimal;

public record Compensation(
        String currency,
        BigDecimal base,
        Long grantShares,
        String grantType
) {
}
