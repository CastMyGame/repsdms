package com.reps.demogcloud.services;

import com.mongodb.client.MongoClients;
import java.nio.file.Files;
import java.nio.file.Path;
import static com.reps.demogcloud.services.CurriculumPackage.*;

/** Standalone operator command. Never invoked during application startup. */
public final class CurriculumTool {
    public static void main(String[] args) throws Exception {
        if (args.length == 2 && args[0].equals("validate")) {
            var raw = Files.readString(Path.of(args[1]));
            System.out.println(parse(raw).version() + " 24 entries SHA256 " + digest(raw));
            return;
        }
        require(args.length >= 2 && args[1].matches("reps_phase3b3_[a-f0-9]{32}"), "Expected local fixture database");
        try (var client = MongoClients.create("mongodb://127.0.0.1:27019/?replicaSet=rs0&directConnection=true")) {
            var store = new CurriculumStore(client.getDatabase(args[1]));
            switch (args[0]) {
                case "status" -> require(args.length == 2, "status DB");
                case "dry-run", "install" -> {
                    boolean install = args[0].equals("install");
                    require(args.length == (install ? 5 : 3), "dry-run DB FILE or install DB FILE SHA256 APPROVAL");
                    var raw = Files.readString(Path.of(args[2]));
                    boolean fresh = store.plan(raw, install ? args[4] : null, install ? args[3] : null);
                    System.out.println(digest(raw) + (fresh ? (install ? " installed" : " would insert") : " unchanged"));
                }
                case "activate" -> {
                    require(args.length == 5, "activate DB VERSION REVISION APPROVAL");
                    store.activate(args[2], Integer.parseInt(args[3]), args[4]);
                }
                default -> throw new IllegalArgumentException("Unknown command");
            }
            System.out.println(store.status().toJson());
        }
    }
}
