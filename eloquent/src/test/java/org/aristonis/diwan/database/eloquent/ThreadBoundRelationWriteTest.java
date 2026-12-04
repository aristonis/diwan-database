package org.aristonis.diwan.database.eloquent;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.sql.SQLException;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import org.aristonis.diwan.database.eloquent.EventFixtures.Article;
import org.aristonis.diwan.database.eloquent.EventFixtures.AuditLog;
import org.aristonis.diwan.database.eloquent.EventFixtures.Note;
import org.aristonis.diwan.database.eloquent.relations.BelongsToMany;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * Relation and pivot writes made from inside a root transaction, with the parent bound to the
 * root: with thread binding on by default they join that transaction and roll back with it.
 */
class ThreadBoundRelationWriteTest {

    /** Thrown by a test callback to force the rollback. */
    private static final class Abort extends RuntimeException {
        private static final long serialVersionUID = 1L;
    }

    /** An article that belongs to many notes through {@code post_tag}, bound to the root. */
    static final class TaggedArticle extends Model {
        static final ModelQuery<TaggedArticle> QUERY = ModelQuery.of(TaggedArticle.class, TaggedArticle::new);

        @Override
        protected String table() {
            return "articles";
        }

        @Override
        protected boolean softDeletes() {
            return true;
        }

        @Override
        protected List<String> guarded() {
            return Collections.emptyList();
        }

        /** Returns the tag link of this article. */
        BelongsToMany<Note> tags() {
            return belongsToMany(Note.class, "post_tag", "post_id", "tag_id").withPivot("rank");
        }
    }

    private EventFixtures fx;

    @BeforeEach
    void open() throws SQLException {
        fx = EventFixtures.open();
        fx.real.statement("alter table post_tag add column rank integer not null default 0");
        fx.seed();
    }

    @AfterEach
    void close() throws SQLException {
        EventFixtures.forgetAll();
        fx.close();
    }

    private Article article() {
        return fx.articles().query().find(1).get();
    }

    private TaggedArticle tagged() {
        return TaggedArticle.QUERY.on(fx.db).query().find(1).get();
    }

    private void rollsBack(Runnable write, String table, String where, long insideCount, long afterCount) {
        assertThrows(Abort.class, () -> fx.real.transaction(tx -> {
            write.run();
            assertEquals(insideCount, fx.count(table, where));
            throw new Abort();
        }));
        assertEquals(afterCount, fx.count(table, where));
    }

    @Test
    void hasManyCreateRollsBackWithTheTransaction() {
        // Arrange
        Article parent = article();

        // Act / Assert
        rollsBack(() -> parent.audits().create(Map.of("note", "made")), "audit_logs", "1 = 1", 1, 0);
    }

    @Test
    void hasManySaveRollsBackWithTheTransaction() {
        // Arrange
        Article parent = article();
        AuditLog log = fx.audits().newModel();
        log.fill(Map.of("note", "saved"));

        // Act / Assert
        rollsBack(() -> parent.audits().save(log), "audit_logs", "1 = 1", 1, 0);
    }

    @Test
    void hasManySaveManyRollsBackWithTheTransaction() {
        // Arrange
        Article parent = article();
        AuditLog first = fx.audits().newModel();
        first.fill(Map.of("note", "a"));
        AuditLog second = fx.audits().newModel();
        second.fill(Map.of("note", "b"));

        // Act / Assert
        rollsBack(() -> parent.audits().saveMany(Arrays.asList(first, second)), "audit_logs", "1 = 1", 2, 0);
    }

    @Test
    void attachRollsBackWithTheTransaction() {
        // Arrange
        TaggedArticle parent = tagged();

        // Act / Assert
        rollsBack(() -> parent.tags().attach(Arrays.asList(2, 3)), "post_tag", "post_id = 1", 3, 1);
    }

    @Test
    void detachRollsBackWithTheTransaction() {
        // Arrange
        TaggedArticle parent = tagged();

        // Act / Assert
        rollsBack(() -> parent.tags().detach(1), "post_tag", "post_id = 1", 0, 1);
    }

    @Test
    void syncRollsBackWithTheTransaction() {
        // Arrange
        TaggedArticle parent = tagged();

        // Act / Assert
        rollsBack(() -> parent.tags().sync(Arrays.asList(2, 3)), "post_tag", "post_id = 1", 2, 1);
    }

    @Test
    void toggleRollsBackWithTheTransaction() {
        // Arrange
        TaggedArticle parent = tagged();

        // Act / Assert
        rollsBack(() -> parent.tags().toggle(Arrays.asList(1, 2)), "post_tag", "post_id = 1", 1, 1);
        assertEquals(0, fx.count("post_tag", "post_id = 1 and tag_id = 2"));
    }

    @Test
    void updateExistingPivotRollsBackWithTheTransaction() {
        // Arrange
        TaggedArticle parent = tagged();

        // Act / Assert
        rollsBack(() -> parent.tags().updateExistingPivot(1, Map.of("rank", 9)), "post_tag", "rank = 9", 1, 0);
    }
}
