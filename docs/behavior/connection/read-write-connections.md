# Read and write connections

A connection can send reads to one database and everything else to another, for example a replica
for selects and a primary for writes. You describe the read side once; the rest of your code keeps
calling the same connection.

## Configuring a read side

Under a connection, `database.connections.<name>.read.<key>` overrides the base value for the read
side. Allowed keys: `host`, `port`, `database`, `username`, `password`, `url`. Any other key fails
with `DatabaseConfigException` naming the connection and the key.

The read side is the base config with the read values laid over it. The base `url` is kept only
when the read side sets none of `url`, `host`, `port` or `database`.

In code, use `ConnectionConfig.Builder.read(side -> ...)`. An empty side means no read side; a
later call replaces the earlier one. `readConfig()` returns the merged config and `read()` the
overrides. `ReadSide.toString()` masks the password.

When you build with `ConnectionBuilder`, give the read side a source with `readDriver(driver)` or
`readDataSource(dataSource)`. Setting a second read source fails with
`IllegalStateException("a read driver source is already set")`.

## Which side runs a statement

A statement runs on the read side only when all of these hold:

- it is `select`, `selectOne`, `scalar` or a cursor, and its SQL starts with `select`;
- it is outside a transaction, a session and a thread-bound scope;
- it is not a locked builder query;
- it is not on the write-pinned connection;
- the thread's sticky scope is not marked.

Everything else runs on the write side.

## Sticky scopes

`stickyWrites(callback)` opens a scope on the calling thread. Once any statement succeeds on the
write side of the root inside it, the scope is marked and later reads in the scope go to the write
side, so you read what you just wrote. This includes schema statements and locked reads. A
transaction or session opened inside a scope marks it on a successful statement that is not a
plain select. Rollback does not unmark. A connection without a read side just runs the callback.

The scope belongs to the calling thread. Work handed to another thread does not carry it, so
those reads follow the normal routing rules. A transaction or session opened before the scope
does not mark it, even when it writes inside the scope.

`writeSide()` returns the connection pinned to the write side; without a read side it returns the
connection itself.

## Failures

- A failed open on the read side is not retried and does not fall back to the write side.
- A connection lost while a read runs is retried once on the same side.

## Limits

- Android refuses a read side with `IllegalArgumentException` naming the connection.
- SQLite refuses an in-memory read side the same way, and an in-memory write side cannot have a read side.
- The SQLite read side opens read-only, so a missing file fails instead of being created. A read `url` must be a `jdbc:sqlite:` url.
- Events carry no read or write type; the event source may be the write-side connection.
