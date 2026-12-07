package org.aristonis.diwan.database.eloquent;

import java.sql.SQLException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * Model after-commit listeners and observers inside a thread-bound transaction on a throwaway PostgreSQL, the
 * same flows as the shared {@link ThreadBoundAfterCommitFlows}. Skipped when the server binaries are missing,
 * and failing when {@code DIWAN_PG_REQUIRED} is set.
 */
class PostgresThreadBoundAfterCommitTest {

    private EventFixtures fx;

    @BeforeEach
    void open() {
        fx = EventFixtures.openPostgres();
        fx.seed();
    }

    @AfterEach
    void close() throws SQLException {
        EventFixtures.forgetAll();
        fx.close();
    }

    @Test
    void savedListenerRunsOnceAfterTheOutermostCommit() {
        ThreadBoundAfterCommitFlows.savedListenerRunsOnceAfterTheOutermostCommit(fx);
    }

    @Test
    void createdListenerRunsOnceAfterTheOutermostCommit() {
        ThreadBoundAfterCommitFlows.createdListenerRunsOnceAfterTheOutermostCommit(fx);
    }

    @Test
    void afterCommitObserverRunsOnceAfterTheOutermostCommit() {
        ThreadBoundAfterCommitFlows.afterCommitObserverRunsOnceAfterTheOutermostCommit(fx);
    }

    @Test
    void outermostRollbackDropsListenersAndObservers() {
        ThreadBoundAfterCommitFlows.outermostRollbackDropsListenersAndObservers(fx);
    }

    @Test
    void savepointRollbackDropsOnlyTheInnerListeners() {
        ThreadBoundAfterCommitFlows.savepointRollbackDropsOnlyTheInnerListeners(fx);
    }

    @Test
    void creatingListenerRunsAtOnce() {
        ThreadBoundAfterCommitFlows.creatingListenerRunsAtOnce(fx);
    }
}
