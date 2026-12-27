package com.reps.demogcloud.services;

import com.mongodb.client.MongoDatabase;
import com.reps.demogcloud.config.DevCurriculumConnection;
import org.bson.Document;
import java.nio.file.*;
import java.util.*;
import static com.reps.demogcloud.services.CurriculumPackage.*;

/** Explicit release-specific operator entry point, never called by Spring. */
public final class DevCurriculumTool {
    static final String VERSION = "reps-curriculum-1.0.0";
    static final String SHA = "8f2cd6d9cbc1fe7755ff5d7fabea5ca5c05b8e417e27400af783a323cbdfa7e9";
    private static final String TYPO = "Disruprtive Behavior";
    private static final String FIXED = "Disruptive Behavior";
    private static final String LANGUAGE = "Inappropriate Language";

    private static Document row(String id, String name) {
        return new Document("_id", id).append("infractionName", name).append("infractionLevel", "4");
    }

    static void execute(MongoDatabase db, String raw, String action, int revision, String approval) {
        require(SHA.equals(digest(raw)), "Unreviewed package bytes");
        var store = new CurriculumStore(db);
        var state = store.status();
        System.out.println(state.toJson());
        require(state.getInteger("revision") == revision, "Stale revision");
        if (!action.equals("preflight")) require(approval != null && !approval.isBlank(), "Approval required");
        if (action.equals("rollback")) {
            require(VERSION.equals(state.getString("version")), "Unexpected active version");
            store.activate("legacy", revision, approval);
            return;
        }
        require(Set.of("legacy", VERSION).contains(state.getString("version")), "Unexpected selector");
        var installed = db.getCollection("curriculum_releases").find(new Document("_id", VERSION)).first();
        if (installed != null) {
            require(raw.equals(installed.getString("payload")) && SHA.equals(installed.getString("sha256"))
                    && installed.getString("approval") != null && !installed.getString("approval").isBlank(),
                    "Conflicting or unapproved installed release");
        }
        require(db.getCollection("assignment_templates").find(
                com.mongodb.client.model.Filters.regex("_id", "^reps:curriculum:")).first() == null,
                "Reserved template namespace conflict");
        var catalog = db.getCollection("Infractions");
        var rows = catalog.find().into(new ArrayList<>());
        boolean rename = false;
        boolean insert = true;
        for (var item : rows) {
            if ("REP-025".equals(item.get("_id")) && TYPO.equals(item.get("infractionName"))) {
                item.put("infractionName", FIXED);
                rename = true;
            }
            if ("REP-026".equals(item.get("_id"))) insert = false;
        }
        if (insert) rows.add(row("REP-026", LANGUAGE));
        // Validate the entire proposed catalog before either conditional write.
        CurriculumStore.catalog(parse(raw), rows);
        System.out.println("Rename REP-025=" + rename + ", insert REP-026=" + insert);
        if (action.equals("catalog")) {
            if (rename) require(catalog.updateOne(row("REP-025", TYPO),
                    new Document("$set", new Document("infractionName", FIXED))).getMatchedCount() == 1,
                    "Catalog changed, repeat preflight");
            if (insert) catalog.insertOne(row("REP-026", LANGUAGE));
        } else if (action.equals("preflight") && (rename || insert)) {
            return;
        }
        boolean fresh = store.plan(raw, action.equals("install") ? approval : null, SHA);
        System.out.println(fresh ? (action.equals("install") ? "Installed" : "Would insert") : "Already installed");
        if (action.equals("activate")) store.activate(VERSION, revision, approval);
        System.out.println(store.status().toJson());
    }

    public static void main(String[] args) throws Exception {
        require(args.length >= 3 && Set.of("preflight", "catalog", "install", "activate", "rollback").contains(args[0]),
                "Expected action, package file, revision and (for writes) DEV confirmation and approval reference");
        boolean readOnly = args[0].equals("preflight");
        require(readOnly ? args.length == 3 : args.length == 5 && args[3].equals("CONFIRM-repsdev31")
                && !args[4].isBlank(), "Missing DEV confirmation or approval");
        String raw = Files.readString(Path.of(args[1]));
        require(SHA.equals(digest(raw)), "Unreviewed package bytes");
        try (var client = DevCurriculumConnection.open()) {
            execute(client.getDatabase("repsdevdb"), raw, args[0], Integer.parseInt(args[2]), readOnly ? null : args[4]);
        }
    }
}
