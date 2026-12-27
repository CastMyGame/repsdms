package com.reps.demogcloud.config;

import com.google.cloud.secretmanager.v1.SecretManagerServiceClient;
import com.mongodb.ConnectionString;
import com.mongodb.MongoClientSettings;
import com.mongodb.ReadPreference;
import com.mongodb.WriteConcern;
import com.mongodb.client.MongoClient;
import com.mongodb.client.MongoClients;

/** Operator CLI only. No arbitrary target or credential argument. */
public final class DevCurriculumConnection {
    private DevCurriculumConnection() {}

    public static MongoClient open() {
        try (var secrets = SecretManagerServiceClient.create()) {
            var uri = secrets.accessSecretVersion(DevelopmentMongoConfiguration.SECRET_RESOURCE)
                    .getPayload().getData().toStringUtf8();
            DevelopmentMongoConfiguration.checkUri(uri);
            var connection = new ConnectionString(uri);
            DevelopmentMongoConfiguration.checkConnection(connection);
            return MongoClients.create(MongoClientSettings.builder().applyConnectionString(connection)
                    .readPreference(ReadPreference.primary()).writeConcern(WriteConcern.MAJORITY).build());
        } catch (Exception ignored) {
            throw new IllegalStateException("DEV secret or validated connection unavailable");
        }
    }
}
