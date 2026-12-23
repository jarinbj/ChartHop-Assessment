package com.charthop.assessment.service;

import com.charthop.assessment.model.Compensation;
import com.charthop.assessment.model.JobSnapshot;

import java.util.List;
import java.util.Map;

public final class OrgCsvExporter {

    public static final String HEADER =
            "job_id,title,person_name,manager_job_id,effective_manager_job_id,base_compensation,currency";

    private OrgCsvExporter() {
    }

    public static String export(List<JobSnapshot> orderedSnapshots, Map<String, String> effectiveManagers) {
        StringBuilder sb = new StringBuilder();
        sb.append(HEADER);
        for (JobSnapshot job : orderedSnapshots) {
            sb.append('\n');
            Compensation comp = job.comp();
            String baseComp = comp != null && comp.base() != null ? comp.base().toPlainString() : "";
            String currency = comp != null && comp.currency() != null ? comp.currency() : "";
            String effectiveManagerId = effectiveManagers.get(job.jobId());

            sb.append(escapeCsv(job.jobId())).append(',')
                    .append(escapeCsv(job.title())).append(',')
                    .append(escapeCsv(job.displayPersonName())).append(',')
                    .append(escapeCsv(job.managerId())).append(',')
                    .append(escapeCsv(effectiveManagerId)).append(',')
                    .append(escapeCsv(baseComp)).append(',')
                    .append(escapeCsv(currency));
        }
        return sb.toString();
    }

    static String escapeCsv(String value) {
        if (value == null) {
            return "";
        }
        boolean needsQuoting = false;
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if (c == ',' || c == '"' || c == '\n' || c == '\r') {
                needsQuoting = true;
                break;
            }
        }
        if (!needsQuoting) {
            return value;
        }
        return "\"" + value.replace("\"", "\"\"") + "\"";
    }
}
