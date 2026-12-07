package org.aristonis.diwan.database.pgsql;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import javax.sql.DataSource;
import org.aristonis.diwan.database.Connection;
import org.aristonis.diwan.database.exception.DatabaseConfigException;
import org.aristonis.diwan.database.manager.ConnectionConfig;
import org.aristonis.diwan.database.manager.DatabaseConfig;
import org.aristonis.diwan.database.manager.DatabaseManager;
import org.aristonis.diwan.database.migrations.Migration;
import org.aristonis.diwan.database.pgsql.fixtures.PostgresServer;
import org.aristonis.diwan.database.schema.Schema;
import org.aristonis.diwan.database.seeding.SeedContext;
import org.aristonis.diwan.database.seeding.Seeder;
import org.junit.jupiter.api.Test;
import org.postgresql.ds.PGSimpleDataSource;

class PostgresConnectorTest {

    private static final long SHORT_WAIT_MILLIS = 300;

    private static ConnectionConfig.Builder pg() {
        return ConnectionConfig.builder("main").driver("pgsql");
    }

    private static PostgresMigrationLock connectorLock(DataSource source, String... options) {
        ConnectionConfig.Builder builder = pg().host("h").database("d");
        for (int i = 0; i < options.length; i += 2) {
            builder.option(options[i], options[i + 1]);
        }
        return (PostgresMigrationLock) new PostgresConnector().lock(builder.build(), source).get();
    }

    @Test
    void theMigrationLockOptionNamesTheLockSoTheSameNameBlocks() {
        DataSource source = PostgresServer.dataSource(PostgresServer.newDatabaseName());
        PostgresMigrationLock holder = connectorLock(source, "migration_lock", "team-a");
        PostgresMigrationLock sameName = new PostgresMigrationLock(source, "team-a", SHORT_WAIT_MILLIS,
                TimeUnit.MILLISECONDS);
        holder.acquire();
        try {
            assertThrows(IllegalStateException.class, sameName::acquire);
        } finally {
            holder.release();
        }
    }

    @Test
    void twoConnectorLocksWithDifferentOptionNamesAreHeldAtTheSameTime() {
        DataSource source = PostgresServer.dataSource(PostgresServer.newDatabaseName());
        PostgresMigrationLock first = connectorLock(source, "migration_lock", "team-a");
        PostgresMigrationLock second = connectorLock(source, "migration_lock", "team-b");
        first.acquire();
        try {
            assertDoesNotThrow(second::acquire);
        } finally {
            second.release();
            first.release();
        }
    }

    @Test
    void aLockWithoutTheOptionUsesTheDefaultName() {
        DataSource source = PostgresServer.dataSource(PostgresServer.newDatabaseName());
        PostgresMigrationLock holder = connectorLock(source);
        PostgresMigrationLock defaultName = new PostgresMigrationLock(source, PostgresMigrationLock.DEFAULT_NAME,
                SHORT_WAIT_MILLIS, TimeUnit.MILLISECONDS);
        holder.acquire();
        try {
            assertThrows(IllegalStateException.class, defaultName::acquire);
        } finally {
            holder.release();
        }
    }

    @Test
    void aBlankMigrationLockOptionIsRefusedNamingTheConnectionAndOption() {
        DataSource source = PostgresServer.dataSource(PostgresServer.newDatabaseName());
        for (String blank : new String[] {"", "   "}) {
            DatabaseConfigException error = assertThrows(DatabaseConfigException.class,
                    () -> connectorLock(source, "migration_lock", blank));

            assertTrue(error.getMessage().contains("main") && error.getMessage().contains("migration_lock"),
                    error.getMessage());
        }
    }

    @Test
    void theUrlComesFromHostPortAndDatabaseWithPort5432ByDefault() {
        assertEquals("jdbc:postgresql://db.local:5432/app",
                PostgresConnector.jdbcUrl(pg().host("db.local").database("app").build()));
        assertEquals("jdbc:postgresql://db.local:6543/app",
                PostgresConnector.jdbcUrl(pg().host("db.local").port(6543).database("app").build()));
    }

    @Test
    void anIpv6HostIsBracketedAndTheDatabaseIsEncoded() {
        assertEquals("jdbc:postgresql://[::1]:5432/my%20db",
                PostgresConnector.jdbcUrl(pg().host("::1").database("my db").build()));
    }

    @Test
    void sslmodeAndSearchPathBecomeUrlParameters() {
        String url = PostgresConnector.jdbcUrl(pg().host("h").database("d")
                .option("sslmode", "require").option("search_path", "tenant_1").build());

        assertEquals("jdbc:postgresql://h:5432/d?sslmode=require&currentSchema=tenant_1", url);
    }

    @Test
    void theSchemaOptionIsAnAliasOfSearchPath() {
        assertTrue(PostgresConnector.jdbcUrl(pg().host("h").database("d").option("schema", "s").build())
                .endsWith("?currentSchema=s"));
    }

    @Test
    void anExplicitUrlIsKeptAndKeepsItsOwnParameters() {
        String url = PostgresConnector.jdbcUrl(pg().url("jdbc:postgresql://x/y?sslmode=disable")
                .option("sslmode", "require").option("search_path", "s").build());

        assertEquals("jdbc:postgresql://x/y?sslmode=disable&currentSchema=s", url);
    }

    @Test
    void thePasswordNeverEntersTheUrl() {
        String url = PostgresConnector.jdbcUrl(pg().host("h").database("d").username("u").password("s3cret").build());

        assertFalse(url.contains("s3cret"), url);
        assertFalse(url.contains("password"), url);
    }

    @Test
    void aMissingHostOrDatabaseNamesTheConnection() {
        IllegalArgumentException noHost = assertThrows(IllegalArgumentException.class,
                () -> PostgresConnector.jdbcUrl(pg().database("d").build()));
        IllegalArgumentException noDatabase = assertThrows(IllegalArgumentException.class,
                () -> PostgresConnector.jdbcUrl(pg().host("h").build()));

        assertTrue(noHost.getMessage().contains("main") && noHost.getMessage().contains("host"));
        assertTrue(noDatabase.getMessage().contains("main") && noDatabase.getMessage().contains("database"));
    }

    @Test
    void theDriverNameIsPgsqlAndALockIsOffered() {
        PostgresConnector connector = new PostgresConnector();
        PGSimpleDataSource source = new PGSimpleDataSource();

        assertEquals("pgsql", connector.driver());
        assertTrue(connector.lock(pg().host("h").database("d").build(), source).get() instanceof PostgresMigrationLock);
    }

    @Test
    void liveManagerMigratesAndSeedsOverHostAndPort() {
        String database = PostgresServer.newDatabaseName();
        PGSimpleDataSource server = PostgresServer.dataSource(database);
        ConnectionConfig config = pg().host(server.getServerNames()[0]).port(server.getPortNumbers()[0])
                .database(database).username("postgres").build();
        DatabaseConfig all = DatabaseConfig.builder().defaultConnection("main").connection(config).build();

        try (DatabaseManager manager = DatabaseManager.builder().config(all).connector(new PostgresConnector())
                .build()) {
            manager.migrator("main").add(users()).build().run();
            manager.seed(() -> seeder("Ann", "Bob"));

            assertEquals(2, manager.query().table("users").count());
        }
    }

    @Test
    void liveManagerUsesASuppliedDataSource() {
        String database = PostgresServer.newDatabaseName();
        PGSimpleDataSource source = PostgresServer.dataSource(database);
        DatabaseConfig all = DatabaseConfig.builder().defaultConnection("main").connection(pg().build()).build();

        try (DatabaseManager manager = DatabaseManager.builder().config(all).connector(new PostgresConnector())
                .dataSource("main", () -> source).build()) {
            manager.migrator("main").add(users()).build().run();

            assertTrue(manager.schema().hasTable("users"));
        }
    }

    private static Connection live(String database, String... options) {
        PGSimpleDataSource server = PostgresServer.dataSource(database);
        ConnectionConfig.Builder builder = pg().host(server.getServerNames()[0]).port(server.getPortNumbers()[0])
                .database(database).username("postgres");
        for (int i = 0; i < options.length; i += 2) {
            builder.option(options[i], options[i + 1]);
        }
        return new PostgresConnector().connect(builder.build(), null);
    }

    @Test
    void theTimezoneOptionSetsTheSessionTimeZone() {
        Connection db = live(PostgresServer.newDatabaseName(), "timezone", "UTC");

        assertEquals("UTC", db.scalar("show timezone").get());
    }

    @Test
    void theTimezoneOptionDoesNotChangeTheUrl() {
        String url = PostgresConnector.jdbcUrl(pg().host("h").database("d").option("timezone", "+03:00").build());

        assertEquals("jdbc:postgresql://h:5432/d", url);
    }

    @Test
    void aSuppliedDataSourceGetsTheTimezoneToo() {
        PGSimpleDataSource source = PostgresServer.dataSource(PostgresServer.newDatabaseName());
        ConnectionConfig config = pg().option("timezone", "Asia/Tokyo").build();

        Connection db = new PostgresConnector().connect(config, source);

        assertEquals("Asia/Tokyo", db.scalar("show timezone").get());
    }

    @Test
    void theTimezoneSurvivesARollbackOnAConnectionThatComesWithAutoCommitOff() throws SQLException {
        PGSimpleDataSource server = PostgresServer.dataSource(PostgresServer.newDatabaseName());
        DataSource manualCommit = new PGSimpleDataSource() {
            private static final long serialVersionUID = 1L;

            @Override
            public java.sql.Connection getConnection() throws SQLException {
                java.sql.Connection connection = server.getConnection();
                connection.setAutoCommit(false);
                return connection;
            }
        };

        try (java.sql.Connection connection = new SessionTimeZoneDataSource(manualCommit, "Asia/Tokyo")
                .getConnection()) {
            assertFalse(connection.getAutoCommit());
            connection.rollback();
            try (Statement statement = connection.createStatement();
                    ResultSet zone = statement.executeQuery("show timezone")) {
                assertTrue(zone.next());
                assertEquals("Asia/Tokyo", zone.getString(1));
            }
        }
    }

    @Test
    void noTimezoneOptionLeavesTheUrlUntouched() {
        assertEquals("jdbc:postgresql://h:5432/d",
                PostgresConnector.jdbcUrl(pg().host("h").database("d").build()));
    }

    @Test
    void anInvalidTimezoneIsRefusedNamingTheOptionWithoutEchoingIt() {
        IllegalArgumentException error = assertThrows(IllegalArgumentException.class, () -> new PostgresConnector()
                .connect(pg().host("h").database("d").option("timezone", "UTC'; drop table x").build(), null));

        assertTrue(error.getMessage().contains("timezone"));
        assertFalse(error.getMessage().contains("drop table"));
    }

    @Test
    void timezoneAndSearchPathBothApply() {
        String database = PostgresServer.newDatabaseName();
        Connection setup = Connection.builder().name("setup").dataSource(PostgresServer.dataSource(database)).build();
        setup.statement("create schema tenant_1");

        Connection db = live(database, "timezone", "UTC", "search_path", "tenant_1");

        assertEquals("UTC", db.scalar("show timezone").get());
        assertEquals("tenant_1", db.scalar("select current_schema()").get());
    }

    @Test
    void aReadHostKeepsTheSslmodeSchemaAndLockTimeoutOfTheBaseAndReplacesTheHost() {
        ConnectionConfig config = pg().host("primary").database("d").option("sslmode", "require")
                .option("search_path", "tenant_1").option("lock_wait", "1s").read(r -> r.host("replica")).build();

        String readUrl = PostgresConnector.jdbcUrl(config.readConfig().get());
        String writeUrl = PostgresConnector.jdbcUrl(config);

        assertTrue(readUrl.startsWith("jdbc:postgresql://replica:5432/d?"), readUrl);
        assertTrue(readUrl.contains("sslmode=require"), readUrl);
        assertTrue(readUrl.contains("currentSchema=tenant_1"), readUrl);
        assertTrue(readUrl.contains("lock_timeout"), readUrl);
        assertEquals(writeUrl.replace("//primary:", "//replica:"), readUrl);
    }

    @Test
    void aReadUrlWithTargetServerTypeAndLoadBalanceHostsIsUsedAsGiven() {
        String given = "jdbc:postgresql://r1,r2/d?targetServerType=secondary&loadBalanceHosts=true";
        ConnectionConfig config = pg().host("primary").database("d").read(r -> r.url(given)).build();

        String readUrl = PostgresConnector.jdbcUrl(config.readConfig().get());

        assertEquals(given, readUrl);
    }

    @Test
    void aReadSideDoesNotChangeTheWriteUrl() {
        ConnectionConfig plain = pg().host("primary").database("d").option("sslmode", "require").build();
        ConnectionConfig withRead = pg().host("primary").database("d").option("sslmode", "require")
                .read(r -> r.host("replica").port(6543)).build();

        assertEquals(PostgresConnector.jdbcUrl(plain), PostgresConnector.jdbcUrl(withRead));
    }

    private static Migration users() {
        return new Migration() {
            @Override
            public String name() {
                return "2026_01_users";
            }

            @Override
            public void up(Schema schema) {
                schema.create("users", t -> {
                    t.id();
                    t.string("name");
                });
            }

            @Override
            public void down(Schema schema) {
                schema.drop("users");
            }
        };
    }

    private static Seeder seeder(String... names) {
        return new Seeder() {
            @Override
            protected void run(SeedContext context) {
                for (String name : names) {
                    context.query().table("users").insert(Map.of("name", name));
                }
            }
        };
    }
}
