package org.aristonis.diwan.database.internal;

import java.util.ArrayList;
import java.util.List;
import org.aristonis.diwan.database.TransactionOptions;
import org.aristonis.diwan.database.driver.DriverSession;
import org.aristonis.diwan.database.driver.LockWaitGuard;

/**
 * Starts the outermost transaction of a session, applying the per-transaction settings of the options
 * (isolation level, read-only and lock wait) around the begin, and hands back the handle that takes
 * them back once the transaction ended.
 */
final class LockWaitBegin {

    static final String NESTED_MESSAGE = "A lock wait applies only to the outermost transaction";
    static final String NESTED_SETTINGS_MESSAGE =
            "An isolation level and read-only apply only to the outermost transaction";
    static final String EXTERNAL_SETTINGS_MESSAGE =
            "An isolation level and read-only cannot be changed in a transaction this library did not begin";

    private LockWaitBegin() {
    }

    /**
     * Refuses options that carry a setting a nested transaction cannot apply.
     *
     * @param options the options of the nested transaction, never {@code null}
     * @throws IllegalStateException if the options carry a lock wait, an isolation level or read-only
     */
    static void refuseNested(TransactionOptions options) {
        if (options.lockWaitMillis().isPresent()) {
            throw new IllegalStateException(NESTED_MESSAGE);
        }
        if (hasSettings(options)) {
            throw new IllegalStateException(NESTED_SETTINGS_MESSAGE);
        }
    }

    /**
     * Refuses options that carry a setting a transaction this library did not begin cannot take;
     * a lock wait is ignored there.
     *
     * @param options the options of the transaction, never {@code null}
     * @throws IllegalStateException if the options carry an isolation level or read-only
     */
    static void refuseExternal(TransactionOptions options) {
        if (hasSettings(options)) {
            throw new IllegalStateException(EXTERNAL_SETTINGS_MESSAGE);
        }
    }

    private static boolean hasSettings(TransactionOptions options) {
        return options.isolation().isPresent() || options.isReadOnly();
    }

    /**
     * Runs {@code begin} with the settings of {@code options} around it.
     *
     * <p>Every guard is built before any step runs, so an unsupported setting leaves nothing begun or
     * applied. Then {@code beforeBegin} of each guard, the begin, and {@code afterBegin} of each guard.
     * When any step fails the guards are restored at once, a restore failure is added to the failure as
     * suppressed, and the failure is rethrown, after a rollback when the transaction had begun; no
     * handle is returned then.
     *
     * @param session the session that begins, never {@code null}
     * @param options the options of the transaction, never {@code null}
     * @param begin the command that starts the transaction, never {@code null}
     * @return the handle to {@link Handle#restore()} after the transaction ended, or {@code null}
     *     when the options carry no setting and no lock wait
     * @throws UnsupportedOperationException if the session cannot apply a requested setting
     */
    static Handle begin(DriverSession session, TransactionOptions options, Runnable begin) {
        List<LockWaitGuard> guards = new ArrayList<>(2);
        if (hasSettings(options)) {
            guards.add(session.transactionSettings(options));
        }
        if (options.lockWaitMillis().isPresent()) {
            guards.add(session.lockWait(options.lockWaitMillis().getAsLong()));
        }
        if (guards.isEmpty()) {
            begin.run();
            return null;
        }
        Handle handle = new Handle(guards);
        boolean isBegun = false;
        try {
            for (LockWaitGuard guard : guards) {
                guard.beforeBegin();
            }
            begin.run();
            isBegun = true;
            for (LockWaitGuard guard : guards) {
                guard.afterBegin();
            }
        } catch (RuntimeException | Error failure) {
            if (isBegun) {
                rollBackQuietly(session, failure);
            }
            Throwable restoreFailure = handle.restore();
            if (restoreFailure != null) {
                Sessions.suppress(failure, restoreFailure);
            }
            throw failure;
        }
        return handle;
    }

    // The transaction is open but its settings could not be applied, so it is undone before the restore.
    private static void rollBackQuietly(DriverSession session, Throwable failure) {
        try {
            session.rollback();
        } catch (RuntimeException | Error rollbackFailure) {
            Sessions.suppress(failure, rollbackFailure);
        }
    }

    /**
     * Restores the settings of a handle that may be {@code null}, attaching a failure to {@code failure}.
     *
     * @param handle the handle from {@link #begin}, may be {@code null}
     * @param failure the failure of the work that gets the restore failure as suppressed
     * @return {@code true} if the restore failed, which leaves the session in an unknown state
     */
    static boolean restoreAfterFailure(Handle handle, Throwable failure) {
        Throwable restoreFailure = handle == null ? null : handle.restore();
        if (restoreFailure == null) {
            return false;
        }
        Sessions.suppress(failure, restoreFailure);
        return true;
    }

    /** Takes back the settings of one transaction, each guard at most once. */
    static final class Handle {

        private final List<LockWaitGuard> guards;
        private boolean isRestored;

        private Handle(List<LockWaitGuard> guards) {
            this.guards = new ArrayList<>(guards);
        }

        /**
         * Restores the guards in reverse order the first time it is called; returns the first failure
         * instead of throwing it, with later failures suppressed on it.
         */
        Throwable restore() {
            if (isRestored) {
                return null;
            }
            isRestored = true;
            Throwable first = null;
            for (int i = guards.size() - 1; i >= 0; i--) {
                try {
                    guards.get(i).restore();
                } catch (RuntimeException | Error failure) {
                    if (first == null) {
                        first = failure;
                    } else {
                        Sessions.suppress(first, failure);
                    }
                }
            }
            return first;
        }
    }
}
