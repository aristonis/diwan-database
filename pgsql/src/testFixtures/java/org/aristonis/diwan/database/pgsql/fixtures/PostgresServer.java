package org.aristonis.diwan.database.pgsql.fixtures;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.ServerSocket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Stream;
import org.aristonis.diwan.database.Connection;
import org.junit.jupiter.api.Assumptions;
import org.postgresql.ds.PGSimpleDataSource;

/**
 * A throwaway PostgreSQL for the tests: one cluster per test JVM, started from the local binaries
 * in a temporary folder, and a fresh database for each caller.
 *
 * <p>This is a test-only helper and is never published. A module that needs more extends it,
 * otherwise it uses the class as is. Every member is static, so a subclass adds static helpers and
 * overrides nothing; the cluster lives in a private nested class, so a subclass can never start a
 * second one.
 *
 * <p>The binaries come from {@code DIWAN_PG_BIN}, else {@code pg_config --bindir}, else the path.
 * Without them the tests are skipped, unless {@code DIWAN_PG_REQUIRED} is set, as in CI, where a
 * missing server must fail the build rather than shrink it.
 */
public class PostgresServer {

    private static final AtomicInteger DATABASES = new AtomicInteger();

    /** Creates no state; the constructor exists so a module's tests can extend the class. */
    protected PostgresServer() {
    }

    /**
     * Returns a connection to a new, empty database, or skips the test when PostgreSQL is not installed.
     *
     * @return the connection, never {@code null}, with root transactions bound to their thread
     */
    public static Connection newDatabase() {
        return newDatabase(true);
    }

    /**
     * Returns a connection to a new, empty database, or skips the test when PostgreSQL is not installed.
     *
     * @param isThreadBound whether a root transaction binds its thread to the connection
     * @return the connection, never {@code null}
     */
    public static Connection newDatabase(boolean isThreadBound) {
        return connect(newDatabaseName(), isThreadBound);
    }

    /**
     * Creates a new, empty database and returns its name, or skips the test as {@link #newDatabase()} does.
     *
     * @return the name of the new database
     */
    public static String newDatabaseName() {
        Cluster.get();
        String name = "t" + DATABASES.incrementAndGet();
        Connection admin = connect("postgres", true);
        admin.statement("create database " + name);
        return name;
    }

    /**
     * Returns a data source for a database on the shared cluster, or skips the test when PostgreSQL is
     * not installed.
     *
     * @param database the database name
     * @return a new data source, never {@code null}, connecting as the trusted {@code postgres} user
     */
    public static PGSimpleDataSource dataSource(String database) {
        Cluster server = Cluster.get();
        PGSimpleDataSource source = new PGSimpleDataSource();
        source.setServerNames(new String[] {"127.0.0.1"});
        source.setPortNumbers(new int[] {server.port});
        source.setDatabaseName(database);
        source.setUser("postgres");
        return source;
    }

    private static Connection connect(String database, boolean isThreadBound) {
        return Connection.builder().name("pgsql").dataSource(dataSource(database))
                .threadBoundTransactions(isThreadBound).build();
    }

    /** The one cluster of the test JVM. */
    private static final class Cluster {

        private static Cluster started;
        private static String unavailable;

        private final String bin;
        private final Path folder;
        private final int port;

        private Cluster(String bin, Path folder, int port) {
            this.bin = bin;
            this.folder = folder;
            this.port = port;
        }

        static synchronized Cluster get() {
            if (started == null && unavailable == null) {
                try {
                    started = start();
                } catch (IOException | RuntimeException e) {
                    unavailable = String.valueOf(e);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    unavailable = "interrupted";
                }
            }
            if (started == null && System.getenv("DIWAN_PG_REQUIRED") != null) {
                throw new IllegalStateException("PostgreSQL is required but did not start: " + unavailable);
            }
            Assumptions.assumeTrue(started != null, () -> "PostgreSQL tests skipped: " + unavailable);
            return started;
        }

        private static Cluster start() throws IOException, InterruptedException {
            String bin = binaries();
            // A short folder name keeps the socket path under the Unix limit; no spaces for pg_ctl -o.
            Path folder = Files.createTempDirectory(Paths.get("/tmp"), "dpg");
            try {
                Path data = folder.resolve("data");
                run(bin, Arrays.asList("initdb", "-D", data.toString(), "-U", "postgres", "--auth=trust", "-E",
                        "UTF8", "--no-locale"), folder);
                int port = freePort();
                try {
                    startOn(bin, folder, port);
                } catch (IllegalStateException e) {
                    // Another process took the port between the probe and the start: try once more.
                    port = freePort();
                    startOn(bin, folder, port);
                }
                Cluster server = new Cluster(bin, folder, port);
                Runtime.getRuntime().addShutdownHook(new Thread(server::stop));
                return server;
            } catch (IOException | RuntimeException | InterruptedException e) {
                delete(folder);
                throw e;
            }
        }

        private static void startOn(String bin, Path folder, int port) throws IOException, InterruptedException {
            run(bin, Arrays.asList("pg_ctl", "-D", folder.resolve("data").toString(), "-l",
                    folder.resolve("log").toString(), "-w", "-o",
                    "-p " + port + " -k " + folder + " -c listen_addresses=127.0.0.1", "start"), folder);
        }

        private void stop() {
            try {
                run(bin, Arrays.asList("pg_ctl", "-D", folder.resolve("data").toString(), "-m", "immediate",
                        "stop"), folder);
            } catch (IOException | RuntimeException e) {
                // The JVM is exiting; the folder is removed below either way.
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            delete(folder);
        }

        private static String binaries() throws IOException, InterruptedException {
            String fromEnv = System.getenv("DIWAN_PG_BIN");
            if (fromEnv != null) {
                return fromEnv;
            }
            try {
                Process process = new ProcessBuilder("pg_config", "--bindir").redirectErrorStream(true).start();
                String out = new String(readAll(process), StandardCharsets.UTF_8).trim();
                if (process.waitFor(30, TimeUnit.SECONDS) && process.exitValue() == 0 && !out.isEmpty()) {
                    return out;
                }
            } catch (IOException e) {
                // No pg_config: rely on the path.
            }
            return "";
        }

        private static byte[] readAll(Process process) throws IOException {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buffer = new byte[256];
            int read;
            while ((read = process.getInputStream().read(buffer)) >= 0) {
                out.write(buffer, 0, read);
            }
            return out.toByteArray();
        }

        private static void delete(Path folder) {
            try (Stream<Path> paths = Files.walk(folder)) {
                paths.sorted(Comparator.<Path>reverseOrder()).forEach(path -> path.toFile().delete());
            } catch (IOException e) {
                // Left for the system's temporary-folder cleanup.
            }
        }

        private static void run(String bin, List<String> command, Path folder)
                throws IOException, InterruptedException {
            List<String> full = new ArrayList<>(command);
            if (!bin.isEmpty()) {
                full.set(0, Paths.get(bin, command.get(0)).toString());
            }
            Process process = new ProcessBuilder(full).redirectErrorStream(true)
                    .redirectOutput(folder.resolve(command.get(0) + ".out").toFile()).start();
            if (!process.waitFor(2, TimeUnit.MINUTES) || process.exitValue() != 0) {
                throw new IllegalStateException(command.get(0) + " failed; see " + folder);
            }
        }

        private static int freePort() throws IOException {
            try (ServerSocket socket = new ServerSocket(0)) {
                return socket.getLocalPort();
            }
        }
    }
}
