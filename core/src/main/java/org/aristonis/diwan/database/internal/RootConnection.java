package org.aristonis.diwan.database.internal;

import org.aristonis.diwan.database.Connection;
import org.aristonis.diwan.database.Internal;
import org.aristonis.diwan.database.LoggedQuery;
import org.aristonis.diwan.database.PretendCallback;
import org.aristonis.diwan.database.TransactionCallback;
import org.aristonis.diwan.database.TransactionOptions;
import org.aristonis.diwan.database.TransactionScope;
import org.aristonis.diwan.database.exception.QueryException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.OptionalInt;
import java.util.WeakHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Function;
import java.util.function.Supplier;
import java.lang.ref.WeakReference;
import org.aristonis.diwan.database.driver.Driver;
import org.aristonis.diwan.database.driver.DriverCapability;
import org.aristonis.diwan.database.exception.DriverException;
import org.aristonis.diwan.database.driver.DriverSession;
import org.aristonis.diwan.database.driver.RowCursor;

/**
 * Runs each statement on a session borrowed from the driver for that one call, and opens
 * transactions on a session of their own. Its only mutable state is the strict-mode map of threads
 * inside a transaction it opened, with a nesting count per thread, and the map of threads bound to a
 * transaction, either a {@code transaction(...)} callback's own (when thread-bound transactions are
 * on) or one joined through {@code beginJoinedTransaction}; a {@code beginTransaction()} scope does
 * not bind its thread. Both maps are synchronized and hold their threads weakly, so the
 * connection is safe to share and dead threads never accumulate.
 */
@Internal
public final class RootConnection extends AbstractConnection {

    private static final String BEGIN = "begin";

    private final Driver driver;
    // Serves plain reads when set; null means every statement runs on the driver.
    private final Driver readDriver;
    // Guarded by its own lock; only tiny map operations run under it, never a driver call.
    private final Map<Thread, Integer> threadsInTransaction;

    // Threads bound to a transaction on this root, a transaction(...) callback's own or one joined
    // through beginJoinedTransaction: their root calls run on it. A beginTransaction() scope does not
    // bind its thread. Values never reference their thread, so the weak keys still let dead threads go.
    private final Map<Thread, TransactionalConnection> joined;

    // How many threads are bound: zero lets every root call skip the synchronized map.
    private final AtomicInteger joinedCount;

    // Sticky-write scopes per thread, shared with the write twin so both see the same marks.
    private final StickyScopes stickyScopes;

    // True on the write twin: every statement runs on the driver, never on the read driver.
    private final boolean isWritePinned;
    // The connection that always runs on the write side: this one on a twin or a root without a read
    // side, otherwise a cached twin sharing this root's state.
    private final RootConnection writeTwin;

    @Internal
    public RootConnection(Driver driver, Driver readDriver, ConnectionSettings settings) {
        super(settings);
        this.driver = driver;
        this.readDriver = readDriver;
        this.threadsInTransaction = Collections.synchronizedMap(new WeakHashMap<Thread, Integer>());
        this.joined = Collections.synchronizedMap(new WeakHashMap<Thread, TransactionalConnection>());
        this.joinedCount = new AtomicInteger();
        this.stickyScopes = new StickyScopes();
        this.isWritePinned = false;
        this.writeTwin = readDriver == null ? this : new RootConnection(this);
    }

    private RootConnection(RootConnection origin) {
        super(origin.settings());
        this.driver = origin.driver;
        this.readDriver = origin.readDriver;
        this.threadsInTransaction = origin.threadsInTransaction;
        this.joined = origin.joined;
        this.joinedCount = origin.joinedCount;
        this.stickyScopes = origin.stickyScopes;
        this.isWritePinned = true;
        this.writeTwin = this;
    }

    @Override
    public Connection writeSide() {
        return writeTwin;
    }

    @Override
    <T> T run(PendingStatement<T> statement) {
        return joinedOr(scope -> scope.run(statement), () -> runOwn(statement));
    }

    private <T> T runOwn(PendingStatement<T> statement) {
        refuseInsideOwnTransaction();
        Driver target = route(statement.isPlainSelect());
        return runOwn(statement, statement.isReadEntry(), target);
    }

    private Driver route(boolean isPlainRead) {
        if (readDriver == null || isWritePinned || !isPlainRead) {
            return driver;
        }
        return stickyScopes.isMarked() ? driver : readDriver;
    }

    private <T> T runOwn(PendingStatement<T> statement, boolean mayRetry, Driver target) {
        DriverSession session = open(target, statement.sql(), statement.bindings());
        T result;
        try {
            result = statement.runOn(session);
        } catch (DriverException failure) {
            QueryException error = queryFailure(statement.sql(), statement.bindings(), failure);
            // Decided before the session ends: ending it may attach a discard failure the check
            // would read.
            boolean isRetry = mayRetry && Sessions.isRetryableLoss(error)
                    && SqlLead.startsWithSelect(statement.sql());
            Sessions.endAfterFailure(session, error, false);
            if (isRetry) {
                return retryOnce(error, () -> runOwn(statement, false, target));
            }
            throw error;
        } catch (RuntimeException | Error failure) {
            Sessions.closeAfterFailure(session, failure);
            throw failure;
        }
        Sessions.closeAfterSuccess(session, settings().cleanupFailureHandler());
        if (readDriver != null && target == driver) {
            stickyScopes.markCurrent();
        }
        return result;
    }

    // One more run on a fresh session; when it fails too, the caller sees that failure with the
    // first one attached.
    private static <T> T retryOnce(QueryException first, Supplier<T> retry) {
        try {
            return retry.get();
        } catch (RuntimeException | Error second) {
            Sessions.suppress(second, first);
            throw second;
        }
    }

    // The cursor owns a session of its own, given back when the cursor closes, by the caller or by
    // reaching the end.
    @Override
    RowCursor openCursor(String sql, List<Object> bindings) {
        return joinedOr(scope -> scope.openCursor(sql, bindings), () -> openCursorOwn(sql, bindings));
    }

    private RowCursor openCursorOwn(String sql, List<Object> bindings) {
        refuseInsideOwnTransaction();
        return openCursorOwn(sql, bindings, true, route(SqlLead.startsWithSelect(sql)));
    }

    private RowCursor openCursorOwn(String sql, List<Object> bindings, boolean mayRetry, Driver target) {
        DriverSession session = open(target, sql, bindings);
        RowCursor driverCursor;
        try {
            driverCursor = session.cursor(sql, bindings);
        } catch (DriverException failure) {
            QueryException error = queryFailure(sql, bindings, failure);
            // Decided before the session ends: ending it may attach a discard failure the check
            // would read.
            boolean isRetry = mayRetry && Sessions.isRetryableLoss(error) && SqlLead.startsWithSelect(sql);
            Sessions.endAfterFailure(session, error, false);
            if (isRetry) {
                return retryOnce(error, () -> openCursorOwn(sql, bindings, false, target));
            }
            throw error;
        } catch (RuntimeException | Error failure) {
            Sessions.closeAfterFailure(session, failure);
            throw failure;
        }
        return new TranslatingCursor(getName(), driverCursor, failure -> queryFailure(sql, bindings, failure),
                failure -> {
                    if (failure == null) {
                        Sessions.closeAfterSuccess(session, settings().cleanupFailureHandler());
                    } else {
                        Sessions.endAfterFailure(session, failure, false);
                    }
                });
    }

    @Override
    public OptionalInt exactDecimalDigits() {
        return driver.exactDecimalDigits();
    }

    private DriverSession open(Driver target, String sql, List<Object> bindings) {
        try {
            return target.open();
        } catch (DriverException failure) {
            throw queryFailure(sql, bindings, failure);
        }
    }

    // A root call from inside the transaction would borrow a second connection, so its
    // writes escape the rollback and a small pool can deadlock.
    private void refuseInsideOwnTransaction() {
        if (settings().strictTransactions() && threadsInTransaction.containsKey(Thread.currentThread())) {
            throw new IllegalStateException("This thread is inside a transaction on connection '" + getName()
                    + "'; use the connection passed to the transaction callback, or the transaction scope, instead"
                    + " of the root connection, or build the connection with strictTransactions(false)");
        }
    }

    @Override
    public <T> T transaction(TransactionCallback<T> callback) {
        return transaction(callback, 1);
    }

    @Override
    public <T> T transaction(TransactionCallback<T> callback, TransactionOptions options) {
        Objects.requireNonNull(callback, "callback");
        Objects.requireNonNull(options, "options");
        return joinedOr(scope -> scope.transaction(callback, options), () -> transactionOwn(callback, options));
    }

    private <T> T transactionOwn(TransactionCallback<T> callback, TransactionOptions options) {
        refuseInsideOwnTransaction();
        boolean isTracked = settings().strictTransactions();
        Thread thread = Thread.currentThread();
        if (isTracked) {
            enter(thread);
        }
        // After-commit and after-rollback work waits until every attempt is over and the thread has
        // left the transaction, so it may use this connection even in strict mode.
        List<Runnable> deferred = new ArrayList<>();
        T result = null;
        Throwable failure = null;
        try {
            result = withRetries(callback, options, deferred);
        } catch (RuntimeException | Error attemptFailure) {
            failure = attemptFailure;
        } finally {
            if (isTracked) {
                leave(thread);
            }
        }
        Throwable deferredFailure = TransactionState.runAll(deferred);
        if (failure != null) {
            if (deferredFailure != null) {
                Sessions.suppress(failure, deferredFailure);
            }
            Sessions.rethrow(failure);
        } else if (deferredFailure != null) {
            Sessions.rethrow(deferredFailure);
        }
        return result;
    }

    private void enter(Thread thread) {
        synchronized (threadsInTransaction) {
            Integer count = threadsInTransaction.get(thread);
            threadsInTransaction.put(thread, count == null ? 1 : count + 1);
        }
    }

    private void leave(Thread thread) {
        synchronized (threadsInTransaction) {
            Integer count = threadsInTransaction.get(thread);
            if (count == null || count <= 1) {
                threadsInTransaction.remove(thread);
            } else {
                threadsInTransaction.put(thread, count - 1);
            }
        }
    }

    // A retry runs the whole callback again, on a fresh session. Only a concurrency failure
    // raised on the attempt's own session before the commit was sent is retried: a failed commit
    // may have landed, and a concurrency failure from elsewhere says nothing about this transaction.
    private <T> T withRetries(TransactionCallback<T> callback, TransactionOptions options,
            List<Runnable> deferred) {
        int attempts = options.attempts();
        for (int attempt = 1; ; attempt++) {
            TransactionState state = openTransaction(options);
            try {
                return runAttempt(new TransactionalConnection(settings(), state), callback, deferred);
            } catch (RuntimeException | Error failure) {
                if (!isRetryable(state) || attempt >= attempts) {
                    throw failure;
                }
            }
        }
    }

    private static boolean isRetryable(TransactionState state) {
        return !state.isExternal() && !state.isCommitAttempted() && state.hasOwnConcurrencyFailure();
    }

    private <T> T runAttempt(TransactionalConnection connection, TransactionCallback<T> callback,
            List<Runnable> deferred) {
        // Bound only once the begin has succeeded, and unbound before any after-commit or
        // after-rollback work runs, so that work always goes to the root.
        Thread thread = Thread.currentThread();
        if (settings().threadBoundTransactions()) {
            bind(thread, connection);
        }
        DriverSession session = connection.state().session();
        T result;
        try {
            result = callback.run(connection);
            connection.closeOpenChild();
            connection.commitOutermost();
        } catch (RuntimeException | Error failure) {
            unbind(thread, connection);
            rollBackAfterFailure(connection, session, failure);
            Throwable eventFailure = TransactionState.fireOutermostEnd(connection, false);
            if (eventFailure != null) {
                Sessions.suppress(failure, eventFailure);
            }
            deferred.add(afterEnd(connection, false, false));
            throw failure;
        } finally {
            unbind(thread, connection);
            connection.end();
        }
        deferred.add(afterEnd(connection, true, true));
        // The work is committed, so a wait that cannot be taken back is reported, and the session that
        // keeps it is dropped instead of handed back.
        Throwable restoreFailure = connection.state().restoreLockWait();
        if (restoreFailure != null) {
            Sessions.endAfterFailure(session, restoreFailure, true);
            Sessions.rethrow(restoreFailure);
        }
        Sessions.closeAfterSuccess(session, settings().cleanupFailureHandler());
        return result;
    }

    // The work that runs once the call is over: the attempt's callbacks, and its end event unless
    // it already fired; the first failure is rethrown.
    private static Runnable afterEnd(TransactionalConnection connection, boolean isCommitted,
            boolean isFiring) {
        return () -> {
            Throwable failure = TransactionState.finishOutermost(connection, isCommitted, isFiring);
            if (failure != null) {
                Sessions.rethrow(failure);
            }
        };
    }

    // An Error from the rollback is kept as context, and the session goes back to the driver whatever
    // the rollback threw.
    private static void rollBackAfterFailure(TransactionalConnection connection, DriverSession session,
            Throwable failure) {
        boolean hasRolledBack = false;
        try {
            connection.rollbackOutermost();
            hasRolledBack = true;
        } catch (Throwable rollbackFailure) {
            Sessions.suppress(failure, rollbackFailure);
        } finally {
            Throwable restoreFailure = connection.state().restoreLockWait();
            if (restoreFailure != null) {
                Sessions.suppress(failure, restoreFailure);
            }
            Sessions.endAfterFailure(session, failure, !hasRolledBack || restoreFailure != null);
        }
    }

    /** Opens a session and starts level 1: a real transaction, or a savepoint inside an external one. */
    private TransactionState openTransaction(TransactionOptions options) {
        return openTransaction(options, true);
    }

    private TransactionState openTransaction(TransactionOptions options, boolean mayRetry) {
        DriverSession session = open(driver, BEGIN, Collections.<Object>emptyList());
        TransactionBegin begin = new TransactionBegin(session);
        try {
            boolean canRelease = driver.info().supports(DriverCapability.SAVEPOINT_RELEASE);
            return begin.run(options, canRelease, null,
                    readDriver == null ? null : stickyScopes.current(), settings());
        } catch (DriverException failure) {
            QueryException error = queryFailure(BEGIN, Collections.<Object>emptyList(), failure);
            // Nothing ran yet, so a fresh session may begin again; a caller-owned transaction is not
            // ours to restart. Decided before the session ends: ending it may attach a discard failure.
            boolean isListenerFailed = begin.isListenerFailed();
            boolean isRetry = mayRetry && !begin.isExternal() && !isListenerFailed && Sessions.isRetryableLoss(error);
            if (isListenerFailed) {
                // A listener failure ends the session as such, with the failure the listener threw.
                Sessions.endAfterFailure(session, failure, begin.isUnclean());
            } else {
                Sessions.endAfterFailure(session, error, failure.getSuppressed().length > 0);
            }
            if (isRetry) {
                return retryOnce(error, () -> openTransaction(options, false));
            }
            throw error;
        } catch (RuntimeException | Error failure) {
            if (begin.isListenerFailed()) {
                // A session that could not be undone or restored is dropped, not handed back as clean.
                Sessions.endAfterFailure(session, failure, begin.isUnclean());
            } else {
                Sessions.closeAfterFailure(session, failure);
            }
            throw failure;
        }
    }

    @Override
    public TransactionScope beginTransaction() {
        return joinedOr(TransactionalConnection::beginTransaction, this::beginTransactionOwn);
    }

    private TransactionScope beginTransactionOwn() {
        refuseInsideOwnTransaction();
        TransactionState state = openTransaction(TransactionOptions.none());
        Thread thread = Thread.currentThread();
        boolean isTracked = settings().strictTransactions();
        if (isTracked) {
            enter(thread);
        }
        // Not bound: a scope that is never closed must not leave a pooled thread running on it.
        return new TransactionScopeConnection(settings(), state, 1,
                state.isExternal() ? TransactionState.OUTERMOST_SAVEPOINT : null, null,
                endAction(thread, isTracked, false));
    }

    @Override
    public TransactionScope beginJoinedTransaction() {
        Thread thread = Thread.currentThread();
        if (joined.containsKey(thread)) {
            throw new IllegalStateException("This thread already has a transaction bound to it on connection '"
                    + getName() + "'; end it before joining another");
        }
        refuseInsideOwnTransaction();
        TransactionState state = openTransaction(TransactionOptions.none());
        TransactionScopeConnection scope = new TransactionScopeConnection(settings(), state, 1,
                state.isExternal() ? TransactionState.OUTERMOST_SAVEPOINT : null, null,
                endAction(thread, false, true));
        bind(thread, scope);
        return scope;
    }

    private void bind(Thread thread, TransactionalConnection connection) {
        joined.put(thread, connection);
        joinedCount.incrementAndGet();
    }

    // Removes only the given connection's binding, so a repeated or late call cannot drop another's.
    private void unbind(Thread thread, TransactionalConnection connection) {
        if (joined.remove(thread, connection)) {
            joinedCount.decrementAndGet();
        }
    }

    private void unbindThread(Thread thread) {
        if (joined.remove(thread) != null) {
            joinedCount.decrementAndGet();
        }
    }

    // The scope is built before it can be bound, so the end action removes the thread's binding rather
    // than a given connection. It holds the thread weakly: a leaked scope must not keep its thread alive.
    private Runnable endAction(Thread thread, boolean isTracked, boolean isBound) {
        WeakReference<Thread> owner = new WeakReference<>(thread);
        return () -> {
            Thread ended = owner.get();
            if (ended == null) {
                return;
            }
            if (isBound) {
                unbindThread(ended);
            }
            if (isTracked) {
                leave(ended);
            }
        };
    }

    // A thread bound to a transaction runs every root call on it; any other thread runs it here.
    private <R> R joinedOr(Function<TransactionalConnection, R> onJoined, Supplier<R> onOwn) {
        TransactionalConnection scope = joinedCount.get() == 0 ? null : joined.get(Thread.currentThread());
        return scope != null ? onJoined.apply(scope) : onOwn.get();
    }

    @Override
    public void afterCommit(Runnable callback) {
        joinedOr(scope -> {
            scope.afterCommit(callback);
            return null;
        }, () -> {
            super.afterCommit(callback);
            return null;
        });
    }

    @Override
    public void afterRollback(Runnable callback) {
        joinedOr(scope -> {
            scope.afterRollback(callback);
            return null;
        }, () -> {
            super.afterRollback(callback);
            return null;
        });
    }

    /**
     * {@inheritDoc}
     *
     * @implNote A thread bound to a transaction delegates to that transaction. Without a read side the
     * callback runs directly; otherwise it runs inside a sticky scope that ends when it returns.
     */
    @Override
    public <T> T stickyWrites(TransactionCallback<T> callback) {
        Objects.requireNonNull(callback, "callback");
        return joinedOr(scope -> scope.stickyWrites(callback),
                () -> readDriver == null ? callback.run(this) : stickyOwn(callback));
    }

    private <T> T stickyOwn(TransactionCallback<T> callback) {
        stickyScopes.enter();
        try {
            return callback.run(this);
        } finally {
            stickyScopes.leave();
        }
    }

    // A failed callback may have left a session setting it could not restore, so the session is
    // discarded rather than closed and handed back as clean.
    @Override
    public <T> T session(TransactionCallback<T> callback) {
        Objects.requireNonNull(callback, "callback");
        return joinedOr(scope -> scope.session(callback), () -> sessionOwn(callback));
    }

    private <T> T sessionOwn(TransactionCallback<T> callback) {
        refuseInsideOwnTransaction();
        boolean canRelease = getDriverInfo().supports(DriverCapability.SAVEPOINT_RELEASE);
        DriverSession session = open(driver, "session", Collections.<Object>emptyList());
        SessionConnection held = new SessionConnection(settings(), session, canRelease,
                readDriver == null ? null : stickyScopes.current());
        T result;
        boolean isExternalAtOpen;
        try {
            // Read before the callback runs: a transaction the caller already had open is never one
            // this session may drop.
            isExternalAtOpen = session.inExternalTransaction();
            result = callback.run(held);
            held.end();
        } catch (RuntimeException | Error failure) {
            held.endAfterFailure(failure);
            try {
                session.discard();
            } catch (Throwable discardFailure) {
                Sessions.suppress(failure, discardFailure);
            }
            throw failure;
        }
        finishSession(session, held, isExternalAtOpen);
        return result;
    }

    // A session that may hold a transaction nobody here began, or whose state is unknown after a failed
    // begin, is dropped instead of handed back. A check that fails counts as unknown. The work already
    // took effect, so a failure here goes to the cleanup handler and never replaces the result.
    private void finishSession(DriverSession session, SessionConnection held, boolean isExternalAtOpen) {
        boolean isDiscard = held.isStateUnknown();
        Throwable checkFailure = null;
        if (!isDiscard && !isExternalAtOpen) {
            try {
                isDiscard = session.hasForeignTransaction();
            } catch (Throwable failure) {
                isDiscard = true;
                checkFailure = failure;
            }
        }
        if (!isDiscard) {
            Sessions.closeAfterSuccess(session, settings().cleanupFailureHandler());
            return;
        }
        if (checkFailure != null) {
            Sessions.reportCleanupFailure(checkFailure, settings().cleanupFailureHandler());
        }
        try {
            session.discard();
        } catch (Throwable discardFailure) {
            Sessions.reportCleanupFailure(discardFailure, settings().cleanupFailureHandler());
        }
    }

    @Override
    public List<LoggedQuery> pretend(PretendCallback callback) {
        return PretendConnection.record(settings(), callback);
    }

    @Override
    public int transactionLevel() {
        return joinedOr(TransactionalConnection::transactionLevel, () -> 0);
    }

    @Override
    public boolean canDeferUntilCommit() {
        return joinedOr(TransactionalConnection::canDeferUntilCommit, () -> true);
    }

    @Override
    public <T> T withStatementLockWait(long millis, Supplier<T> statement) {
        return joinedOr(scope -> scope.withStatementLockWait(millis, statement),
                () -> super.withStatementLockWait(millis, statement));
    }
}
