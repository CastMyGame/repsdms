package com.reps.demogcloud.services.punishment;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.mongodb.client.MongoClients;
import com.reps.demogcloud.models.punishment.PunishmentFormRequest;
import com.reps.demogcloud.models.school.School;
import org.bson.Document;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.web.server.ResponseStatusException;

import java.util.*;
import java.util.concurrent.*;

import static org.junit.jupiter.api.Assertions.*;

@EnabledIfSystemProperty(named = "reps.test.disciplineReplica", matches = "true")
class DisciplineReplicaTest {
    @Test void rollbackAfterOfficeWriteAndRetryConcurrentIncidents() throws Exception {
        try (var client = MongoClients.create("mongodb://127.0.0.1:27019/?directConnection=true&replicaSet=rs0")) {
            var name = "discipline_test_" + UUID.randomUUID().toString().replace("-", "");
            var mongo = new MongoTemplate(client, name);
            var service = new DisciplineIncidents(mongo, new ObjectMapper(), Optional.empty());
            var school = new School();
            school.setSchoolName("Local");
            school.setSchoolIdNumber("test");
            var form = new PunishmentFormRequest();
            form.setInfractionName("Tardy");
            String action = UUID.randomUUID().toString();
            var pool = Executors.newFixedThreadPool(3);
            try {
                for (String collection : List.of("OfficeReferrals","Punishments",DisciplineIncidents.LOCKS,DisciplineIncidents.RECEIPTS))
                    mongo.createCollection(collection);
                var failure = assertThrows(IllegalStateException.class, () ->
                        service.execute("teacher", action, List.of(form), () -> {
                            service.decide(school,"student@example.test","Tardy");
                            mongo.insert(new Document("_id","office"),"OfficeReferrals");
                            throw new IllegalStateException("injected failure");
                        }));
                assertEquals("injected failure", failure.getMessage());
                for (String collection : mongo.getCollectionNames())
                    assertEquals(0, mongo.getCollection(collection).countDocuments());
                var start = new CountDownLatch(1);
                List<Future<Boolean>> attempts = new ArrayList<>();
                for (int i = 0; i < 3; i++) {
                    String id = i == 0 ? action : UUID.randomUUID().toString();
                    attempts.add(pool.submit(() -> {
                        start.await();
                        return service.execute("teacher", id, List.of(form), () -> {
                            var d = service.decide(school,"student@example.test","Tardy");
                            mongo.insert(new Document("_id", id).append("studentEmail","student@example.test")
                                    .append("school","Local").append("infractionName","Tardy")
                                    .append("infractionLevel","1").append("status", d.original()==null?"OPEN":"CFR"), "Punishments");
                            return d.original() == null;
                        });
                    }));
                }
                start.countDown();
                int originals = 0;
                for (var future : attempts) if (future.get(25, TimeUnit.SECONDS)) originals++;
                assertEquals(1, originals);
                assertEquals(3, mongo.getCollection("Punishments").countDocuments());
                form.setInfractionName("Horseplay");
                assertEquals(409, assertThrows(ResponseStatusException.class, () ->
                        service.execute("teacher",action,List.of(form), () -> true)).getStatusCode().value());
            } finally {
                pool.shutdownNow();
                client.getDatabase(name).drop();
            }
        }
    }
}
