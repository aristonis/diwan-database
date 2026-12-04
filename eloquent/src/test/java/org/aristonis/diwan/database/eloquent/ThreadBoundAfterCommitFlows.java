package org.aristonis.diwan.database.eloquent;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import org.aristonis.diwan.database.eloquent.EventFixtures.Article;

/**
 * The after-commit flows of a thread-bound transaction, shared by the SQLite and the PostgreSQL
 * test. The model is bound to the root connection and written inside {@code root.transaction(...)},
 * so the writes join the transaction without a callback connection. Every flow registers on
 * {@link Article#QUERY}, so the calling test forgets the listeners in {@code @AfterEach}.
 */
final class ThreadBoundAfterCommitFlows {

    private ThreadBoundAfterCommitFlows() {
    }

    /** A saved listener runs once, after the outermost commit, and finds the committed row. */
    static void savedListenerRunsOnceAfterTheOutermostCommit(EventFixtures fx) {
        List<String> seen = Collections.synchronizedList(new ArrayList<>());
        Article.QUERY.events().afterCommit().saved(
                m -> seen.add("saved:" + m.getAttribute("title") + ":" + fx.count("articles", "title = 'Late'")));

        fx.real.transaction(root -> {
            assertTrue(fx.articles().make(Map.of("title", "Late")).save());
            assertTrue(seen.isEmpty());
            return null;
        });

        assertEquals(Arrays.asList("saved:Late:1"), seen);
    }

    /** A created listener runs once, after the outermost commit. */
    static void createdListenerRunsOnceAfterTheOutermostCommit(EventFixtures fx) {
        List<String> seen = Collections.synchronizedList(new ArrayList<>());
        Article.QUERY.events().afterCommit().created(m -> seen.add("created:" + m.getAttribute("title")));

        fx.real.transaction(root -> {
            assertTrue(fx.articles().make(Map.of("title", "Fresh")).save());
            assertTrue(seen.isEmpty());
            return null;
        });

        assertEquals(Arrays.asList("created:Fresh"), seen);
    }

    /** An observer that opts in runs its non-halting method once, after the outermost commit. */
    static void afterCommitObserverRunsOnceAfterTheOutermostCommit(EventFixtures fx) {
        List<String> seen = Collections.synchronizedList(new ArrayList<>());
        Article.QUERY.events().observe(new ModelObserver<Article>() {
            @Override
            public boolean afterCommit() {
                return true;
            }

            @Override
            public void saved(Article model) {
                seen.add("saved");
            }
        });

        fx.real.transaction(root -> {
            fx.articles().make(Map.of("title", "Watched")).save();
            assertTrue(seen.isEmpty());
            return null;
        });

        assertEquals(Arrays.asList("saved"), seen);
    }

    /** A rolled back outermost transaction never calls a listener or an observer. */
    static void outermostRollbackDropsListenersAndObservers(EventFixtures fx) {
        List<String> seen = Collections.synchronizedList(new ArrayList<>());
        Article.QUERY.events().afterCommit().saved(m -> seen.add("listener"));
        Article.QUERY.events().observe(new ModelObserver<Article>() {
            @Override
            public boolean afterCommit() {
                return true;
            }

            @Override
            public void saved(Article model) {
                seen.add("observer");
            }
        });

        assertThrows(IllegalStateException.class, () -> fx.real.transaction(root -> {
            fx.articles().make(Map.of("title", "Never")).save();
            throw new IllegalStateException("rolled back");
        }));

        assertTrue(seen.isEmpty());
        assertEquals(0, fx.count("articles", "title = 'Never'"));
    }

    /** A rolled back savepoint drops only the listeners queued inside it; the outer ones still run. */
    static void savepointRollbackDropsOnlyTheInnerListeners(EventFixtures fx) {
        List<String> seen = Collections.synchronizedList(new ArrayList<>());
        Article.QUERY.events().afterCommit().saved(m -> seen.add("saved:" + m.getAttribute("title")));

        fx.real.transaction(root -> {
            fx.articles().make(Map.of("title", "Outer")).save();
            assertThrows(IllegalStateException.class, () -> fx.real.transaction(inner -> {
                fx.articles().make(Map.of("title", "Inner")).save();
                throw new IllegalStateException("savepoint rolled back");
            }));
            assertTrue(seen.isEmpty());
            return null;
        });

        assertEquals(Arrays.asList("saved:Outer"), seen);
        assertEquals(1, fx.count("articles", "title = 'Outer'"));
        assertEquals(0, fx.count("articles", "title = 'Inner'"));
    }

    /** A creating listener is not deferred: it runs at once, before the commit. */
    static void creatingListenerRunsAtOnce(EventFixtures fx) {
        List<String> seen = Collections.synchronizedList(new ArrayList<>());
        Article.QUERY.events().creating(m -> seen.add("creating"));

        fx.real.transaction(root -> {
            assertTrue(fx.articles().make(Map.of("title", "Early")).save());
            assertEquals(Arrays.asList("creating"), seen);
            return null;
        });

        assertEquals(Arrays.asList("creating"), seen);
    }
}
