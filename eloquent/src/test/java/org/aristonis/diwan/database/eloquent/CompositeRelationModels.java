package org.aristonis.diwan.database.eloquent;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Set;
import org.aristonis.diwan.database.eloquent.relations.BelongsTo;
import org.aristonis.diwan.database.eloquent.relations.HasMany;
import org.aristonis.diwan.database.eloquent.relations.HasOne;
import org.aristonis.diwan.database.eloquent.relations.RelationMap;
import org.aristonis.diwan.database.schema.Schema;

/** Test models and tables shared by the composite-key relation contract tests. */
final class CompositeRelationModels {

    private static final List<String> PRODUCT_LEVEL = Arrays.asList("product_id", "level_id");

    private CompositeRelationModels() {
    }

    /** A model keyed by product and level, with timestamps and list-keyed note relations. */
    static final class ProductLevel extends Model {
        static final ModelQuery<ProductLevel> QUERY = ModelQuery.of(ProductLevel.class, ProductLevel::new);

        @Override
        protected String table() {
            return "product_levels";
        }

        @Override
        protected List<String> compositeKey() {
            return PRODUCT_LEVEL;
        }

        @Override
        protected RelationMap<?> relations() {
            return RelationMap.of(ProductLevel.class).add("notes", ProductLevel::notes)
                    .add("firstNote", ProductLevel::firstNote).add("defaultNote", ProductLevel::defaultNote);
        }

        /** The notes of this product and level. */
        public HasMany<PriceNote> notes() {
            return hasMany(PriceNote.class, PRODUCT_LEVEL, PRODUCT_LEVEL);
        }

        /** The first note of this product and level. */
        public HasOne<PriceNote> firstNote() {
            return hasOne(PriceNote.class, PRODUCT_LEVEL, PRODUCT_LEVEL);
        }

        /** Like {@link #firstNote()} but answers a blank note when none exists. */
        public HasOne<PriceNote> defaultNote() {
            return hasOne(PriceNote.class, PRODUCT_LEVEL, PRODUCT_LEVEL).withDefault();
        }
    }

    /** A note with an auto-increment key and a nullable two-column reference to a product level. */
    static final class PriceNote extends Model {
        static final ModelQuery<PriceNote> QUERY = ModelQuery.of(PriceNote.class, PriceNote::new);

        @Override
        protected String table() {
            return "price_notes";
        }

        @Override
        protected RelationMap<?> relations() {
            return RelationMap.of(PriceNote.class).add("price", PriceNote::price);
        }

        /** The product level this note belongs to. */
        public BelongsTo<ProductLevel> price() {
            return belongsTo(ProductLevel.class, PRODUCT_LEVEL, PRODUCT_LEVEL);
        }
    }

    /** A {@link PriceNote} that touches its {@code price} owner on save and delete. */
    static final class TouchingNote extends Model {
        static final ModelQuery<TouchingNote> QUERY = ModelQuery.of(TouchingNote.class, TouchingNote::new);

        @Override
        protected String table() {
            return "price_notes";
        }

        @Override
        protected RelationMap<?> relations() {
            return RelationMap.of(TouchingNote.class).add("price", TouchingNote::price);
        }

        @Override
        protected Set<String> touches() {
            return Collections.singleton("price");
        }

        /** The product level this note belongs to. */
        public BelongsTo<ProductLevel> price() {
            return belongsTo(ProductLevel.class, PRODUCT_LEVEL, PRODUCT_LEVEL);
        }
    }

    /** A composite-key tree node whose parent and children share the tree id. */
    static final class TreeNode extends Model {
        static final ModelQuery<TreeNode> QUERY = ModelQuery.of(TreeNode.class, TreeNode::new);
        private static final List<String> PARENT = Arrays.asList("tree_id", "parent_id");
        private static final List<String> NODE = Arrays.asList("tree_id", "node_id");

        @Override
        protected String table() {
            return "tree_nodes";
        }

        @Override
        protected List<String> compositeKey() {
            return NODE;
        }

        @Override
        protected boolean timestamps() {
            return false;
        }

        @Override
        protected RelationMap<?> relations() {
            return RelationMap.of(TreeNode.class).add("parent", TreeNode::parent)
                    .add("children", TreeNode::children);
        }

        /** The parent node in the same tree. */
        public BelongsTo<TreeNode> parent() {
            return belongsTo(TreeNode.class, PARENT, NODE);
        }

        /** The child nodes in the same tree. */
        public HasMany<TreeNode> children() {
            return hasMany(TreeNode.class, PARENT, NODE);
        }
    }

    /** A port with a single key and a unique country and code pair. */
    static final class Port extends Model {
        static final ModelQuery<Port> QUERY = ModelQuery.of(Port.class, Port::new);
        private static final List<String> FOREIGN = Arrays.asList("port_country", "port_code");
        private static final List<String> LOCAL = Arrays.asList("country", "code");

        @Override
        protected String table() {
            return "ports";
        }

        @Override
        protected boolean timestamps() {
            return false;
        }

        @Override
        protected RelationMap<?> relations() {
            return RelationMap.of(Port.class).add("shipments", Port::shipments);
        }

        /** The shipments that name this port by country and code. */
        public HasMany<Shipment> shipments() {
            return hasMany(Shipment.class, FOREIGN, LOCAL);
        }
    }

    /** A shipment with a nullable two-column reference to a port's unique pair. */
    static final class Shipment extends Model {
        static final ModelQuery<Shipment> QUERY = ModelQuery.of(Shipment.class, Shipment::new);

        @Override
        protected String table() {
            return "shipments";
        }

        @Override
        protected boolean timestamps() {
            return false;
        }

        @Override
        protected RelationMap<?> relations() {
            return RelationMap.of(Shipment.class).add("port", Shipment::port);
        }

        /** The port this shipment goes to. */
        public BelongsTo<Port> port() {
            return belongsTo(Port.class, Arrays.asList("port_country", "port_code"),
                    Arrays.asList("country", "code"));
        }
    }

    /** Creates the five tables the models above use. */
    static void createSchema(Schema schema) {
        schema.create("product_levels", t -> {
            t.integer("product_id");
            t.integer("level_id");
            t.timestamps();
            t.primary("product_id", "level_id");
        });
        schema.create("price_notes", t -> {
            t.id();
            t.integer("product_id").nullable();
            t.integer("level_id").nullable();
            t.string("note");
            t.timestamps();
        });
        schema.create("tree_nodes", t -> {
            t.integer("tree_id");
            t.integer("node_id");
            t.integer("parent_id").nullable();
            t.string("label");
            t.primary("tree_id", "node_id");
        });
        schema.create("ports", t -> {
            t.id();
            t.string("country");
            t.string("code");
            t.string("name");
            t.unique("country", "code");
        });
        schema.create("shipments", t -> {
            t.id();
            t.string("port_country").nullable();
            t.string("port_code").nullable();
        });
    }
}
