package org.aristonis.diwan.database.migrations.internal;

import org.aristonis.diwan.database.Internal;
import org.aristonis.diwan.database.LoggedQuery;
import org.aristonis.diwan.database.TransactionCallback;
import org.aristonis.diwan.database.driver.DriverCapability;
import org.aristonis.diwan.database.exception.ForeignKeysOffRequiredException;
import org.aristonis.diwan.database.exception.MigrationFailedException;
import org.aristonis.diwan.database.exception.MigrationFailedException.Direction;
import org.aristonis.diwan.database.exception.MigrationFailedException.Phase;
import org.aristonis.diwan.database.migrations.DatabaseMigrationRepository;
import org.aristonis.diwan.database.migrations.Migration;
import org.aristonis.diwan.database.migrations.MigrationRepository;
import org.aristonis.diwan.database.migrations.MigrationResult;
import org.aristonis.diwan.database.migrations.MigrationResult.Outcome;
import org.aristonis.diwan.database.migrations.Migrator;
import org.aristonis.diwan.database.migrations.event.MigrationEvent;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import org.aristonis.diwan.database.schema.Schema;

/**
 * Runs one migration of a {@link Migrator}, for real or as a pretend, and records it.
 *
 * <p>When a migration runs in a transaction on the connection that holds the migrations table, its
 * record is written in that same transaction, through a repository that keeps the migrator's group.
 */
@Internal
public final class MigrationApplier {

    private final Schema defaultSchema;
    private final Map<String, Schema> connections;
    private final DatabaseMigrationRepository repository;
    private final MigrationNotifier notifier;
    private final ResultFactory resultOf;

    /** Builds a migration result; the migrator passes the result's own constructor. */
    @Internal
    @FunctionalInterface
    public interface ResultFactory {

        /** Builds one result. */
        @Internal
        MigrationResult create(String name, Outcome outcome, int batch, List<LoggedQuery> queries);
    }

    @Internal
    public MigrationApplier(Schema defaultSchema, Map<String, Schema> connections,
            DatabaseMigrationRepository repository, MigrationNotifier notifier, ResultFactory resultOf) {
        this.defaultSchema = defaultSchema;
        this.connections = connections;
        this.repository = repository;
        this.notifier = notifier;
        this.resultOf = resultOf;
    }

    /** Builds the event of one migration; it names the connection the migration runs on. */
    @Internal
    public MigrationEvent event(String name, Migration migration, Direction direction, int batch, boolean pretend) {
        return new MigrationEvent(direction, name, batch, pretend, schemaFor(migration).connection().getName());
    }

    // Events fire around the pretend scope, never inside it, so a listener's SQL is not collected.
    @Internal
    public void pretendOne(String name, Migration migration, Direction direction, int batch,
            List<MigrationResult> results) {
        if (direction == Direction.UP && !migration.shouldRun()) {
            results.add(resultOf.create(name, Outcome.SKIPPED, 0, noQueries()));
            notifier.migrationSkipped(event(name, migration, direction, 0, true));
            return;
        }
        MigrationEvent event = event(name, migration, direction, batch, true);
        notifier.migrationStarted(event);
        try {
            List<LoggedQuery> queries = schemaFor(migration).pretend(schema -> invoke(migration, direction, schema));
            results.add(resultOf.create(name, Outcome.PRETENDED, 0, queries));
        } catch (RuntimeException failure) {
            throw failed(event, Phase.MIGRATION, results, failure);
        }
        notifier.migrationEnded(event);
    }

    /** Runs one migration and records it, undoing both together where the database allows. */
    @Internal
    public void apply(Migration migration, MigrationEvent event, List<MigrationResult> completed) {
        Direction direction = event.direction();
        Schema target = schemaFor(migration);
        boolean isRepositoryConnection = target.connection() == defaultSchema.connection();
        boolean isRecordedInside = false;
        try {
            if (usesTransaction(migration, target)) {
                isRecordedInside = isRepositoryConnection;
                // Resolved here, on the repository's own connection, so the copy made inside the
                // transaction runs no catalog query.
                DatabaseMigrationRepository resolved = isRepositoryConnection ? repository.on(defaultSchema) : null;
                TransactionCallback<Void> work = tx -> {
                    invoke(migration, direction, Schema.of(tx, target.grammar()));
                    if (isRepositoryConnection) {
                        record(resolved.on(Schema.of(tx, defaultSchema.grammar())), migration, direction,
                                event.batch());
                    }
                    return null;
                };
                try {
                    target.connection().transaction(work);
                } catch (ForeignKeysOffRequiredException needsSwitch) {
                    // The attempt was rolled back and is not a failure, so no failed event fires. Run it again
                    // with enforcement off, so a table rebuild cannot fire other tables' delete actions;
                    // every table is checked before commit.
                    target.grammar().withoutForeignKeyConstraints(target.connection(), tx -> {
                        work.run(tx);
                        target.grammar().checkForeignKeys(tx);
                        return null;
                    });
                }
            } else {
                invoke(migration, direction, target);
            }
        } catch (RuntimeException failure) {
            throw failed(event, Phase.MIGRATION, completed, failure);
        }
        if (!isRecordedInside) {
            try {
                record(repository, migration, direction, event.batch());
            } catch (RuntimeException failure) {
                throw failed(event, Phase.RECORD, completed, failure);
            }
        }
    }

    /** Builds the failure, tells the listeners about it, and returns it for the caller to throw. */
    private MigrationFailedException failed(MigrationEvent event, Phase phase, List<MigrationResult> completed,
            RuntimeException cause) {
        MigrationFailedException failure = new MigrationFailedException(event.name(), event.direction(), phase,
                completed, cause);
        notifier.migrationFailed(event, failure);
        return failure;
    }

    private static boolean usesTransaction(Migration migration, Schema target) {
        return migration.withinTransaction()
                && target.connection().getDriverInfo().supports(DriverCapability.TRANSACTIONAL_DDL);
    }

    private static void invoke(Migration migration, Direction direction, Schema schema) {
        if (direction == Direction.UP) {
            migration.up(schema);
        } else {
            migration.down(schema);
        }
    }

    private static void record(MigrationRepository target, Migration migration, Direction direction, int batch) {
        if (direction == Direction.UP) {
            target.log(migration.name(), batch, MigrationChecksums.declared(migration).orElse(null));
        } else {
            target.delete(migration.name());
        }
    }

    private Schema schemaFor(Migration migration) {
        String name = migration.connection().orElse(null);
        return name == null ? defaultSchema : connections.get(name);
    }

    private static List<LoggedQuery> noQueries() {
        return Collections.emptyList();
    }
}
