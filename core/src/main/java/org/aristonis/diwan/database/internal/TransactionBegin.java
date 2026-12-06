package org.aristonis.diwan.database.internal;

import org.aristonis.diwan.database.TransactionOptions;
import org.aristonis.diwan.database.driver.DriverSession;
import org.aristonis.diwan.database.event.TransactionPhase;

/**
 * One begin of the outermost transaction on a session: starts a real transaction, or a savepoint inside
 * an external one, builds the {@link TransactionState} and fires the beginning event. It is used once and
 * remembers what its caller needs to know when the begin fails.
 */
final class TransactionBegin {

    private final DriverSession session;
    private boolean isExternal;
    private boolean isListenerFailed;
    private boolean isUnclean;

    /**
     * Creates a begin on a session.
     *
     * @param session the session the transaction starts on
     */
    TransactionBegin(DriverSession session) {
        this.session = session;
    }

    /**
     * Runs the begin. A failure of the beginning listeners undoes the begin and the lock wait, records
     * whether either undo failed, and is rethrown; ending the session is left to the caller.
     *
     * @param options the isolation, read-only and lock wait the transaction asks for
     * @param canRelease whether the driver releases savepoints
     * @param cursorGuard the guard the session already owns, or {@code null} for a new one
     * @param mark the sticky scope the transaction marks, or {@code null} for none
     * @param settings the connection settings whose listeners are fired
     * @return the state of the started transaction
     */
    TransactionState run(TransactionOptions options, boolean canRelease, CursorGuard cursorGuard,
            StickyScopes.Scope mark, ConnectionSettings settings) {
        LockWaitBegin.Handle lockWait = null;
        isExternal = session.inExternalTransaction();
        if (isExternal) {
            // An isolation level or read-only cannot be changed in a transaction this library
            // did not begin, so asking for one is refused rather than silently lost.
            LockWaitBegin.refuseExternal(options);
            session.savepoint(TransactionState.OUTERMOST_SAVEPOINT);
        } else {
            // Inside an external transaction no begin runs, so there is nothing to apply a wait to.
            lockWait = LockWaitBegin.begin(session, options, session::begin);
        }
        TransactionState state = cursorGuard == null
                ? new TransactionState(session, isExternal, canRelease)
                : new TransactionState(session, isExternal, canRelease, cursorGuard);
        state.setLockWait(lockWait);
        state.setStickyMark(mark);
        try {
            TransactionState.fire(settings, TransactionPhase.BEGINNING, 1, isExternal);
        } catch (RuntimeException | Error listenerFailure) {
            isListenerFailed = true;
            boolean isUndoFailed = TransactionState.undoBegin(session, isExternal, listenerFailure);
            boolean isRestoreFailed = LockWaitBegin.restoreAfterFailure(lockWait, listenerFailure);
            isUnclean = isUndoFailed || isRestoreFailed;
            throw listenerFailure;
        }
        return state;
    }

    /** Whether the session was already in a transaction this library did not begin; set once the check ran. */
    boolean isExternal() {
        return isExternal;
    }

    /** Whether the beginning listeners failed and the begin was undone. */
    boolean isListenerFailed() {
        return isListenerFailed;
    }

    /** Whether the undo of the begin or the restore of the lock wait failed after a listener failure. */
    boolean isUnclean() {
        return isUnclean;
    }
}
