package org.aristonis.diwan.database.eloquent;

import java.sql.SQLException;
import org.aristonis.diwan.database.Connection;
import org.aristonis.diwan.database.query.QueryFactory;

/** The composite-key write contract on an in-memory SQLite database. */
class SQLiteCompositeKeyPersistenceTest extends CompositeKeyPersistenceContract {

    private SqliteModelDb database;

    @Override
    Connection openConnection() throws SQLException {
        database = SqliteModelDb.open();
        return database.connection;
    }

    @Override
    QueryFactory factoryOf(Connection opened) {
        return database.db;
    }

    @Override
    void closeConnection() throws SQLException {
        database.close();
    }
}
