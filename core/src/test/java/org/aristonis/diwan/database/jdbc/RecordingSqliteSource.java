package org.aristonis.diwan.database.jdbc;

import java.io.PrintWriter;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.nio.file.Path;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.SQLFeatureNotSupportedException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.logging.Logger;
import javax.sql.DataSource;
import org.sqlite.SQLiteConfig;
import org.sqlite.SQLiteDataSource;

/**
 * Real SQLite file database that behaves like a one-connection pool and records what is sent to it.
 *
 * <p>Every borrow gets a proxy over the same physical connection, and closing the proxy does nothing,
 * so a setting left on the connection shows to the next borrower. The proxy records auto-commit
 * switches, commits, rollbacks, aborts and every SQL text, before any planned failure runs. An aborted
 * connection is kept open aside and the next borrow opens a fresh one. Closing the source closes every
 * physical connection it opened.
 */
final class RecordingSqliteSource implements DataSource, AutoCloseable {

    private static final int DEFAULT_BUSY_TIMEOUT_MILLIS = 10_000;

    private final Path file;
    private final List<String> events = new CopyOnWriteArrayList<>();
    private final List<PlannedFailure> failures = new CopyOnWriteArrayList<>();
    private final List<java.sql.Connection> physical = new CopyOnWriteArrayList<>();
    private final List<java.sql.Connection> aborted = new CopyOnWriteArrayList<>();
    private final AtomicInteger borrowed = new AtomicInteger();
    private final AtomicInteger returned = new AtomicInteger();

    private boolean isImmediate;
    private boolean isAutoCommitOff;
    private int busyTimeoutMillis = DEFAULT_BUSY_TIMEOUT_MILLIS;
    private java.sql.Connection current;

    /** Statement text whose next executions fail, matched on normalised text. */
    private static final class PlannedFailure {
        final String sql;
        final AtomicInteger remaining;
        final SQLException template;

        PlannedFailure(String sql, int times, SQLException template) {
            this.sql = sql;
            this.remaining = new AtomicInteger(times);
            this.template = template;
        }
    }

    /**
     * Creates a source over a SQLite database file.
     *
     * @param file the database file, created on first use
     */
    RecordingSqliteSource(Path file) {
        this.file = file;
    }

    /**
     * Makes every connection open its transactions with {@code BEGIN IMMEDIATE}; call before the first borrow.
     *
     * @return this source
     */
    RecordingSqliteSource withImmediateTransactions() {
        isImmediate = true;
        return this;
    }

    /**
     * Sets how long SQLite waits on a lock; call before the first borrow. The default is ten seconds.
     *
     * @param millis the wait in milliseconds, zero to fail at once
     * @return this source
     */
    RecordingSqliteSource withBusyTimeout(int millis) {
        busyTimeoutMillis = millis;
        return this;
    }

    /**
     * Hands out the connection with auto-commit off, as a pool configured that way does; call before the first borrow.
     *
     * @return this source
     */
    RecordingSqliteSource withAutoCommitOff() {
        isAutoCommitOff = true;
        return this;
    }

    /**
     * Fails the next statements whose normalised text (trimmed, single spaces, case ignored) equals the given one.
     *
     * @param sql the statement text to match
     * @param times how many executions fail; later ones run normally
     * @param failure the failure to throw, copied for each use (message, SQL state, vendor code)
     * @return this source
     */
    RecordingSqliteSource failNext(String sql, int times, SQLException failure) {
        failures.add(new PlannedFailure(normalise(sql), times, failure));
        return this;
    }

    /**
     * Returns what was recorded, in order: {@code setAutoCommit true|false}, {@code commit}, {@code rollback}
     * (without savepoint), {@code abort} and {@code sql <text as sent>}.
     *
     * @return a snapshot of the events
     */
    List<String> events() {
        return List.copyOf(events);
    }

    /**
     * Returns only the SQL texts sent, as sent.
     *
     * @return a snapshot of the statements
     */
    List<String> statements() {
        List<String> sent = new ArrayList<>();
        for (String event : events) {
            if (event.startsWith("sql ")) {
                sent.add(event.substring("sql ".length()));
            }
        }
        return sent;
    }

    /**
     * Counts the times a statement was sent, comparing normalised text.
     *
     * @param sql the statement text to count
     * @return the number of times it was sent
     */
    int count(String sql) {
        String wanted = normalise(sql);
        return (int) statements().stream().filter(sent -> normalise(sent).equals(wanted)).count();
    }

    /** Forgets every recorded event; planned failures stay. */
    void clearEvents() {
        events.clear();
    }

    /**
     * Returns the number of connections borrowed and not yet closed.
     *
     * @return the open borrow count
     */
    int openBorrows() {
        return borrowed.get() - returned.get();
    }

    /**
     * Returns how many times a connection was borrowed.
     *
     * @return the borrow count
     */
    int borrowCount() {
        return borrowed.get();
    }

    /**
     * Returns how many borrowed connections were closed.
     *
     * @return the close count, each borrow counted once
     */
    int closeCount() {
        return returned.get();
    }

    /**
     * Returns every physical connection opened so far, aborted ones included.
     *
     * @return a snapshot of the connections, still open until this source is closed
     */
    List<java.sql.Connection> physicalConnections() {
        return List.copyOf(physical);
    }

    /**
     * Returns the connections dropped by {@code abort}, kept open so a test can read them.
     *
     * @return a snapshot of the aborted connections
     */
    List<java.sql.Connection> abortedConnections() {
        return List.copyOf(aborted);
    }

    /**
     * Opens a separate physical connection to the same file with the same settings, closed with this source.
     *
     * @return a connection that is not recorded and not shared with borrowers
     * @throws SQLException if the connection cannot be opened
     */
    java.sql.Connection independentConnection() throws SQLException {
        java.sql.Connection own = open();
        physical.add(own);
        return own;
    }

    /**
     * Reads {@code PRAGMA query_only} on the shared physical connection, opening it if none is open.
     *
     * @return the value, 0 or 1
     * @throws SQLException if the read fails
     */
    int queryOnly() throws SQLException {
        return readPragma(sharedConnection(), "query_only");
    }

    /**
     * Reads {@code PRAGMA busy_timeout} on the shared physical connection, opening it if none is open.
     *
     * @return the timeout in milliseconds
     * @throws SQLException if the read fails
     */
    int busyTimeout() throws SQLException {
        return readPragma(sharedConnection(), "busy_timeout");
    }

    /**
     * Reads {@code PRAGMA query_only} on a physical connection, such as an aborted one.
     *
     * @param connection the physical connection
     * @return the value, 0 or 1
     * @throws SQLException if the read fails
     */
    static int queryOnly(java.sql.Connection connection) throws SQLException {
        return readPragma(connection, "query_only");
    }

    /**
     * Returns a provider over this source that counts as one borrow per acquire.
     *
     * @param isExternal whether the provider reports an outer transaction, as a Spring-managed one does
     * @return a provider whose release rolls back and closes the proxy when external, otherwise only closes it
     */
    JdbcConnectionProvider provider(boolean isExternal) {
        return new JdbcConnectionProvider() {
            @Override
            public java.sql.Connection acquire() throws SQLException {
                return getConnection();
            }

            @Override
            public void release(java.sql.Connection connection) throws SQLException {
                if (isExternal) {
                    connection.rollback();
                }
                connection.close();
            }

            @Override
            public boolean inExternalTransaction(java.sql.Connection connection) {
                return isExternal;
            }
        };
    }

    /** Closes every physical connection opened, including aborted ones; closing twice is harmless. */
    @Override
    public synchronized void close() throws SQLException {
        SQLException first = null;
        for (java.sql.Connection connection : physical) {
            try {
                connection.close();
            } catch (SQLException e) {
                if (first == null) {
                    first = e;
                } else {
                    first.addSuppressed(e);
                }
            }
        }
        if (first != null) {
            throw first;
        }
    }

    @Override
    public java.sql.Connection getConnection() throws SQLException {
        java.sql.Connection real = sharedConnection();
        borrowed.incrementAndGet();
        AtomicBoolean isClosed = new AtomicBoolean();
        return (java.sql.Connection) Proxy.newProxyInstance(java.sql.Connection.class.getClassLoader(),
                new Class<?>[] {java.sql.Connection.class}, (proxy, method, args) -> {
                    switch (method.getName()) {
                        case "close":
                            if (isClosed.compareAndSet(false, true)) {
                                returned.incrementAndGet();
                            }
                            return null;
                        case "abort":
                            events.add("abort");
                            drop(real);
                            return null;
                        case "setAutoCommit":
                            events.add("setAutoCommit " + args[0]);
                            break;
                        case "commit":
                            events.add("commit");
                            break;
                        case "rollback":
                            if (args == null) {
                                events.add("rollback");
                            }
                            break;
                        case "prepareStatement":
                            send((String) args[0]);
                            break;
                        case "createStatement":
                            return recording((Statement) call(real, method, args));
                        default:
                            break;
                    }
                    return call(real, method, args);
                });
    }

    private Statement recording(Statement real) {
        return (Statement) Proxy.newProxyInstance(Statement.class.getClassLoader(), new Class<?>[] {Statement.class},
                (proxy, method, args) -> {
                    if (method.getName().startsWith("execute") && args != null && args.length > 0
                            && args[0] instanceof String) {
                        send((String) args[0]);
                    }
                    return call(real, method, args);
                });
    }

    private void send(String sql) throws SQLException {
        events.add("sql " + sql);
        String normalised = normalise(sql);
        for (PlannedFailure failure : failures) {
            if (failure.sql.equals(normalised) && failure.remaining.getAndUpdate(left -> Math.max(0, left - 1)) > 0) {
                throw new SQLException(failure.template.getMessage(), failure.template.getSQLState(),
                        failure.template.getErrorCode());
            }
        }
    }

    private synchronized java.sql.Connection sharedConnection() throws SQLException {
        if (current == null) {
            current = open();
            physical.add(current);
        }
        return current;
    }

    private synchronized void drop(java.sql.Connection real) {
        if (current == real) {
            aborted.add(real);
            current = null;
        }
    }

    private java.sql.Connection open() throws SQLException {
        SQLiteConfig config = new SQLiteConfig();
        if (isImmediate) {
            config.setTransactionMode(SQLiteConfig.TransactionMode.IMMEDIATE);
        }
        SQLiteDataSource target = new SQLiteDataSource(config);
        target.setUrl("jdbc:sqlite:" + file);
        target.setBusyTimeout(busyTimeoutMillis);
        java.sql.Connection real = target.getConnection();
        if (isAutoCommitOff) {
            real.setAutoCommit(false);
        }
        return real;
    }

    private static int readPragma(java.sql.Connection connection, String pragma) throws SQLException {
        try (Statement statement = connection.createStatement();
                ResultSet rows = statement.executeQuery("PRAGMA " + pragma)) {
            rows.next();
            return rows.getInt(1);
        }
    }

    private static String normalise(String sql) {
        return sql.trim().replaceAll("\\s+", " ").toLowerCase(Locale.ROOT);
    }

    private static Object call(Object target, Method method, Object[] args) throws Throwable {
        try {
            return method.invoke(target, args);
        } catch (InvocationTargetException e) {
            throw e.getCause();
        }
    }

    @Override
    public java.sql.Connection getConnection(String username, String password) throws SQLException {
        return getConnection();
    }

    @Override
    public PrintWriter getLogWriter() {
        return null;
    }

    @Override
    public void setLogWriter(PrintWriter out) {
    }

    @Override
    public void setLoginTimeout(int seconds) {
    }

    @Override
    public int getLoginTimeout() {
        return 0;
    }

    @Override
    public Logger getParentLogger() throws SQLFeatureNotSupportedException {
        throw new SQLFeatureNotSupportedException();
    }

    @Override
    public <T> T unwrap(Class<T> type) throws SQLException {
        throw new SQLException("not a wrapper");
    }

    @Override
    public boolean isWrapperFor(Class<?> type) {
        return false;
    }
}
