package org.aristonis.diwan.database.eloquent;

import java.sql.SQLException;
import org.aristonis.diwan.database.Connection;
import org.aristonis.diwan.database.query.QueryFactory;
import org.aristonis.diwan.database.schema.Schema;
import org.aristonis.diwan.database.sqlite.SQLiteQuery;
import org.aristonis.diwan.database.sqlite.SQLiteSchema;

/** Composite-key relation existence and aggregate queries on SQLite. */
class SQLiteCompositeKeyRelationQueryTest extends CompositeKeyRelationQueryContract {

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
    void closeDatabase() throws SQLException {
        database.close();
    }
}
