package com.charthop.assessment.io;

import com.charthop.assessment.model.Change;
import com.charthop.assessment.model.Person;
import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.TypeAdapter;
import com.google.gson.reflect.TypeToken;
import com.google.gson.stream.JsonReader;
import com.google.gson.stream.JsonToken;
import com.google.gson.stream.JsonWriter;

import java.io.IOException;
import java.io.Reader;
import java.lang.reflect.Type;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeFormatterBuilder;
import java.util.Collections;
import java.util.List;

public final class JsonDataLoader {

    private static final Type CHANGE_LIST_TYPE = new TypeToken<List<Change>>() {}.getType();
    private static final Type PERSON_LIST_TYPE = new TypeToken<List<Person>>() {}.getType();

    private static final DateTimeFormatter INSTANT_FORMATTER = new DateTimeFormatterBuilder()
            .append(DateTimeFormatter.ISO_LOCAL_DATE_TIME)
            .appendPattern("[XXX][XX][X]")
            .toFormatter();

    private final Gson gson;

    public JsonDataLoader() {
        this.gson = createGson();
    }

    public static Gson createGson() {
        return new GsonBuilder()
                .registerTypeAdapter(LocalDate.class, new LocalDateAdapter())
                .registerTypeAdapter(Instant.class, new InstantAdapter())
                .create();
    }

    public List<Change> loadChanges(Path path) throws IOException {
        try (Reader reader = Files.newBufferedReader(path, StandardCharsets.UTF_8)) {
            return loadChanges(reader);
        }
    }

    public List<Change> loadChanges(Reader reader) {
        List<Change> changes = gson.fromJson(reader, CHANGE_LIST_TYPE);
        return changes != null ? changes : Collections.emptyList();
    }

    public List<Person> loadPersons(Path path) throws IOException {
        try (Reader reader = Files.newBufferedReader(path, StandardCharsets.UTF_8)) {
            return loadPersons(reader);
        }
    }

    public List<Person> loadPersons(Reader reader) {
        List<Person> persons = gson.fromJson(reader, PERSON_LIST_TYPE);
        return persons != null ? persons : Collections.emptyList();
    }

    private static final class LocalDateAdapter extends TypeAdapter<LocalDate> {
        @Override
        public void write(JsonWriter out, LocalDate value) throws IOException {
            if (value == null) {
                out.nullValue();
            } else {
                out.value(value.toString());
            }
        }

        @Override
        public LocalDate read(JsonReader in) throws IOException {
            if (in.peek() == JsonToken.NULL) {
                in.nextNull();
                return null;
            }
            return LocalDate.parse(in.nextString());
        }
    }

    private static final class InstantAdapter extends TypeAdapter<Instant> {
        @Override
        public void write(JsonWriter out, Instant value) throws IOException {
            if (value == null) {
                out.nullValue();
            } else {
                out.value(value.toString());
            }
        }

        @Override
        public Instant read(JsonReader in) throws IOException {
            if (in.peek() == JsonToken.NULL) {
                in.nextNull();
                return null;
            }
            return OffsetDateTime.parse(in.nextString(), INSTANT_FORMATTER).toInstant();
        }
    }
}
