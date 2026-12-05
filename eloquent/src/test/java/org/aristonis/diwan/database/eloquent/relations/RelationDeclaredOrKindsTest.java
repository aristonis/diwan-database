package org.aristonis.diwan.database.eloquent.relations;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.sql.SQLException;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import org.aristonis.diwan.database.eloquent.EloquentBuilder;
import org.aristonis.diwan.database.eloquent.Model;
import org.aristonis.diwan.database.eloquent.ModelQuery;
import org.aristonis.diwan.database.eloquent.relations.RelationDeclaredOrTest.Article;
import org.aristonis.diwan.database.eloquent.relations.RelationDeclaredOrTest.Member;
import org.aristonis.diwan.database.eloquent.relations.RelationDeclaredOrTest.Writer;
import org.aristonis.diwan.database.sqlite.SQLiteSchema;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * A relation's own wheres form one group after the parent condition whenever they contain an
 * {@code or}, whether they were declared before the first read or added through the relation after it.
 * The group stays apart from morph, scope and one-of-many conditions.
 */
class RelationDeclaredOrKindsTest {

    private static final String GROUP = "(\"published\" = ? or \"pinned\" = ?)";
    private static final String PARENT = "\"articles\".\"writer_id\" = ? and \"articles\".\"writer_id\" is not null";

    /** A tag-like record that any owner can carry, with an {@code or} declared on its relation. */
    static final class Remark extends Model {
        static final ModelQuery<Remark> QUERY = ModelQuery.of(Remark.class, Remark::new);

        @Override
        protected String table() {
            return "remarks";
        }

        @Override
        protected boolean timestamps() {
            return false;
        }
    }

    /** An owner of remarks. */
    static final class Owner extends Model {
        static final ModelQuery<Owner> QUERY = ModelQuery.of(Owner.class, Owner::new);

        @Override
        protected String table() {
            return "owners";
        }

        @Override
        protected boolean timestamps() {
            return false;
        }

        @Override
        protected RelationMap<?> relations() {
            return RelationMap.of(Owner.class).add("remarks", Owner::remarks);
        }

        public MorphMany<Remark> remarks() {
            return morphMany(Remark.class, "subject").where("published", true).orWhere("pinned", true);
        }
    }

    /** A writer with plain relations, so each test adds the wheres itself. */
    static final class PlainWriter extends Model {
        static final ModelQuery<PlainWriter> QUERY = ModelQuery.of(PlainWriter.class, PlainWriter::new);

        @Override
        protected String table() {
            return "writers";
        }

        @Override
        protected boolean timestamps() {
            return false;
        }

        public HasMany<Article> plainArticles() {
            return hasMany(Article.class, "writer_id");
        }

        public HasOne<Sheet> latestSheet() {
            return hasOne(Sheet.class, "writer_id").latestOfMany().where("published", true).orWhere("pinned", true);
        }

        @Override
        protected RelationMap<?> relations() {
            return RelationMap.of(PlainWriter.class).add("latestSheet", PlainWriter::latestSheet);
        }
    }

    /** A sheet of a writer. */
    static final class Sheet extends Model {
        static final ModelQuery<Sheet> QUERY = ModelQuery.of(Sheet.class, Sheet::new);

        @Override
        protected String table() {
            return "sheets";
        }

        @Override
        protected boolean timestamps() {
            return false;
        }
    }

    /** A soft-deleting folder of a trader, read through a relation that declares an {@code or}. */
    static final class Folder extends Model {
        static final ModelQuery<Folder> QUERY = ModelQuery.of(Folder.class, Folder::new);

        @Override
        protected String table() {
            return "folders";
        }

        @Override
        protected boolean timestamps() {
            return false;
        }

        @Override
        protected boolean softDeletes() {
            return true;
        }
    }

    /** A trader whose folders are soft-deleting. */
    static final class Trader extends Model {
        static final ModelQuery<Trader> QUERY = ModelQuery.of(Trader.class, Trader::new);

        @Override
        protected String table() {
            return "traders";
        }

        @Override
        protected boolean timestamps() {
            return false;
        }

        @Override
        protected RelationMap<?> relations() {
            return RelationMap.of(Trader.class).add("folders", Trader::folders);
        }

        public HasMany<Folder> folders() {
            return hasMany(Folder.class, "trader_id").where("published", true).orWhere("pinned", true);
        }
    }

    private RelationDb db;

    @BeforeEach
    void open() throws SQLException {
        db = new RelationDb();
        RelationDeclaredOrTest.createTables(db.real);
        SQLiteSchema.of(db.real).create("remarks", t -> {
            t.id();
            t.string("subject_type");
            t.integer("subject_id");
            t.booleanColumn("published");
            t.booleanColumn("pinned");
        });
        SQLiteSchema.of(db.real).create("owners", t -> t.id());
        SQLiteSchema.of(db.real).create("sheets", t -> {
            t.id();
            t.integer("writer_id").nullable();
            t.booleanColumn("published");
            t.booleanColumn("pinned");
        });
        SQLiteSchema.of(db.real).create("traders", t -> t.id());
        SQLiteSchema.of(db.real).create("folders", t -> {
            t.id();
            t.integer("trader_id").nullable();
            t.booleanColumn("published");
            t.booleanColumn("pinned");
            t.string("deleted_at").nullable();
        });
        db.seed("writers", Map.of("id", 1, "name", "Ann"));
        db.seed("writers", Map.of("id", 2, "name", "Bob"));
        db.seed("articles", Map.of("id", 1, "writer_id", 1, "published", true, "pinned", false));
        db.seed("articles", Map.of("id", 2, "writer_id", 2, "published", false, "pinned", true));
        RelationModels.register();
        Map<String, Class<? extends Model>> aliases = new LinkedHashMap<>();
        aliases.put("owner", Owner.class);
        MorphMap.morphMap(aliases);
        assertTrue(Remark.QUERY != null && Owner.QUERY != null && Sheet.QUERY != null && Folder.QUERY != null);
    }

    @AfterEach
    void close() throws SQLException {
        db.close();
    }

    private static int occurrences(String text, String part) {
        int count = 0;
        for (int at = text.indexOf(part); at >= 0; at = text.indexOf(part, at + 1)) {
            count++;
        }
        return count;
    }

    @Test
    void orAddedThroughTheRelationAfterItWasReadGroupsAfterTheParentCondition() {
        PlainWriter ann = PlainWriter.QUERY.on(db.db).findOrFail(1);
        HasMany<Article> articles = ann.plainArticles();
        articles.getQuery().toSql();

        articles.where("published", true).orWhere("pinned", true);

        assertEquals("select * from \"articles\" where " + PARENT + " and " + GROUP,
                articles.getQuery().toSql());
    }

    @Test
    void secondOrAfterAGroupedOrNestsTheGroupAsOneOperand() {
        Writer ann = Writer.QUERY.on(db.db).findOrFail(1);
        HasMany<Article> articles = ann.articles();
        articles.getQuery().toSql();

        articles.orWhere("id", 99);

        assertEquals("select * from \"articles\" where " + PARENT + " and (" + GROUP + " or \"id\" = ?)",
                articles.getQuery().toSql());
    }

    @Test
    void derivedOneKeepsTheParentOutsideTheOrOfALaterWhere() {
        Writer ann = Writer.QUERY.on(db.db).findOrFail(1);
        HasMany<Article> articles = ann.articles();
        articles.getQuery().toSql();
        HasOne<Article> one = articles.one();

        one.orWhere("id", 2);

        String sql = one.getQuery().toSql();
        assertEquals(1, occurrences(sql, "\"articles\".\"writer_id\" = ?"), sql);
        assertTrue(sql.contains(" and (" + GROUP + " or \"id\" = ?)"), sql);
        assertEquals(Collections.singletonList(1), one.getQuery().get().modelKeys());
    }

    @Test
    void orAddedAfterAnAndOnlyReadStaysFlat() {
        PlainWriter ann = PlainWriter.QUERY.on(db.db).findOrFail(1);
        HasMany<Article> articles = ann.plainArticles();
        articles.getQuery().toSql();

        articles.where("published", true).where("pinned", true);

        assertEquals("select * from \"articles\" where " + PARENT + " and \"published\" = ? and \"pinned\" = ?",
                articles.getQuery().toSql());
    }

    @Test
    void lazyMorphManyGroupsTheDeclaredOrAfterTheTypeAndKeyConditions() {
        db.seed("owners", Map.of("id", 1));
        Owner owner = Owner.QUERY.on(db.db).findOrFail(1);

        String sql = owner.remarks().getQuery().toSql();

        assertEquals(1, occurrences(sql, GROUP), sql);
        assertTrue(sql.indexOf("\"remarks\".\"subject_type\" = ?") < sql.indexOf(GROUP), sql);
        assertTrue(sql.indexOf("\"remarks\".\"subject_id\" = ?") < sql.indexOf(GROUP), sql);
    }

    @Test
    void hasOnMorphManyKeepsTheDeclaredOrAfterTheTypeCondition() {
        EloquentBuilder<Owner> query = Owner.QUERY.on(db.db).query().has("remarks");

        String sql = query.toSql();

        assertEquals(1, occurrences(sql, GROUP), sql);
        assertTrue(sql.indexOf("\"remarks\".\"subject_type\" = ?") < sql.indexOf(GROUP), sql);
        assertTrue(sql.endsWith(GROUP + ")"), sql);
    }

    @Test
    void oneOfManyLazyReadHoldsTheDeclaredGroupOnce() {
        db.seed("sheets", Map.of("id", 1, "writer_id", 1, "published", true, "pinned", false));
        PlainWriter ann = PlainWriter.QUERY.on(db.db).findOrFail(1);

        String sql = ann.latestSheet().getQuery().toSql();

        assertEquals(1, occurrences(sql, GROUP), sql);
    }

    @Test
    void oneOfManyExistenceHoldsTheDeclaredGroupOnce() {
        String sql = PlainWriter.QUERY.on(db.db).query().has("latestSheet").toSql();

        assertEquals(1, occurrences(sql, GROUP), sql);
    }

    @Test
    void softDeleteConditionStaysOutsideTheRelationGroup() {
        db.seed("traders", Map.of("id", 1));
        Trader trader = Trader.QUERY.on(db.db).findOrFail(1);

        String sql = trader.folders().getQuery().toSql();

        assertEquals(1, occurrences(sql, GROUP), sql);
        int scope = sql.indexOf("\"folders\".\"deleted_at\" is null");
        assertTrue(scope >= 0, sql);
        assertTrue(scope > sql.indexOf(GROUP) + GROUP.length() || scope < sql.indexOf(GROUP), sql);
        assertTrue(sql.indexOf("\"deleted_at\" is null or") < 0 && sql.indexOf("or \"folders\".\"deleted_at\"") < 0, sql);
    }

    @Test
    void belongsToManyCountSubqueryHoldsTheRelatedGroupOnce() throws SQLException {
        try (BtmDb btm = BtmDb.open()) {
            String sql = Member.QUERY.on(btm.db).query().withCount("roles").toSql();

            assertEquals(1, occurrences(sql, GROUP), sql);
            assertTrue(sql.contains(" and " + GROUP), sql);
        }
    }
}
