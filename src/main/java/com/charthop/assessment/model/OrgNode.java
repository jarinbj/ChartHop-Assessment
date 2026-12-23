package com.charthop.assessment.model;

import java.util.List;

public record OrgNode(
        String jobId,
        String title,
        String personId,
        String personName,
        boolean open,
        List<OrgNode> directReports
) {
    public OrgNode {
        directReports = directReports == null ? List.of() : List.copyOf(directReports);
    }
}
