package org.aristonis.diwan.database.jdbc;

import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.Optional;
import org.aristonis.diwan.database.TransactionIsolation;
import org.aristonis.diwan.database.TransactionOptions;
import org.aristonis.diwan.database.driver.LockWaitGuard;

/**
 * The transaction settings of PostgreSQL: one {@code SET TRANSACTION} statement right after the begin.
 *
 * <p>The isolation level and the read-only mode go out together in a single statement, before any
 * query of the transaction. The statement text comes from a fixed table, so no caller text reaches
 * the SQL. The settings end with the transaction, so a guard restores nothing.
 *
 * <p>Instances hold no state and are safe to share across threads.
 */
final class PostgresSetTransaction implements JdbcTransactionSettings {

    PostgresSetTransaction() {
    }

    @Override
    public LockWaitGuard guard(Connection connection, TransactionOptions options) {
        return new Guard(connection, statementFor(options));
    }

    // Returns null when the options ask for neither setting.
    private static String statementFor(TransactionOptions options) {
        Optional<TransactionIsolation> level = options.isolation();
        if (!level.isPresent() && !options.isReadOnly()) {
            return null;
        }
        StringBuilder sql = new StringBuilder("SET TRANSACTION");
        if (level.isPresent()) {
            sql.append(" ISOLATION LEVEL ").append(levelText(level.get()));
        }
        if (options.isReadOnly()) {
            sql.append(level.isPresent() ? ", READ ONLY" : " READ ONLY");
        }
        return sql.toString();
    }

    private static String levelText(TransactionIsolation level) {
        switch (level) {
            case READ_COMMITTED:
                return "READ COMMITTED";
            case REPEATABLE_READ:
                return "REPEATABLE READ";
            case SERIALIZABLE:
                return "SERIALIZABLE";
            default:
                throw new IllegalStateException("Unsupported isolation level: " + level);
        }
    }

    private static final class Guard implements LockWaitGuard {
        private final Connection connection;
        /** The statement to send, or {@code null} when there is nothing to set. */
        private final String sql;

        Guard(Connection connection, String sql) {
            this.connection = connection;
            this.sql = sql;
        }

        @Override
        public void beforeBegin() {
            // The settings only apply inside the transaction, so they can only be sent after the begin.
        }

        @Override
        public void afterBegin() {
            if (sql == null) {
                return;
            }
            try (Statement statement = connection.createStatement()) {
                statement.execute(sql);
            } catch (SQLException e) {
                throw new JdbcLockWait.Failure(e);
            }
        }

        @Override
        public void restore() {
            // The settings end with the transaction.
        }
    }
}
