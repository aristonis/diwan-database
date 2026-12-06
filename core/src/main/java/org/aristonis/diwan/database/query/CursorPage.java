package org.aristonis.diwan.database.query;

import java.util.Optional;
import org.aristonis.diwan.database.Rows;

/**
 * One page of rows read by key position, with the cursors that lead to the pages around it, as
 * {@link Builder#cursorPaginate(int, Cursor)} returns it; Laravel's {@code CursorPaginator} without
 * the URL and HTML parts.
 *
 * <p>Immutable and safe to share between threads; the rows are read-only.
 */
public final class CursorPage {

    private final Rows items;
    private final int perPage;
    private final Cursor nextCursor;
    private final Cursor previousCursor;

    CursorPage(Rows items, int perPage, Cursor nextCursor, Cursor previousCursor) {
        this.items = items;
        this.perPage = perPage;
        this.nextCursor = nextCursor;
        this.previousCursor = previousCursor;
    }

    /**
     * Returns the rows of this page, in the query's order also when it was read backwards.
     *
     * @return at most {@link #perPage()} rows, read-only, never {@code null}
     */
    public Rows items() {
        return items;
    }

    /**
     * Returns the number of rows a page holds.
     *
     * @return the page size, at least 1
     */
    public int perPage() {
        return perPage;
    }

    /**
     * Returns the cursor of the page after this one.
     *
     * @return the cursor, empty on the last page
     */
    public Optional<Cursor> nextCursor() {
        return Optional.ofNullable(nextCursor);
    }

    /**
     * Returns the cursor of the page before this one.
     *
     * @return the cursor, empty on the first page
     */
    public Optional<Cursor> previousCursor() {
        return Optional.ofNullable(previousCursor);
    }

    @Override
    public String toString() {
        return "CursorPage[" + items.size() + " rows, next: " + (nextCursor != null) + ", previous: "
                + (previousCursor != null) + "]";
    }
}
