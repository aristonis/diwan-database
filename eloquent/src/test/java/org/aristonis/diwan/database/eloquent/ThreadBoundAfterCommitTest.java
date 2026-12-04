package org.aristonis.diwan.database.eloquent;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Path;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import org.aristonis.diwan.database.Connection;
import org.aristonis.diwan.database.TransactionScope;
import org.aristonis.diwan.database.eloquent.EventFixtures.Article;
import org.aristonis.diwan.database.eloquent.ModelAfterCommitTest.FileProvider;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * After-commit listeners with a thread-bound transaction on SQLite: the shared flows, and the refusal
 * of a save on the root connection when the session is a transaction the caller owns.
 */
class ThreadBoundAfterCommitTest {

    private static final String SCHEMA = "create table articles (id integer primary key autoincrement,"
            + " title varchar(255) not null default '', views integer not null default 0,"
            + " created_at timestamp, updated_at timestamp, deleted_at timestamp)";

    @TempDir
    Path folder;

    private EventFixtures fx;
    private final List<String> seen = Collections.synchronizedList(new ArrayList<>());

    @BeforeEach
    void open() throws SQLException {
        fx = EventFixtures.open();
        fx.seed();
    }

    @AfterEach
    void close() throws SQLException {
        Article.QUERY.events().forget();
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

    // ---- a session the caller owns ----

    @Test
    void externalSessionRefusesARootSaveWhenAListenerWaitsForTheCommit() throws SQLException {
        String url = newDatabase();
        Connection root = externalRoot(url);
        Article.QUERY.events().afterCommit().saved(this::remember);

        TransactionScope scope = root.beginJoinedTransaction();
        try {
            IllegalStateException error = assertThrows(IllegalStateException.class,
                    () -> titled(root, "Refused").save());

            assertTrue(error.getMessage().contains(Article.class.getName()), error.getMessage());
        } finally {
            scope.close();
        }

        assertTrue(seen.isEmpty());
        assertEquals(0, rows(url));
    }

    @Test
    void externalSessionSavesAClassWithoutAfterCommitListeners() throws SQLException {
        String url = newDatabase();
        Connection root = externalRoot(url);
        Article.QUERY.events().saved(this::remember);

        TransactionScope scope = root.beginJoinedTransaction();
        try {
            assertTrue(titled(root, "Plain").save());
            assertEquals(1L, ((Number) root.scalar("select count(*) from articles").get()).longValue());
            scope.commit();
        } finally {
            scope.close();
        }

        assertEquals(List.of("Plain"), seen);
    }

    @Test
    void externalSessionSavesInsideWithoutEvents() throws SQLException {
        String url = newDatabase();
        Connection root = externalRoot(url);
        Article.QUERY.events().afterCommit().saved(this::remember);
        boolean[] saved = new boolean[1];

        TransactionScope scope = root.beginJoinedTransaction();
        try {
            Model.withoutEvents(() -> {
                saved[0] = titled(root, "Muted").save();
            });
            assertEquals(1L, ((Number) root.scalar("select count(*) from articles").get()).longValue());
            scope.commit();
        } finally {
            scope.close();
        }

        assertTrue(saved[0]);
        assertTrue(seen.isEmpty());
    }

    // ---- support ----

    private static Connection externalRoot(String url) {
        return Connection.builder().name("external").connectionProvider(new FileProvider(url, true, 0)).build();
    }

    private static Article titled(Connection root, String title) {
        return Article.QUERY.on(org.aristonis.diwan.database.sqlite.SQLiteQuery.of(root))
                .make(Map.of("title", title));
    }

    private void remember(Article model) {
        seen.add(String.valueOf(model.getAttribute("title")));
    }

    private String newDatabase() throws SQLException {
        String url = "jdbc:sqlite:" + folder.resolve("articles-" + System.nanoTime() + ".db");
        try (java.sql.Connection jdbc = DriverManager.getConnection(url); Statement statement = jdbc.createStatement()) {
            statement.execute(SCHEMA);
        }
        return url;
    }

    private static int rows(String url) throws SQLException {
        try (java.sql.Connection jdbc = DriverManager.getConnection(url);
                Statement statement = jdbc.createStatement();
                ResultSet result = statement.executeQuery("select count(*) from articles")) {
            result.next();
            return result.getInt(1);
        }
    }
}
