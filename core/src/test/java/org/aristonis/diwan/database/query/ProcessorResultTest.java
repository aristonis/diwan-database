package org.aristonis.diwan.database.query;

import static org.aristonis.diwan.database.query.RecordingConnection.row;
import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.aristonis.diwan.database.Rows;
import org.junit.jupiter.api.Test;

/** What get() hands back after the processor has run: the processor's own lists do not leak into the rows. */
class ProcessorResultTest {

    private static final String SELECT = "select * from \"t\"";

    private final RecordingConnection db = new RecordingConnection();

    @Test
    void changingTheProcessorsListAndMapsAfterGetDoesNotChangeTheRows() {
        db.returns(SELECT, List.of(row("a", 1)));
        List<Map<String, Object>> produced = new ArrayList<>();
        Map<String, Object> mutable = row("a", 1, "b", "x");
        produced.add(mutable);
        Processor processor = new Processor() {
            @Override
            public List<Map<String, Object>> processSelect(Builder query, List<Map<String, Object>> results) {
                return produced;
            }
        };

        Rows rows = QueryFactory.of(db.connection, new TestQueries.TestGrammar(""), processor).table("t").get();
        mutable.put("a", 99);
        mutable.remove("b");
        produced.clear();

        assertEquals(1, rows.size());
        assertEquals(1, rows.get(0).get("a"));
        assertEquals("x", rows.get(0).get("b"));
    }

    @Test
    void theDefaultProcessorReturnsTheRowsTheConnectionGave() {
        db.returns(SELECT, List.of(row("a", 1, "b", "x"), row("a", 2, "b", "y"), row("a", 3, "b", "z")));

        Rows rows = db.db().table("t").get();

        assertEquals(List.of(row("a", 1, "b", "x"), row("a", 2, "b", "y"), row("a", 3, "b", "z")), rows.toMaps());
    }
}
