package org.aristonis.diwan.database.manager;

import org.aristonis.diwan.database.exception.DatabaseConfigException;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalInt;

/**
 * The settings a connection overrides for its read side.
 *
 * <p>Instances are immutable and safe to share between threads. A value that is not set here comes
 * from the write side of the connection. The string form masks the password and the password
 * inside a URL.
 */
public final class ReadSide {

    private final String host;
    private final Integer port;
    private final String database;
    private final String username;
    private final String password;
    private final String url;

    private ReadSide(Builder builder) {
        this.host = builder.host;
        this.port = builder.port;
        this.database = builder.database;
        this.username = builder.username;
        this.password = builder.password;
        this.url = builder.url;
    }

    /**
     * Returns the read host.
     *
     * @return the host, empty when the write side value applies
     */
    public Optional<String> host() {
        return Optional.ofNullable(host);
    }

    /**
     * Returns the read port.
     *
     * @return the port between 1 and 65535, empty when the write side value applies
     */
    public OptionalInt port() {
        return port == null ? OptionalInt.empty() : OptionalInt.of(port);
    }

    /**
     * Returns the read database name or file path.
     *
     * @return the database, empty when the write side value applies
     */
    public Optional<String> database() {
        return Optional.ofNullable(database);
    }

    /**
     * Returns the read user name.
     *
     * @return the user name, empty when the write side value applies
     */
    public Optional<String> username() {
        return Optional.ofNullable(username);
    }

    /**
     * Returns the read password.
     *
     * @return the password in clear text, empty when the write side value applies; never log it
     */
    public Optional<String> password() {
        return Optional.ofNullable(password);
    }

    /**
     * Returns the read JDBC URL.
     *
     * @return the URL, which may hold a password, so mask it with
     *     {@link ConnectionConfig#mask(String)} before logging; empty when none was set
     */
    public Optional<String> url() {
        return Optional.ofNullable(url);
    }

    /**
     * Returns whether no value is set.
     *
     * @return {@code true} when every value comes from the write side
     */
    public boolean isEmpty() {
        return host == null && port == null && database == null && username == null
                && password == null && url == null;
    }

    /**
     * Describes the read side with every secret masked.
     *
     * @return the description, never containing the password
     */
    @Override
    public String toString() {
        StringBuilder out = new StringBuilder("ReadSide{");
        String separator = "";
        separator = append(out, separator, "url", ConnectionConfig.mask(url));
        separator = append(out, separator, "host", host);
        separator = append(out, separator, "port", port == null ? null : port.toString());
        separator = append(out, separator, "database", database);
        separator = append(out, separator, "username", username);
        append(out, separator, "password", password == null ? null : ConnectionConfig.MASK);
        return out.append('}').toString();
    }

    private static String append(StringBuilder out, String separator, String label, String value) {
        if (value == null) {
            return separator;
        }
        out.append(separator).append(label).append('=').append(value);
        return ", ";
    }

    /**
     * Collects the settings of a {@link ReadSide}.
     *
     * <p>A builder is not thread-safe. Each setter returns the builder.
     */
    public static final class Builder {

        private final String name;
        private String host;
        private Integer port;
        private String database;
        private String username;
        private String password;
        private String url;

        Builder(String name) {
            this.name = Objects.requireNonNull(name, "name");
        }

        /**
         * Sets the read host.
         *
         * @param host the host, never {@code null}
         * @return this builder
         * @throws NullPointerException if {@code host} is {@code null}
         */
        public Builder host(String host) {
            this.host = Objects.requireNonNull(host, "host");
            return this;
        }

        /**
         * Sets the read port.
         *
         * @param port the port, from 1 to 65535
         * @return this builder
         * @throws DatabaseConfigException if the port is out of range
         */
        public Builder port(int port) {
            ConnectionConfig.requirePort(name, "read.port", port);
            this.port = port;
            return this;
        }

        /**
         * Sets the read database name or file path.
         *
         * @param database the database, never {@code null}
         * @return this builder
         * @throws NullPointerException if {@code database} is {@code null}
         */
        public Builder database(String database) {
            this.database = Objects.requireNonNull(database, "database");
            return this;
        }

        /**
         * Sets the read user name.
         *
         * @param username the user name, never {@code null}
         * @return this builder
         * @throws NullPointerException if {@code username} is {@code null}
         */
        public Builder username(String username) {
            this.username = Objects.requireNonNull(username, "username");
            return this;
        }

        /**
         * Sets the read password.
         *
         * @param password the password, never {@code null}
         * @return this builder
         * @throws NullPointerException if {@code password} is {@code null}
         */
        public Builder password(String password) {
            this.password = Objects.requireNonNull(password, "password");
            return this;
        }

        /**
         * Sets the read JDBC URL.
         *
         * @param url the URL, never {@code null}
         * @return this builder
         * @throws NullPointerException if {@code url} is {@code null}
         */
        public Builder url(String url) {
            this.url = Objects.requireNonNull(url, "url");
            return this;
        }

        ReadSide build() {
            return new ReadSide(this);
        }
    }
}
