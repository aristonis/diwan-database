package org.aristonis.diwan.database.query;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import org.aristonis.diwan.database.Row;
import org.aristonis.diwan.database.Rows;
import org.aristonis.diwan.database.internal.ResultRows;

/**
 * The keyset logic of cursor pagination, ported from Laravel's {@code paginateUsingCursor}: the
 * order columns a cursor keys on, the nested condition that starts a page after (or before) a
 * cursor, and the cursors of the pages around a page.
 */
final class PaginationOrders {

    private static final String ASC = "asc";
    private static final String DESC = "desc";

    private PaginationOrders() {
    }

    /**
     * Checks the query is ordered, flips every order when reading backwards, and returns the
     * column orders the cursor keys on; raw and subquery orders are left out, as in Laravel.
     */
    static List<Order.Column> prepare(Builder query, boolean isReversed) {
        ChunkSupport.enforceOrderBy(query);
        if (isReversed) {
            query.orders = flipped(query.orders);
            query.unionOrders = flipped(query.unionOrders);
        }
        List<Order.Column> columns = new ArrayList<>();
        for (Order order : query.unionOrders.isEmpty() ? query.orders : query.unionOrders) {
            if (order instanceof Order.Column) {
                columns.add((Order.Column) order);
            }
        }
        if (columns.isEmpty()) {
            throw new IllegalStateException("Cursor pagination needs at least one order by a column");
        }
        return Collections.unmodifiableList(columns);
    }

    /** Refuses a cursor whose parameters are not exactly the order columns. */
    static void requireMatching(Cursor cursor, List<Order.Column> orders) {
        Set<String> names = new HashSet<>();
        for (Order.Column order : orders) {
            names.add(order.column());
        }
        if (!names.equals(cursor.parameters().keySet())) {
            throw new IllegalArgumentException("The cursor does not match the query's order columns " + names);
        }
    }

    /**
     * Adds {@code c1 >= ? and (c1 > ? or (c1 = ? and (c2 > ? or ...)))} to the query and to each
     * union part, with {@code <=} and {@code <} for a descending column, and collects the union
     * bindings again. The leading plain bound on the first column is left out when the query has a
     * single order column or the cursor holds {@code null} for the first one, and then only the
     * keyset condition is added.
     *
     * @param query  the query that gets the conditions, and whose union parts get them too
     * @param orders the order columns the cursor keys on, already flipped for a previous-page cursor
     * @param cursor the cursor that gives the value of each order column
     */
    static void addConditions(Builder query, List<Order.Column> orders, Cursor cursor) {
        whereFirstBound(query, query, orders, cursor::parameter);
        whereAfter(query, orders, cursor::parameter);
        if (query.unions.isEmpty()) {
            return;
        }
        List<Union> parts = new ArrayList<>();
        List<Object> unionBindings = new ArrayList<>();
        for (Union union : query.unions) {
            Builder part = union.builder().clone();
            whereFirstBound(part, part, orders, cursor::parameter);
            part.where(group -> keyset(group, part, orders, cursor::parameter, 0, query));
            parts.add(new Union(part, union.isAll()));
            unionBindings.addAll(part.getBindings());
        }
        query.unions = parts;
        query.setBindings(unionBindings, BindingType.UNION);
    }

    /**
     * Adds a plain bound on the first order column, {@code >=} for ascending and {@code <=} for
     * descending, when there are two or more order columns and the first value is not {@code null}.
     * The keyset chain is one {@code or}, which a database cannot use as an index range; this bound
     * can, so deep pages seek instead of scanning from the start. Every row the chain admits
     * already has a first column at or past the bound, so no extra row matches.
     *
     * @param target the query that gets the bound
     * @param source the query the column name resolves against, as the first keyset level does
     * @param orders the order columns the cursor keys on, in order
     * @param values the value of each order column, by column name
     */
    private static void whereFirstBound(Builder target, Builder source, List<Order.Column> orders,
            Function<String, Object> values) {
        if (orders.size() < 2) {
            return;
        }
        Order.Column order = orders.get(0);
        Object value = values.apply(order.column());
        if (value == null) {
            return;
        }
        String original = originalColumn(source, order.column());
        boolean isAlias = !original.equals(order.column());
        compare(target, original, isAlias, ASC.equals(order.direction()) ? ">=" : "<=", value);
    }

    /**
     * Adds the keyset condition that starts a page after the given values, over the given orders.
     *
     * @param query  the query that gets the condition
     * @param orders the order columns the condition keys on, in order
     * @param values the value of each order column, by column name
     */
    static void whereAfter(Builder query, List<Order.Column> orders, Function<String, Object> values) {
        query.where(group -> keyset(group, query, orders, values, 0, query));
    }

    /**
     * Writes one level of the keyset condition into the group and recurses for the next column.
     * Laravel resolves the first column of a union part against the part, deeper ones against the
     * outer query; outer is that query.
     *
     * @param group  the group that receives the comparisons
     * @param source the query the column names resolve against
     * @param orders the order columns the condition keys on, in order
     * @param values the value of each order column, by column name
     * @param index  the position of the column this level compares
     * @param outer  the query deeper levels resolve against
     */
    static void keyset(Builder group, Builder source, List<Order.Column> orders, Function<String, Object> values,
            int index, Builder outer) {
        Order.Column order = orders.get(index);
        String column = order.column();
        String original = originalColumn(source, column);
        boolean isAlias = !original.equals(column);
        Object value = values.apply(column);
        compare(group, original, isAlias, ASC.equals(order.direction()) ? ">" : "<", value);
        if (index < orders.size() - 1) {
            group.orWhere(next -> {
                compare(next, original, isAlias, "=", value);
                next.where(deeper -> keyset(deeper, outer, orders, values, index + 1, outer));
            });
        }
    }

    private static void compare(Builder query, String original, boolean isAlias, String operator, Object value) {
        // Only a select alias for an expression such as "count(x)" is written as given, as Laravel
        // does; the select list comes from the developer. An alias for a plain column and every
        // other order column are names and are quoted, so they cannot carry SQL.
        if (isAlias && (original.indexOf('(') >= 0 || original.indexOf(')') >= 0)) {
            query.whereRaw(original + " " + operator + " ?", Collections.singletonList(value));
        } else {
            query.where(original, operator, value);
        }
    }

    /**
     * Returns what a cursor parameter names in the select list: for {@code "users.id as uid"} and
     * {@code uid}, {@code users.id}. Laravel's {@code getOriginalColumnNameForCursorPagination},
     * splitting at the last {@code " as "}; expression columns are skipped.
     */
    static String originalColumn(BuilderState query, String parameter) {
        for (Object column : query.columns) {
            if (!(column instanceof String)) {
                continue;
            }
            String text = (String) column;
            int position = text.toLowerCase(Locale.ROOT).lastIndexOf(" as ");
            if (position < 0) {
                continue;
            }
            String alias = text.substring(position + 4);
            if (parameter.equals(alias) || query.grammar.wrap(parameter).equals(alias)) {
                return text.substring(0, position);
            }
        }
        return parameter;
    }

    /** Builds the page as Laravel's cursor paginator does from {@code perPage + 1} rows. */
    static CursorPage page(Rows rows, int perPage, Cursor cursor, List<Order.Column> orders) {
        boolean hasMore = rows.size() > perPage;
        List<Row> items = new ArrayList<>(rows.subList(0, Math.min(perPage, rows.size())));
        boolean isBackwards = cursor != null && cursor.pointsToPreviousItems();
        if (isBackwards) {
            Collections.reverse(items);
        }
        Cursor next = null;
        Cursor previous = null;
        boolean isLastForward = cursor == null || cursor.pointsToNextItems();
        if (!items.isEmpty() && !(isLastForward && !hasMore)) {
            next = new Cursor(parametersOf(items.get(items.size() - 1), orders), true);
        }
        if (!items.isEmpty() && cursor != null && !(isBackwards && !hasMore)) {
            previous = new Cursor(parametersOf(items.get(0), orders), false);
        }
        return new CursorPage(ResultRows.wrapRows(items), perPage, next, previous);
    }

    /**
     * Returns the value a row holds under a column name, falling back to the part after its last dot.
     *
     * @param row the row to read, never {@code null}
     * @param column the column name, qualified or plain, never {@code null}
     * @return the value under the full name, else under the part after the last dot, may be {@code null}
     */
    static Object valueOf(Map<String, Object> row, String column) {
        // Laravel reads $item[$name] ?? $item[Str::afterLast($name, '.')].
        Object value = row.get(column);
        if (value == null) {
            value = row.get(column.substring(column.lastIndexOf('.') + 1));
        }
        return value;
    }

    private static Map<String, Object> parametersOf(Row row, List<Order.Column> orders) {
        Map<String, Object> parameters = new LinkedHashMap<>();
        for (Order.Column order : orders) {
            parameters.put(order.column(), valueOf(row.toMap(), order.column()));
        }
        return parameters;
    }

    private static List<Order> flipped(List<Order> orders) {
        List<Order> result = new ArrayList<>(orders.size());
        for (Order order : orders) {
            if (order instanceof Order.Column) {
                Order.Column column = (Order.Column) order;
                result.add(new Order.Column(column.column(), flip(column.direction())));
            } else if (order instanceof Order.Sub) {
                Order.Sub sub = (Order.Sub) order;
                result.add(new Order.Sub(sub.sql(), flip(sub.direction())));
            } else {
                result.add(order);
            }
        }
        return result;
    }

    private static String flip(String direction) {
        return ASC.equals(direction) ? DESC : ASC;
    }
}
