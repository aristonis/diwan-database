package org.aristonis.diwan.database.internal;

import java.util.List;
import org.aristonis.diwan.database.driver.DriverSession;

/**
 * Describes one checked statement on its way to a session: the SQL, its bindings, how to run it,
 * and what a recording connection answers in its place. A statement from a read entry point may be
 * run again after a lost connection; the caller still decides whether to retry.
 *
 * @param <T> the type of the session's answer
 */
final class PendingStatement<T> {

    /** Runs a statement on a session. */
    @FunctionalInterface
    interface SessionCall<T> {
        T run(DriverSession session, String sql, List<Object> bindings);
    }

    private final String sql;
    private final List<Object> bindings;
    private final SessionCall<T> call;
    private final T pretendResult;
    private final boolean isReadEntry;

    private PendingStatement(
            String sql,
            List<Object> bindings,
            SessionCall<T> call,
            T pretendResult,
            boolean isReadEntry) {
        this.sql = sql;
        this.bindings = bindings;
        this.call = call;
        this.pretendResult = pretendResult;
        this.isReadEntry = isReadEntry;
    }

    static <T> PendingStatement<T> read(
            String sql, List<Object> bindings, SessionCall<T> call, T pretendResult) {
        return new PendingStatement<>(sql, bindings, call, pretendResult, true);
    }

    static <T> PendingStatement<T> write(
            String sql, List<Object> bindings, SessionCall<T> call, T pretendResult) {
        return new PendingStatement<>(sql, bindings, call, pretendResult, false);
    }

    String sql() {
        return sql;
    }

    List<Object> bindings() {
        return bindings;
    }

    T runOn(DriverSession session) {
        return call.run(session, sql, bindings);
    }

    T pretendResult() {
        return pretendResult;
    }

    boolean isReadEntry() {
        return isReadEntry;
    }

    /** Returns whether this is a read entry whose SQL starts with the select keyword. */
    boolean isPlainSelect() {
        return isReadEntry && SqlLead.startsWithSelect(sql);
    }
}
