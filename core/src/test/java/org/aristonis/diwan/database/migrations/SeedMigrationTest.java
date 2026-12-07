package org.aristonis.diwan.database.migrations;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.aristonis.diwan.database.exception.MigrationFailedException;
import org.aristonis.diwan.database.manager.ConnectionConfig;
import org.aristonis.diwan.database.manager.DatabaseConfig;
import org.aristonis.diwan.database.manager.DatabaseManager;
import org.aristonis.diwan.database.query.QueryFactory;
import org.aristonis.diwan.database.schema.Schema;
import org.aristonis.diwan.database.sqlite.SQLiteConnector;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Pins run-once seed data written through the application's own query factory inside a migration. */
class SeedMigrationTest {

    private static final String SEED = "2026_01_seed_roles";

    @TempDir
    Path folder;

    private DatabaseManager manager;
    private QueryFactory query;

    @BeforeEach
    void openManager() {
        ConnectionConfig config = ConnectionConfig.builder("main").driver("sqlite")
                .database(folder.resolve("seed.db").toString()).build();
        manager = DatabaseManager.builder()
                .config(DatabaseConfig.builder().defaultConnection("main").connection(config).build())
                .connector(new SQLiteConnector()).build();
        query = manager.query();
        manager.connection().statement("create table roles (name text primary key, label text not null)");
    }

    @AfterEach
    void closeManager() {
        manager.close();
    }

    /** A migration that seeds roles through the captured query factory, optionally failing afterwards. */
    private Migration seed(boolean isFailing) {
        return new Migration() {
            @Override
            public String name() {
                return SEED;
            }

            @Override
            public void up(Schema schema) {
                query.table("roles").insertOrIgnore(List.of(
                        Map.of("name", "admin", "label", "Administrator"),
                        Map.of("name", "guest", "label", "Guest")));
                if (isFailing) {
                    throw new IllegalStateException("seed failed");
                }
            }

            @Override
            public void down(Schema schema) {
            }
        };
    }

    private long roles() {
        return query.table("roles").count();
    }

    private long records() {
        return query.table("migrations").where("migration", SEED).count();
    }

    @Test
    void runWritesTheRowsAndRecordsTheMigration() {
        Migrator migrator = manager.migrator("main").add(seed(false)).build();

        migrator.run();

        assertEquals(2, roles());
        assertEquals(1, records());
    }

    @Test
    void aSecondRunSkipsTheSeedAndKeepsARowTheUserEdited() {
        Migrator migrator = manager.migrator("main").add(seed(false)).build();
        migrator.run();
        query.table("roles").where("name", "admin").update(Map.of("label", "Edited"));

        List<MigrationResult> second = migrator.run();

        assertTrue(second.isEmpty());
        assertEquals(Optional.of("Edited"), query.table("roles").where("name", "admin").value("label")
                .map(Object::toString));
        assertEquals(1, records());
    }

    @Test
    void aFailureAfterTheInsertsRollsBackTheRowsAndTheRecord() {
        Migrator migrator = manager.migrator("main").add(seed(true)).build();

        assertThrows(MigrationFailedException.class, migrator::run);

        assertEquals(0, roles());
        assertEquals(0, records());
    }

    @Test
    void aGroupedMigratorRecordsTheGroupOnTheSeed() {
        Migrator migrator = manager.migrator("main").group("billing").add(seed(false)).build();

        migrator.run();

        assertEquals(2, roles());
        assertEquals(Optional.of("billing"), query.table("migrations").where("migration", SEED)
                .value("group_name").map(Object::toString));
    }
}
