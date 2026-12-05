package org.aristonis.diwan.database.manager;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.aristonis.diwan.database.exception.DatabaseConfigException;
import org.junit.jupiter.api.Test;

class ConnectionConfigReadSideTest {

    private static ConnectionConfig.Builder base() {
        return ConnectionConfig.builder("main").driver("pgsql").host("w").port(5432)
                .database("app").username("u").password("p");
    }

    @Test
    void readHoldsOnlyTheValuesTheCallbackSet() {
        ConnectionConfig config = base().read(r -> r.host("r")).build();

        ReadSide side = config.read().orElseThrow();

        assertEquals("r", side.host().orElseThrow());
        assertTrue(side.port().isEmpty());
        assertTrue(side.database().isEmpty());
        assertTrue(side.username().isEmpty());
        assertTrue(side.password().isEmpty());
        assertTrue(side.url().isEmpty());
    }

    @Test
    void readConfigLaysReadValuesOverTheBase() {
        ConnectionConfig config = base().prefix("t_").option("k", "v").read(r -> r.host("r")).build();

        ConnectionConfig effective = config.readConfig().orElseThrow();

        assertEquals("r", effective.host().orElseThrow());
        assertEquals(5432, effective.port().getAsInt());
        assertEquals("app", effective.database().orElseThrow());
        assertEquals("u", effective.username().orElseThrow());
        assertEquals("p", effective.password().orElseThrow());
        assertEquals("pgsql", effective.driver());
        assertEquals("t_", effective.prefix());
        assertEquals("v", effective.options().get("k"));
        assertTrue(effective.read().isEmpty());
    }

    @Test
    void readValuesOverrideEveryBaseValueTheyName() {
        ConnectionConfig config = base().read(r -> r.host("r").port(5433).database("replica")
                .username("ro").password("rp")).build();

        ConnectionConfig effective = config.readConfig().orElseThrow();

        assertEquals("r", effective.host().orElseThrow());
        assertEquals(5433, effective.port().getAsInt());
        assertEquals("replica", effective.database().orElseThrow());
        assertEquals("ro", effective.username().orElseThrow());
        assertEquals("rp", effective.password().orElseThrow());
    }

    @Test
    void secondReadCallReplacesTheFirst() {
        ConnectionConfig config = base().read(r -> r.host("first").port(5433))
                .read(r -> r.database("second")).build();

        ReadSide side = config.read().orElseThrow();

        assertTrue(side.host().isEmpty());
        assertTrue(side.port().isEmpty());
        assertEquals("second", side.database().orElseThrow());
    }

    @Test
    void readCallbackSettingNothingLeavesReadEmpty() {
        ConnectionConfig config = base().read(r -> { }).build();

        assertTrue(config.read().isEmpty());
        assertTrue(config.readConfig().isEmpty());
    }

    @Test
    void configWithoutReadCallHasNoReadSide() {
        ConnectionConfig config = base().build();

        assertTrue(config.read().isEmpty());
        assertTrue(config.readConfig().isEmpty());
    }

    @Test
    void emptyReadCallReplacesAnEarlierSide() {
        ConnectionConfig config = base().read(r -> r.host("r")).read(r -> { }).build();

        assertTrue(config.read().isEmpty());
    }

    @Test
    void readHostDropsTheBaseUrl() {
        ConnectionConfig config = base().url("jdbc:postgresql://w/app").read(r -> r.host("r")).build();

        ConnectionConfig effective = config.readConfig().orElseThrow();

        assertTrue(effective.url().isEmpty());
        assertEquals("r", effective.host().orElseThrow());
    }

    @Test
    void readPortDropsTheBaseUrl() {
        ConnectionConfig config = base().url("jdbc:postgresql://w/app").read(r -> r.port(5433)).build();

        assertTrue(config.readConfig().orElseThrow().url().isEmpty());
    }

    @Test
    void readDatabaseDropsTheBaseUrl() {
        ConnectionConfig config = base().url("jdbc:postgresql://w/app").read(r -> r.database("replica")).build();

        assertTrue(config.readConfig().orElseThrow().url().isEmpty());
    }

    @Test
    void readUrlReplacesTheBaseUrl() {
        ConnectionConfig config = base().url("jdbc:postgresql://w/app")
                .read(r -> r.url("jdbc:postgresql://r/app")).build();

        assertEquals("jdbc:postgresql://r/app", config.readConfig().orElseThrow().url().orElseThrow());
    }

    @Test
    void readWithOnlyCredentialsInheritsTheBaseUrl() {
        ConnectionConfig config = base().url("jdbc:postgresql://w/app").read(r -> r.username("ro")).build();

        ConnectionConfig effective = config.readConfig().orElseThrow();

        assertEquals("jdbc:postgresql://w/app", effective.url().orElseThrow());
        assertEquals("ro", effective.username().orElseThrow());
    }

    @Test
    void toStringNeverShowsReadSecrets() {
        ConnectionConfig config = base().read(r -> r.password("s3cret")
                .url("jdbc:postgresql://r/app?password=s3cret")).build();

        assertFalse(config.toString().contains("s3cret"));
        assertFalse(config.read().orElseThrow().toString().contains("s3cret"));
    }

    @Test
    void readPortZeroIsRejected() {
        DatabaseConfigException failure = assertThrows(DatabaseConfigException.class,
                () -> base().read(r -> r.port(0)));

        assertEquals("read.port", failure.key().orElseThrow());
    }

    @Test
    void readPortAboveRangeIsRejected() {
        DatabaseConfigException failure = assertThrows(DatabaseConfigException.class,
                () -> base().read(r -> r.port(70_000)));

        assertEquals("read.port", failure.key().orElseThrow());
    }
}
