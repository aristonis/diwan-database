package org.aristonis.diwan.database.jdbc;

import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import org.aristonis.diwan.database.TransactionOptions;
import org.aristonis.diwan.database.driver.LockWaitGuard;

/**
 * The transaction settings of SQLite: the {@code query_only} pragma of the connection.
 *
 * <p>SQLite has no read-only transaction, so a read-only request turns {@code query_only} on after the
 * transaction begins and off again when it ends. SQLite transactions are always serializable, so an
 * isolation level alone sends nothing.
 *
 * <p>Instances hold no state and are safe to share across threads.
 */
final class SqliteQueryOnly implements JdbcTransactionSettings {

    /** The guard for a request that needs no statement. */
    private static final LockWaitGuard NO_OP = new LockWaitGuard() {
        @Override
        public void beforeBegin() {
            // Nothing is sent for an isolation level alone.
        }

        @Override
        public void afterBegin() {
            // Nothing is sent for an isolation level alone.
        }

        @Override
        public void restore() {
            // Nothing was applied, so nothing is put back.
        }
    };

    /** Creates the strategy. */
    SqliteQueryOnly() {
    }

    @Override
    public LockWaitGuard guard(Connection connection, TransactionOptions options) {
        if (!options.isReadOnly()) {
            return NO_OP;
        }
        return new Guard(connection);
    }

    private static final class Guard implements LockWaitGuard {
        private final Connection connection;
        /** Whether the pragma may be on; kept until an OFF has succeeded. */
        private volatile boolean isApplied;

        Guard(Connection connection) {
            this.connection = connection;
        }

        @Override
        public void beforeBegin() {
            // The pragma is set inside the transaction, after the begin.
        }

        @Override
        public void afterBegin() {
            // Marked first: a failed ON may still have taken effect, so the restore must send an OFF.
            isApplied = true;
            send("PRAGMA query_only = ON");
        }

        @Override
        public void restore() {
            if (!isApplied) {
                return;
            }
            send("PRAGMA query_only = OFF");
            isApplied = false;
        }

        private void send(String sql) {
            try (Statement statement = connection.createStatement()) {
                statement.execute(sql);
            } catch (SQLException e) {
                throw new JdbcLockWait.Failure(e);
            }
        }
    }
}
