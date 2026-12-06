package org.aristonis.diwan.database.eloquent;

import org.aristonis.diwan.database.Connection;
import org.aristonis.diwan.database.pgsql.PostgresQuery;
import org.aristonis.diwan.database.pgsql.PostgresSchema;
import org.aristonis.diwan.database.pgsql.fixtures.PostgresServer;
import org.aristonis.diwan.database.query.QueryFactory;
import org.aristonis.diwan.database.schema.Schema;

/** Composite-key relation existence and aggregate queries on PostgreSQL; skipped without a server. */
class PostgresCompositeKeyRelationQueryTest extends CompositeKeyRelationQueryContract {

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
}
