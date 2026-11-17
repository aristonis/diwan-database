package org.aristonis.diwan.database.eloquent;

import java.sql.SQLException;
import org.aristonis.diwan.database.Connection;
import org.aristonis.diwan.database.query.QueryFactory;
import org.aristonis.diwan.database.schema.Schema;
import org.aristonis.diwan.database.sqlite.SQLiteQuery;
import org.aristonis.diwan.database.sqlite.SQLiteSchema;

/** Composite-key collections on SQLite, which splits 1,000 two-column keys into three queries. */
class SQLiteCompositeKeyCollectionTest extends CompositeKeyCollectionContract {

    private static final int FRESH_SELECTS = 3;

    private SqliteModelDb database;

    @Override
    Connection openConnection() {
        try {
            database = SqliteModelDb.open();
        } catch (SQLException e) {
            throw new IllegalStateException("Cannot open the SQLite database", e);
        }
        return database.connection;
    }

    @Override
    QueryFactory factoryFor(Connection connection) {
        return SQLiteQuery.of(connection);
    }

    @Override
    Schema schemaFor(Connection connection) {
        return SQLiteSchema.of(connection);
    }

    @Override
    int expectedFreshSelects() {
        return FRESH_SELECTS;
    }

    @Override
    void closeDatabase() throws SQLException {
        database.close();
    }
}
