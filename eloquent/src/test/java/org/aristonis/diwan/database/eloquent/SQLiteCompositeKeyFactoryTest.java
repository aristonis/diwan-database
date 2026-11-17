package org.aristonis.diwan.database.eloquent;

import java.sql.SQLException;
import org.aristonis.diwan.database.Connection;
import org.aristonis.diwan.database.query.QueryFactory;
import org.aristonis.diwan.database.schema.Schema;
import org.aristonis.diwan.database.sqlite.SQLiteSchema;

/** The composite-key factory contract on an in-memory SQLite database. */
class SQLiteCompositeKeyFactoryTest extends CompositeKeyFactoryContract {

    private SqliteModelDb database;

    @Override
    QueryFactory open() throws SQLException {
        database = SqliteModelDb.open();
        return database.db;
    }

    @Override
    Schema schema(Connection connection) {
        return SQLiteSchema.of(connection);
    }

    @Override
    void close() throws SQLException {
        database.close();
    }
}
