package org.aristonis.diwan.database.eloquent;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import org.aristonis.diwan.database.eloquent.CompositeRelationModels.PriceNote;
import org.aristonis.diwan.database.eloquent.CompositeRelationModels.ProductLevel;
import org.aristonis.diwan.database.eloquent.CompositeRelationModels.TreeNode;
import org.junit.jupiter.api.Test;

/** Existence and aggregate queries over list-keyed relations against a real database. */
abstract class CompositeKeyRelationQueryContract extends CompositeRelationContract {

    private static final String INSERT_LEVEL = "insert into product_levels (product_id, level_id) values (?, ?)";
    private static final String INSERT_NOTE =
            "insert into price_notes (product_id, level_id, note) values (?, ?, ?)";
    private static final String INSERT_NODE =
            "insert into tree_nodes (tree_id, node_id, parent_id, label) values (?, ?, ?, ?)";

    private void seedLevels() {
        insert(INSERT_LEVEL, 1, 1);
        insert(INSERT_LEVEL, 1, 2);
        insert(INSERT_LEVEL, 2, 1);
        insert(INSERT_NOTE, 1, 1, "a");
        insert(INSERT_NOTE, 1, 1, "b");
        insert(INSERT_NOTE, 1, 2, "c");
    }

    private void seedOrphanNote() {
        insert(INSERT_NOTE, 2, 2, "orphan");
    }

    private void seedTrees() {
        insert(INSERT_NODE, 1, 1, null, "root1");
        insert(INSERT_NODE, 1, 2, 1, "child");
        insert(INSERT_NODE, 1, 3, 1, "child");
        insert(INSERT_NODE, 2, 1, null, "root2");
        insert(INSERT_NODE, 2, 2, 1, "child");
    }

    private static List<String> levelKeys(List<ProductLevel> levels) {
        List<String> keys = new ArrayList<>();
        for (ProductLevel level : levels) {
            keys.add(number(level, "product_id") + "," + number(level, "level_id"));
        }
        return keys;
    }

    private static List<String> nodeKeys(List<TreeNode> nodes) {
        List<String> keys = new ArrayList<>();
        for (TreeNode node : nodes) {
            keys.add(number(node, "tree_id") + "," + number(node, "node_id"));
        }
        return keys;
    }

    private static long number(Model model, String attribute) {
        return ((Number) model.getAttribute(attribute)).longValue();
    }

    private EloquentBuilder<ProductLevel> levels() {
        return on(ProductLevel.QUERY).query().orderBy("product_id").orderBy("level_id");
    }

    private EloquentBuilder<TreeNode> nodes() {
        return on(TreeNode.QUERY).query().orderBy("tree_id").orderBy("node_id");
    }

    @Test
    void whereHasFindsParentsWithChildren() {
        seedLevels();

        List<ProductLevel> all = levels().has("notes").get();
        List<ProductLevel> constrained = levels().whereHas("notes", q -> q.where("note", "c")).get();

        assertEquals(Arrays.asList("1,1", "1,2"), levelKeys(all));
        assertEquals(Arrays.asList("1,2"), levelKeys(constrained));
    }

    @Test
    void hasWithCountOperator() {
        seedLevels();

        List<ProductLevel> found = levels().has("notes", ">=", 2).get();

        assertEquals(Arrays.asList("1,1"), levelKeys(found));
    }

    @Test
    void doesntHaveFindsChildlessParents() {
        seedLevels();

        List<ProductLevel> found = levels().doesntHave("notes").get();

        assertEquals(Arrays.asList("2,1"), levelKeys(found));
    }

    @Test
    void belongsToExistence() {
        seedLevels();
        seedOrphanNote();

        List<PriceNote> withParent = on(PriceNote.QUERY).query().has("price").orderBy("id").get();
        List<PriceNote> orphans = on(PriceNote.QUERY).query().doesntHave("price").get();

        assertEquals(3, withParent.size());
        assertEquals(1, orphans.size());
        assertEquals("orphan", orphans.get(0).getAttribute("note"));
    }

    @Test
    void withCountPerParent() {
        seedLevels();

        List<ProductLevel> found = levels().withCount("notes").get();

        assertEquals(3, found.size());
        assertEquals(2L, number(found.get(0), "notes_count"));
        assertEquals(1L, number(found.get(1), "notes_count"));
        assertEquals(0L, number(found.get(2), "notes_count"));
    }

    @Test
    void withSumAndWithExists() {
        seedLevels();

        List<ProductLevel> found = levels().withSum("notes", "level_id").withExists("notes").get();

        assertEquals(3, found.size());
        assertEquals(2L, number(found.get(0), "notes_sum_level_id"));
        assertEquals(2L, number(found.get(1), "notes_sum_level_id"));
        assertNull(found.get(2).getAttribute("notes_sum_level_id"));
        assertEquals(Boolean.TRUE, found.get(0).getAttribute("notes_exists"));
        assertEquals(Boolean.TRUE, found.get(1).getAttribute("notes_exists"));
        assertEquals(Boolean.FALSE, found.get(2).getAttribute("notes_exists"));
    }

    @Test
    void selfRelationExistence() {
        seedTrees();

        List<TreeNode> parents = nodes().has("children").get();
        List<TreeNode> counted = nodes().withCount("children").get();
        List<TreeNode> children = nodes().has("parent").get();

        assertEquals(Arrays.asList("1,1", "2,1"), nodeKeys(parents));
        assertEquals(5, counted.size());
        assertEquals(2L, number(counted.get(0), "children_count"));
        assertEquals(0L, number(counted.get(1), "children_count"));
        assertEquals(0L, number(counted.get(2), "children_count"));
        assertEquals(1L, number(counted.get(3), "children_count"));
        assertEquals(0L, number(counted.get(4), "children_count"));
        assertEquals(Arrays.asList("1,2", "1,3", "2,2"), nodeKeys(children));
    }

    @Test
    void nestedWhereHas() {
        seedLevels();

        List<ProductLevel> found = levels().has("notes.price").get();

        assertEquals(Arrays.asList("1,1", "1,2"), levelKeys(found));
    }
}
