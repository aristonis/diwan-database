package org.aristonis.diwan.database.internal;

import java.sql.SQLException;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;
import org.aristonis.diwan.database.exception.DriverException;

/**
 * Replaces the driver's own exceptions in a failure with {@link SafeDriverCause} copies, so the cause
 * chain no longer carries the database's error text. A failure with no raw driver
 * exception in its cause chain is returned unchanged. Every walk over a chain is bounded.
 */
final class DriverCauseSanitizer {

    /** Bounds the walk over a very long cause, suppressed or next-exception chain. */
    private static final int MAX_CHAIN = 32;

    /** Bounds the number of throwables one copy may visit, however the failure branches. */
    private static final int MAX_NODES = 64;

    private static final String ANDROID_DATABASE_PREFIX = "android.database.";

    // The copies this class built. DriverException cannot carry a marker of its own, so they are
    // remembered by identity; weak keys let a copy go once the failure is unreachable.
    private static final Map<Throwable, Boolean> BUILT = Collections.synchronizedMap(new WeakHashMap<>());

    private DriverCauseSanitizer() {
    }

    /** Tells whether the failure, or a cause within its bounded chain, is a copy this class built. */
    static boolean isSanitized(Throwable failure) {
        Throwable link = failure;
        for (int depth = 0; link != null && depth < MAX_CHAIN; depth++, link = link.getCause()) {
            if (BUILT.containsKey(link)) {
                return true;
            }
        }
        return false;
    }

    /** Returns a copy of the driver failure whose cause and suppressed exceptions are safe copies. */
    static DriverException sanitize(DriverException failure) {
        if (BUILT.containsKey(failure)) {
            return failure;
        }
        Walk walk = new Walk();
        walk.admit(failure);
        return rebuild(failure, walk);
    }

    /**
     * Returns the failure with every raw driver exception replaced by a safe copy.
     *
     * <p>A failure that is already a copy, or that holds no raw driver exception in its bounded cause
     * chain, is returned as it is.
     */
    static Throwable sanitize(Throwable failure) {
        return safe(failure, new Walk());
    }

    private static Throwable safe(Throwable failure, Walk walk) {
        if (failure == null || BUILT.containsKey(failure) || !holdsRaw(failure)) {
            return failure;
        }
        if (!walk.admit(failure)) {
            return null;
        }
        if (failure instanceof DriverException) {
            return rebuild((DriverException) failure, walk);
        }
        SafeDriverCause copy = single(failure, walk);
        if (failure instanceof SQLException) {
            appendNext((SQLException) failure, copy, walk);
        }
        return copy;
    }

    private static boolean holdsRaw(Throwable failure) {
        Set<Throwable> seen = Collections.newSetFromMap(new IdentityHashMap<>());
        Throwable link = failure;
        for (int depth = 0; link != null && depth < MAX_CHAIN && seen.add(link); depth++, link = link.getCause()) {
            if (isRaw(link)) {
                return true;
            }
        }
        return false;
    }

    private static boolean isRaw(Throwable failure) {
        if (failure instanceof DriverException) {
            return !BUILT.containsKey(failure);
        }
        if (failure instanceof SQLException) {
            return !(failure instanceof SafeDriverCause);
        }
        return failure.getClass().getName().startsWith(ANDROID_DATABASE_PREFIX);
    }

    private static DriverException rebuild(DriverException failure, Walk walk) {
        DriverException copy = new DriverException(failure.getMessage(), failure.sqlState().orElse(null),
                failure.vendorCode(), failure.databaseMessage().orElse(null), safe(failure.getCause(), walk),
                failure.kinds(), failure.error().key().orElse(null), failure.error().table().orElse(null),
                failure.error().columns(), failure.isFromServer());
        copy.setStackTrace(failure.getStackTrace());
        BUILT.put(copy, Boolean.TRUE);
        for (Throwable suppressed : failure.getSuppressed()) {
            Throwable safeSuppressed = safe(suppressed, walk);
            if (safeSuppressed != null) {
                copy.addSuppressed(safeSuppressed);
            }
        }
        return copy;
    }

    private static SafeDriverCause single(Throwable failure, Walk walk) {
        String state = null;
        int code = 0;
        if (failure instanceof SQLException) {
            state = ((SQLException) failure).getSQLState();
            code = ((SQLException) failure).getErrorCode();
        }
        SafeDriverCause copy = new SafeDriverCause(failure.getClass().getName(), state, code,
                safe(failure.getCause(), walk));
        copy.setStackTrace(failure.getStackTrace());
        return copy;
    }

    private static void appendNext(SQLException original, SafeDriverCause copy, Walk walk) {
        SQLException tail = copy;
        for (SQLException next = original.getNextException(); next != null && walk.admit(next);
                next = next.getNextException()) {
            SafeDriverCause nextCopy = single(next, walk);
            tail.setNextException(nextCopy);
            tail = nextCopy;
        }
    }

    /** The visited set and node budget shared by one whole copy. */
    private static final class Walk {

        private final Set<Throwable> visited = Collections.newSetFromMap(new IdentityHashMap<>());
        private int remaining = MAX_NODES;

        /** Claims a throwable for copying, or refuses a revisit or an exhausted budget. */
        boolean admit(Throwable failure) {
            if (remaining <= 0 || !visited.add(failure)) {
                return false;
            }
            remaining--;
            return true;
        }
    }
}
