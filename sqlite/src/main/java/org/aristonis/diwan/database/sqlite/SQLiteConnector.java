package org.aristonis.diwan.database.sqlite;

import org.aristonis.diwan.database.sqlite.SingleConnectionDataSource;
import java.io.File;
import java.net.URI;
import java.sql.SQLException;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.TimeUnit;
import java.util.logging.Level;
import java.util.logging.Logger;
import javax.sql.DataSource;
import org.aristonis.diwan.database.Connection;
import org.aristonis.diwan.database.ConnectionBuilder;
import org.aristonis.diwan.database.config.LockWaitOption;
import org.aristonis.diwan.database.jdbc.DriverManagerDataSource;
import org.aristonis.diwan.database.manager.ConnectionConfig;
import org.aristonis.diwan.database.manager.Connector;
import org.aristonis.diwan.database.exception.DatabaseConfigException;
import org.aristonis.diwan.database.migrations.FileMigrationLock;
import org.aristonis.diwan.database.migrations.MigrationLock;
import org.aristonis.diwan.database.query.QueryFactory;
import org.aristonis.diwan.database.schema.Schema;

/**
 * The {@link Connector} for SQLite, driver name {@code sqlite}.
 *
 * <p>The {@code database} setting is a file path or {@code :memory:}. A {@code url} setting, when
 * present, replaces both and is used as given. The {@code foreign_keys} option turns foreign key
 * enforcement on or off for every connection; it is on unless set to {@code false}, as in Laravel.
 *
 * <p>An in-memory database ({@code :memory:}, or a {@code url} of {@code jdbc:sqlite::memory:},
 * {@code jdbc:sqlite:file::memory:} or any URL with {@code mode=memory}) is private to one JDBC
 * connection in SQLite. The connector therefore opens one connection, keeps it for the life of the
 * Diwan connection and lends it to one session at a time; a second session waits until the first
 * ends, up to the {@code busy_timeout} option in milliseconds (default 30000), then fails with an
 * {@link SQLException}. The data lives until {@link #close(Connection)} runs, that is, until the
 * manager purges or closes the connection. A session that needs the database while another session
 * of the same thread holds it, such as a seeder that queries inside its own transaction, must use
 * the transaction's connection.
 *
 * <p>The {@code transaction_mode} option, {@code deferred}, {@code immediate} or {@code exclusive} in
 * any case, sets how a transaction begins and is passed to the driver as {@code transaction_mode=<UPPER>}
 * unless the URL already names it; unset leaves the driver's default, deferred. A deferred transaction
 * that reads and then writes can fail with a busy error when another writer got in between; immediate
 * takes the write lock at the start and makes writers queue. The {@code busy_timeout} option, when set,
 * is also passed to every URL the connector builds, file or in-memory, as {@code busy_timeout=<milliseconds>}
 * unless the URL names it, so a writer waits that long for the lock; unset leaves the driver's own wait.
 * The {@code lock_wait} option, a duration such as {@code 5s} or {@code 500ms}, is another spelling of
 * {@code busy_timeout}; when both are set they must name the same number of milliseconds.
 *
 * <p>When the application supplies a {@link DataSource}, it is used as is: no URL is built, no
 * option, including {@code transaction_mode} and {@code busy_timeout}, is applied and no connection is held back.
 * A connection it hands out in manual-commit mode still commits through the driver's {@code commit()}, which
 * begins a new transaction in immediate mode.
 *
 * <p>A migration run on a file database takes a {@link FileMigrationLock} on a {@code .migrate.lock}
 * file beside the database file, so two processes do not migrate it at once. The file is the
 * {@code database} setting, or else the target of the {@code url} setting; a {@code file:} target is
 * read as a URI. The {@code lock_wait} option sets how long a run waits for the lock, 60 seconds when
 * unset. An in-memory database has no lock. A supplied {@link DataSource} gets the lock only when
 * the {@code database} or {@code url} setting names the file; without either there is no lock.
 *
 * <p>A read side opens its database read-only: a write through it fails, and a missing read file is
 * not created.
 *
 * <p>Instances are safe to share across threads and across connection names.
 */
public final class SQLiteConnector implements Connector {

    /** The driver name this connector answers to. */
    public static final String DRIVER = "sqlite";

    private static final Logger LOGGER = Logger.getLogger(SQLiteConnector.class.getName());
    private static final String URL_PREFIX = "jdbc:sqlite:";
    private static final String FILE_SCHEME = "file:";
    private static final String FOREIGN_KEYS = "foreign_keys";
    private static final String BUSY_TIMEOUT = "busy_timeout";
    private static final String OPEN_MODE = "open_mode";
    // SQLITE_OPEN_READONLY, read by the driver as the open flags.
    private static final String READ_ONLY_FLAG = "1";
    private static final String TRANSACTION_MODE = "transaction_mode";
    private static final long DEFAULT_BUSY_TIMEOUT_MILLIS = 30_000L;

    // The single-connection sources are looked up by the identity of the connection they serve.
    private final Map<Connection, SingleConnectionDataSource> memorySources =
            Collections.synchronizedMap(new IdentityHashMap<>());

    /**
     * Creates a connector.
     */
    public SQLiteConnector() {
    }

    @Override
    public String driver() {
        return DRIVER;
    }

    /**
     * {@inheritDoc}
     *
     * @throws DatabaseConfigException if neither {@code url} nor {@code database} is set, if
     *     {@code foreign_keys} is not a boolean, if {@code transaction_mode} is not deferred, immediate
     *     or exclusive, if {@code busy_timeout} is not a number of milliseconds, zero or more, if {@code lock_wait}
     *     is not a positive duration, if both are set and differ, if the read side is an in-memory
     *     database, if a read {@code url} does not start with {@code jdbc:sqlite:}, or if the database is
     *     in memory and a read side is set
     * @throws IllegalStateException if the in-memory database cannot be opened
     */
    @Override
    public Connection connect(ConnectionConfig config, DataSource dataSource) {
        DataSource readSource = readSource(config, dataSource);
        String url = dataSource == null ? jdbcUrl(config) : null;
        SingleConnectionDataSource memory = url != null && isMemoryUrl(url) ? openMemory(config, url) : null;
        DataSource source = dataSource != null ? dataSource : memory != null ? memory : newDataSource(config, url);
        try {
            ConnectionBuilder builder = Connection.builder().name(config.name()).dataSource(source)
                    .tablePrefix(config.prefix()).strictTransactions(config.strictTransactions())
                    .threadBoundTransactions(config.threadBoundTransactions());
            if (readSource != null) {
                builder.readDataSource(readSource);
            }
            Connection connection = builder.build();
            if (memory != null) {
                memorySources.put(connection, memory);
            }
            return connection;
        } catch (RuntimeException | Error e) {
            closeQuietly(memory);
            throw e;
        }
    }

    // Runs before the write side opens, so a refused read side leaves no database file behind.
    // Package-private so tests can open the read source without a connection.
    static DataSource readSource(ConnectionConfig config, DataSource dataSource) {
        ConnectionConfig read = config.readConfig().orElse(null);
        if (read == null) {
            return null;
        }
        if (dataSource == null && isMemoryUrl(jdbcUrl(config))) {
            throw new DatabaseConfigException(
                    "Connection [" + config.name() + "] cannot have a read side while its database is in memory",
                    config.name(), "read");
        }
        String readUrl = jdbcUrl(read);
        if (!readUrl.regionMatches(true, 0, URL_PREFIX, 0, URL_PREFIX.length())) {
            throw new DatabaseConfigException(
                    "Connection [" + config.name() + "] read url must start with " + URL_PREFIX,
                    config.name(), "read.url");
        }
        if (isMemoryUrl(readUrl)) {
            throw new DatabaseConfigException(
                    "Connection [" + config.name() + "] cannot use an in-memory database as its read side",
                    config.name(), "read");
        }
        return newDataSource(read, appendOption(readUrl, OPEN_MODE, READ_ONLY_FLAG));
    }

    @Override
    public QueryFactory query(Connection connection) {
        return SQLiteQuery.of(connection);
    }

    @Override
    public Schema schema(Connection connection) {
        return SQLiteSchema.of(connection);
    }

    /**
     * {@inheritDoc}
     *
     * <p>Closes the connection of an in-memory database, which drops the database. Does nothing for
     * a connection without one.
     */
    @Override
    public void close(Connection connection) {
        closeQuietly(memorySources.remove(connection));
    }

    /**
     * {@inheritDoc}
     *
     * <p>The lock is a {@link FileMigrationLock} on the database file; it is empty for an in-memory
     * database and when no setting names the file.
     *
     * @throws DatabaseConfigException if {@code lock_wait} is not a positive duration
     */
    @Override
    public Optional<MigrationLock> lock(ConnectionConfig config, DataSource dataSource) {
        Optional<File> file = databaseFile(config);
        if (!file.isPresent()) {
            return Optional.empty();
        }
        String lockWait = config.options().get(LockWaitOption.KEY);
        File database = file.get();
        MigrationLock lock = lockWait == null
                ? new FileMigrationLock(() -> database)
                : new FileMigrationLock(() -> database,
                        LockWaitOption.parseMillis(config.name(), LockWaitOption.KEY, lockWait),
                        TimeUnit.MILLISECONDS);
        return Optional.of(lock);
    }

    // Package-private so tests can check which file is locked.
    static Optional<File> databaseFile(ConnectionConfig config) {
        // The url wins over database, as in jdbcUrl, so the lock sits beside the file actually opened.
        String database = config.database().orElse("").trim();
        String url = config.url().orElse(database.isEmpty() ? null : URL_PREFIX + database);
        if (url == null || isMemoryUrl(url)) {
            return Optional.empty();
        }
        String target = urlTarget(url);
        return target == null || target.isEmpty() ? Optional.empty() : Optional.of(fileOf(target));
    }

    // A file: target is a URI, so %20 and file:///path decode; anything the URI parser refuses is a plain path.
    private static File fileOf(String target) {
        if (!target.regionMatches(true, 0, FILE_SCHEME, 0, FILE_SCHEME.length())) {
            return new File(target);
        }
        try {
            return new File(new URI(target));
        } catch (java.net.URISyntaxException | IllegalArgumentException e) {
            return new File(target.substring(FILE_SCHEME.length()));
        }
    }

    // Package-private so tests can check the URL without opening a database.
    static String jdbcUrl(ConnectionConfig config) {
        String url = config.url().orElse(null);
        if (url != null) {
            return withOptions(url, config);
        }
        String database = config.database().orElse("");
        if (database.trim().isEmpty()) {
            throw new DatabaseConfigException(
                    "Connection [" + config.name() + "] needs a database path or :memory: (key database)",
                    config.name(), "database");
        }
        return withOptions(URL_PREFIX + database.trim(), config);
    }

    private static String withOptions(String url, ConnectionConfig config) {
        return withBusyTimeout(withTransactionMode(withForeignKeys(url, config), config), config);
    }

    private static String withTransactionMode(String url, ConnectionConfig config) {
        String raw = config.options().get(TRANSACTION_MODE);
        if (raw == null) {
            return url;
        }
        String mode = raw.trim().toUpperCase(Locale.ROOT);
        if (!mode.equals("DEFERRED") && !mode.equals("IMMEDIATE") && !mode.equals("EXCLUSIVE")) {
            throw new DatabaseConfigException("Connection [" + config.name() + "] option " + TRANSACTION_MODE
                    + " must be deferred, immediate or exclusive, got [" + raw + "]", config.name(), TRANSACTION_MODE);
        }
        return appendOption(url, TRANSACTION_MODE, mode);
    }

    private static String withBusyTimeout(String url, ConnectionConfig config) {
        if (config.options().get(BUSY_TIMEOUT) == null && config.options().get(LockWaitOption.KEY) == null) {
            return url;
        }
        return appendOption(url, BUSY_TIMEOUT, Long.toString(busyTimeoutMillis(config)));
    }

    private static String appendOption(String url, String name, String value) {
        if (url.toLowerCase(Locale.ROOT).contains(name + "=")) {
            return url;
        }
        return url + (url.indexOf('?') >= 0 ? "&" : "?") + name + "=" + value;
    }

    private static String withForeignKeys(String url, ConnectionConfig config) {
        if (url.toLowerCase(Locale.ROOT).contains(FOREIGN_KEYS + "=")) {
            return url;
        }
        String raw = config.options().get(FOREIGN_KEYS);
        boolean isEnabled = raw == null || parseBoolean(config, raw);
        return url + (url.indexOf('?') >= 0 ? "&" : "?") + FOREIGN_KEYS + "=" + isEnabled;
    }

    private static boolean parseBoolean(ConnectionConfig config, String raw) {
        String text = raw.trim().toLowerCase(Locale.ROOT);
        if (text.equals("true") || text.equals("1") || text.equals("on")) {
            return true;
        }
        if (text.equals("false") || text.equals("0") || text.equals("off")) {
            return false;
        }
        throw new DatabaseConfigException("Connection [" + config.name() + "] option " + FOREIGN_KEYS
                + " must be true or false, got [" + raw + "]", config.name(), FOREIGN_KEYS);
    }

    // Package-private so tests can check which URLs get a single connection.
    static boolean isMemoryUrl(String url) {
        String target = urlTarget(url);
        if (target == null) {
            return false;
        }
        // The target is the part before the query; the query can carry mode=memory of a file: URI.
        return SQLiteNames.isMemoryTarget(target) || SQLiteNames.isMemoryTarget(url.substring(URL_PREFIX.length()));
    }

    // The part of a jdbc:sqlite: URL between the prefix and the query, in its original case; null for another URL.
    static String urlTarget(String url) {
        if (!url.regionMatches(true, 0, URL_PREFIX, 0, URL_PREFIX.length())) {
            return null;
        }
        int query = url.indexOf('?');
        return query < 0 ? url.substring(URL_PREFIX.length()) : url.substring(URL_PREFIX.length(), query);
    }

    private static DataSource newDataSource(ConnectionConfig config, String url) {
        return new DriverManagerDataSource(url, config.username().orElse(null), config.password().orElse(null));
    }

    private static SingleConnectionDataSource openMemory(ConnectionConfig config, String url) {
        long timeout = busyTimeoutMillis(config);
        java.sql.Connection real;
        try {
            real = newDataSource(config, url).getConnection();
        } catch (SQLException e) {
            throw new IllegalStateException(
                    "Cannot open the in-memory database of connection [" + config.name() + "]", e);
        }
        return new SingleConnectionDataSource(config.name(), real, timeout);
    }

    // busy_timeout and lock_wait name the same wait; one of them, or both when they agree, sets it.
    private static long busyTimeoutMillis(ConnectionConfig config) {
        String lockWait = config.options().get(LockWaitOption.KEY);
        long fromBusy = parseBusyTimeout(config);
        if (lockWait == null) {
            return fromBusy;
        }
        long fromLockWait = LockWaitOption.parseMillis(config.name(), LockWaitOption.KEY, lockWait);
        if (config.options().get(BUSY_TIMEOUT) != null && fromBusy != fromLockWait) {
            throw new DatabaseConfigException("Connection [" + config.name() + "] options " + BUSY_TIMEOUT + " and "
                    + LockWaitOption.KEY + " name the same wait and must agree", config.name(), LockWaitOption.KEY);
        }
        return fromLockWait;
    }

    private static long parseBusyTimeout(ConnectionConfig config) {
        String raw = config.options().get(BUSY_TIMEOUT);
        if (raw == null) {
            return DEFAULT_BUSY_TIMEOUT_MILLIS;
        }
        try {
            long value = Long.parseLong(raw.trim());
            if (value >= 0) {
                return value;
            }
        } catch (NumberFormatException e) {
            // Falls through to the same message as a negative number.
        }
        throw new DatabaseConfigException("Connection [" + config.name() + "] option " + BUSY_TIMEOUT
                + " must be a number of milliseconds, zero or more, got [" + raw + "]", config.name(), BUSY_TIMEOUT);
    }

    private static void closeQuietly(SingleConnectionDataSource memory) {
        if (memory == null) {
            return;
        }
        try {
            memory.close();
        } catch (SQLException e) {
            LOGGER.log(Level.WARNING, "Failed to close the in-memory SQLite database", e);
        }
    }
}
