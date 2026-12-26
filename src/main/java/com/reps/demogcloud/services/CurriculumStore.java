package com.reps.demogcloud.services;

import com.mongodb.client.MongoCollection;
import com.mongodb.client.MongoDatabase;
import com.mongodb.client.model.Updates;
import com.reps.demogcloud.models.assignments.AssignmentTemplate;
import org.bson.Document;
import java.util.*;
import static com.mongodb.client.model.Filters.*;
import static com.reps.demogcloud.services.CurriculumPackage.*;

/** Packages are insert-only. Only the selector changes, with a revision fence. */
final class CurriculumStore {
    private final MongoCollection<Document> releases;
    private final MongoCollection<Document> selector;
    private final MongoDatabase database;

    CurriculumStore(MongoDatabase database) {
        this.database = database;
        releases = database.getCollection("curriculum_releases");
        selector = database.getCollection("curriculum_selector");
    }

    // Immutable releases only. Always read the selector, including after a rollback.
    private final Map<String, CurriculumPackage> cache = Collections.synchronizedMap(
            new LinkedHashMap<>(8, 0.75f, true) {
                @Override protected boolean removeEldestEntry(Map.Entry<String, CurriculumPackage> eldest) {
                    return size() > 4;
                }
            });

    private CurriculumPackage lookup(String version) {
        return cache.computeIfAbsent(version, this::read);
    }

    private CurriculumPackage read(String version) {
        var row = releases.find(eq("_id", version)).first();
        require(row != null && row.getString("approval") != null && !row.getString("approval").isBlank(),
                "Missing approved release");
        var raw = row.getString("payload");
        require(digest(raw).equals(row.getString("sha256")), "Release checksum mismatch");
        var pack = parse(raw);
        require(version.equals(pack.version()), "Release key mismatch");
        return pack;
    }

    AssignmentTemplate pinned(String id) {
        var parts = id.substring(PREFIX.length()).split(":", -1);
        require(parts.length == 2, "Invalid curriculum ID");
        var pack = lookup(parts[0]);
        return pack.compile(pack.entries().stream().filter(e -> e.catalogId().equals(parts[1]))
                .findFirst().orElseThrow(() -> new IllegalArgumentException("Missing pinned entry")));
    }

    AssignmentTemplate active(String category, int level) {
        if (!CATEGORIES.contains(category) || level < 1 || level > 4) return null;
        var pointer = selector.find(eq("_id", "system")).first();
        if (pointer == null || "legacy".equals(pointer.getString("version"))) return null;
        require(pointer.getString("version") != null, "Invalid curriculum selector");
        var pack = lookup(pointer.getString("version"));
        return pack.compile(pack.entries().stream().filter(e -> e.category().equals(category) && e.level() == level)
                .findFirst().orElseThrow());
    }

    static void catalog(CurriculumPackage pack, List<Document> rows) {
        for (var entry : pack.entries()) {
            var matches = rows.stream().filter(r -> entry.catalogId().equalsIgnoreCase(String.valueOf(r.get("_id")))
                    || (entry.category().equalsIgnoreCase(String.valueOf(r.get("infractionName")).strip().replaceAll("\\s+", " "))
                    && String.valueOf(entry.level()).equals(String.valueOf(r.get("infractionLevel"))))).toList();
            require(matches.size() == 1, "Catalog missing or ambiguous for " + entry.catalogId());
            var row = matches.get(0);
            require(entry.catalogId().equals(String.valueOf(row.get("_id")))
                    && entry.category().equals(row.get("infractionName"))
                    && String.valueOf(entry.level()).equals(row.get("infractionLevel")), "Catalog mismatch " + entry.catalogId());
        }
    }

    private void check(CurriculumPackage pack) {
        catalog(pack, database.getCollection("Infractions").find().into(new ArrayList<>()));
        require(database.getCollection("assignment_templates").find(regex("_id", "^reps:curriculum:")).first() == null,
                "Reserved template ID conflict");
    }

    boolean plan(String raw, String approval, String expectedDigest) {
        var pack = parse(raw);
        require(!pack.version().equals("legacy"), "Reserved version");
        check(pack);
        var current = releases.find(eq("_id", pack.version())).first();
        var hash = digest(raw);
        if (current != null) {
            read(pack.version());
            require(hash.equals(current.getString("sha256")), "Immutable version conflict");
        }
        if (approval != null) {
            require(!approval.isBlank() && hash.equals(expectedDigest), "Approval reference and reviewed digest required");
            if (current == null) releases.insertOne(new Document("_id", pack.version()).append("payload", raw)
                    .append("sha256", hash).append("approval", approval).append("installedAt", new Date()));
        }
        return current == null;
    }

    Document status() {
        var row = selector.find(eq("_id", "system")).first();
        return row == null ? new Document("version", "legacy").append("revision", 0) : row;
    }

    void activate(String version, int revision, String approval) {
        require(!approval.isBlank(), "Activation reference required");
        if (!version.equals("legacy")) check(read(version));
        var old = status();
        require(old.getInteger("revision") == revision, "Stale selector revision");
        if (version.equals(old.getString("version"))) return;
        var change = new Document("version", version).append("previous", old.getString("version"))
                .append("approval", approval).append("at", new Date());
        if (revision == 0) {
            selector.insertOne(new Document("_id", "system").append("revision", 1)
                    .append("version", version).append("history", List.of(change)));
        } else {
            var result = selector.updateOne(and(eq("_id", "system"), eq("revision", revision)),
                    Updates.combine(Updates.set("version", version), Updates.inc("revision", 1), Updates.push("history", change)));
            require(result.getMatchedCount() == 1, "Concurrent selector update");
        }
    }
}
