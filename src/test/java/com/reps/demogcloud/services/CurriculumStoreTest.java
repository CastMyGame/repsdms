package com.reps.demogcloud.services;

import com.mongodb.client.MongoClients;
import org.bson.Document;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import java.util.UUID;
import static org.junit.jupiter.api.Assertions.*;

@EnabledIfSystemProperty(named = "reps.test.curriculumReplica", matches = "true")
class CurriculumStoreTest {
    @Test void installSwitchPinRollbackAndConflicts() throws Exception {
        var raw = CurriculumPackageTest.fixture();
        var release = CurriculumPackage.parse(raw);
        var next = raw.replace("fixture-1\"", "fixture-2\"").replace("Synthetic ", "Next ");
        try (var client = MongoClients.create("mongodb://127.0.0.1:27019/?directConnection=true&replicaSet=rs0")) {
            var database = client.getDatabase("curriculum_test_" + UUID.randomUUID().toString().replace("-", ""));
            var store = new CurriculumStore(database);
            var catalog = database.getCollection("Infractions");
            catalog.insertMany(release.entries().stream().map(e -> new Document("_id", e.catalogId())
                    .append("infractionName", e.category()).append("infractionLevel", String.valueOf(e.level()))).toList());
            try {
                var evidence = Document.parse(DevCurriculumTool.evidence(client, database));
                assertEquals(24, evidence.get("Infractions",Document.class).getList("rows",Document.class).size());
                assertFalse(evidence.get("curriculum_selector",Document.class).getBoolean("present"));
                assertTrue(store.plan(raw, null, null));
                assertEquals(0, database.getCollection("curriculum_releases").countDocuments());
                assertThrows(IllegalArgumentException.class, () -> store.plan(raw, "test", "wrong"));
                assertThrows(IllegalArgumentException.class, () -> store.activate("fixture-1", 0, "test"));
                assertTrue(store.plan(raw, "test", CurriculumPackage.digest(raw)));
                assertFalse(store.plan(raw, "test", CurriculumPackage.digest(raw)));
                assertThrows(IllegalArgumentException.class, () -> store.plan(raw + " ", null, null));
                assertNull(store.active("Tardy", 1));
                store.activate("fixture-1", 0, "test");
                for (var e : release.entries()) {
                    var issued = store.active(e.category(), e.level());
                    assertEquals(CurriculumPackage.PREFIX + "fixture-1:" + e.catalogId(), issued.getId());
                    assertTrue(AssignmentResolver.isRepsDefault(issued));
                }
                assertNull(store.active("Academic Concern", 1));
                var first = store.active("Tardy", 1);
                store.plan(next, "test", CurriculumPackage.digest(next));
                assertThrows(IllegalArgumentException.class, () -> store.activate("fixture-2", 0, "test"));
                store.activate("fixture-2", 1, "test");
                var second = store.active("Tardy", 1);
                assertNotEquals(first.getName(), second.getName());
                assertEquals(first, store.pinned(first.getId()));
                store.activate("fixture-1", 2, "rollback");
                assertEquals(first, store.active("Tardy", 1));
                assertEquals(second, new CurriculumStore(database).pinned(second.getId()));
                store.activate("legacy", 3, "rollback");
                assertNull(store.active("Tardy", 1));
                assertEquals(first, store.pinned(first.getId()));
            } finally {
                // Only the random database created above, never the supplied acceptance fixture.
                database.drop();
            }
        }
    }
}
