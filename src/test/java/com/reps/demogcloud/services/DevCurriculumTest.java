package com.reps.demogcloud.services;

import com.mongodb.client.MongoClients;
import org.bson.Document;
import org.bson.types.ObjectId;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.test.util.ReflectionTestUtils;
import java.nio.file.*;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class DevCurriculumTest {
    private String raw() throws Exception {
        return Files.readString(Path.of("curriculum", DevCurriculumTool.VERSION + ".json"));
    }

    @Test void approvedBytesAndMatrix() throws Exception {
        assertEquals(DevCurriculumTool.SHA, CurriculumPackage.digest(raw()));
        var pack = CurriculumPackage.parse(raw());
        assertEquals(DevCurriculumTool.VERSION, pack.version());
        assertEquals(18, pack.entries().stream().filter(e -> e.level() < 4).count());
        assertFalse(raw().contains("fixture-"));
    }

    @Test @EnabledIfSystemProperty(named = "reps.test.curriculumReplica", matches = "true")
    void officialRelease() throws Exception {
        String raw = raw();
        var pack = CurriculumPackage.parse(raw);
        try (var client = MongoClients.create("mongodb://127.0.0.1:27019/?directConnection=true&replicaSet=rs0")) {
            var db = client.getDatabase("curriculum_test_" + UUID.randomUUID().toString().replace("-", ""));
            var catalog = db.getCollection("Infractions");
            try {
                for (var e : pack.entries()) {
                    if (e.catalogId().equals("REP-026")) continue;
                    catalog.insertOne(new Document("_id", ObjectId.isValid(e.catalogId()) ? new ObjectId(e.catalogId()) : e.catalogId())
                            .append("infractionName", e.catalogId().equals("REP-025") ? "Disruprtive Behavior" : e.category())
                            .append("infractionLevel", String.valueOf(e.level())));
                }
                var conflict = new Document("_id","REP-026").append("infractionName","Occupied");
                catalog.insertOne(conflict);
                assertThrows(IllegalArgumentException.class, () -> DevCurriculumTool.execute(db,raw,"catalog",0,"test"));
                catalog.deleteOne(conflict);
                DevCurriculumTool.execute(db,raw,"preflight",0,null);
                assertEquals(23, catalog.countDocuments());
                assertEquals(1, catalog.countDocuments(new Document("infractionName","Disruprtive Behavior")));
                for (var action : List.of("catalog","catalog","preflight","install","install","activate"))
                    DevCurriculumTool.execute(db,raw,action,0,"test");
                assertEquals(24, catalog.countDocuments());
                assertEquals(1, db.getCollection("curriculum_releases").countDocuments());
                var fixture = new AssignmentResolverTest();
                fixture.setup();
                var resolver = fixture.resolver;
                var mongo = mock(MongoTemplate.class);
                when(mongo.getDb()).thenReturn(db);
                ReflectionTestUtils.setField(resolver,"mongo",mongo);
                assertEquals("teacher",resolver.resolve("teacher@example.test","School","Horseplay",1).getId());
                fixture.own.setActive(false);
                assertEquals("school",resolver.resolve("teacher@example.test","School","Horseplay",1).getId());
                ReflectionTestUtils.setField(resolver,"customAuthoringEnabled",false);
                for (var e : pack.entries()) {
                    var selected = resolver.resolve("teacher@example.test","School",e.category(),e.level());
                    assertEquals(CurriculumPackage.PREFIX + pack.version() + ":" + e.catalogId(), selected.getId());
                }
                assertEquals("teacher",resolver.pinned("teacher","School").getId());
                DevCurriculumTool.execute(db,raw,"rollback",1,"test");
                assertEquals("system",fixture.resolve().getId());
                assertEquals(1,new CurriculumStore(db).pinned(CurriculumPackage.PREFIX + pack.version() + ":REP-001").getLevel());
            } finally {
                db.drop();
            }
        }
    }
}
