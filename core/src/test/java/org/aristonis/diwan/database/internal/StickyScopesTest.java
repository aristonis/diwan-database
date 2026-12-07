package org.aristonis.diwan.database.internal;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

/** The per-thread sticky scopes: nesting, marks, cleanup and thread isolation. */
class StickyScopesTest {

    private static final int WAIT_SECONDS = 30;
    private static final int PAIRS = 10_000;
    private static final int EVERY_THIRD = 3;

    @Test
    void nestedEntersShareOneScopeUntilTheOutermostLeave() {
        StickyScopes scopes = new StickyScopes();

        StickyScopes.Scope outer = scopes.enter();
        StickyScopes.Scope inner = scopes.enter();
        assertSame(outer, inner);

        scopes.leave();
        assertSame(outer, scopes.current());

        scopes.leave();
        assertNull(scopes.current());
    }

    @Test
    void currentIsNullWhenTheThreadHasNoScope() {
        StickyScopes scopes = new StickyScopes();

        assertNull(scopes.current());
        assertFalse(scopes.isMarked());
    }

    @Test
    void markCurrentMakesTheScopeMarked() {
        StickyScopes scopes = new StickyScopes();
        scopes.enter();
        assertFalse(scopes.isMarked());

        scopes.markCurrent();

        assertTrue(scopes.isMarked());
        scopes.leave();
    }

    @Test
    void markCurrentWithoutAScopeChangesNothing() {
        StickyScopes scopes = new StickyScopes();

        scopes.markCurrent();

        assertFalse(scopes.isMarked());
        assertNull(scopes.current());
    }

    @Test
    void aFreshScopeAfterLeavingStartsUnmarked() {
        StickyScopes scopes = new StickyScopes();
        StickyScopes.Scope first = scopes.enter();
        scopes.markCurrent();
        scopes.leave();

        StickyScopes.Scope second = scopes.enter();

        assertNotSame(first, second);
        assertFalse(scopes.isMarked());
        scopes.leave();
    }

    @Test
    void manyEnterLeavePairsLeaveNoScopeBehind() {
        StickyScopes scopes = new StickyScopes();

        for (int i = 0; i < PAIRS; i++) {
            try {
                scopes.enter();
                if (i % EVERY_THIRD == 0) {
                    throw new IllegalStateException("boom");
                }
            } catch (IllegalStateException expected) {
                // the finally block below still leaves the scope
            } finally {
                scopes.leave();
            }
        }

        assertNull(scopes.current());
    }

    @Test
    void twoInstancesOnOneThreadAreIndependent() {
        StickyScopes first = new StickyScopes();
        StickyScopes second = new StickyScopes();

        StickyScopes.Scope inFirst = first.enter();
        first.markCurrent();

        assertNull(second.current());
        assertFalse(second.isMarked());
        StickyScopes.Scope inSecond = second.enter();
        assertNotSame(inFirst, inSecond);
        assertFalse(second.isMarked());
        assertTrue(first.isMarked());

        second.leave();
        assertSame(inFirst, first.current());
        first.leave();
        assertNull(first.current());
    }

    @Test
    void aMarkOnOneThreadIsNeverSeenByAnotherThread() throws InterruptedException {
        StickyScopes scopes = new StickyScopes();
        AtomicBoolean otherSawMark = new AtomicBoolean(false);
        AtomicInteger failures = new AtomicInteger();
        CountDownLatch start = new CountDownLatch(1);

        Thread marker = new Thread(() -> {
            await(start);
            for (int i = 0; i < PAIRS; i++) {
                scopes.enter();
                scopes.markCurrent();
                if (!scopes.isMarked()) {
                    failures.incrementAndGet();
                }
                scopes.leave();
                if (scopes.current() != null) {
                    failures.incrementAndGet();
                }
            }
        });
        Thread observer = new Thread(() -> {
            await(start);
            for (int i = 0; i < PAIRS; i++) {
                scopes.enter();
                if (scopes.isMarked()) {
                    otherSawMark.set(true);
                }
                scopes.leave();
                if (scopes.current() != null) {
                    failures.incrementAndGet();
                }
            }
        });
        marker.start();
        observer.start();
        start.countDown();
        marker.join(TimeUnit.SECONDS.toMillis(WAIT_SECONDS));
        observer.join(TimeUnit.SECONDS.toMillis(WAIT_SECONDS));

        assertFalse(marker.isAlive());
        assertFalse(observer.isAlive());
        assertFalse(otherSawMark.get());
        assertEquals(0, failures.get());
        assertNull(scopes.current());
    }

    @Test
    void lookupsCountCallsToCurrentIsMarkedAndMarkCurrent() {
        StickyScopes scopes = new StickyScopes();
        scopes.enter();
        long start = scopes.lookups();

        scopes.current();
        assertEquals(start + 1, scopes.lookups());

        scopes.isMarked();
        assertEquals(start + 2, scopes.lookups());

        scopes.markCurrent();
        assertEquals(start + 3, scopes.lookups());
        scopes.leave();
    }

    private static void await(CountDownLatch latch) {
        try {
            latch.await();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
