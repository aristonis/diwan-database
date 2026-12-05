package org.aristonis.diwan.database.eloquent.relations;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.sql.SQLException;
import java.util.Arrays;
import org.aristonis.diwan.database.Connection;
import org.aristonis.diwan.database.eloquent.EloquentBuilder;
import org.aristonis.diwan.database.eloquent.Model;
import org.aristonis.diwan.database.eloquent.ModelQuery;
import org.aristonis.diwan.database.sqlite.SQLiteSchema;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * An {@code or} among the wheres a relation declares stays inside its own group on every path:
 * lazy, eager, existence and aggregate. A relation declared with only {@code and} wheres keeps
 * flat SQL.
 */
class RelationDeclaredOrTest {

    private static final String GROUP = "(\"published\" = ? or \"pinned\" = ?)";
    private static final String WRITERS = "select * from \"writers\" where ";
    private static final String ARTICLES_OF_WRITER =
            "select * from \"articles\" where \"writers\".\"id\" = \"articles\".\"writer_id\"";

    /** A writer whose relations declare an {@code or} among their own wheres. */
    static final class Writer extends Model {
        static final ModelQuery<Writer> QUERY = ModelQuery.of(Writer.class, Writer::new);

        @Override
        protected String table() {
            return "writers";
        }

        @Override
        protected boolean timestamps() {
            return false;
        }

        @Override
        protected RelationMap<?> relations() {
            return RelationMap.of(Writer.class)
                    .add("articles", Writer::articles)
                    .add("flatArticles", Writer::flatArticles)
                    .add("badge", Writer::badge);
        }

        public HasMany<Article> articles() {
            return hasMany(Article.class, "writer_id").where("published", true).orWhere("pinned", true);
        }

        public HasMany<Article> flatArticles() {
            return hasMany(Article.class, "writer_id").where("published", true).where("pinned", true);
        }

        public HasOne<Badge> badge() {
            return hasOne(Badge.class, "writer_id").where("published", true).orWhere("pinned", true);
        }
    }

    /** An article: belongs to a writer whose row is visible when it is published or pinned. */
    static final class Article extends Model {
        static final ModelQuery<Article> QUERY = ModelQuery.of(Article.class, Article::new);

        @Override
        protected String table() {
            return "articles";
        }

        @Override
        protected boolean timestamps() {
            return false;
        }

        @Override
        protected RelationMap<?> relations() {
            return RelationMap.of(Article.class).add("writer", Article::writer);
        }

        public BelongsTo<Writer> writer() {
            return belongsTo(Writer.class, "writer_id").where("published", true).orWhere("pinned", true);
        }
    }

    /** A badge of a writer. */
    static final class Badge extends Model {
        static final ModelQuery<Badge> QUERY = ModelQuery.of(Badge.class, Badge::new);

        @Override
        protected String table() {
            return "badges";
        }

        @Override
        protected boolean timestamps() {
            return false;
        }
    }

    /** A country whose posts reach it through its writers, filtered by an {@code or}. */
    static final class Land extends Model {
        static final ModelQuery<Land> QUERY = ModelQuery.of(Land.class, Land::new);

        @Override
        protected String table() {
            return "lands";
        }

        @Override
        protected boolean timestamps() {
            return false;
        }

        @Override
        protected RelationMap<?> relations() {
            return RelationMap.of(Land.class).add("articles", Land::articles);
        }

        public HasManyThrough<Article> articles() {
            return hasManyThrough(Article.class, Writer.class, "land_id", "writer_id", "id", "id")
                    .where("published", true).orWhere("pinned", true);
        }
    }

    /** A user whose roles are filtered by a plain {@code or} on the role table and by a pivot clause. */
    static final class Member extends Model {
        static final ModelQuery<Member> QUERY = ModelQuery.of(Member.class, Member::new);

        @Override
        protected String table() {
            return "users";
        }

        @Override
        protected boolean timestamps() {
            return false;
        }

        @Override
        protected RelationMap<?> relations() {
            return RelationMap.of(Member.class).add("roles", Member::roles);
        }

        public BelongsToMany<BtmModels.Role> roles() {
            return belongsToMany(BtmModels.Role.class, "role_user", "user_id", "role_id")
                    .where("published", true).orWhere("pinned", true)
                    .wherePivot("status", "active");
        }
    }

    private RelationDb db;

    /**
     * Creates the writer and article tables that the declared-or tests use.
     *
     * @param real the connection to create them on
     */
    static void createTables(Connection real) {
        SQLiteSchema.of(real).create("writers", t -> {
            t.id();
            t.string("name");
        });
        SQLiteSchema.of(real).create("articles", t -> {
            t.id();
            t.integer("writer_id").nullable();
            t.booleanColumn("published");
            t.booleanColumn("pinned");
        });
    }

    @BeforeEach
    void open() throws SQLException {
        db = new RelationDb();
        createTables(db.real);
        SQLiteSchema.of(db.real).create("badges", t -> {
            t.id();
            t.integer("writer_id").nullable();
            t.booleanColumn("published");
            t.booleanColumn("pinned");
        });
        db.seed("writers", java.util.Map.of("id", 1, "name", "Ann"));
        db.seed("writers", java.util.Map.of("id", 2, "name", "Bob"));
        db.seed("articles", java.util.Map.of("id", 1, "writer_id", 1, "published", true, "pinned", false));
        db.seed("articles", java.util.Map.of("id", 2, "writer_id", 2, "published", false, "pinned", true));
        RelationModels.register();
        assertTrue(Article.QUERY != null && Badge.QUERY != null);
    }

    @AfterEach
    void close() throws SQLException {
        db.close();
    }

    private EloquentBuilder<Writer> writers() {
        return Writer.QUERY.on(db.db).query();
    }

    private static int occurrences(String text, String part) {
        int count = 0;
        for (int at = text.indexOf(part); at >= 0; at = text.indexOf(part, at + 1)) {
            count++;
        }
        return count;
    }

    @Test
    void lazyHasManyGroupsTheDeclaredOrAfterTheParentCondition() {
        Writer ann = Writer.QUERY.on(db.db).findOrFail(1);

        String sql = ann.articles().getQuery().toSql();

        assertEquals("select * from \"articles\" where \"articles\".\"writer_id\" = ?"
                + " and \"articles\".\"writer_id\" is not null and " + GROUP, sql);
        assertEquals(Arrays.<Object>asList(1, true, true), ann.articles().getQuery().getBindings());
    }

    @Test
    void relationWithOnlyAndWheresKeepsFlatSql() {
        Writer ann = Writer.QUERY.on(db.db).findOrFail(1);

        String sql = ann.flatArticles().getQuery().toSql();

        assertEquals("select * from \"articles\" where \"articles\".\"writer_id\" = ?"
                + " and \"articles\".\"writer_id\" is not null and \"published\" = ? and \"pinned\" = ?", sql);
    }

    @Test
    void hasKeepsTheDeclaredOrInsideTheExistenceGroup() {
        EloquentBuilder<Writer> query = writers().has("articles");

        assertEquals(WRITERS + "exists (" + ARTICLES_OF_WRITER + " and " + GROUP + ")", query.toSql());
        assertEquals(Arrays.<Object>asList(true, true), query.getBindings());
    }

    @Test
    void doesntHaveKeepsTheDeclaredOrInsideTheExistenceGroup() {
        EloquentBuilder<Writer> query = writers().doesntHave("articles");

        assertEquals(WRITERS + "not exists (" + ARTICLES_OF_WRITER + " and " + GROUP + ")", query.toSql());
    }

    @Test
    void whereHasKeepsTheRelationGroupAndTheClosureGroupApart() {
        EloquentBuilder<Writer> query = writers().whereHas("articles",
                q -> q.where("title", "a").orWhere("title", "b"));

        assertEquals(WRITERS + "exists (" + ARTICLES_OF_WRITER + " and " + GROUP
                + " and (\"title\" = ? or \"title\" = ?))", query.toSql());
        assertEquals(Arrays.<Object>asList(true, true, "a", "b"), query.getBindings());
    }

    @Test
    void whereHasOnAnAndOnlyRelationStaysFlat() {
        EloquentBuilder<Writer> query = writers().has("flatArticles");

        assertEquals(WRITERS + "exists (" + ARTICLES_OF_WRITER + " and \"published\" = ? and \"pinned\" = ?)",
                query.toSql());
    }

    @Test
    void withCountKeepsTheDeclaredOrInsideTheCountGroup() {
        String sql = writers().withCount("articles").toSql();

        assertTrue(sql.contains("(select count(*) from \"articles\" where \"writers\".\"id\" = \"articles\".\"writer_id\""
                + " and " + GROUP + ") as \"articles_count\""), sql);
    }

    @Test
    void withExistsAndWithSumKeepTheDeclaredOrInsideTheirGroup() {
        String exists = writers().withExists("articles").toSql();
        String sum = writers().withSum("articles", "id").toSql();

        assertTrue(exists.contains(" and " + GROUP + ") as \"articles_exists\""), exists);
        assertTrue(sum.contains(" and " + GROUP + ") as \"articles_sum_id\""), sum);
    }

    @Test
    void belongsToGroupsTheDeclaredOrAfterTheOwnerKey() {
        Article article = Article.QUERY.on(db.db).findOrFail(1);

        String sql = article.writer().getQuery().toSql();

        assertEquals("select * from \"writers\" where \"writers\".\"id\" = ? and " + GROUP, sql);
    }

    @Test
    void belongsToHasKeepsTheDeclaredOrInsideTheExistenceGroup() {
        EloquentBuilder<Article> query = Article.QUERY.on(db.db).query().has("writer");

        assertEquals("select * from \"articles\" where exists (select * from \"writers\""
                + " where \"articles\".\"writer_id\" = \"writers\".\"id\" and " + GROUP + ")", query.toSql());
    }

    @Test
    void hasOneGroupsTheDeclaredOrAfterTheParentCondition() {
        Writer ann = Writer.QUERY.on(db.db).findOrFail(1);

        String sql = ann.badge().getQuery().toSql();

        assertEquals("select * from \"badges\" where \"badges\".\"writer_id\" = ?"
                + " and \"badges\".\"writer_id\" is not null and " + GROUP, sql);
    }

    @Test
    void hasManyThroughHasKeepsTheDeclaredOrInsideTheExistenceGroup() {
        EloquentBuilder<Land> query = Land.QUERY.on(db.db).query().has("articles");

        String sql = query.toSql();

        assertEquals(1, occurrences(sql, GROUP), sql);
        assertTrue(sql.contains("where \"lands\".\"id\" = \"writers\".\"land_id\" and " + GROUP + ")"), sql);
    }

    @Test
    void belongsToManyHasShowsThePlainGroupAndThePivotGroupOnce() throws SQLException {
        try (BtmDb btm = BtmDb.open()) {
            EloquentBuilder<Member> query = Member.QUERY.on(btm.db).query().has("roles");

            String sql = query.toSql();

            assertEquals(1, occurrences(sql, GROUP), sql);
            assertEquals(1, occurrences(sql, "\"role_user\".\"status\" = ?"), sql);
        }
    }

    @Test
    void eagerLoadKeepsTheParentKeysOutsideTheDeclaredGroup() {
        db.clearLog();

        writers().with("articles").get();

        String eager = db.sql().get(1);
        assertTrue(eager.startsWith("select * from \"articles\" where "), eager);
        int group = eager.indexOf(GROUP);
        assertTrue(group > 0, eager);
        assertEquals(1, occurrences(eager, GROUP), eager);
        assertTrue(eager.indexOf("\"articles\".\"writer_id\" in (") > group + GROUP.length(), eager);
    }
}
