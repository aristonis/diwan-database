package org.aristonis.diwan.database.jdbc;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.ObjectInputStream;
import java.io.ObjectOutputStream;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.sql.SQLException;
import org.aristonis.diwan.database.Connection;
import org.aristonis.diwan.database.exception.DriverException;
import org.aristonis.diwan.database.exception.QueryException;
import org.aristonis.diwan.database.exception.UniqueConstraintViolationException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** A real unique violation from SQLite through the JDBC driver, with and without {@code sanitizeDriverCause}. */
class SanitizedDriverCauseSqliteTest {

    private static final String SECRET = "x@y.test";
    private static final String INSERT = "insert into users (email) values (?)";

    @TempDir
    Path folder;

    private Connection plain;
    private Connection sanitized;

    @BeforeEach
    void connect() {
        String file = folder.resolve("s.db").toString();
        plain = Connection.builder().name("plain").dataSource(new CountingDataSource(file)).build();
        sanitized = Connection.builder().name("safe").dataSource(new CountingDataSource(file))
                .sanitizeDriverCause(true).build();
        plain.statement("create table users (email text unique)");
        plain.insert(INSERT, SECRET);
    }

    private static String printed(Throwable error) {
        StringWriter text = new StringWriter();
        error.printStackTrace(new PrintWriter(text));
        return text.toString();
    }

    @Test
    void keepsTheRawSqlExceptionByDefault() {
        UniqueConstraintViolationException error = assertThrows(UniqueConstraintViolationException.class,
                () -> plain.insert(INSERT, SECRET));

        Throwable cause = error.getCause().getCause();

        assertInstanceOf(SQLException.class, cause);
        assertTrue(cause.getMessage().contains("UNIQUE"));
        assertTrue(((DriverException) error.getCause()).databaseMessage().orElse("").contains("UNIQUE"));
    }

    @Test
    void leavesTheDatabaseTextOutOfTheStackTraceWhenSanitized() {
        QueryException error = assertThrows(QueryException.class, () -> sanitized.insert(INSERT, SECRET));

        String trace = printed(error);

        assertFalse(trace.contains("UNIQUE constraint failed"));
        assertFalse(trace.contains(SECRET));
        assertTrue(trace.contains("SQLiteException") || trace.contains("SQLException"));
    }

    @Test
    void replacesTheCauseWithASafeCopyKeepingTheCodes() {
        QueryException before = assertThrows(QueryException.class, () -> plain.insert(INSERT, SECRET));
        QueryException error = assertThrows(QueryException.class, () -> sanitized.insert(INSERT, SECRET));

        Throwable rawCause = before.getCause().getCause();
        Throwable copy = error.getCause().getCause();

        assertNotNull(copy);
        assertInstanceOf(SQLException.class, copy);
        assertEquals(rawCause.getClass().getName(), copy.getMessage());
        assertEquals(((SQLException) rawCause).getErrorCode(), ((SQLException) copy).getErrorCode());
        assertEquals(((SQLException) rawCause).getSQLState(), ((SQLException) copy).getSQLState());
    }

    @Test
    void keepsTheDatabaseMessageTheConstraintAndTheCodeWhenSanitized() {
        QueryException before = assertThrows(QueryException.class, () -> plain.insert(INSERT, SECRET));
        QueryException error = assertThrows(QueryException.class, () -> sanitized.insert(INSERT, SECRET));

        DriverException plainFailure = (DriverException) before.getCause();
        DriverException failure = (DriverException) error.getCause();

        assertInstanceOf(UniqueConstraintViolationException.class, error);
        assertTrue(failure.databaseMessage().orElse("").contains("UNIQUE"));
        assertEquals(plainFailure.error().code(), failure.error().code());
        assertEquals(plainFailure.kinds(), failure.kinds());
    }

    @Test
    void survivesSerializationWithoutTheDatabaseText() throws Exception {
        QueryException error = assertThrows(QueryException.class, () -> sanitized.insert(INSERT, SECRET));

        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (ObjectOutputStream out = new ObjectOutputStream(bytes)) {
            out.writeObject(error);
        }
        QueryException copy;
        try (ObjectInputStream in = new ObjectInputStream(new ByteArrayInputStream(bytes.toByteArray()))) {
            copy = (QueryException) in.readObject();
        }

        assertFalse(new String(bytes.toByteArray(), StandardCharsets.ISO_8859_1).contains("UNIQUE constraint failed"));
        assertFalse(printed(copy).contains("UNIQUE constraint failed"));
    }
}
