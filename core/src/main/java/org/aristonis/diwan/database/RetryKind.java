package org.aristonis.diwan.database;

/**
 * The kinds of failure that Diwan may run again, as told to a {@link RetryPolicy}.
 *
 * <p>A later version may add a kind, so a policy that branches on the kind should pass a kind it
 * does not know to {@link RetryPolicy#DEFAULT}.
 */
public enum RetryKind {

    /** The connection to the database was lost, so the session that held it is discarded. */
    LOST_CONNECTION,

    /** The database refused the work because of a concurrent change, such as a deadlock or a serialization failure. */
    CONCURRENCY
}
