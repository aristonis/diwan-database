package org.aristonis.diwan.database.pgsql;

import java.io.PrintWriter;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.logging.Logger;
import javax.sql.DataSource;

/**
 * A data source that models a pool holding one connection: it hands out the same connection every
 * time, and a {@code close()} on it only hands it back, so the physical connection stays open until
 * it is closed some other way, such as {@code abort}, after which the next call opens a new one.
 */
final class HeldConnectionDataSource implements DataSource {

    private final DataSource delegate;
    private Connection held;
    private Connection handedOutProxy;
    private Connection first;
    private int opened;

    HeldConnectionDataSource(DataSource delegate) {
        this.delegate = delegate;
    }

    /** Returns the number of distinct physical connections opened so far. */
    synchronized int handedOut() {
        return opened;
    }

    /** Returns the first physical connection opened, or {@code null} when none was opened yet. */
    synchronized Connection first() {
        return first;
    }

    @Override
    public synchronized Connection getConnection() throws SQLException {
        return hold(null, null, false);
    }

    @Override
    public synchronized Connection getConnection(String username, String password) throws SQLException {
        return hold(username, password, true);
    }

    private Connection hold(String username, String password, boolean isCredentialed) throws SQLException {
        if (held != null && !held.isClosed()) {
            return handedOutProxy;
        }
        held = isCredentialed ? delegate.getConnection(username, password) : delegate.getConnection();
        opened++;
        if (first == null) {
            first = held;
        }
        handedOutProxy = wrap(held);
        return handedOutProxy;
    }

    private static Connection wrap(Connection real) {
        return (Connection) Proxy.newProxyInstance(
                Connection.class.getClassLoader(),
                new Class<?>[] {Connection.class},
                (proxy, method, args) -> {
                    if (method.getName().equals("close") && method.getParameterCount() == 0) {
                        return null;
                    }
                    try {
                        return method.invoke(real, args);
                    } catch (InvocationTargetException e) {
                        throw e.getCause();
                    }
                });
    }

    @Override
    public PrintWriter getLogWriter() throws SQLException {
        return delegate.getLogWriter();
    }

    @Override
    public void setLogWriter(PrintWriter out) throws SQLException {
        delegate.setLogWriter(out);
    }

    @Override
    public void setLoginTimeout(int seconds) throws SQLException {
        delegate.setLoginTimeout(seconds);
    }

    @Override
    public int getLoginTimeout() throws SQLException {
        return delegate.getLoginTimeout();
    }

    @Override
    public Logger getParentLogger() throws java.sql.SQLFeatureNotSupportedException {
        return delegate.getParentLogger();
    }

    @Override
    public <T> T unwrap(Class<T> iface) throws SQLException {
        return delegate.unwrap(iface);
    }

    @Override
    public boolean isWrapperFor(Class<?> iface) throws SQLException {
        return delegate.isWrapperFor(iface);
    }
}
