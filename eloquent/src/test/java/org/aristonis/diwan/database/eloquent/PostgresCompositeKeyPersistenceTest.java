package org.aristonis.diwan.database.eloquent;

import org.aristonis.diwan.database.Connection;
import org.aristonis.diwan.database.pgsql.PostgresQuery;
import org.aristonis.diwan.database.pgsql.fixtures.PostgresServer;
import org.aristonis.diwan.database.query.QueryFactory;

/** The composite-key write contract on a throwaway PostgreSQL; skipped when no server is available. */
class PostgresCompositeKeyPersistenceTest extends CompositeKeyPersistenceContract {

    @Override
    Connection openConnection() {
        return PostgresServer.newDatabase();
    }

    @Override
    QueryFactory factoryOf(Connection opened) {
        return PostgresQuery.of(opened);
    }

    @Override
    void closeConnection() {
        // The server drops its databases at shutdown; nothing to release per test.
    }
}
