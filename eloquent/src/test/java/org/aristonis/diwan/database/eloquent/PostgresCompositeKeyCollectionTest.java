package org.aristonis.diwan.database.eloquent;

import org.aristonis.diwan.database.Connection;
import org.aristonis.diwan.database.pgsql.PostgresQuery;
import org.aristonis.diwan.database.pgsql.PostgresSchema;
import org.aristonis.diwan.database.pgsql.fixtures.PostgresServer;
import org.aristonis.diwan.database.query.QueryFactory;
import org.aristonis.diwan.database.schema.Schema;

/** Composite-key collections on PostgreSQL, which runs 1,000 two-column keys in one query; skipped without a server. */
class PostgresCompositeKeyCollectionTest extends CompositeKeyCollectionContract {

    private static final int FRESH_SELECTS = 1;

    @Override
    Connection openConnection() {
        return PostgresServer.newDatabase();
    }

    @Override
    QueryFactory factoryFor(Connection connection) {
        return PostgresQuery.of(connection);
    }

    @Override
    Schema schemaFor(Connection connection) {
        return PostgresSchema.of(connection);
    }

    @Override
    int expectedFreshSelects() {
        return FRESH_SELECTS;
    }
}
