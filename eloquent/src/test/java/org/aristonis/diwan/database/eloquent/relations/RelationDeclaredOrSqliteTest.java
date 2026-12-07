package org.aristonis.diwan.database.eloquent.relations;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.sql.SQLException;
import java.util.Map;
import org.aristonis.diwan.database.eloquent.ModelCollection;
import org.aristonis.diwan.database.eloquent.relations.RelationDeclaredOrTest.Article;
import org.aristonis.diwan.database.eloquent.relations.RelationDeclaredOrTest.Writer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * A relation declared with an {@code or} reads only its own parent's rows on SQLite: the {@code or}
 * never escapes the parent condition on a lazy read, a count or an existence check.
 */
class RelationDeclaredOrSqliteTest {

    private static final int ANN = 1;
    private static final int BOB = 2;

    private RelationDb db;

    @BeforeEach
    void open() throws SQLException {
        db = new RelationDb();
        RelationDeclaredOrTest.createTables(db.real);
        db.seed("writers", Map.of("id", ANN, "name", "Ann"));
        db.seed("writers", Map.of("id", BOB, "name", "Bob"));
        db.seed("articles", Map.of("id", 1, "writer_id", ANN, "published", true, "pinned", false));
        db.seed("articles", Map.of("id", 2, "writer_id", BOB, "published", false, "pinned", true));
        assertTrue(Article.QUERY != null);
    }

    @AfterEach
    void close() throws SQLException {
        db.close();
    }

    @Test
    void lazyReadReturnsOnlyTheParentsOwnMatchingRows() {
        Writer ann = Writer.QUERY.on(db.db).findOrFail(ANN);

        ModelCollection<Article> articles = ann.articles().get();

        assertEquals(java.util.Collections.singletonList(1), articles.modelKeys());
    }

    @Test
    void withCountCountsEachParentOnce() {
        ModelCollection<Writer> writers = Writer.QUERY.on(db.db).query().withCount("articles").orderBy("id").get();

        assertEquals(1L, ((Number) writers.get(0).getAttribute("articles_count")).longValue());
        assertEquals(1L, ((Number) writers.get(1).getAttribute("articles_count")).longValue());
    }

    @Test
    void hasWithACountOfTwoMatchesNobody() {
        ModelCollection<Writer> writers = Writer.QUERY.on(db.db).query().has("articles", ">=", 2).get();

        assertTrue(writers.isEmpty());
    }
}
