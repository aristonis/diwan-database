package org.aristonis.diwan.database.manager;

import org.aristonis.diwan.database.exception.DatabaseConfigException;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.HashMap;
import java.util.Map;
import org.aristonis.diwan.database.config.MapConfigSource;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class DatabaseConfigTest {

    private static Map<String, String> base() {
        Map<String, String> values = new HashMap<>();
        values.put("database.default", "main");
        values.put("database.connections.main.driver", "pgsql");
        values.put("database.connections.main.host", "db.local");
        values.put("database.connections.main.port", "5433");
        values.put("database.connections.main.database", "app");
        values.put("database.connections.main.username", "app_user");
        values.put("database.connections.main.password", "s3cret");
        values.put("database.connections.main.prefix", "x_");
        values.put("database.connections.main.strict_transactions", "false");
        values.put("database.connections.main.sslmode", "require");
        values.put("database.connections.cache.driver", "sqlite");
        values.put("database.connections.cache.database", ":memory:");
        return values;
    }

    @Test
    void readsTypedValuesAndCollectsUnknownKeysAsOptions() {
        DatabaseConfig config = DatabaseConfig.from(MapConfigSource.of(base()), MapConfigSource.of(new HashMap<>()));

        ConnectionConfig main = config.connection("main").get();
        assertEquals("main", config.defaultConnection());
        assertEquals("pgsql", main.driver());
        assertEquals("db.local", main.host().get());
        assertEquals(5433, main.port().getAsInt());
        assertEquals("app", main.database().get());
        assertEquals("app_user", main.username().get());
        assertEquals("s3cret", main.password().get());
        assertEquals("x_", main.prefix());
        assertFalse(main.strictTransactions());
        assertEquals("require", main.options().get("sslmode"));
        assertEquals("[cache, main]", config.names().toString());
    }

    @Test
    void appliesDefaultsWhenOptionalKeysAreAbsent() {
        ConnectionConfig cache = DatabaseConfig.from(MapConfigSource.of(base()), MapConfigSource.of(new HashMap<>()))
                .connection("cache").get();

        assertEquals("", cache.prefix());
        assertTrue(cache.strictTransactions());
        assertTrue(cache.threadBoundTransactions());
        assertFalse(cache.port().isPresent());
        assertFalse(cache.password().isPresent());
        assertTrue(cache.options().isEmpty());
    }

    @Test
    void resolvesReferencesFromTheVariableSource() {
        Map<String, String> values = base();
        values.put("database.connections.main.password", "${DB_PASS}");

        DatabaseConfig config = DatabaseConfig.from(MapConfigSource.of(values),
                MapConfigSource.of(Map.of("DB_PASS", "from-env")));

        assertEquals("from-env", config.connection("main").get().password().get());
    }

    @Test
    void failsOnAMissingVariableWithoutShowingTheValue() {
        Map<String, String> values = base();
        values.put("database.connections.main.password", "${DB_PASS}");

        DatabaseConfigException failure = assertThrows(DatabaseConfigException.class,
                () -> DatabaseConfig.from(MapConfigSource.of(values), MapConfigSource.of(new HashMap<>())));

        assertTrue(failure.getMessage().contains("DB_PASS"));
        assertEquals("database.connections.main.password", failure.key().get());
        assertEquals("main", failure.connection().get());
    }

    @Test
    void namesTheConnectionAndKeyWhenTheDriverIsMissing() {
        Map<String, String> values = base();
        values.remove("database.connections.cache.driver");

        DatabaseConfigException failure = assertThrows(DatabaseConfigException.class,
                () -> DatabaseConfig.from(MapConfigSource.of(values), MapConfigSource.of(new HashMap<>())));

        assertTrue(failure.getMessage().contains("cache"));
        assertEquals("cache", failure.connection().get());
        assertEquals("driver", failure.key().get());
    }

    @Test
    void failsWhenTheDefaultKeyIsMissing() {
        Map<String, String> values = base();
        values.remove("database.default");

        DatabaseConfigException failure = assertThrows(DatabaseConfigException.class,
                () -> DatabaseConfig.from(MapConfigSource.of(values), MapConfigSource.of(new HashMap<>())));

        assertEquals("database.default", failure.key().get());
    }

    @Test
    void failsWhenTheDefaultNamesNoConnection() {
        Map<String, String> values = base();
        values.put("database.default", "nope");

        DatabaseConfigException failure = assertThrows(DatabaseConfigException.class,
                () -> DatabaseConfig.from(MapConfigSource.of(values), MapConfigSource.of(new HashMap<>())));

        assertTrue(failure.getMessage().contains("nope"));
        assertTrue(failure.getMessage().contains("[cache, main]"));
    }

    @Test
    void rejectsABadPortWithoutEchoingIt() {
        Map<String, String> values = base();
        values.put("database.connections.main.port", "55a55");

        DatabaseConfigException failure = assertThrows(DatabaseConfigException.class,
                () -> DatabaseConfig.from(MapConfigSource.of(values), MapConfigSource.of(new HashMap<>())));

        assertEquals("database.connections.main.port", failure.key().get());
        assertFalse(failure.getMessage().contains("55a55"));
    }

    @Test
    void rejectsAPortOutOfRange() {
        ConnectionConfig.Builder builder = ConnectionConfig.builder("main").driver("x");

        assertThrows(DatabaseConfigException.class, () -> builder.port(0));
        assertThrows(DatabaseConfigException.class, () -> builder.port(65_536));
    }

    @Test
    void rejectsABadBoolean() {
        Map<String, String> values = base();
        values.put("database.connections.main.strict_transactions", "maybe");

        DatabaseConfigException failure = assertThrows(DatabaseConfigException.class,
                () -> DatabaseConfig.from(MapConfigSource.of(values), MapConfigSource.of(new HashMap<>())));

        assertEquals("database.connections.main.strict_transactions", failure.key().get());
    }

    @ParameterizedTest
    @CsvSource({"true, true", "TRUE, true", "' False ', false"})
    void readsTheThreadBoundKeyAsTrueOrFalseInAnyCaseWithSpacesTrimmed(String raw, boolean expected) {
        Map<String, String> values = base();
        values.put("database.connections.main.thread_bound_transactions", raw);

        ConnectionConfig main = DatabaseConfig.from(MapConfigSource.of(values), MapConfigSource.of(new HashMap<>()))
                .connection("main").get();

        assertEquals(expected, main.threadBoundTransactions());
    }

    @Test
    void rejectsAThreadBoundValueThatIsNotABooleanWithoutEchoingIt() {
        Map<String, String> values = base();
        values.put("database.connections.main.thread_bound_transactions", "yes");

        DatabaseConfigException failure = assertThrows(DatabaseConfigException.class,
                () -> DatabaseConfig.from(MapConfigSource.of(values), MapConfigSource.of(new HashMap<>())));

        assertEquals("database.connections.main.thread_bound_transactions", failure.key().get());
        assertEquals("main", failure.connection().get());
        assertTrue(failure.getMessage().contains("must be true or false"));
        assertFalse(failure.getMessage().contains("yes"));
    }

    @Test
    void connectionConfigBindsThreadsByDefault() {
        ConnectionConfig config = ConnectionConfig.builder("main").driver("x").build();

        assertTrue(config.threadBoundTransactions());
    }

    @Test
    void connectionConfigSwitchesThreadBindingOffWhenAskedTo() {
        ConnectionConfig config = ConnectionConfig.builder("main").driver("x").threadBoundTransactions(false).build();

        assertFalse(config.threadBoundTransactions());
    }

    @Test
    void builderRejectsADuplicateConnectionAndAnUnknownDefault() {
        ConnectionConfig one = ConnectionConfig.builder("a").driver("x").build();
        DatabaseConfig.Builder duplicate = DatabaseConfig.builder().connection(one);

        assertThrows(DatabaseConfigException.class, () -> duplicate.connection(one));
        assertThrows(DatabaseConfigException.class, () -> DatabaseConfig.builder().connection(one).build());
        assertThrows(DatabaseConfigException.class,
                () -> DatabaseConfig.builder().defaultConnection("zzz").connection(one).build());
    }

    @Test
    void connectionLookupOfAnUnknownNameIsEmpty() {
        DatabaseConfig config = ManagerFixtures.config("a");

        assertFalse(config.connection("b").isPresent());
        assertFalse(config.connection(null).isPresent());
    }

    private static DatabaseConfig load(Map<String, String> values) {
        return DatabaseConfig.from(MapConfigSource.of(values), MapConfigSource.of(new HashMap<>()));
    }

    private static DatabaseConfigException loadFailure(Map<String, String> values) {
        return assertThrows(DatabaseConfigException.class, () -> load(values));
    }

    @Test
    void readKeysBuildTheSameReadSideAsTheBuilder() {
        Map<String, String> values = base();
        values.put("database.connections.main.read.host", "replica.local");
        values.put("database.connections.main.read.port", "6543");
        values.put("database.connections.main.read.database", "app_ro");
        values.put("database.connections.main.read.username", "reader");
        values.put("database.connections.main.read.password", "ro-pass");
        values.put("database.connections.main.read.url", "jdbc:postgresql://replica.local/app_ro");

        ReadSide fromKeys = load(values).connection("main").get().read().get();
        ReadSide fromBuilder = ConnectionConfig.builder("main").driver("pgsql")
                .read(side -> side.host("replica.local").port(6543).database("app_ro").username("reader")
                        .password("ro-pass").url("jdbc:postgresql://replica.local/app_ro"))
                .build().read().get();

        assertEquals(fromBuilder.host(), fromKeys.host());
        assertEquals(fromBuilder.port(), fromKeys.port());
        assertEquals(fromBuilder.database(), fromKeys.database());
        assertEquals(fromBuilder.username(), fromKeys.username());
        assertEquals(fromBuilder.password(), fromKeys.password());
        assertEquals(fromBuilder.url(), fromKeys.url());
        assertEquals("replica.local", fromKeys.host().get());
        assertEquals(6543, fromKeys.port().getAsInt());
    }

    @Test
    void aReadKeyResolvesReferencesFromTheVariableSource() {
        Map<String, String> values = base();
        values.put("database.connections.main.read.host", "${READ_HOST}");

        DatabaseConfig config = DatabaseConfig.from(MapConfigSource.of(values),
                MapConfigSource.of(Map.of("READ_HOST", "replica-from-env")));

        assertEquals("replica-from-env", config.connection("main").get().read().get().host().get());
    }

    @Test
    void aBadReadPortNamesTheConnectionAndKeyWithoutEchoingTheValue() {
        Map<String, String> values = base();
        values.put("database.connections.main.read.port", "abc");

        DatabaseConfigException failure = loadFailure(values);

        assertEquals("main", failure.connection().get());
        assertEquals("database.connections.main.read.port", failure.key().get());
        assertFalse(failure.getMessage().contains("abc"));
    }

    @Test
    void anUnknownReadKeyIsRejectedNamingTheKey() {
        Map<String, String> values = base();
        values.put("database.connections.main.read.foo", "1");

        DatabaseConfigException failure = loadFailure(values);

        assertEquals("main", failure.connection().get());
        assertEquals("database.connections.main.read.foo", failure.key().get());
    }

    @Test
    void aNestedUnknownReadKeyIsRejectedNamingTheKey() {
        Map<String, String> values = base();
        values.put("database.connections.main.read.foo.bar", "1");

        DatabaseConfigException failure = loadFailure(values);

        assertEquals("main", failure.connection().get());
        assertEquals("database.connections.main.read.foo", failure.key().get());
    }

    @Test
    void aValueOnTheReadKeyItselfIsRejected() {
        Map<String, String> values = base();
        values.put("database.connections.main.read", "x");

        DatabaseConfigException failure = loadFailure(values);

        assertEquals("main", failure.connection().get());
        assertEquals("database.connections.main.read", failure.key().get());
    }

    @Test
    void withoutReadKeysTheReadSideIsEmpty() {
        ConnectionConfig main = load(base()).connection("main").get();

        assertFalse(main.read().isPresent());
    }

    @Test
    void failureMessagesNeverContainTheReadPassword() {
        Map<String, String> badPort = base();
        badPort.put("database.connections.main.read.password", "ro-secret-value");
        badPort.put("database.connections.main.read.port", "abc");
        Map<String, String> unknownKey = base();
        unknownKey.put("database.connections.main.read.password", "ro-secret-value");
        unknownKey.put("database.connections.main.read.foo", "1");
        Map<String, String> missingVariable = base();
        missingVariable.put("database.connections.main.read.password", "ro-secret-value");
        missingVariable.put("database.connections.main.read.host", "${NO_SUCH_VAR}");

        assertFalse(loadFailure(badPort).getMessage().contains("ro-secret-value"));
        assertFalse(loadFailure(unknownKey).getMessage().contains("ro-secret-value"));
        assertFalse(loadFailure(missingVariable).getMessage().contains("ro-secret-value"));
    }
}
