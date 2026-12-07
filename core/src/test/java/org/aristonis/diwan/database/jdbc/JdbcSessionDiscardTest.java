package org.aristonis.diwan.database.jdbc;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import org.aristonis.diwan.database.driver.DriverSession;
import org.aristonis.diwan.database.exception.DriverException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.sqlite.SQLiteDataSource;

/** What a discarded session does with its connection when the driver refuses or accepts the abort. */
class JdbcSessionDiscardTest {

    @TempDir
    Path folder;

    /** Gives out one SQLite connection as a proxy that records calls and can refuse the abort. */
    private final class Provider implements JdbcConnectionProvider {
        final List<String> events = Collections.synchronizedList(new ArrayList<String>());
        final AtomicBoolean isAbortRefused = new AtomicBoolean();
        final AtomicBoolean isAutoCommitOn = new AtomicBoolean(true);
        final AtomicBoolean isAutoCommitFaked = new AtomicBoolean();

        @Override
        public Connection acquire() throws SQLException {
            SQLiteDataSource source = new SQLiteDataSource();
            source.setUrl("jdbc:sqlite:" + folder.resolve("discard.db"));
            Connection real = source.getConnection();
            return (Connection) Proxy.newProxyInstance(Connection.class.getClassLoader(),
                    new Class<?>[] {Connection.class}, (proxy, method, args) -> {
                        String name = method.getName();
                        if (name.equals("abort") && isAbortRefused.get()) {
                            events.add("abort refused");
                            throw new SecurityException("checking permissions is not supported");
                        }
                        if (name.equals("getAutoCommit") && isAutoCommitFaked.get()) {
                            return isAutoCommitOn.get();
                        }
                        if (name.equals("rollback") && isAutoCommitFaked.get()) {
                            events.add("rollback()");
                            return null;
                        }
                        if (name.equals("createStatement") && isAbortRefused.get()) {
                            return recordingStatement();
                        }
                        events.add(name);
                        try {
                            return method.invoke(real, args);
                        } catch (InvocationTargetException e) {
                            throw e.getCause();
                        }
                    });
        }

        private Statement recordingStatement() {
            return (Statement) Proxy.newProxyInstance(Statement.class.getClassLoader(),
                    new Class<?>[] {Statement.class}, (proxy, method, args) -> {
                        if (method.getName().equals("execute")) {
                            events.add("execute " + args[0]);
                            return false;
                        }
                        return null;
                    });
        }

        @Override
        public void release(Connection connection) {
            events.add("release");
        }
    }

    private static DriverException discardFailure(DriverSession session) {
        return assertThrows(DriverException.class, session::discard);
    }

    @Test
    void aRefusedAbortRollsBackWithAStatementBeforeTheConnectionIsReleasedAndNamesTheAbort() {
        Provider provider = new Provider();
        DriverSession session = new JdbcDriver(provider).open();
        provider.events.clear();
        provider.isAbortRefused.set(true);

        DriverException failure = discardFailure(session);

        assertTrue(provider.events.indexOf("execute rollback") > provider.events.indexOf("abort refused"));
        assertTrue(provider.events.indexOf("release") > provider.events.indexOf("execute rollback"));
        assertEquals("Failed to abort the database connection", failure.getCause().getMessage());
        assertInstanceOf(SecurityException.class, failure.getCause().getCause());
    }

    @Test
    void aRefusedAbortOnAConnectionWithAutoCommitOffCallsRollbackBeforeTheConnectionIsReleased() {
        Provider provider = new Provider();
        DriverSession session = new JdbcDriver(provider).open();
        provider.events.clear();
        provider.isAbortRefused.set(true);
        provider.isAutoCommitFaked.set(true);
        provider.isAutoCommitOn.set(false);

        discardFailure(session);

        assertTrue(provider.events.contains("rollback()"));
        assertFalse(provider.events.contains("execute rollback"));
        assertTrue(provider.events.indexOf("release") > provider.events.indexOf("rollback()"));
    }

    @Test
    void anAcceptedAbortAttemptsNoRollbackAndReleasesTheConnection() {
        Provider provider = new Provider();
        DriverSession session = new JdbcDriver(provider).open();
        provider.events.clear();

        session.discard();

        assertTrue(provider.events.contains("abort"));
        assertTrue(provider.events.contains("release"));
        assertFalse(provider.events.contains("rollback"));
        assertFalse(provider.events.contains("createStatement"));
    }
}
