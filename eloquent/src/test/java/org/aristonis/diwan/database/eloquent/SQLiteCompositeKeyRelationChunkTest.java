package org.aristonis.diwan.database.eloquent;

import java.sql.SQLException;
import org.aristonis.diwan.database.Connection;
import org.aristonis.diwan.database.query.QueryFactory;
import org.aristonis.diwan.database.schema.Schema;
import org.aristonis.diwan.database.sqlite.SQLiteQuery;
import org.aristonis.diwan.database.sqlite.SQLiteSchema;

/** Composite-key relation chunks on SQLite, where 452 parents with two key columns need two chunks. */
class SQLiteCompositeKeyRelationChunkTest extends CompositeKeyRelationChunkContract {

    private static final int EAGER_SELECTS = 2;
    private static final int CONSTRAINED_SELECTS = 1;
    private static final int CONSTRAINED_SPLIT_SELECTS = 2;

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
    int expectedEagerSelects() {
        return EAGER_SELECTS;
    }

    @Override
    int expectedConstrainedSelects() {
        return CONSTRAINED_SELECTS;
    }

    @Override
    int expectedConstrainedSplitSelects() {
        return CONSTRAINED_SPLIT_SELECTS;
    }

    @Override
    void closeDatabase() throws SQLException {
        database.close();
    }
}
