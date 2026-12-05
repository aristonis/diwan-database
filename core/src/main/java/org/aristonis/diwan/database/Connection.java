package org.aristonis.diwan.database;

import org.aristonis.diwan.database.event.ConnectionEvents;
import org.aristonis.diwan.database.exception.MultipleColumnsSelectedException;
import org.aristonis.diwan.database.exception.QueryException;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.function.Supplier;
import org.aristonis.diwan.database.driver.DriverInfo;
import org.aristonis.diwan.database.query.QueryCursor;

/**
 * Sends SQL to one database and manages transactions on it.
 *
 * <p>Every SQL method comes in two forms: one taking varargs bindings and one taking a
 * {@code List<?>}. Binding values are checked before any session is opened; the accepted types are
 * {@code null}, {@link Boolean}, {@link Byte}, {@link Short}, {@link Integer}, {@link Long},
 * {@link Float}, {@link Double}, {@link java.math.BigDecimal}, {@link java.math.BigInteger},
 * {@link String}, {@code byte[]}, {@link java.time.LocalDate}, {@link java.time.LocalTime},
 * {@link java.time.LocalDateTime}, {@link java.time.OffsetDateTime}, {@link java.time.OffsetTime} and {@link java.time.Instant}.
 *
 * <p>A connection obtained from {@link #builder()} holds no session between calls and is safe to
 * share between threads, except that a thread inside a root {@code transaction(...)} is bound to
 * it until the call ends (see {@link ConnectionBuilder#threadBoundTransactions(boolean)}); an
 * outermost {@code beginTransaction()} does not bind its thread. A connection handed to a {@link TransactionCallback} or
 * {@link PretendCallback}, and a {@link TransactionScope}, belong to the thread that received them.
 *
 * @apiNote This interface is not meant to be implemented outside this library. Methods added in
 *     later versions arrive as {@code default} methods, so code that calls it keeps compiling.
 */
public interface Connection {

    /**
     * Returns a builder for a new root connection.
     *
     * @return a new builder, never {@code null}
     */
    static ConnectionBuilder builder() {
        return new ConnectionBuilder();
    }

    /**
     * Runs any statement.
     *
     * @param sql the statement to run, never {@code null}
     * @param bindings the positional binding values, elements may be {@code null}; a lone
     *     {@code String[]} or {@code Integer[]} spreads into separate bindings, one per element,
     *     because Java treats it as the varargs array itself
     * @return {@code true} if the statement produced a result set
     * @throws NullPointerException if {@code sql} is {@code null}
     * @throws IllegalArgumentException if {@code bindings} is a {@code null} array or holds a value
     *     of an unsupported type
     * @throws QueryException if the database refuses the statement or no session can be opened
     */
    boolean statement(String sql, Object... bindings);

    /**
     * Runs any statement.
     *
     * @param sql the statement to run, never {@code null}
     * @param bindings the positional binding values, never {@code null}, elements may be {@code
     *     null}; the list is copied
     * @return {@code true} if the statement produced a result set
     * @throws NullPointerException if {@code sql} is {@code null}
     * @throws IllegalArgumentException if {@code bindings} is {@code null} or holds a value of an
     *     unsupported type
     * @throws QueryException if the database refuses the statement or no session can be opened
     */
    boolean statement(String sql, List<?> bindings);

    /**
     * Runs a statement and returns the number of rows it affected.
     *
     * @param sql the statement to run, never {@code null}
     * @param bindings the positional binding values, elements may be {@code null}; a lone
     *     {@code String[]} or {@code Integer[]} spreads into separate bindings, one per element,
     *     because Java treats it as the varargs array itself
     * @return the number of affected rows
     * @throws NullPointerException if {@code sql} is {@code null}
     * @throws IllegalArgumentException if {@code bindings} is a {@code null} array or holds a value
     *     of an unsupported type
     * @throws QueryException if the database refuses the statement or no session can be opened
     */
    int affectingStatement(String sql, Object... bindings);

    /**
     * Runs a statement and returns the number of rows it affected.
     *
     * @param sql the statement to run, never {@code null}
     * @param bindings the positional binding values, never {@code null}, elements may be {@code
     *     null}; the list is copied
     * @return the number of affected rows
     * @throws NullPointerException if {@code sql} is {@code null}
     * @throws IllegalArgumentException if {@code bindings} is {@code null} or holds a value of an
     *     unsupported type
     * @throws QueryException if the database refuses the statement or no session can be opened
     */
    int affectingStatement(String sql, List<?> bindings);

    /**
     * Runs an insert statement.
     *
     * @param sql the statement to run, never {@code null}
     * @param bindings the positional binding values, elements may be {@code null}; a lone
     *     {@code String[]} or {@code Integer[]} spreads into separate bindings, one per element,
     *     because Java treats it as the varargs array itself
     * @return {@code true} once the statement ran
     * @throws NullPointerException if {@code sql} is {@code null}
     * @throws IllegalArgumentException if {@code bindings} is a {@code null} array or holds a value
     *     of an unsupported type
     * @throws QueryException if the database refuses the statement or no session can be opened
     */
    boolean insert(String sql, Object... bindings);

    /**
     * Runs an insert statement.
     *
     * @param sql the statement to run, never {@code null}
     * @param bindings the positional binding values, never {@code null}, elements may be {@code
     *     null}; the list is copied
     * @return {@code true} once the statement ran
     * @throws NullPointerException if {@code sql} is {@code null}
     * @throws IllegalArgumentException if {@code bindings} is {@code null} or holds a value of an
     *     unsupported type
     * @throws QueryException if the database refuses the statement or no session can be opened
     */
    boolean insert(String sql, List<?> bindings);

    /**
     * Runs an update statement and returns the number of rows it changed.
     *
     * @param sql the statement to run, never {@code null}
     * @param bindings the positional binding values, elements may be {@code null}; a lone
     *     {@code String[]} or {@code Integer[]} spreads into separate bindings, one per element,
     *     because Java treats it as the varargs array itself
     * @return the number of affected rows
     * @throws NullPointerException if {@code sql} is {@code null}
     * @throws IllegalArgumentException if {@code bindings} is a {@code null} array or holds a value
     *     of an unsupported type
     * @throws QueryException if the database refuses the statement or no session can be opened
     */
    int update(String sql, Object... bindings);

    /**
     * Runs an update statement and returns the number of rows it changed.
     *
     * @param sql the statement to run, never {@code null}
     * @param bindings the positional binding values, never {@code null}, elements may be {@code
     *     null}; the list is copied
     * @return the number of affected rows
     * @throws NullPointerException if {@code sql} is {@code null}
     * @throws IllegalArgumentException if {@code bindings} is {@code null} or holds a value of an
     *     unsupported type
     * @throws QueryException if the database refuses the statement or no session can be opened
     */
    int update(String sql, List<?> bindings);

    /**
     * Runs a delete statement and returns the number of rows it removed.
     *
     * @param sql the statement to run, never {@code null}
     * @param bindings the positional binding values, elements may be {@code null}; a lone
     *     {@code String[]} or {@code Integer[]} spreads into separate bindings, one per element,
     *     because Java treats it as the varargs array itself
     * @return the number of affected rows
     * @throws NullPointerException if {@code sql} is {@code null}
     * @throws IllegalArgumentException if {@code bindings} is a {@code null} array or holds a value
     *     of an unsupported type
     * @throws QueryException if the database refuses the statement or no session can be opened
     */
    int delete(String sql, Object... bindings);

    /**
     * Runs a delete statement and returns the number of rows it removed.
     *
     * @param sql the statement to run, never {@code null}
     * @param bindings the positional binding values, never {@code null}, elements may be {@code
     *     null}; the list is copied
     * @return the number of affected rows
     * @throws NullPointerException if {@code sql} is {@code null}
     * @throws IllegalArgumentException if {@code bindings} is {@code null} or holds a value of an
     *     unsupported type
     * @throws QueryException if the database refuses the statement or no session can be opened
     */
    int delete(String sql, List<?> bindings);

    /**
     * Runs a read and returns its rows.
     *
     * @param sql the statement to run, never {@code null}
     * @param bindings the positional binding values, elements may be {@code null}; a lone
     *     {@code String[]} or {@code Integer[]} spreads into separate bindings, one per element,
     *     because Java treats it as the varargs array itself
     * @return an unmodifiable list of the rows in result order, each an unmodifiable map whose keys
     *     are the column labels in select order, exactly as the database reports them; never {@code
     *     null}, possibly empty
     * @throws NullPointerException if {@code sql} is {@code null}
     * @throws IllegalArgumentException if {@code bindings} is a {@code null} array or holds a value
     *     of an unsupported type
     * @throws QueryException if the database refuses the statement or no session can be opened
     */
    List<Map<String, Object>> select(String sql, Object... bindings);

    /**
     * Runs a read and returns its rows.
     *
     * @param sql the statement to run, never {@code null}
     * @param bindings the positional binding values, never {@code null}, elements may be {@code
     *     null}; the list is copied
     * @return an unmodifiable list of the rows in result order, each an unmodifiable map whose keys
     *     are the column labels in select order, exactly as the database reports them; never {@code
     *     null}, possibly empty
     * @throws NullPointerException if {@code sql} is {@code null}
     * @throws IllegalArgumentException if {@code bindings} is {@code null} or holds a value of an
     *     unsupported type
     * @throws QueryException if the database refuses the statement or no session can be opened
     */
    List<Map<String, Object>> select(String sql, List<?> bindings);

    /**
     * Runs a read and returns its first row.
     *
     * @param sql the statement to run, never {@code null}
     * @param bindings the positional binding values, elements may be {@code null}; a lone
     *     {@code String[]} or {@code Integer[]} spreads into separate bindings, one per element,
     *     because Java treats it as the varargs array itself
     * @return the first row as an unmodifiable map in select order, or an empty optional when there
     *     is no row
     * @throws NullPointerException if {@code sql} is {@code null}
     * @throws IllegalArgumentException if {@code bindings} is a {@code null} array or holds a value
     *     of an unsupported type
     * @throws QueryException if the database refuses the statement or no session can be opened
     */
    Optional<Map<String, Object>> selectOne(String sql, Object... bindings);

    /**
     * Runs a read and returns its first row.
     *
     * @param sql the statement to run, never {@code null}
     * @param bindings the positional binding values, never {@code null}, elements may be {@code
     *     null}; the list is copied
     * @return the first row as an unmodifiable map in select order, or an empty optional when there
     *     is no row
     * @throws NullPointerException if {@code sql} is {@code null}
     * @throws IllegalArgumentException if {@code bindings} is {@code null} or holds a value of an
     *     unsupported type
     * @throws QueryException if the database refuses the statement or no session can be opened
     */
    Optional<Map<String, Object>> selectOne(String sql, List<?> bindings);

    /**
     * Runs a read and returns the single value of its first row.
     *
     * @param sql the statement to run, never {@code null}
     * @param bindings the positional binding values, elements may be {@code null}; a lone
     *     {@code String[]} or {@code Integer[]} spreads into separate bindings, one per element,
     *     because Java treats it as the varargs array itself
     * @return the value of the only column of the first row, or an empty optional when there is no
     *     row or the value is SQL {@code NULL}
     * @throws NullPointerException if {@code sql} is {@code null}
     * @throws IllegalArgumentException if {@code bindings} is a {@code null} array or holds a value
     *     of an unsupported type
     * @throws QueryException if the database refuses the statement or no session can be opened
     * @throws MultipleColumnsSelectedException if the first row has more than one column
     */
    Optional<Object> scalar(String sql, Object... bindings);

    /**
     * Runs a read and returns the single value of its first row.
     *
     * @param sql the statement to run, never {@code null}
     * @param bindings the positional binding values, never {@code null}, elements may be {@code
     *     null}; the list is copied
     * @return the value of the only column of the first row, or an empty optional when there is no
     *     row or the value is SQL {@code NULL}
     * @throws NullPointerException if {@code sql} is {@code null}
     * @throws IllegalArgumentException if {@code bindings} is {@code null} or holds a value of an
     *     unsupported type
     * @throws QueryException if the database refuses the statement or no session can be opened
     * @throws MultipleColumnsSelectedException if the first row has more than one column
     */
    Optional<Object> scalar(String sql, List<?> bindings);

    /**
     * Runs SQL without preparing it or binding parameters.
     *
     * <p>On SQLite a script of several statements runs whole, one statement after another. Outside a
     * transaction each statement commits on its own, so a failure partway leaves the earlier ones
     * applied; run the script in a transaction when it must be all or nothing.
     *
     * @apiNote This runs raw SQL exactly as given: nothing is bound, quoted or escaped. Never pass
     *     untrusted text, and never build {@code sql} from user input; use a prepared method with
     *     bindings instead.
     * @param sql the SQL to run, never {@code null}
     * @return {@code true} once the SQL ran
     * @throws NullPointerException if {@code sql} is {@code null}
     * @throws QueryException if the database refuses the SQL or no session can be opened
     */
    boolean unprepared(String sql);

    /**
     * Runs a read and streams its rows through a {@link QueryCursor}, one row at a time.
     *
     * <p>The cursor must be closed, best with try-with-resources; it also closes itself when its
     * last row is read. On the root connection it holds a session of its own until then, so a cursor
     * that is neither read to the end nor closed keeps a pooled connection out of the pool. Inside a
     * transaction, a session callback or a transaction scope, it borrows that session: until it is
     * closed, every other statement, cursor, savepoint, commit or rollback on that session is
     * refused, and ending the transaction level or scope that opened it closes it first.
     *
     * <p>Rows are unmodifiable, with columns in select order. A failure while reading closes the
     * cursor and is thrown as a {@link QueryException}. The cursor belongs to the calling thread.
     *
     * <p>The cursor holds its session until it is closed, so a long loop over it leaves a PostgreSQL
     * connection idle in transaction. Writing through the same database inside the loop needs a
     * second connection, and a pool of one deadlocks. For a slow loop or one that writes, read in
     * pages instead, as {@code lazy()} on the query builder does.
     *
     * @implSpec The default throws {@link UnsupportedOperationException}; every connection of this
     *     library overrides it.
     * @param sql the read to run, never {@code null}
     * @param bindings the positional binding values, as for {@link #select(String, Object...)}
     * @return the open cursor, never {@code null}
     * @throws NullPointerException if {@code sql} is {@code null}
     * @throws IllegalArgumentException if {@code bindings} is a {@code null} array or holds a value
     *     of an unsupported type
     * @throws IllegalStateException if a cursor is already open on the borrowed session, or on the
     *     root connection when this thread is inside a transaction it opened (strict mode)
     * @throws UnsupportedOperationException in pretend mode, or if the driver cannot stream
     * @throws QueryException if the database refuses the read or no session can be opened
     */
    default QueryCursor<Map<String, Object>> cursor(String sql, Object... bindings) {
        throw new UnsupportedOperationException("cursor");
    }

    /**
     * Runs a read and streams its rows through a {@link QueryCursor}, one row at a time.
     *
     * <p>The cursor must be closed, best with try-with-resources; it also closes itself when its
     * last row is read. On the root connection it holds a session of its own until then, so a cursor
     * that is neither read to the end nor closed keeps a pooled connection out of the pool. Inside a
     * transaction, a session callback or a transaction scope, it borrows that session: until it is
     * closed, every other statement, cursor, savepoint, commit or rollback on that session is
     * refused, and ending the transaction level or scope that opened it closes it first.
     *
     * <p>Rows are unmodifiable, with columns in select order. A failure while reading closes the
     * cursor and is thrown as a {@link QueryException}. The cursor belongs to the calling thread.
     *
     * <p>The cursor holds its session until it is closed, so a long loop over it leaves a PostgreSQL
     * connection idle in transaction. Writing through the same database inside the loop needs a
     * second connection, and a pool of one deadlocks. For a slow loop or one that writes, read in
     * pages instead, as {@code lazy()} on the query builder does.
     *
     * @implSpec The default throws {@link UnsupportedOperationException}; every connection of this
     *     library overrides it.
     * @param sql the read to run, never {@code null}
     * @param bindings the positional binding values, never {@code null}, elements may be
     *     {@code null}; the list is copied
     * @return the open cursor, never {@code null}
     * @throws NullPointerException if {@code sql} is {@code null}
     * @throws IllegalArgumentException if {@code bindings} is {@code null} or holds a value of an
     *     unsupported type
     * @throws IllegalStateException if a cursor is already open on the borrowed session, or on the
     *     root connection when this thread is inside a transaction it opened (strict mode)
     * @throws UnsupportedOperationException in pretend mode, or if the driver cannot stream
     * @throws QueryException if the database refuses the read or no session can be opened
     */
    default QueryCursor<Map<String, Object>> cursor(String sql, List<?> bindings) {
        throw new UnsupportedOperationException("cursor");
    }

    /**
     * Runs a callback inside a transaction and returns its result.
     *
     * <p>On the root connection this starts a real transaction, or a savepoint when the session is
     * already inside a transaction Diwan Database does not own, commits when the callback returns and
     * rolls back when it throws. Inside a transaction it nests through a savepoint.
     *
     * <p>On a root connection the calling thread is bound to the transaction for its whole life, so
     * every other call that thread makes on the root runs inside it: queries, cursors, a nested
     * {@code transaction} (a savepoint), {@link #beginTransaction()} (a nested scope inside it),
     * {@link #session}, {@link #afterCommit(Runnable)}, {@link #afterRollback(Runnable)},
     * {@link #transactionLevel()}, {@link #canDeferUntilCommit()} and {@link #withStatementLockWait}.
     * Other threads are neither joined nor refused: work handed to an executor, a parallel stream or
     * a coroutine that resumes on another thread runs outside the transaction. With
     * {@link ConnectionBuilder#threadBoundTransactions(boolean)} turned off the thread is not bound,
     * and a root call from inside its own transaction is refused in strict mode or borrows a session
     * of its own.
     *
     * @param <T> the type of the result
     * @param callback the work to run, never {@code null}
     * @return the result of the callback, may be {@code null}
     * @throws NullPointerException if {@code callback} is {@code null}
     * @throws QueryException if the database refuses to start, commit or roll back the transaction
     * @throws RuntimeException any failure of the callback, rethrown after the rollback
     */
    <T> T transaction(TransactionCallback<T> callback);

    /**
     * Runs a callback inside a transaction, retrying the whole transaction after a concurrency
     * failure.
     *
     * <p>The callback runs again from the start on each attempt, including any outside effect it
     * has, such as an HTTP call or a sent message. Only the outermost transaction Diwan Database owns
     * retries; a nested call rethrows a concurrency failure at once. The calling thread is bound to
     * the transaction as described at {@link #transaction(TransactionCallback)}.
     *
     * @param <T> the type of the result
     * @param callback the work to run, never {@code null}
     * @param attempts the most times to run the callback, at least 1
     * @return the result of the successful attempt, may be {@code null}
     * @throws NullPointerException if {@code callback} is {@code null}
     * @throws IllegalArgumentException if {@code attempts} is below 1
     * @throws QueryException if the database refuses to start, commit or roll back the transaction
     * @throws RuntimeException the failure of the last attempt, rethrown after the rollback
     */
    default <T> T transaction(TransactionCallback<T> callback, int attempts) {
        Objects.requireNonNull(callback, "callback");
        return transaction(callback, TransactionOptions.attempts(attempts));
    }

    /**
     * Runs a callback inside a transaction with the given options, retrying the whole transaction
     * after a concurrency failure when the options allow more than one attempt.
     *
     * <p>A lock wait applies to the outermost transaction only. A transaction that waits longer for a
     * lock than the limit fails with a {@link QueryException} of kind
     * {@link org.aristonis.diwan.database.driver.DriverFailureKind#CONCURRENCY}, which the attempts
     * of the options retry; each attempt applies the wait again. The wait is taken back when the
     * transaction ends; a failure to take it back is added as suppressed to the failure of the work,
     * or thrown when the work succeeded. Inside an external transaction Diwan Database does not own,
     * the wait is not applied.
     *
     * <p>The isolation level ({@code TransactionOptions.isolation(..)}) and read-only
     * ({@code readOnly()}) apply to the outermost transaction only. A nested transaction that asks
     * for either is refused with an {@link IllegalStateException}. Inside an external transaction
     * Diwan Database did not begin, asking for either is refused the same way, while the lock wait is
     * still ignored there as before. {@link #beginTransaction()} carries none of these settings.
     *
     * <p>PostgreSQL runs the transaction at the level and read-only for its whole length. SQLite
     * always runs transactions serializable, which meets every level, and enforces read-only by
     * refusing writes. Android behaves as SQLite: every level is accepted and read-only refuses
     * writes. A driver that cannot apply a requested setting throws an
     * {@link UnsupportedOperationException}.
     *
     * <p>A serialization failure at {@code COMMIT} (SQLSTATE {@code 40001}) is retried like a failed
     * statement when the attempts allow, because the server has already rolled the transaction back.
     * The callback then runs again, so any side effect outside the database repeats.
     *
     * <p>The thread binding described at {@link #transaction(TransactionCallback)} applies to every
     * attempt, so a call on the root from the callback's thread runs inside the attempt's
     * transaction.
     *
     * @param <T> the type of the result
     * @param callback the work to run, never {@code null}
     * @param options the lock wait, isolation level, read-only flag and attempts, never {@code null}
     * @return the result of the successful attempt, may be {@code null}
     * @throws NullPointerException if {@code callback} or {@code options} is {@code null}
     * @throws IllegalStateException if called inside a transaction with a lock wait, or if a nested
     *     or external transaction asks for an isolation level or read-only; no SQL is sent
     * @throws UnsupportedOperationException if the driver cannot limit the wait for a lock, or cannot
     *     apply the isolation level or read-only
     * @throws QueryException if the database refuses to start, commit or roll back the transaction
     * @throws RuntimeException the failure of the last attempt, rethrown after the rollback
     */
    <T> T transaction(TransactionCallback<T> callback, TransactionOptions options);

    /**
     * Tells how many significant digits the database stores exactly in a decimal column.
     *
     * @implSpec The default returns empty, meaning no limit is known. A connection that reaches a
     *     driver session reports what the session reports (SQLite: 15).
     * @return the number of exact significant digits, or empty when there is no known limit
     */
    default OptionalInt exactDecimalDigits() {
        return OptionalInt.empty();
    }

    /**
     * Starts a transaction that stays open until the returned scope is committed or closed.
     *
     * <p>An outermost scope does not bind the calling thread, so a forgotten {@code close()} on a
     * pooled thread cannot leave later work running inside a transaction that never commits. Root
     * calls from that thread follow the rules of thread binding turned off: strict mode refuses
     * them and otherwise they run on a session of their own, so pass the scope to the work that
     * belongs in the transaction. Called from a thread already bound by a root
     * {@link #transaction(TransactionCallback)}, it opens a nested scope inside that transaction.
     * Use {@code transaction(...)} when the thread's other calls should join implicitly.
     *
     * @apiNote Use it with try-with-resources so the transaction always ends.
     * @return the open scope, never {@code null}; the caller must close it
     * @throws QueryException if the database refuses to start the transaction
     */
    TransactionScope beginTransaction();

    /**
     * Starts a transaction that the calling thread's other calls on this connection join; a testing
     * hook, for rolling back everything a test did.
     *
     * <p>It opens a transaction like an outermost {@link #beginTransaction()}: {@link TransactionScope#commit()}
     * commits it, and {@link TransactionScope#close()} without a commit rolls it back. It binds the
     * calling thread whatever the setting of
     * {@link ConnectionBuilder#threadBoundTransactions(boolean)} says, so a thread that is already
     * bound, by a joined transaction or by a root transaction, cannot start another one. While it is
     * open, every call the opening thread makes on this connection runs on the scope's transaction.
     * That is why the hook exists: a test cannot wrap its body in a {@code transaction(...)}
     * callback, and an outermost {@link #beginTransaction()} does not bind its thread. A
     * {@link #transaction(TransactionCallback)} from that thread becomes a savepoint inside the
     * joined transaction, so a {@code lockWait} option fails with {@link IllegalStateException} and
     * attempts are ignored, as for any nested transaction; {@link #beginTransaction()} from that
     * thread opens a nested scope the same way, and fails while an inner scope is still open. Other
     * threads are not affected and use sessions of their own. Ending the scope always releases the
     * thread, even when the rollback fails.
     *
     * <p>Callbacks registered with {@link #afterCommit(Runnable)} inside the joined transaction do
     * not run when it is rolled back.
     *
     * <p>A scope that is never closed keeps its transaction's session open. While it stays bound,
     * every later root call on this connection takes a lock to look up its thread's binding. Close
     * it with try-with-resources, or use {@code transaction(...)}, so the thread is released.
     *
     * @implSpec The default always throws; only the root connection of a builder supports joining.
     * @return the open scope, never {@code null}; the caller must close it
     * @throws UnsupportedOperationException if this connection is not a root connection, such as a
     *     connection inside a transaction, a session or a pretend callback
     * @throws IllegalStateException if the calling thread is already bound to a transaction of this
     *     connection, joined or root, or is inside a transaction callback of it in strict mode with
     *     the binding turned off
     * @throws QueryException if the database refuses to start the transaction
     */
    @Internal
    default TransactionScope beginJoinedTransaction() {
        throw new UnsupportedOperationException("beginJoinedTransaction is only available on the root connection");
    }

    /**
     * Returns a connection that sends every statement to the write side.
     *
     * @implSpec The default returns this connection, which suits a connection with no read side.
     * @return a connection that sends every statement to the write side, this connection when it has
     *     no read side
     */
    @Internal
    default Connection writeSide() {
        return this;
    }

    /**
     * Runs a callback on a connection held to one physical database connection.
     *
     * <p>Every statement and transaction the callback runs on the connection it is given uses the
     * same physical connection, so a session setting such as SQLite's {@code PRAGMA foreign_keys}
     * stays in force for all of it, even when this connection borrows from a pool. No transaction
     * is started; start one inside with {@link #transaction(TransactionCallback)}.
     *
     * <p>When the callback throws, the session is discarded rather than closed
     * ({@code DriverSession.discard}), so a pool that the driver can tell drops the connection, and a
     * setting the callback could not restore does not reach the next user. A callback must not leave
     * a transaction open through raw SQL; use {@link #transaction(TransactionCallback)}.
     *
     * @implSpec The default runs the callback on this connection, which suits a connection already
     *     held to one physical connection, such as one inside a transaction or in pretend mode.
     * @param <T> the type of the result
     * @param callback the work to run, never {@code null}
     * @return the result of the callback, may be {@code null}
     * @throws NullPointerException if {@code callback} is {@code null}
     * @throws QueryException if no physical connection can be opened
     * @throws RuntimeException any failure of the callback
     */
    default <T> T session(TransactionCallback<T> callback) {
        return Objects.requireNonNull(callback, "callback").run(this);
    }

    /**
     * Runs a callback in which reads that follow a successful write stay on the write side.
     *
     * <p>Once any statement has run on the write side inside the callback, later reads on this
     * thread run there too, so a save followed by a refresh sees the saved row. Any statement that
     * ran on the write side counts, not only inserts and updates. The effect ends with the callback,
     * and calls nest: an inner call joins the outer scope. Use it around a save followed by a
     * refresh.
     *
     * <p>It has no effect without a read side, nor on a transaction, a session or a pretend
     * connection, where every statement already runs on one connection.
     *
     * <p>The scope belongs to the calling thread, so work the callback hands to another thread,
     * such as an executor or a {@code CompletableFuture}, does not see it. A transaction or a
     * session opened before the scope was entered does not mark it.
     *
     * @implSpec The default runs the callback on this connection.
     * @param <T> the type of the result
     * @param callback the work to run, never {@code null}
     * @return the result of the callback, may be {@code null}
     * @throws NullPointerException if {@code callback} is {@code null}
     * @throws RuntimeException any failure of the callback
     */
    default <T> T stickyWrites(TransactionCallback<T> callback) {
        return Objects.requireNonNull(callback, "callback").run(this);
    }

    /**
     * Runs a callback on a connection that records each statement instead of running it.
     *
     * <p>Reads return no rows, row counts are 0, and {@code statement}, {@code insert} and
     * {@code unprepared} return {@code true}. No session is opened.
     *
     * @param callback the work to record, never {@code null}
     * @return an unmodifiable list of the recorded statements in the order they were issued, never
     *     {@code null}
     * @throws NullPointerException if {@code callback} is {@code null}
     * @throws RuntimeException any failure of the callback
     */
    List<LoggedQuery> pretend(PretendCallback callback);

    /**
     * Runs a statement with a limit on its wait for locks, as the timeout of
     * {@code lock(strength, Duration)} does. The limit applies to that statement only: once the
     * statement returned, the wait the transaction had before is back. If the statement throws, the
     * previous wait is not restored, because the database may have aborted the transaction; ending
     * the transaction takes the limit back. Query builders call it around a timed locking select.
     *
     * @implSpec The default throws {@link IllegalStateException}, because a connection outside a
     *     transaction has no statement the limit could stay with. A transaction connection forwards
     *     to its driver session and a pretend connection runs the statement without a limit.
     * @param <T> the type the statement returns
     * @param millis the longest wait in milliseconds, more than zero
     * @param statement the statement to run under the limit, never {@code null}
     * @return what {@code statement} returned
     * @throws IllegalStateException if no transaction is open
     * @throws UnsupportedOperationException if the driver cannot limit the wait for a lock
     * @throws org.aristonis.diwan.database.exception.DriverException if the limit cannot be applied
     *     or put back
     */
    default <T> T withStatementLockWait(long millis, Supplier<T> statement) {
        throw new IllegalStateException("A lock wait timeout on a statement needs an open transaction");
    }

    /**
     * Returns the depth of the transaction this connection runs in.
     *
     * @return 0 on the root connection, otherwise the current nesting depth
     */
    int transactionLevel();

    /**
     * Returns the registry of listeners, the query log and the slow-query handlers of this connection.
     *
     * <p>Every connection derived from one root, such as a session, a transaction callback connection
     * or a transaction scope, shares the same registry, so a listener added on the root sees the
     * statements and transactions of all of them.
     *
     * @return the shared registry, never {@code null}
     */
    ConnectionEvents events();

    /**
     * Runs a callback once the current transaction has committed.
     *
     * <p>Outside a transaction there is nothing to wait for, so the callback runs at once on the
     * calling thread. Inside a transaction it runs in registration order after the outermost
     * transaction has committed and finished, which means the transaction's connection is already
     * closed: the callback must use the root connection, not the connection it was registered on.
     * A callback registered inside a nested transaction that rolls back is dropped. A callback that
     * throws never causes a rollback; the first failure is rethrown to the caller of the outermost
     * transaction with later ones attached as suppressed failures.
     *
     * <p>Inside a transaction that the caller opened outside this library the outermost level is only
     * a savepoint, so the library cannot know when the caller commits and registration is refused.
     *
     * @param callback the work to run after the commit, never {@code null}
     * @throws NullPointerException if {@code callback} is {@code null}
     * @throws IllegalStateException if this connection runs inside a transaction opened outside this
     *     library, or its transaction or scope already ended
     * @throws RuntimeException any failure of the callback when it runs at once outside a transaction
     */
    void afterCommit(Runnable callback);

    /**
     * Tells whether {@link #afterCommit(Runnable)} can wait for a commit on this connection.
     *
     * <p>A caller of a model event or a similar feature asks before it writes, so it can refuse the
     * write instead of failing after the rows are already changed. Inside a transaction the caller
     * opened outside this library the commit is not known, so a callback cannot wait for it.
     *
     * <p>On a thread bound to a transaction of this root connection, the answer is the one for that
     * transaction: {@code false} when it runs over an external transaction the caller owns, and
     * {@code true} otherwise. See {@link #transaction(TransactionCallback)} for the binding.
     *
     * @implSpec The default returns {@code true}. An implementation whose {@code afterCommit} refuses
     *     registration for a reason that does not depend on the callback must return {@code false}.
     * @return {@code true} when {@code afterCommit} accepts a callback on this connection now,
     *     {@code false} when it refuses it because the surrounding transaction belongs to the caller
     */
    default boolean canDeferUntilCommit() {
        return true;
    }

    /**
     * Runs a callback once the current transaction has rolled back.
     *
     * <p>Outside a transaction there is nothing to roll back, so the callback is dropped and never
     * runs. Inside a transaction it runs in registration order after the outermost transaction has
     * finished, under the same rules as for {@link #afterCommit(Runnable)}, whether its own
     * savepoint or the whole transaction was rolled back. It also runs when the commit itself fails
     * or when the rollback command fails; it is dropped when the outermost transaction
     * commits and its own savepoint was not rolled back.
     *
     * <p>When a transaction is retried, the callbacks of each failed attempt run once, in order, when
     * the whole transaction call ends, on the root connection and on a session connection alike.
     *
     * <p>The callback may run even though the commit landed: when the connection dropped during the
     * COMMIT, its outcome is unknown and the library reports a failed commit. Undo logic must check
     * the database before it compensates, for example before it refunds an order. A callback that throws never
     * changes the transaction's outcome; the first failure is attached to the failure that caused
     * the rollback as a suppressed failure, or rethrown when the transaction itself succeeded.
     *
     * @param callback the work to run after the rollback, never {@code null}
     * @throws NullPointerException if {@code callback} is {@code null}
     * @throws IllegalStateException if this connection's transaction or scope already ended
     */
    void afterRollback(Runnable callback);

    /**
     * Returns the name the connection was built with.
     *
     * @return the name, never {@code null}
     */
    String getName();

    /**
     * Returns the prefix added to table names.
     *
     * @return the prefix, never {@code null}, empty when none was configured
     */
    String getTablePrefix();

    /**
     * Describes the database behind this connection.
     *
     * <p>In pretend mode this still describes the real database, so code that picks SQL by
     * database can record the statements it would run. A driver may borrow one database connection
     * the first time it is asked, so with a pool of one connection, call it first outside a
     * transaction.
     *
     * @return the driver's description, never {@code null}
     * @throws QueryException if the driver has to ask the database and that fails
     */
    DriverInfo getDriverInfo();
}
