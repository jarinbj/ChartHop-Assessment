package com.charthop.assessment;

import com.charthop.assessment.io.JsonDataLoader;
import com.charthop.assessment.model.Change;
import com.charthop.assessment.model.ChangeEvent;
import com.charthop.assessment.model.Compensation;
import com.charthop.assessment.model.DataQualityIssue;
import com.charthop.assessment.model.FieldChange;
import com.charthop.assessment.model.JobDiff;
import com.charthop.assessment.model.JobSnapshot;
import com.charthop.assessment.model.OrgNode;
import com.charthop.assessment.model.Person;
import com.charthop.assessment.service.OrgService;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.PrintStream;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.text.NumberFormat;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.List;
import java.util.Locale;
import java.util.Optional;

public class AssessmentApplication {

    private final JsonDataLoader dataLoader;
    private final BufferedReader in;
    private final PrintStream out;
    private OrgService orgService;

    public AssessmentApplication(InputStream inputStream, PrintStream outputStream) {
        this.dataLoader = new JsonDataLoader();
        this.in = new BufferedReader(new InputStreamReader(inputStream, StandardCharsets.UTF_8));
        this.out = outputStream;
    }

    public static void main(String[] args) throws IOException {
        AssessmentApplication app = new AssessmentApplication(System.in, System.out);
        if (args.length >= 2) {
            app.loadData(Path.of(args[0]), Path.of(args[1]));
        } else {
            app.promptAndLoadData();
        }
        app.runMenuLoop();
    }

    public OrgService loadData(Path changesPath, Path personsPath) throws IOException {
        List<Change> changes = dataLoader.loadChanges(changesPath);
        List<Person> persons = dataLoader.loadPersons(personsPath);
        this.orgService = new OrgService(changes, persons);

        out.printf("Loaded %d changes and %d persons.%n", changes.size(), persons.size());
        List<DataQualityIssue> issues = orgService.getDataQualityIssues();
        if (!issues.isEmpty()) {
            out.printf("Detected %d data quality issue(s) (select option 6 to view details).%n", issues.size());
        }
        return this.orgService;
    }

    void setOrgService(OrgService orgService) {
        this.orgService = orgService;
    }

    public void runMenuLoop() throws IOException {
        while (true) {
            if (orgService == null) {
                if (!promptAndLoadData()) {
                    out.println("Goodbye.");
                    return;
                }
            }

            printMenu();
            String choice = readLine("Select an option: ");
            if (choice == null) {
                return;
            }
            choice = choice.trim();

            switch (choice) {
                case "1" -> handleGetJobOnDate();
                case "2" -> handleGetGraphOnDate();
                case "3" -> handleGetChangesBetweenDates();
                case "4" -> handleGetCompensationRollup();
                case "5" -> handleExportOrgOnDate();
                case "6" -> handleShowDataQualityIssues();
                case "7" -> promptAndLoadData();
                case "0", "q", "quit", "exit" -> {
                    out.println("Goodbye.");
                    return;
                }
                default -> out.println("Unknown option: " + choice);
            }
        }
    }

    private boolean promptAndLoadData() throws IOException {
        Path defaultChanges = detectDefaultPath("changes.json");
        Path defaultPersons = detectDefaultPath("persons.json");

        while (true) {
            String changesPrompt = defaultChanges != null
                    ? "Path to changes.json [Enter for " + defaultChanges + "]: "
                    : "Path to changes.json: ";
            String changesInput = readLine(changesPrompt);
            if (changesInput == null) {
                return false;
            }
            changesInput = changesInput.trim();
            if (changesInput.equalsIgnoreCase("exit") || changesInput.equalsIgnoreCase("quit")) {
                return false;
            }
            Path changesPath = changesInput.isEmpty() && defaultChanges != null
                    ? defaultChanges
                    : Path.of(changesInput);

            String personsPrompt = defaultPersons != null
                    ? "Path to persons.json [Enter for " + defaultPersons + "]: "
                    : "Path to persons.json: ";
            String personsInput = readLine(personsPrompt);
            if (personsInput == null) {
                return false;
            }
            personsInput = personsInput.trim();
            if (personsInput.equalsIgnoreCase("exit") || personsInput.equalsIgnoreCase("quit")) {
                return false;
            }
            Path personsPath = personsInput.isEmpty() && defaultPersons != null
                    ? defaultPersons
                    : Path.of(personsInput);

            try {
                loadData(changesPath, personsPath);
                return true;
            } catch (Exception e) {
                out.println("Failed to load data: " + e.getMessage());
                if (orgService != null) {
                    out.println("Keeping previously loaded dataset.");
                    return true;
                }
            }
        }
    }

    private static Path detectDefaultPath(String filename) {
        Path local = Path.of(filename);
        if (Files.isRegularFile(local)) {
            return local;
        }
        Path parent = Path.of("..", filename);
        if (Files.isRegularFile(parent)) {
            return parent.normalize();
        }
        Path bundled = Path.of("src", "test", "resources", filename);
        if (Files.isRegularFile(bundled)) {
            return bundled;
        }
        return null;
    }

    private void printMenu() {
        out.println();
        out.println("=== ChartHop Org Explorer ===");
        out.println("1. Get job on date              (getJobOnDate)");
        out.println("2. Get org chart on date        (getGraphOnDate)");
        out.println("3. Get job changes between dates (getChangesBetweenDates)");
        out.println("4. Get compensation rollup      (getCompensationRollup)");
        out.println("5. Export org CSV on date       (exportOrgOnDate)");
        out.println("6. Show data quality issues");
        out.println("7. Reload JSON data");
        out.println("0. Exit");
    }

    private void handleGetJobOnDate() throws IOException {
        String jobId = promptNonEmpty("Job ID: ");
        if (jobId == null) {
            return;
        }
        LocalDate date = promptDate("Date (YYYY-MM-DD): ");
        if (date == null) {
            return;
        }

        Optional<JobSnapshot> snapshotOpt = orgService.getJobOnDate(jobId, date);
        if (snapshotOpt.isEmpty()) {
            out.printf("No active job found for '%s' on %s.%n", jobId, date);
            return;
        }

        JobSnapshot job = snapshotOpt.get();
        out.println();
        out.println("Job Snapshot (" + date + "):");
        out.println("  Job ID:     " + job.jobId());
        out.println("  Title:      " + nullSafe(job.title()));
        out.println("  Person:     " + job.displayPersonName()
                + (job.personId() != null ? " (" + job.personId() + ")" : ""));
        out.println("  Manager ID: " + (job.managerId() != null ? job.managerId() : "(none)"));
        Compensation comp = job.comp();
        if (comp != null) {
            out.println("  Base Comp:  " + formatMoney(comp.base())
                    + (comp.currency() != null ? " " + comp.currency() : ""));
            if (comp.grantShares() != null || comp.grantType() != null) {
                out.println("  Equity:     " + nullSafe(comp.grantShares())
                        + (comp.grantType() != null ? " (" + comp.grantType() + ")" : ""));
            }
        }
        if (!job.fields().isEmpty()) {
            out.println("  Fields:     " + job.fields());
        }
    }

    private void handleGetGraphOnDate() throws IOException {
        LocalDate date = promptDate("Date (YYYY-MM-DD): ");
        if (date == null) {
            return;
        }

        Optional<OrgNode> rootOpt = orgService.getGraphOnDate(date);
        if (rootOpt.isEmpty()) {
            out.printf("No active org chart found on %s.%n", date);
            return;
        }

        out.println();
        out.println("Org Chart (" + date + "):");
        printOrgTree(rootOpt.get(), "", true, true);
    }

    private void printOrgTree(OrgNode node, String prefix, boolean isLast, boolean isRoot) {
        String connector = isRoot ? "" : (isLast ? "+-- " : "|-- ");
        out.printf("%s%s%s - %s [%s]%n",
                prefix,
                connector,
                nullSafe(node.title()),
                node.personName(),
                node.jobId());

        String childPrefix = isRoot ? "" : prefix + (isLast ? "    " : "|   ");
        List<OrgNode> reports = node.directReports();
        for (int i = 0; i < reports.size(); i++) {
            printOrgTree(reports.get(i), childPrefix, i == reports.size() - 1, false);
        }
    }

    private void handleGetChangesBetweenDates() throws IOException {
        String jobId = promptNonEmpty("Job ID: ");
        if (jobId == null) {
            return;
        }
        LocalDate dateA = promptDate("Start date (YYYY-MM-DD): ");
        if (dateA == null) {
            return;
        }
        LocalDate dateB = promptDate("End date (YYYY-MM-DD): ");
        if (dateB == null) {
            return;
        }

        try {
            JobDiff diff = orgService.getChangesBetweenDates(jobId, dateA, dateB);
            out.println();
            out.printf("Changes for '%s' (%s -> %s):%n", diff.jobId(), diff.fromDate(), diff.toDate());
            out.println("  Lifecycle: " + diff.lifecycle());
            out.println("  Net field changes:");
            if (diff.changes().isEmpty()) {
                out.println("    (none)");
            } else {
                for (FieldChange change : diff.changes()) {
                    out.printf("    - %s: %s -> %s%n",
                            change.field(),
                            formatDiffValue(change.before()),
                            formatDiffValue(change.after()));
                }
            }
            if (!diff.events().isEmpty()) {
                out.printf("  Change history (%d event(s)):%n", diff.events().size());
                for (ChangeEvent event : diff.events()) {
                    StringBuilder meta = new StringBuilder();
                    if (event.promotionType() != null) {
                        meta.append(" [").append(event.promotionType()).append("]");
                    }
                    if (event.departType() != null) {
                        meta.append(" [").append(event.departType()).append("]");
                    }
                    out.printf("    * %s %s%s (id=%s)%n",
                            event.date(), event.type(), meta, event.changeId());
                    for (FieldChange fc : event.fieldChanges()) {
                        out.printf("        %s: %s -> %s%n",
                                fc.field(),
                                formatDiffValue(fc.before()),
                                formatDiffValue(fc.after()));
                    }
                }
            }
        } catch (IllegalArgumentException e) {
            out.println("Error: " + e.getMessage());
        }
    }

    private void handleGetCompensationRollup() throws IOException {
        String jobId = promptNonEmpty("Job ID: ");
        if (jobId == null) {
            return;
        }
        LocalDate date = promptDate("Date (YYYY-MM-DD): ");
        if (date == null) {
            return;
        }

        try {
            Optional<BigDecimal> rollupOpt = orgService.getCompensationRollup(jobId, date);
            if (rollupOpt.isEmpty()) {
                out.printf("No active job found for '%s' on %s.%n", jobId, date);
            } else {
                out.printf("Total filled base compensation rollup for '%s' on %s: %s%n",
                        jobId, date, formatMoney(rollupOpt.get()));
            }
        } catch (IllegalStateException e) {
            out.println("Error: " + e.getMessage());
        }
    }

    private void handleExportOrgOnDate() throws IOException {
        LocalDate date = promptDate("Date (YYYY-MM-DD): ");
        if (date == null) {
            return;
        }

        String csv = orgService.exportOrgOnDate(date);
        String outPath = readLine("Output CSV file path [Enter to print to console]: ");
        if (outPath == null) {
            return;
        }
        outPath = outPath.trim();
        if (outPath.isEmpty()) {
            out.println();
            out.println(csv);
        } else {
            try {
                Path target = Path.of(outPath);
                if (target.getParent() != null) {
                    Files.createDirectories(target.getParent());
                }
                Files.writeString(target, csv + System.lineSeparator(), StandardCharsets.UTF_8);
                out.println("Exported org CSV to " + target.toAbsolutePath());
            } catch (IOException e) {
                out.println("Failed to write CSV file: " + e.getMessage());
            }
        }
    }

    private void handleShowDataQualityIssues() {
        List<DataQualityIssue> issues = orgService.getDataQualityIssues();
        out.println();
        if (issues.isEmpty()) {
            out.println("No data quality issues recorded.");
            return;
        }
        out.printf("Data Quality Issues (%d):%n", issues.size());
        for (DataQualityIssue issue : issues) {
            out.printf("  [%s] job=%s change=%s date=%s: %s%n",
                    issue.severity(),
                    nullSafe(issue.jobId()),
                    nullSafe(issue.changeId()),
                    nullSafe(issue.date()),
                    issue.message());
        }
    }

    private String promptNonEmpty(String prompt) throws IOException {
        String value = readLine(prompt);
        if (value == null) {
            return null;
        }
        value = value.trim();
        if (value.isEmpty()) {
            out.println("Input cannot be empty.");
            return null;
        }
        return value;
    }

    private LocalDate promptDate(String prompt) throws IOException {
        String value = readLine(prompt);
        if (value == null) {
            return null;
        }
        try {
            return LocalDate.parse(value.trim());
        } catch (DateTimeParseException e) {
            out.println("Invalid date format. Please use YYYY-MM-DD.");
            return null;
        }
    }

    private String readLine(String prompt) throws IOException {
        out.print(prompt);
        out.flush();
        return in.readLine();
    }

    private static String formatMoney(BigDecimal amount) {
        if (amount == null) {
            return "(none)";
        }
        NumberFormat formatter = NumberFormat.getCurrencyInstance(Locale.US);
        if (amount.stripTrailingZeros().scale() <= 0) {
            formatter.setMaximumFractionDigits(0);
        }
        return formatter.format(amount);
    }

    private static String formatDiffValue(Object value) {
        if (value == null) {
            return "(none)";
        }
        if (value instanceof BigDecimal bd) {
            return bd.toPlainString();
        }
        return value.toString();
    }

    private static String nullSafe(Object value) {
        return value != null ? value.toString() : "(none)";
    }
}
