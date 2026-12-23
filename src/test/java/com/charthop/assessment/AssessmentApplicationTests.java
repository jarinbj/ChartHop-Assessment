package com.charthop.assessment;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AssessmentApplicationTests {

    @Test
    void interactiveSessionRunsAllCoreMethodsWithoutReloading() throws IOException {
        String simulatedInput = String.join("\n",
                // 1. getJobOnDate (CFO on 2019-04-30)
                "1", "5a13d80fcfed7957fe6c0511", "2019-04-30",
                // 2. getGraphOnDate (2021-02-01 after CFO delete)
                "2", "2021-02-01",
                // 3. getChangesBetweenDates (CFO 2017-10-03 -> 2019-04-30)
                "3", "5a13d80fcfed7957fe6c0511", "2017-10-03", "2019-04-30",
                // 4. getCompensationRollup (CEO on 2018-06-01)
                "4", "5a13d80dcfed7957fe6c04a2", "2018-06-01",
                // 5. exportOrgOnDate (2021-02-01 to console)
                "5", "2021-02-01", "",
                // 6. show data quality issues
                "6",
                // invalid date recovery stays in loop
                "2", "not-a-date",
                // 0. exit
                "0"
        ) + "\n";

        ByteArrayOutputStream outputBuffer = new ByteArrayOutputStream();
        AssessmentApplication app = new AssessmentApplication(
                new ByteArrayInputStream(simulatedInput.getBytes(StandardCharsets.UTF_8)),
                new PrintStream(outputBuffer, true, StandardCharsets.UTF_8)
        );

        app.loadData(
                Path.of("src/test/resources/changes.json"),
                Path.of("src/test/resources/persons.json")
        );
        app.runMenuLoop();

        String output = outputBuffer.toString(StandardCharsets.UTF_8);
        assertTrue(output.contains("Loaded 41 changes and 43 persons."));
        assertTrue(output.contains("Title:      CFO"));
        assertTrue(output.contains("$450,000 USD"));
        assertTrue(output.contains("CEO - Rose Radu [5a13d80dcfed7957fe6c04a2]"));
        assertTrue(output.contains("title: VP of Finance -> CFO"));
        assertTrue(output.contains("Change history (4 event(s)):"));
        assertTrue(output.contains("comp.base: 180000 -> 400000"));
        assertTrue(output.contains("comp.base: 400000 -> 450000"));
        assertTrue(output.contains("$986,000"));
        assertTrue(output.contains("job_id,title,person_name,manager_job_id,effective_manager_job_id,base_compensation,currency"));
        assertTrue(output.contains("5cc733cb69c8aa4637693d34"));
        assertTrue(output.contains("Invalid date format."));
        assertTrue(output.contains("Goodbye."));
    }

    @Test
    void cliWritesCsvFileAndRecoversFromInvalidDateRange(@TempDir Path tempDir) throws IOException {
        Path csvOut = tempDir.resolve("org-export.csv");
        String simulatedInput = String.join("\n",
                // Invalid dateA > dateB should print error and stay in menu
                "3", "5a13d80fcfed7957fe6c0511", "2020-01-01", "2019-01-01",
                // Export CSV to file
                "5", "2021-02-01", csvOut.toString(),
                "0"
        ) + "\n";

        ByteArrayOutputStream outputBuffer = new ByteArrayOutputStream();
        AssessmentApplication app = new AssessmentApplication(
                new ByteArrayInputStream(simulatedInput.getBytes(StandardCharsets.UTF_8)),
                new PrintStream(outputBuffer, true, StandardCharsets.UTF_8)
        );
        app.loadData(
                Path.of("src/test/resources/changes.json"),
                Path.of("src/test/resources/persons.json")
        );
        app.runMenuLoop();

        String output = outputBuffer.toString(StandardCharsets.UTF_8);
        assertTrue(output.contains("must not be after dateB"));
        assertTrue(output.contains("Exported org CSV to"));
        assertTrue(Files.isRegularFile(csvOut));
        List<String> lines = Files.readAllLines(csvOut, StandardCharsets.UTF_8);
        assertEquals(9, lines.size());
        assertTrue(lines.get(0).startsWith("job_id,title,person_name,"));
    }
}
