package org.aristonis.diwan.database.eloquent;

import org.aristonis.diwan.database.Connection;
import org.aristonis.diwan.database.pgsql.PostgresQuery;
import org.aristonis.diwan.database.pgsql.PostgresSchema;
import org.aristonis.diwan.database.pgsql.fixtures.PostgresServer;
import org.aristonis.diwan.database.query.QueryFactory;
import org.aristonis.diwan.database.schema.Schema;

/** The composite-key finder contract on a throwaway PostgreSQL; skipped when the server is missing. */
class PostgresCompositeKeyFinderTest extends CompositeKeyFinderContract {

    @Override
    QueryFactory open() {
        return PostgresQuery.of(PostgresServer.newDatabase());
    }

    @Override
    Schema schema(Connection connection) {
        return PostgresSchema.of(connection);
    }
}
