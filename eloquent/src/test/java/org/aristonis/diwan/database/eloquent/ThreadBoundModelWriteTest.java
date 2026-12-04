package org.aristonis.diwan.database.eloquent;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.sql.SQLException;
import java.util.Map;
import org.aristonis.diwan.database.eloquent.EventFixtures.Article;
import org.aristonis.diwan.database.eloquent.EventFixtures.Note;
import org.aristonis.diwan.database.sqlite.SQLiteQuery;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * A model bound to the root connection writes inside the transaction its thread has open, so each
 * write rolls back with a failing callback and persists with a committing one.
 */
class ThreadBoundModelWriteTest {

    private EventFixtures fx;
    private ModelQuery<Article> articles;

    @BeforeEach
    void open() throws SQLException {
        fx = EventFixtures.open();
        fx.seed();
        articles = Article.QUERY.on(SQLiteQuery.of(fx.real)).withClock(ModelClock.fixed(EventFixtures.NOW));
    }

    @AfterEach
    void close() throws SQLException {
        EventFixtures.forgetAll();
        fx.close();
    }

    private Article one() {
        return articles.findOrFail(1);
    }

    private Article trashed() {
        return articles.query().withTrashed().find(3).get();
    }

    private void commit(Runnable work) {
        fx.real.transaction(tx -> {
            work.run();
            return null;
        });
    }

    private void rollsBack(Runnable work) {
        assertThrows(IllegalStateException.class, () -> fx.real.transaction(tx -> {
            work.run();
            throw new IllegalStateException("boom");
        }));
    }

    @Test
    void anInsertRollsBackWhenTheCallbackThrows() {
        rollsBack(() -> articles.make(Map.of("title", "New")).save());

        assertEquals(0, fx.count("articles", "title = 'New'"));
    }

    @Test
    void anInsertPersistsWhenTheCallbackCommits() {
        commit(() -> articles.make(Map.of("title", "New")).save());

        assertEquals(1, fx.count("articles", "title = 'New'"));
    }

    @Test
    void anUpdateBySaveRollsBackWhenTheCallbackThrows() {
        Article article = one();
        article.setAttribute("title", "Changed");

        rollsBack(article::save);

        assertEquals(0, fx.count("articles", "title = 'Changed'"));
        assertEquals(1, fx.count("articles", "title = 'One'"));
    }

    @Test
    void anUpdateBySavePersistsWhenTheCallbackCommits() {
        Article article = one();
        article.setAttribute("title", "Changed");

        commit(article::save);

        assertEquals(1, fx.count("articles", "title = 'Changed'"));
    }

    @Test
    void updateRollsBackWhenTheCallbackThrows() {
        Article article = one();

        rollsBack(() -> article.update(Map.of("title", "Changed")));

        assertEquals(0, fx.count("articles", "title = 'Changed'"));
    }

    @Test
    void updatePersistsWhenTheCallbackCommits() {
        Article article = one();

        commit(() -> article.update(Map.of("title", "Changed")));

        assertEquals(1, fx.count("articles", "title = 'Changed'"));
    }

    @Test
    void aSoftDeleteRollsBackWhenTheCallbackThrows() {
        Article article = one();

        rollsBack(article::delete);

        assertEquals(0, fx.count("articles", "id = 1 and deleted_at is not null"));
    }

    @Test
    void aSoftDeletePersistsWhenTheCallbackCommits() {
        Article article = one();

        commit(article::delete);

        assertEquals(1, fx.count("articles", "id = 1 and deleted_at is not null"));
    }

    @Test
    void aPlainDeleteRollsBackWhenTheCallbackThrows() {
        Note note = Note.QUERY.on(SQLiteQuery.of(fx.real)).findOrFail(1);

        rollsBack(note::delete);

        assertEquals(1, fx.count("notes", "id = 1"));
    }

    @Test
    void aPlainDeletePersistsWhenTheCallbackCommits() {
        Note note = Note.QUERY.on(SQLiteQuery.of(fx.real)).findOrFail(1);

        commit(note::delete);

        assertEquals(0, fx.count("notes", "id = 1"));
    }

    @Test
    void restoreRollsBackWhenTheCallbackThrows() {
        Article article = trashed();

        rollsBack(article::restore);

        assertEquals(1, fx.count("articles", "id = 3 and deleted_at is not null"));
    }

    @Test
    void restorePersistsWhenTheCallbackCommits() {
        Article article = trashed();

        commit(article::restore);

        assertEquals(1, fx.count("articles", "id = 3 and deleted_at is null"));
    }

    @Test
    void forceDeleteRollsBackWhenTheCallbackThrows() {
        Article article = one();

        rollsBack(article::forceDelete);

        assertEquals(1, fx.count("articles", "id = 1"));
    }

    @Test
    void forceDeletePersistsWhenTheCallbackCommits() {
        Article article = one();

        commit(article::forceDelete);

        assertEquals(0, fx.count("articles", "id = 1"));
    }

    @Test
    void incrementRollsBackWhenTheCallbackThrows() {
        Article article = one();

        rollsBack(() -> article.increment("views", 5));

        assertEquals(1, fx.count("articles", "id = 1 and views = 0"));
    }

    @Test
    void incrementPersistsWhenTheCallbackCommits() {
        Article article = one();

        commit(() -> article.increment("views", 5));

        assertEquals(1, fx.count("articles", "id = 1 and views = 5"));
    }

    @Test
    void touchRollsBackWhenTheCallbackThrows() {
        Article article = one();

        rollsBack(article::touch);

        assertEquals(0, fx.count("articles", "id = 1 and updated_at is not null"));
    }

    @Test
    void touchPersistsWhenTheCallbackCommits() {
        Article article = one();

        commit(article::touch);

        assertEquals(1, fx.count("articles", "id = 1 and updated_at is not null"));
    }

    @Test
    void aFailingSaveOrFailInsideTheTransactionRollsBackOnlyItsOwnSave() {
        Article failing = articles.make(Map.of("title", "Failing"));
        Article kept = articles.make(Map.of("title", "Kept"));
        Article.QUERY.events().saved(m -> {
            if ("Failing".equals(m.getAttribute("title"))) {
                throw new IllegalStateException("saved failed");
            }
        });

        fx.real.transaction(tx -> {
            assertTrue(kept.save());
            assertThrows(IllegalStateException.class, failing::saveOrFail);
            return null;
        });

        assertEquals(1, fx.count("articles", "title = 'Kept'"));
        assertEquals(0, fx.count("articles", "title = 'Failing'"));
    }

    @Test
    void aFailingSaveOrFailLeavesOuterRowsWhenTheOuterRollsBackToo() {
        Article failing = articles.make(Map.of("title", "Failing"));
        Article outer = articles.make(Map.of("title", "Outer"));
        Article.QUERY.events().saved(m -> {
            if ("Failing".equals(m.getAttribute("title"))) {
                throw new IllegalStateException("saved failed");
            }
        });

        rollsBack(() -> {
            outer.save();
            assertThrows(IllegalStateException.class, failing::saveOrFail);
        });

        assertEquals(0, fx.count("articles", "title in ('Outer', 'Failing')"));
    }
}
