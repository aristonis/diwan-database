package org.aristonis.diwan.database;

/**
 * The isolation level of one outermost transaction, passed through
 * {@link TransactionOptions#isolation(TransactionIsolation)}.
 *
 * <p>PostgreSQL runs the transaction at the level asked for. SQLite, through JDBC and on Android,
 * always runs transactions serializable, which meets every level here, so it accepts any of them.
 */
public enum TransactionIsolation {

    /** Marks a transaction where each statement sees only the data committed before it began. */
    READ_COMMITTED,

    /**
     * Marks a transaction where every read sees one snapshot, taken when the transaction starts
     * reading, so repeating a read returns the same rows.
     */
    REPEATABLE_READ,

    /**
     * Marks a transaction that behaves as if it ran alone, one after another with the others.
     *
     * <p>The database may fail a statement or the commit with a serialization failure when two
     * transactions conflict. The caller retries the transaction, using
     * {@link TransactionOptions#withAttempts(int)}.
     */
    SERIALIZABLE
}
