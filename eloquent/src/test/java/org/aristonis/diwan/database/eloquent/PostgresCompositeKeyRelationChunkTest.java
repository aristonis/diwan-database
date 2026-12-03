package org.aristonis.diwan.database.eloquent;

import org.aristonis.diwan.database.Connection;
import org.aristonis.diwan.database.pgsql.PostgresQuery;
import org.aristonis.diwan.database.pgsql.PostgresSchema;
import org.aristonis.diwan.database.query.QueryFactory;
import org.aristonis.diwan.database.schema.Schema;

/** Composite-key relation chunks on PostgreSQL, which loads 452 parents in one query; skipped without a server. */
class PostgresCompositeKeyRelationChunkTest extends CompositeKeyRelationChunkContract {

    private static final int EAGER_SELECTS = 1;
    private static final int CONSTRAINED_SELECTS = 1;
    private static final int CONSTRAINED_SPLIT_SELECTS = 1;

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
}
