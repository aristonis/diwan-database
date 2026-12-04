package org.aristonis.diwan.database.jdbc;

import java.sql.Connection;
import org.aristonis.diwan.database.TransactionOptions;
import org.aristonis.diwan.database.driver.DatabaseFamily;
import org.aristonis.diwan.database.driver.LockWaitGuard;

/**
 * Applies the isolation level and the read-only mode of a transaction on a JDBC connection, the
 * way one database does it.
 *
 * <p>The session picks one from the detected database. An implementation cannot throw
 * {@link java.sql.SQLException} from its guard, so it wraps one in a {@link JdbcLockWait.Failure};
 * the session translates it like any other JDBC failure.
 */
interface JdbcTransactionSettings {

    /**
     * Prepares the settings of one transaction on a connection. Only the settings this database
     * supports are read from the options; nothing is applied before the guard runs.
     *
     * @param connection the connection that runs the transaction, never {@code null}
     * @param options the options of the transaction, never {@code null}
     * @return the guard that applies and removes the settings, never {@code null}
     */
    LockWaitGuard guard(Connection connection, TransactionOptions options);

    /**
     * Chooses the strategy of a database.
     *
     * @param family the detected database family, never {@code null}
     * @return the strategy, or {@code null} for a database without one
     */
    static JdbcTransactionSettings forFamily(DatabaseFamily family) {
        switch (family) {
            case SQLITE:
                return new SqliteQueryOnly();
            case POSTGRESQL:
                return new PostgresSetTransaction();
            default:
                return null;
        }
    }
}
