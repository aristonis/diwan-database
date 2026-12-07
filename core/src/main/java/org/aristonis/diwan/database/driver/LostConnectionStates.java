package org.aristonis.diwan.database.driver;

import org.aristonis.diwan.database.Internal;

/**
 * Tells whether a SQL state means the connection is gone.
 *
 * <p>SQL state class 08 is a connection exception in every database's numbering; 57P01 to 57P03
 * are PostgreSQL shutting down or restarting, and 57P05 is PostgreSQL closing an idle session. All
 * of them end the connection the same way.
 *
 * @apiNote Internal: for drivers in this library. The set of states may change between versions.
 */
@Internal
public final class LostConnectionStates {

    private static final String CONNECTION_STATE_CLASS = "08";
    private static final String ADMIN_SHUTDOWN = "57P01";
    private static final String CRASH_SHUTDOWN = "57P02";
    private static final String CANNOT_CONNECT_NOW = "57P03";
    private static final String IDLE_SESSION_TIMEOUT = "57P05";

    private LostConnectionStates() {
    }

    /**
     * Tells whether a SQL state means the connection is gone.
     *
     * @param sqlState the SQL state, or {@code null}
     * @return {@code true} when the state is in class 08 or is one of the PostgreSQL shutdown states
     */
    public static boolean isLost(String sqlState) {
        if (sqlState == null || sqlState.isEmpty()) {
            return false;
        }
        return sqlState.startsWith(CONNECTION_STATE_CLASS)
                || sqlState.equals(ADMIN_SHUTDOWN)
                || sqlState.equals(CRASH_SHUTDOWN)
                || sqlState.equals(CANNOT_CONNECT_NOW)
                || sqlState.equals(IDLE_SESSION_TIMEOUT);
    }
}
