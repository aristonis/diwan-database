package org.aristonis.diwan.database.internal;

import java.util.concurrent.atomic.LongAdder;

/**
 * Per-thread sticky scopes: a thread enters a scope, a write inside it marks the scope, and reads
 * on that thread then stay on the write side until the outermost scope is left.
 *
 * <p>There is one scope per root and thread, held in a thread-local value. Nothing is shared
 * between threads, so no lock is taken, and the value dies with its thread.
 */
final class StickyScopes {

    /** The state of one thread's scope; a transaction or session opened inside it may set the mark. */
    static final class Scope {
        int depth;
        volatile boolean isMarked;
    }

    private final ThreadLocal<Scope> scopes = new ThreadLocal<>();
    private final LongAdder lookups = new LongAdder();

    /**
     * Enters the calling thread's scope, creating it at the outermost level.
     *
     * @return the calling thread's scope, shared by every nested enter
     */
    Scope enter() {
        Scope scope = scopes.get();
        if (scope == null) {
            scope = new Scope();
            scopes.set(scope);
        }
        scope.depth++;
        return scope;
    }

    /** Leaves the calling thread's scope and drops it when the outermost level is left. */
    void leave() {
        Scope scope = scopes.get();
        if (scope == null) {
            return;
        }
        scope.depth--;
        if (scope.depth <= 0) {
            scopes.remove();
        }
    }

    /**
     * Finds the calling thread's scope.
     *
     * @return the calling thread's scope, or {@code null} when it has none
     */
    Scope current() {
        lookups.increment();
        return scopes.get();
    }

    /**
     * Tells whether the calling thread's scope has been marked by a write.
     *
     * @return {@code true} when the calling thread is inside a marked scope
     */
    boolean isMarked() {
        Scope scope = current();
        return scope != null && scope.isMarked;
    }

    /** Marks the calling thread's scope; does nothing when the thread has no scope. */
    void markCurrent() {
        Scope scope = current();
        if (scope != null) {
            scope.isMarked = true;
        }
    }

    /**
     * Counts the calls that looked up the current scope, for tests.
     *
     * @return the number of lookups so far
     */
    long lookups() {
        return lookups.sum();
    }
}
