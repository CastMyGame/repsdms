package com.reps.demogcloud.services.punishment;

import com.mongodb.MongoException;
import com.reps.demogcloud.models.punishment.Punishment;
import com.reps.demogcloud.models.punishment.PunishmentFormRequest;
import com.reps.demogcloud.models.school.School;
import com.reps.demogcloud.services.tenancy.CanonicalWorkflowAccess;
import lombok.RequiredArgsConstructor;
import org.bson.Document;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.data.mongodb.MongoTransactionManager;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.*;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;

import java.time.*;
import java.util.*;
import java.util.function.Supplier;

@Service
@RequiredArgsConstructor
public class DisciplineIncidents {
    private final MongoTemplate mongo;
    private final com.fasterxml.jackson.databind.ObjectMapper mapper;
    private final Optional<CanonicalWorkflowAccess> canonical;
    static final String CYCLE = "legacy";
    static final String RECEIPTS = "discipline_actions";
    static final String LOCKS = "discipline_scopes";

    private String digest(Object value) {
        try {
            return HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256")
                    .digest(mapper.writeValueAsBytes(value)));
        } catch (Exception failure) {
            throw new IllegalArgumentException("Invalid disciplinary action", failure);
        }
    }

    public <T> T execute(String actor, String action, List<PunishmentFormRequest> requests, Supplier<T> work) {
        String key = digest(List.of(actor.toLowerCase(Locale.ROOT), action));
        String payload = digest(requests);
        Supplier<T> body = () -> {
            var receipt = mongo.findById(key, Document.class, RECEIPTS);
            if (receipt == null) {
                mongo.insert(new Document("_id", key).append("digest", payload), RECEIPTS);
            } else if (!payload.equals(receipt.getString("digest"))) {
                throw new ResponseStatusException(HttpStatus.CONFLICT, "Action identifier already used for different incidents");
            }
            // The caller rechecks access, including on a replay, before returning each durable case.
            return work.get();
        };
        var tx = new TransactionTemplate(new MongoTransactionManager(mongo.getMongoDatabaseFactory(),
                com.mongodb.TransactionOptions.builder().readConcern(com.mongodb.ReadConcern.SNAPSHOT)
                        .writeConcern(com.mongodb.WriteConcern.MAJORITY).build()));
        for (int attempt = 0; ; attempt++) {
            try {
                return canonical.isPresent() ? canonical.get().atomic(body) : tx.execute(status -> body.get());
            } catch (RuntimeException failure) {
                if (attempt >= 7 || !retryable(failure)) throw failure;
                try { Thread.sleep(10L << attempt); }
                catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                    throw new IllegalStateException("Interrupted during incident retry", interrupted);
                }
            }
        }
    }

    private static boolean retryable(Throwable failure) {
        for (Throwable e = failure; e != null; e = e.getCause()) {
            if (e instanceof DuplicateKeyException || e instanceof MongoException m &&
                    (m.hasErrorLabel("TransientTransactionError") || m.hasErrorLabel("UnknownTransactionCommitResult")
                            || m.getCode() == 112 || m.getCode() == 11000)) return true;
        }
        return false;
    }

    record Decision(Punishment original, boolean subsequent, boolean eligible, LocalDate date, Instant instant) {}

    Decision decide(School school, String email, String name) {
        String tenant = canonical.map(CanonicalWorkflowAccess::tenant).orElse(school.getSchoolIdNumber());
        var key = digest(List.of(tenant, email.toLowerCase(Locale.ROOT), name, CYCLE));
        mongo.upsert(Query.query(Criteria.where("_id").is(key)), new Update().inc("sequence", 1), LOCKS);
        var query = canonical.map(CanonicalWorkflowAccess::query)
                .orElseGet(() -> Query.query(Criteria.where("school").is(school.getSchoolName())));
        query.addCriteria(Criteria.where("studentEmail").regex(CanonicalWorkflowAccess.exact(email))
                .and("infractionName").is(name).and("disciplineCycle").in(null, CYCLE)
                .and("status").in("OPEN", "PENDING", "CLOSED", "REFERRAL"));
        query.fields().include("status","infractionLevel","timeCreated","archived","assignmentWork.state",
                "assignmentTemplateId","reflectionWork.state","reflectionOfficeId","incidentKind","mapIndex");
        var now = Instant.now();
        var zone = ZoneId.of(school.getDisciplineZone() == null ? "UTC" : school.getDisciplineZone());
        return classify(mongo.find(query, Punishment.class), now.atZone(zone).toLocalDate(), now);
    }

    static Decision classify(List<Punishment> history, LocalDate date, Instant now) {
        Punishment original = null;
        boolean handedOff = false, outstanding = false;
        LocalDate last = null;
        for (var p : history) {
            if ("4".equals(p.getInfractionLevel()) && ("CLOSED".equals(p.getStatus())
                    || p.getReflectionOfficeId() != null || "REFERRAL".equals(p.getStatus()))) {
                handedOff = true;
                var work = p.getReflectionWork();
                if (work != null) {
                    if (!Set.of("COMPLETED", "DECLINED", "DISMISSED").contains(work.getState())) outstanding = true;
                    if (p.getTimeCreated() == null) outstanding = true;
                    else if (last == null || p.getTimeCreated().isAfter(last)) last = p.getTimeCreated();
                }
            } else if (!p.isArchived() && Set.of("OPEN","PENDING").contains(p.getStatus())
                    && p.getInfractionLevel() != null && p.getInfractionLevel().matches("[123]")) {
                if (original != null) throw new ResponseStatusException(HttpStatus.CONFLICT,
                        "Multiple unresolved interventions require staff review");
                original = p;
            }
        }
        return new Decision(handedOff ? null : original, handedOff,
                !outstanding && last != null && !date.isBefore(last.plusDays(14)), date, now);
    }

    static String progress(Punishment original) {
        var work = original.getAssignmentWork();
        if ("PENDING".equals(original.getStatus())) return "SUBMITTED";
        if (work != null) return work.getState();
        if (original.getMapIndex() > 0) return "UNAVAILABLE";
        return original.getAssignmentTemplateId() == null ? "UNAVAILABLE" : "ASSIGNED";
    }
}
