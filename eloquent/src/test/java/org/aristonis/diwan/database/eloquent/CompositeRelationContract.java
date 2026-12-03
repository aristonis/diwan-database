package org.aristonis.diwan.database.eloquent;

import org.aristonis.diwan.database.Connection;
import org.aristonis.diwan.database.query.QueryFactory;
import org.aristonis.diwan.database.schema.Schema;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;

/**
 * Base of the composite-key relation contract tests: opens a database with the
 * {@link CompositeRelationModels} tables and logs its queries; one subclass per database supplies
 * the connection, the query factory and the schema builder.
 */
abstract class CompositeRelationContract {

    protected Connection connection;
    protected QueryFactory factory;

    /** Opens a new, empty database connection. */
    abstract Connection openConnection();

    /** Returns the query factory for the connection. */
    abstract QueryFactory factoryFor(Connection connection);

    /** Returns the schema builder for the connection. */
    abstract Schema schemaFor(Connection connection);

    /** Releases the database; the default does nothing. */
    void closeDatabase() throws Exception {
    }

    @BeforeEach
    void open() {
        connection = openConnection();
        CompositeRelationModels.createSchema(schemaFor(connection));
        factory = factoryFor(connection);
        connection.events().enableQueryLog();
    }

    @AfterEach
    void close() throws Exception {
        closeDatabase();
    }

    /** Binds a model query to this contract's database. */
    protected <M extends Model> ModelQuery<M> on(ModelQuery<M> query) {
        return query.on(factory);
    }

    /** Returns how many queries the log holds. */
    protected int queryCount() {
        return connection.events().getQueryLog().size();
    }

    /** Empties the query log. */
    protected void clearQueryLog() {
        connection.events().flushQueryLog();
    }

    /** Runs one write statement with its bindings. */
    protected void insert(String sql, Object... bindings) {
        connection.statement(sql, bindings);
    }
}
