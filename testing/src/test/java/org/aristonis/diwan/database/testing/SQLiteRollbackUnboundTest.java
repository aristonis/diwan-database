package org.aristonis.diwan.database.testing;

import org.aristonis.diwan.database.Connection;
import org.aristonis.diwan.database.sqlite.SQLiteQuery;
import org.aristonis.diwan.database.sqlite.SQLiteSchema;

/** Rollback mode against a SQLite file with transactions not bound to the thread. */
class SQLiteRollbackUnboundTest extends RollbackContract {

    private static final Connection CONNECTION = Fixtures.sqlite("sqlite-rollback-unbound", false);

    @Override
    RefreshDatabase create() {
        return RefreshDatabase.rollback(() -> SQLiteQuery.of(CONNECTION), SQLiteSchema::of, Fixtures.base());
    }
}
