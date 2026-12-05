package org.aristonis.diwan.database.query;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;

/**
 * Pages by several key columns together: each page reads the rows after (or before) the last key
 * of the previous one, comparing the columns as one ordered tuple. It is the multi-column twin of
 * {@link ChunkSupport.IdPager}. The query's own offset applies to the first page only.
 *
 * <p>Not safe to share across threads; one pager serves one iteration.
 */
final class KeysetPager implements ChunkSupport.Pager {

    private static final String ASC = "asc";
    private static final String DESC = "desc";

    private final Builder base;
    private final int count;
    private final List<String> columns;
    private final boolean isDescending;
    private final String operation;
    private final boolean hasSkip;
    private Integer remaining;
    private List<Map<String, Object>> previous;
    private int page = 1;
    private boolean isDone;

    /**
     * Creates a pager over a snapshot of the builder.
     *
     * @param base the snapshot every page is cloned from; never changed
     * @param count the page size, at least 1
     * @param columns the key columns in comparison order, at least one
     * @param isDescending whether pages walk the keys downwards
     * @param operation the name of the entry point, used in the failure message
     */
    KeysetPager(Builder base, int count, List<String> columns, boolean isDescending, String operation) {
        this.base = base;
        this.count = count;
        this.columns = Collections.unmodifiableList(new ArrayList<>(columns));
        this.isDescending = isDescending;
        this.operation = operation;
        Integer offset = ChunkSupport.currentOffset(base);
        this.hasSkip = offset != null && offset > 0;
        this.remaining = ChunkSupport.currentLimit(base);
    }

    /**
     * Fetches the next page.
     *
     * @return the rows of the page, an empty list when there are no more
     * @throws IllegalStateException when the last row of the previous page has no value for a key column
     */
    @Override
    public List<Map<String, Object>> next() {
        int limit = remaining == null ? count : Math.min(count, remaining);
        if (isDone || limit == 0) {
            return Collections.emptyList();
        }
        if (previous != null) {
            requireLast(previous);
        }
        Builder copy = base.clone();
        if (hasSkip && page > 1) {
            copy.offset(0);
        }
        String direction = isDescending ? DESC : ASC;
        for (String column : columns) {
            copy.withoutColumnOrder(column);
        }
        restrictPage(copy, direction);
        for (String column : columns) {
            copy.orderBy(column, direction);
        }
        List<Map<String, Object>> rows = copy.limit(limit).get();
        if (remaining != null) {
            remaining = Math.max(remaining - rows.size(), 0);
        }
        isDone = rows.size() < count;
        previous = isDone ? null : rows;
        page++;
        return rows;
    }

    /**
     * Checks that the last row of a page holds a value for every key column.
     *
     * @param rows the rows of a page, at least one
     * @throws IllegalStateException when a key column is absent or {@code null} in the last row; the
     *     message names the table when the query has one, and the first such column, never a value
     */
    void requireLast(List<Map<String, Object>> rows) {
        Map<String, Object> last = rows.get(rows.size() - 1);
        for (String column : columns) {
            if (PaginationOrders.valueOf(last, column) == null) {
                throw new IllegalStateException(failureMessage(column));
            }
        }
    }

    private void restrictPage(Builder copy, String direction) {
        if (previous == null) {
            for (String column : columns) {
                copy.whereNotNull(column);
            }
            return;
        }
        Map<String, Object> last = previous.get(previous.size() - 1);
        // A plain bound on the first column lets the database seek in the key index; the "or" chain
        // alone makes it read the index from the start on every page. It matches no extra row.
        String first = columns.get(0);
        copy.where(first, DESC.equals(direction) ? "<=" : ">=", PaginationOrders.valueOf(last, first));
        List<Order.Column> orders = new ArrayList<>(columns.size());
        for (String column : columns) {
            orders.add(new Order.Column(column, direction));
        }
        PaginationOrders.whereAfter(copy, orders, column -> PaginationOrders.valueOf(last, column));
    }

    private String failureMessage(String column) {
        String table = base.getFrom();
        String subject = table == null ? "" : " on [" + table + "]";
        return "The " + operation + " operation" + subject + " was aborted because the [" + column
                + "] column is not present in the query result.";
    }
}
