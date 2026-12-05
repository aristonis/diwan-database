package org.aristonis.diwan.database.manager;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.IntFunction;
import javax.sql.DataSource;
import org.aristonis.diwan.database.Connection;
import org.aristonis.diwan.database.query.Processor;
import org.aristonis.diwan.database.query.QueryFactory;
import org.aristonis.diwan.database.query.QueryGrammar;
import org.aristonis.diwan.database.schema.Schema;
import org.aristonis.diwan.database.schema.grammar.SchemaGrammar;
import org.junit.jupiter.api.Test;

/** A read source a connector creates is closed by the connector when the manager releases the connection. */
class ConnectorReadSourceCloseTest {

    /** A read data source that counts closes and can fail them; it hands out no connection. */
    private static final class Probe {
        private final AtomicInteger closes = new AtomicInteger();
        private final DataSource source;

        Probe(RuntimeException failure) {
            this.source = (DataSource) Proxy.newProxyInstance(Probe.class.getClassLoader(),
                    new Class<?>[] {DataSource.class, AutoCloseable.class}, (proxy, method, args) -> {
                        if (method.getName().equals("close")) {
                            closes.incrementAndGet();
                            if (failure != null) {
                                throw failure;
                            }
                        }
                        return null;
                    });
        }

        void close() {
            try {
                ((AutoCloseable) source).close();
            } catch (RuntimeException e) {
                throw e;
            } catch (Exception e) {
                throw new IllegalStateException(e);
            }
        }
    }

    /** Creates a read source per connection and closes it in {@code close(connection)}. */
    private static final class ReadOwningConnector implements Connector {
        private final IntFunction<Probe> readFactory;
        private final List<Probe> reads = new ArrayList<>();
        private final Map<Connection, Probe> byConnection = new IdentityHashMap<>();

        ReadOwningConnector(IntFunction<Probe> readFactory) {
            this.readFactory = readFactory;
        }

        @Override
        public String driver() {
            return ManagerFixtures.DRIVER;
        }

        @Override
        public Connection connect(ConnectionConfig config, DataSource dataSource) {
            Probe read = readFactory.apply(reads.size());
            reads.add(read);
            Connection connection = Connection.builder().name(config.name()).dataSource(dataSource)
                    .readDataSource(read.source).build();
            byConnection.put(connection, read);
            return connection;
        }

        @Override
        public QueryFactory query(Connection connection) {
            return QueryFactory.of(connection, new QueryGrammar(connection.getTablePrefix()) { }, new Processor());
        }

        @Override
        public Schema schema(Connection connection) {
            return Schema.of(connection, new SchemaGrammar() { });
        }

        @Override
        public void close(Connection connection) {
            byConnection.get(connection).close();
        }
    }

    private static DatabaseManager manager(ReadOwningConnector connector, CountingDataSource write, String... names) {
        DatabaseManager.Builder builder = DatabaseManager.builder().config(ManagerFixtures.config(names))
                .connector(connector);
        for (String name : names) {
            builder.dataSource(name, () -> write);
        }
        return builder.build();
    }

    @Test
    void purgeClosesTheReadSourceOnceAndTheWriteSourceOnce() {
        ReadOwningConnector connector = new ReadOwningConnector(index -> new Probe(null));
        CountingDataSource write = new CountingDataSource();
        DatabaseManager manager = manager(connector, write, "main");
        manager.connection();

        manager.purge("main");

        assertEquals(1, connector.reads.size());
        assertEquals(1, connector.reads.get(0).closes.get());
        assertEquals(1, write.closes());
    }

    @Test
    void purgeOfAConnectionNeverBuiltClosesNothing() {
        ReadOwningConnector connector = new ReadOwningConnector(index -> new Probe(null));
        CountingDataSource write = new CountingDataSource();
        DatabaseManager manager = manager(connector, write, "main");

        manager.purge("main");

        assertEquals(0, connector.reads.size());
        assertEquals(0, write.closes());
    }

    @Test
    void aReadSourceThatFailsToCloseStillLetsTheWriteSideCloseAndTheFailureIsThrown() {
        IllegalStateException failure = new IllegalStateException("the read pool is dead");
        ReadOwningConnector connector = new ReadOwningConnector(index -> new Probe(failure));
        CountingDataSource write = new CountingDataSource();
        DatabaseManager manager = manager(connector, write, "main");
        manager.connection();

        IllegalStateException thrown = assertThrows(IllegalStateException.class, () -> manager.purge("main"));

        assertSame(failure, thrown);
        assertEquals(1, connector.reads.get(0).closes.get());
        assertEquals(1, write.closes());
    }

    @Test
    void closeClosesTheReadSourceOfEveryHolder() {
        ReadOwningConnector connector = new ReadOwningConnector(index -> new Probe(null));
        CountingDataSource write = new CountingDataSource();
        DatabaseManager manager = manager(connector, write, "main", "audit");
        manager.connection("main");
        manager.connection("audit");

        manager.close();

        assertEquals(2, connector.reads.size());
        assertEquals(1, connector.reads.get(0).closes.get());
        assertEquals(1, connector.reads.get(1).closes.get());
        assertEquals(2, write.closes());
    }

    @Test
    void closeWithAFailingReadCloseStillClosesEveryOtherHolderAndThrowsTheFailure() {
        IllegalStateException failure = new IllegalStateException("the read pool is dead");
        ReadOwningConnector connector = new ReadOwningConnector(index -> new Probe(index == 0 ? failure : null));
        CountingDataSource write = new CountingDataSource();
        DatabaseManager manager = manager(connector, write, "main", "audit");
        manager.connection("main");
        manager.connection("audit");

        IllegalStateException thrown = assertThrows(IllegalStateException.class, manager::close);

        assertSame(failure, thrown);
        assertEquals(2, write.closes());
        assertEquals(1, connector.reads.get(1).closes.get());
    }
}
