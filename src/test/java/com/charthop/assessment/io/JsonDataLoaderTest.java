package com.charthop.assessment.io;

import com.charthop.assessment.model.Change;
import com.charthop.assessment.model.ChangeStatus;
import com.charthop.assessment.model.ChangeType;
import com.charthop.assessment.model.Person;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.StringReader;
import java.math.BigDecimal;
import java.nio.file.Path;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class JsonDataLoaderTest {

    private final JsonDataLoader loader = new JsonDataLoader();

    @Test
    void loadsPersonsWithIdNameAndTimestamp() {
        String json = """
                [
                  {
                    "_id": "5a13d80ccfed7957fe6c0480",
                    "name": {
                      "first": "Wainwright",
                      "last": "Chivers"
                    },
                    "createAt": "2017-11-21T07:38:52.646+0000"
                  }
                ]
                """;

        List<Person> persons = loader.loadPersons(new StringReader(json));

        assertEquals(1, persons.size());
        Person person = persons.getFirst();
        assertEquals("5a13d80ccfed7957fe6c0480", person.id());
        assertEquals("Wainwright", person.name().first());
        assertEquals("Chivers", person.name().last());
        assertEquals("Wainwright Chivers", person.fullName());
        assertEquals(Instant.parse("2017-11-21T07:38:52.646Z"), person.createAt());
    }

    @Test
    void loadsChangesAcrossAllTypesAndOptionalFields() {
        String json = """
                [
                  {
                    "_id": "5a13d80fcfed7957fe6c0512",
                    "jobId": "5a13d80fcfed7957fe6c0511",
                    "type": "CREATE",
                    "date": "2017-10-01",
                    "status": "ACTIVE",
                    "data": {
                      "title": "VP of Finance",
                      "comp": {
                        "currency": "USD",
                        "base": 180000,
                        "grantShares": 50000,
                        "grantType": "ISO"
                      }
                    },
                    "createAt": "2017-11-21T07:38:55.346+0000"
                  },
                  {
                    "_id": "5a13d80fcfed7957fe6c0514",
                    "jobId": "5a13d80fcfed7957fe6c0511",
                    "type": "HIRE",
                    "date": "2017-10-03",
                    "announceDate": "2017-09-02",
                    "status": "ACTIVE",
                    "data": { "personId": "5a13d80dcfed7957fe6c049d" },
                    "createAt": "2017-11-21T07:40:55.375+0000"
                  },
                  {
                    "_id": "5cc733cb69c8aa4637693b8a",
                    "jobId": "5a13d80fcfed7957fe6c0511",
                    "type": "UPDATE",
                    "date": "2019-04-29",
                    "status": "ACTIVE",
                    "data": { "fields": { "managerNotes": "Above average performance" } },
                    "createAt": "2019-04-29T17:26:35.167+0000"
                  },
                  {
                    "_id": "5cc9f65577f0910801c9d287",
                    "jobId": "5a13d80dcfed7957fe6c04a5",
                    "type": "UPDATE",
                    "date": "2019-05-01",
                    "status": "INACTIVE",
                    "data": { "comp": { "currency": "USD", "base": 200000 } },
                    "createAt": "2019-05-01T04:37:24.353+0000",
                    "statusAt": "2020-04-26T16:03:49.377+0000"
                  },
                  {
                    "_id": "5b11a077bd35a9700cc9abc1",
                    "jobId": "5cdc34b777f091381f10d8b7",
                    "type": "DEPART",
                    "date": "2018-06-02",
                    "status": "ACTIVE",
                    "data": {
                      "personId": "5a13d80dcfed7957fe6c0495",
                      "departType": "VOLUNTARY"
                    },
                    "createAt": "2018-06-02T19:37:27.441+0000"
                  },
                  {
                    "_id": "5aea72efaa13f14226f53e64",
                    "jobId": "5a13d80fcfed7957fe6c0511",
                    "type": "DELETE",
                    "date": "2021-02-01",
                    "status": "ACTIVE",
                    "createAt": "2021-02-01T02:24:47.703+0000"
                  }
                ]
                """;

        List<Change> changes = loader.loadChanges(new StringReader(json));

        assertEquals(6, changes.size());

        Change create = changes.get(0);
        assertEquals("5a13d80fcfed7957fe6c0512", create.id());
        assertEquals(ChangeType.CREATE, create.type());
        assertEquals(LocalDate.of(2017, 10, 1), create.date());
        assertEquals(ChangeStatus.ACTIVE, create.status());
        assertEquals("VP of Finance", create.data().title());
        assertEquals("USD", create.data().comp().currency());
        assertEquals(new BigDecimal("180000"), create.data().comp().base());
        assertEquals(50000L, create.data().comp().grantShares());
        assertEquals("ISO", create.data().comp().grantType());

        Change hire = changes.get(1);
        assertEquals(ChangeType.HIRE, hire.type());
        assertEquals(LocalDate.of(2017, 9, 2), hire.announceDate());
        assertEquals("5a13d80dcfed7957fe6c049d", hire.data().personId());

        Change fieldsUpdate = changes.get(2);
        assertNotNull(fieldsUpdate.data().fields());
        assertEquals("Above average performance", fieldsUpdate.data().fields().get("managerNotes"));

        Change inactive = changes.get(3);
        assertEquals(ChangeStatus.INACTIVE, inactive.status());
        assertEquals(Instant.parse("2020-04-26T16:03:49.377Z"), inactive.statusAt());

        Change depart = changes.get(4);
        assertEquals(ChangeType.DEPART, depart.type());
        assertEquals("VOLUNTARY", depart.data().departType());

        Change delete = changes.get(5);
        assertEquals(ChangeType.DELETE, delete.type());
        assertNull(delete.data());
    }

    @Test
    void handlesEmptyInputAlternativeIsoOffsetsUnknownEnumsAndFilePaths() throws IOException {
        assertTrue(loader.loadChanges(new StringReader("")).isEmpty());
        assertTrue(loader.loadPersons(new StringReader("null")).isEmpty());

        String json = """
                [
                  {
                    "_id": "c1",
                    "jobId": "j1",
                    "type": "FUTURE_UNKNOWN_TYPE",
                    "date": "2020-01-01",
                    "status": "ACTIVE",
                    "createAt": "2020-01-01T12:00:00Z"
                  },
                  {
                    "_id": "c2",
                    "jobId": "j1",
                    "type": "CREATE",
                    "date": "2020-01-02",
                    "status": "ACTIVE",
                    "createAt": "2020-01-02T12:00:00.500+02:00"
                  }
                ]
                """;
        List<Change> parsed = loader.loadChanges(new StringReader(json));
        assertEquals(2, parsed.size());
        assertNull(parsed.get(0).type(), "Unknown enum value deserializes as null");
        assertEquals(Instant.parse("2020-01-01T12:00:00Z"), parsed.get(0).createAt());
        assertEquals(Instant.parse("2020-01-02T10:00:00.500Z"), parsed.get(1).createAt());

        assertEquals(41, loader.loadChanges(Path.of("src/test/resources/changes.json")).size());
        assertEquals(43, loader.loadPersons(Path.of("src/test/resources/persons.json")).size());
    }
}
