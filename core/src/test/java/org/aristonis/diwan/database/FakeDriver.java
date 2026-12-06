package org.aristonis.diwan.database;

import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Queue;
import java.util.Set;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import org.aristonis.diwan.database.driver.Driver;
import org.aristonis.diwan.database.driver.DriverCapability;
import org.aristonis.diwan.database.exception.DriverException;
import org.aristonis.diwan.database.driver.DriverFailureKind;
import org.aristonis.diwan.database.driver.DriverInfo;
import org.aristonis.diwan.database.driver.DriverSession;
import org.aristonis.diwan.database.driver.LockWaitGuard;
import org.aristonis.diwan.database.driver.RowCursor;

/** Scriptable driver for core tests: records every call and counts sessions still open. */
final class FakeDriver implements Driver {

    private static final Set<String> LOST_CONNECTION_STATES = Set.of("57P01", "57P02", "57P03", "57P05");

    private final Map<String, List<Map<String, Object>>> rows = new HashMap<>();
    private final Map<String, Integer> counts = new HashMap<>();
    private final Map<String, DriverException> failures = new HashMap<>();
    private final Map<String, DriverException> countedFailures = new ConcurrentHashMap<>();
    private final Map<String, AtomicInteger> countedFailureLeft = new ConcurrentHashMap<>();
    private final Map<String, Long> delays = new HashMap<>();
    private final List<String> calls = Collections.synchronizedList(new ArrayList<String>());
    private final AtomicInteger open = new AtomicInteger();
    private final AtomicInteger opened = new AtomicInteger();
    private EnumSet<DriverCapability> capabilities = EnumSet.of(DriverCapability.SAVEPOINT_RELEASE);
    private boolean external;
    private boolean hasForeignTransaction;
    private boolean losesSavepoints;
    private DriverException openFailure;
    private DriverException commitFailure;
    private DriverException beginFailure;
    private volatile DriverException beginFailureCounted;
    private final AtomicInteger beginFailuresLeft = new AtomicInteger();
    private RuntimeException closeFailure;
    private RuntimeException discardFailure;
    private volatile boolean isReusingClosedSessions;
    private final Queue<Session> freeSessions = new ConcurrentLinkedQueue<>();
    private DriverException rollbackFailure;
    private DriverException savepointFailure;
    private String savepointFailureName;
    private Error rollbackError;
    private int concurrencyFailuresLeft;
    private String concurrencyFailureSql;
    private int maxOpen = Integer.MAX_VALUE;
    private int cursorFailureRow = -1;
    private DriverException cursorFailure;
    private DriverException cursorCloseFailure;
    private volatile boolean isCursorThreadOwned;
    private final AtomicInteger openCursors = new AtomicInteger();
    private final AtomicInteger commitFailuresLeft = new AtomicInteger();
    private volatile DriverException commitFailureCounted;
    private volatile boolean isLockWaitSupported;
    private volatile boolean isSettingsSupported;
    private final Map<SettingsStep, DriverException> settingsStepFailures = new ConcurrentHashMap<>();
    private final Map<SettingsStep, AtomicInteger> settingsStepFailuresLeft = new ConcurrentHashMap<>();

    /** The steps of the settings guard that {@link #failsSettingsStep} can fail. */
    enum SettingsStep {
        BEFORE_BEGIN,
        AFTER_BEGIN,
        RESTORE
    }

    static Map<String, Object> row(Object... labelsAndValues) {
        Map<String, Object> row = new LinkedHashMap<>();
        for (int i = 0; i < labelsAndValues.length; i += 2) {
            row.put((String) labelsAndValues[i], labelsAndValues[i + 1]);
        }
        return row;
    }

    static DriverException failure(String sqlState, DriverFailureKind... kinds) {
        EnumSet<DriverFailureKind> set = EnumSet.noneOf(DriverFailureKind.class);
        Collections.addAll(set, kinds);
        return new DriverException("driver failure " + sqlState, sqlState, 0, null, set);
    }

    FakeDriver returns(String sql, List<Map<String, Object>> result) {
        rows.put(sql, result);
        return this;
    }

    FakeDriver affects(String sql, int count) {
        counts.put(sql, count);
        return this;
    }

    FakeDriver failsOn(String sql, DriverException failure) {
        failures.put(sql, failure);
        return this;
    }

    /** Makes the first {@code times} runs of a statement fail, across all sessions; later runs behave normally. */
    FakeDriver failsTimes(String sql, DriverException failure, int times) {
        countedFailures.put(sql, failure);
        countedFailureLeft.put(sql, new AtomicInteger(times));
        return this;
    }

    FakeDriver failsOnce(String sql, DriverException failure) {
        return failsTimes(sql, failure, 1);
    }

    /** Makes a statement take at least the given number of milliseconds, to exercise slow-query handlers. */
    FakeDriver takes(String sql, long millis) {
        delays.put(sql, millis);
        return this;
    }

    FakeDriver failsWithConcurrency(String sql, int times) {
        concurrencyFailureSql = sql;
        concurrencyFailuresLeft = times;
        return this;
    }

    FakeDriver failsToOpen(DriverException failure) {
        openFailure = failure;
        return this;
    }

    FakeDriver failsToBegin(DriverException failure) {
        beginFailure = failure;
        return this;
    }

    /** Makes the first {@code times} begins on this driver fail; later begins succeed. */
    FakeDriver failsToBeginTimes(DriverException failure, int times) {
        beginFailureCounted = failure;
        beginFailuresLeft.set(times);
        return this;
    }

    FakeDriver failsToBeginOnce(DriverException failure) {
        return failsToBeginTimes(failure, 1);
    }

    FakeDriver failsToCommit(DriverException failure) {
        commitFailure = failure;
        return this;
    }

    /** Makes the next {@code times} commits on this driver fail; later commits succeed. */
    FakeDriver failsToCommitTimes(DriverException failure, int times) {
        commitFailureCounted = failure;
        commitFailuresLeft.set(times);
        return this;
    }

    /** Makes the session support {@code lockWait(ms)}; without it the call throws as the SPI default does. */
    FakeDriver supportsLockWait() {
        isLockWaitSupported = true;
        return this;
    }

    /** Makes the session support {@code transactionSettings(options)}; without it the call throws as the SPI default does. */
    FakeDriver supportsTransactionSettings() {
        isSettingsSupported = true;
        return this;
    }

    /** Makes the given step of the settings guard fail the first {@code times} times it runs; later runs succeed. */
    FakeDriver failsSettingsStep(SettingsStep step, DriverException failure, int times) {
        settingsStepFailures.put(step, failure);
        settingsStepFailuresLeft.put(step, new AtomicInteger(times));
        return this;
    }

    FakeDriver failsToRollback(DriverException failure) {
        rollbackFailure = failure;
        return this;
    }

    FakeDriver errorsOnRollback(Error error) {
        rollbackError = error;
        return this;
    }

    FakeDriver failsToClose(RuntimeException failure) {
        closeFailure = failure;
        return this;
    }

    /** Makes {@code discard()} do its work and then throw the given failure. */
    FakeDriver failsToDiscard(RuntimeException failure) {
        discardFailure = failure;
        return this;
    }

    /** Behaves like a pool that treats a close as healthy: a closed session is handed out again by the next open. */
    FakeDriver reusesClosedSessions() {
        isReusingClosedSessions = true;
        return this;
    }

    /** Behaves like PostgreSQL: a failed statement aborts the transaction until a rollback. */
    FakeDriver abortsTransactionsOnError() {
        capabilities.add(DriverCapability.ERROR_ABORTS_TRANSACTION);
        return this;
    }

    /** Makes the savepoint of the given name fail to start. */
    FakeDriver failsToSavepoint(String name, DriverException failure) {
        savepointFailureName = name;
        savepointFailure = failure;
        return this;
    }

    /** Makes every session report a transaction open that this library did not begin. */
    FakeDriver reportsForeignTransaction() {
        hasForeignTransaction = true;
        return this;
    }

    FakeDriver insideExternalTransaction() {
        external = true;
        return this;
    }

    FakeDriver withoutSavepointRelease() {
        capabilities = EnumSet.noneOf(DriverCapability.class);
        return this;
    }

    /** Behaves like MySQL after a deadlock: the whole transaction and its savepoints are gone. */
    FakeDriver losesSavepoints() {
        losesSavepoints = true;
        return this;
    }

    /** Behaves like a pool of {@code size} connections: one more open fails at once. */
    FakeDriver poolOf(int size) {
        maxOpen = size;
        return this;
    }

    /** Makes every cursor fail when it reaches the given zero-based row. */
    FakeDriver cursorFailsAtRow(int row, DriverException failure) {
        cursorFailureRow = row;
        cursorFailure = failure;
        return this;
    }

    /** Makes every cursor refuse use from any thread but the one that opened it, as Android's does. */
    FakeDriver cursorsOwnedByTheirThread() {
        isCursorThreadOwned = true;
        return this;
    }

    FakeDriver cursorFailsToClose(DriverException failure) {
        cursorCloseFailure = failure;
        return this;
    }

    int openCursors() {
        return openCursors.get();
    }

    List<String> calls() {
        synchronized (calls) {
            return new ArrayList<>(calls);
        }
    }

    int openSessions() {
        return open.get();
    }

    int sessionsOpened() {
        return opened.get();
    }

    @Override
    public DriverSession open() {
        calls.add("open");
        if (openFailure != null) {
            throw openFailure;
        }
        if (open.get() >= maxOpen) {
            throw failure("08004-pool-exhausted", DriverFailureKind.CONNECTION_LOST);
        }
        open.incrementAndGet();
        opened.incrementAndGet();
        Session reused = isReusingClosedSessions ? freeSessions.poll() : null;
        if (reused == null) {
            return new Session();
        }
        reused.closed = false;
        return reused;
    }

    private static boolean isLostConnection(DriverException failure) {
        if (failure.kinds().contains(DriverFailureKind.CONNECTION_LOST)) {
            return true;
        }
        String state = failure.sqlState().orElse("");
        return state.startsWith("08") || LOST_CONNECTION_STATES.contains(state);
    }

    @Override
    public DriverInfo info() {
        return new DriverInfo("Fake", "1", capabilities);
    }

    private final class Session implements DriverSession {

        private boolean closed;
        private volatile DriverException deadFailure;
        private final java.util.Set<String> savepoints = new java.util.HashSet<>();

        private DriverException markIfLost(DriverException failure) {
            if (isReusingClosedSessions && isLostConnection(failure)) {
                deadFailure = failure;
            }
            return failure;
        }

        private void checkAlive() {
            DriverException dead = deadFailure;
            if (dead != null) {
                throw dead;
            }
        }

        private void run(String call, String sql, List<Object> bindings) {
            if (closed) {
                throw new AssertionError("session used after close");
            }
            calls.add(bindings == null ? call + " " + sql : call + " " + sql + " " + bindings);
            checkAlive();
            Long delay = delays.get(sql);
            if (delay != null) {
                try {
                    Thread.sleep(delay);
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                }
            }
            DriverException countedFailure = countedFailures.get(sql);
            AtomicInteger left = countedFailureLeft.get(sql);
            if (countedFailure != null && left != null && left.getAndDecrement() > 0) {
                throw markIfLost(countedFailure);
            }
            DriverException failure = failures.get(sql);
            if (failure != null) {
                throw markIfLost(failure);
            }
            if (sql.equals(concurrencyFailureSql) && concurrencyFailuresLeft > 0) {
                concurrencyFailuresLeft--;
                throw failure("40001", DriverFailureKind.CONCURRENCY);
            }
        }

        @Override
        public List<Map<String, Object>> query(String sql, List<Object> bindings) {
            run("query", sql, bindings);
            List<Map<String, Object>> result = rows.get(sql);
            List<Map<String, Object>> copy = new ArrayList<>();
            if (result != null) {
                for (Map<String, Object> r : result) {
                    copy.add(new LinkedHashMap<>(r));
                }
            }
            return copy;
        }

        @Override
        public RowCursor cursor(String sql, List<Object> bindings) {
            run("cursor", sql, bindings);
            List<Map<String, Object>> result = rows.get(sql);
            openCursors.incrementAndGet();
            return new FakeCursor(result == null ? new ArrayList<Map<String, Object>>() : result);
        }

        @Override
        public int update(String sql, List<Object> bindings) {
            run("update", sql, bindings);
            Integer count = counts.get(sql);
            return count == null ? 0 : count;
        }

        @Override
        public boolean execute(String sql, List<Object> bindings) {
            run("execute", sql, bindings);
            // Like JDBC: true only when the statement produced a result set.
            return sql.trim().toLowerCase(java.util.Locale.ROOT).startsWith("select");
        }

        @Override
        public void executeUnprepared(String sql) {
            run("unprepared", sql, null);
        }

        @Override
        public boolean inExternalTransaction() {
            return external;
        }

        @Override
        public boolean hasForeignTransaction() {
            return hasForeignTransaction;
        }

        @Override
        public void begin() {
            calls.add("begin");
            checkAlive();
            if (beginFailure != null) {
                throw markIfLost(beginFailure);
            }
            DriverException counted = beginFailureCounted;
            if (counted != null && beginFailuresLeft.getAndDecrement() > 0) {
                throw markIfLost(counted);
            }
        }

        @Override
        public void commit() {
            calls.add("commit");
            checkAlive();
            if (commitFailure != null) {
                throw markIfLost(commitFailure);
            }
            DriverException counted = commitFailureCounted;
            if (counted != null && commitFailuresLeft.getAndDecrement() > 0) {
                throw markIfLost(counted);
            }
        }

        @Override
        public LockWaitGuard lockWait(long millis) {
            if (!isLockWaitSupported) {
                return DriverSession.super.lockWait(millis);
            }
            calls.add("lockWait " + millis);
            return new LockWaitRecorder(millis);
        }

        @Override
        public LockWaitGuard transactionSettings(TransactionOptions options) {
            if (!isSettingsSupported) {
                return DriverSession.super.transactionSettings(options);
            }
            String level = options.isolation().map(Enum::name).orElse("none");
            calls.add("settings " + level + (options.isReadOnly() ? " ro" : " rw"));
            return new SettingsRecorder(options);
        }

        @Override
        public void rollback() {
            calls.add("rollback");
            checkAlive();
            if (rollbackFailure != null) {
                throw markIfLost(rollbackFailure);
            }
            if (rollbackError != null) {
                throw rollbackError;
            }
        }

        @Override
        public void savepoint(String name) {
            checkAlive();
            if (savepointFailure != null && name.equals(savepointFailureName)) {
                calls.add("savepoint-failed " + name);
                throw savepointFailure;
            }
            if (!savepoints.add(name)) {
                throw new AssertionError("savepoint name reused in one session: " + name);
            }
            calls.add("savepoint " + name);
        }

        @Override
        public void rollbackToSavepoint(String name) {
            calls.add("rollbackToSavepoint " + name);
            checkAlive();
            if (losesSavepoints) {
                throw failure("40001", DriverFailureKind.CONCURRENCY);
            }
        }

        @Override
        public void releaseSavepoint(String name) {
            calls.add("releaseSavepoint " + name);
            checkAlive();
        }

        @Override
        public void close() {
            if (closed) {
                throw new AssertionError("session closed twice");
            }
            closed = true;
            open.decrementAndGet();
            calls.add("close");
            if (isReusingClosedSessions) {
                freeSessions.offer(this);
            }
            if (closeFailure != null) {
                throw closeFailure;
            }
        }

        @Override
        public void discard() {
            if (closed) {
                throw new AssertionError("session closed twice");
            }
            closed = true;
            open.decrementAndGet();
            calls.add("discard");
            if (discardFailure != null) {
                throw discardFailure;
            }
        }
    }

    /** Throws the armed failure of a settings step, if one is left. */
    private void failSettingsStep(SettingsStep step) {
        DriverException armed = settingsStepFailures.get(step);
        AtomicInteger left = settingsStepFailuresLeft.get(step);
        if (armed != null && left != null && left.getAndDecrement() > 0) {
            throw armed;
        }
    }

    /** Guard of a lock wait: records the timeout after begin and restores nothing. */
    private final class LockWaitRecorder implements LockWaitGuard {

        private final long millis;

        LockWaitRecorder(long millis) {
            this.millis = millis;
        }

        @Override
        public void beforeBegin() {
        }

        @Override
        public void afterBegin() {
            calls.add("lock-timeout " + millis);
        }

        @Override
        public void restore() {
        }
    }

    /** Guard of isolation and read-only: records what it applies and what it takes back. */
    private final class SettingsRecorder implements LockWaitGuard {

        private final TransactionOptions options;
        private boolean isApplied;
        private boolean isReadOnlyOn;

        SettingsRecorder(TransactionOptions options) {
            this.options = options;
        }

        @Override
        public void beforeBegin() {
            failSettingsStep(SettingsStep.BEFORE_BEGIN);
        }

        @Override
        public void afterBegin() {
            failSettingsStep(SettingsStep.AFTER_BEGIN);
            isApplied = true;
            options.isolation().ifPresent(level -> calls.add("isolation " + level.name()));
            if (options.isReadOnly()) {
                isReadOnlyOn = true;
                calls.add("read-only on");
            }
        }

        @Override
        public void restore() {
            if (!isApplied) {
                return;
            }
            if (isReadOnlyOn) {
                calls.add("read-only off");
            }
            failSettingsStep(SettingsStep.RESTORE);
            isApplied = false;
            isReadOnlyOn = false;
        }
    }

    /** A driver cursor over scripted rows, honoring the driver contract. */
    private final class FakeCursor implements RowCursor {

        private final List<Map<String, Object>> rows;
        private int index;
        private boolean isIterated;
        private boolean isClosed;
        private final Thread owner = Thread.currentThread();

        FakeCursor(List<Map<String, Object>> rows) {
            this.rows = rows;
        }

        private void checkOwner() {
            if (isCursorThreadOwned && Thread.currentThread() != owner) {
                throw new IllegalStateException("cursor used off its owner thread");
            }
        }

        @Override
        public java.util.Iterator<Map<String, Object>> iterator() {
            if (isIterated) {
                throw new IllegalStateException("iterated twice");
            }
            isIterated = true;
            return this;
        }

        @Override
        public boolean hasNext() {
            checkOwner();
            if (isClosed) {
                return false;
            }
            if (index == cursorFailureRow) {
                throw cursorFailure;
            }
            if (index < rows.size()) {
                return true;
            }
            close();
            return false;
        }

        @Override
        public Map<String, Object> next() {
            checkOwner();
            if (isClosed) {
                throw new IllegalStateException("closed");
            }
            if (!hasNext()) {
                throw new java.util.NoSuchElementException();
            }
            return new LinkedHashMap<>(rows.get(index++));
        }

        @Override
        public void close() {
            checkOwner();
            if (isClosed) {
                return;
            }
            isClosed = true;
            openCursors.decrementAndGet();
            calls.add("cursorClose");
            if (cursorCloseFailure != null) {
                throw cursorCloseFailure;
            }
        }

        @Override
        public boolean isClosed() {
            return isClosed;
        }
    }
}
