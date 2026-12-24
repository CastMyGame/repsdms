package com.reps.demogcloud.services;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.*;
import org.bson.Document;
import org.junit.jupiter.api.Test;
import java.nio.file.*;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

class CurriculumPackageTest {
    static String fixture() throws Exception {
        return Files.readString(Path.of("src/test/resources/curriculum-fixture.json"));
    }

    @Test void fullMatrixAndProposedCatalogRepair() throws Exception {
        var root = new ObjectMapper().readTree(fixture());
        var rows = new ArrayList<Document>();
        for (var item : root.get("entries")) {
            var e = (ObjectNode) item;
            String name = e.get("category").asText();
            if (e.get("level").asInt() == 4) {
                if (name.equals("Disruptive Behavior")) {
                    e.put("catalogId", "REP-025");
                    name = "Disruprtive Behavior";
                } else if (name.equals("Inappropriate Language")) {
                    e.put("catalogId", "REP-026");
                    continue;
                }
            }
            rows.add(new Document("_id", e.get("catalogId").asText()).append("infractionName", name)
                    .append("infractionLevel", e.get("level").asText()));
        }
        var pack = CurriculumPackage.parse(root.toString());
        assertThrows(IllegalArgumentException.class, () -> CurriculumStore.catalog(pack, rows));
        var original = rows.stream().filter(r -> "REP-025".equals(r.get("_id"))).findFirst().orElseThrow();
        original.put("infractionName", "Disruptive Behavior");
        assertThrows(IllegalArgumentException.class, () -> CurriculumStore.catalog(pack, rows));
        rows.add(new Document("_id", "REP-026").append("infractionName", "Inappropriate Language").append("infractionLevel", "4"));
        CurriculumStore.catalog(pack, rows);
        rows.add(new Document(original).append("_id","other"));
        assertThrows(IllegalArgumentException.class, () -> CurriculumStore.catalog(pack, rows));
    }

    @Test void invalidPackagesRejected() throws Exception {
        var raw = fixture();
        for (String json : List.of(raw.replace("Tardy", "tardy"), raw.replace("Horseplay","Tardy"),
                raw.replace("fixture-0-1","fixture-0-2"), raw.replace("\"correct\": 0","\"correct\": 4"),
                raw.replace("\"schema\": 1", "\"schoolId\": \"foreign\", \"schema\": 1"))) {
            assertThrows(IllegalArgumentException.class, () -> CurriculumPackage.parse(json));
        }
        for (String path : List.of("/entries", "/entries/0/objectives", "/entries/0/objectives/0/variants",
                "/entries/0/objectives/0/corrections")) {
            var root = new ObjectMapper().readTree(raw);
            ((ArrayNode) root.at(path)).remove(0);
            assertThrows(IllegalArgumentException.class, () -> CurriculumPackage.parse(root.toString()));
        }
    }
}
