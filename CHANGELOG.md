# Changelog

All notable changes to this project are documented in this file.

The format is based on [Keep a Changelog](https://keepachangelog.com/en/1.1.0/), and this project
adheres to [Semantic Versioning](https://semver.org/spec/v2.0.0.html).

## [Unreleased]

## [0.7.0] - 2026-12-08

### Added
- `Row` and `Model` implement `Arrayable<String, Object>` from `org.aristonis:diwan-contracts`. `Row.toMap()` returns a read-only map; `Model.toMap()` returns a new map on each call.
- Result lists (`Rows`, `ModelCollection`, and the lists returned by `pluck`, `values` and `modelKeys`) offer the `diwan-collections` lookups `findFirst(Predicate)`, `findLast()`, `lastWhere(Predicate)`, `firstOrFail()`, `sole()`, `containsWhere(Predicate)`, `doesntContainWhere(Predicate)`, `isNotEmpty()` and `search(Predicate)`.

### Changed
- The collection types in `org.aristonis.diwan.collection` (`Enumerable`, `EnumerableList`, `AbstractEnumerableList`) now ship in their own artifact, `org.aristonis:diwan-collections`, which `diwan-database` depends on (`org.aristonis:diwan-collections:0.1.0`). Imports, types and behaviour are unchanged; a modular application that requires `org.aristonis.diwan.database` still reads them.
- `diwan-database` now also depends on `org.aristonis:diwan-contracts:0.1.0`; a modular application that requires `org.aristonis.diwan.database` reads it too.

## [0.6.0] - 2026-12-07

### Added
- Read side: `ConnectionBuilder.readDriver(Driver)` or `readDataSource(DataSource)` attaches a second source for reads, and `ConnectionConfig.Builder.read(...)` with the `database.connections.<name>.read.host`, `port`, `database`, `username`, `password` and `url` keys describes it (`ConnectionConfig.read()` and `readConfig()` return it). A `select`, `selectOne`, `scalar` or opened `cursor` whose SQL starts with `SELECT` runs on the read side only outside a transaction, session or thread-bound scope; a statement that writes on the root marks the current sticky scope, and `Connection.stickyWrites(callback)` keeps reads on the write side inside that scope. A connection lost during a read is retried once on the same side. PostgreSQL and SQLite support a read side; SQLite refuses an in-memory read side, and an in-memory write side cannot have one; the SQLite read side opens read-only, so a missing file fails instead of being created, and a read `url` must be a `jdbc:sqlite:` url; Android refuses any read side with `IllegalArgumentException`.
- After a lost connection, a root read outside a transaction (`select`, `selectOne`, `scalar`, opening a `cursor`) whose SQL starts with `SELECT` and holds no second statement runs once more on a fresh connection; writes are never run again.
- The `BEGIN` that starts a transaction runs once more after a lost connection, when starting the transaction reaches the server; the callback still runs once.
- PostgreSQL SQL state `57P05` (idle session timeout) is recognised as a lost connection.
- Isolation level and read-only mode per transaction: `TransactionOptions.isolation(TransactionIsolation)` (`READ_COMMITTED`, `REPEATABLE_READ`, `SERIALIZABLE`) and `TransactionOptions.readOnly()`, for the outermost `transaction(callback, options)`; PostgreSQL runs `SET TRANSACTION` at the start of the transaction, SQLite is always serializable and refuses writes in a read-only transaction, and nothing is left on the connection after it ends; a nested transaction, or one inside a transaction the library did not begin, that asks for either is refused.
- Composite primary keys on models: override `compositeKey()` to key a model by two or more columns, and use `CompositeKey.of(...)` as the key value. `find`, `findOrFail`, `findMany`, `whereKey`, `whereKeyNot` and `destroy` take a `CompositeKey` (or a collection of them), and `save`, `update` and `delete` write by every key column. Relations (`hasOne`, `hasMany`, `belongsTo` and the others) accept lists of key columns, and key paging, relation counts and factories work on such models; a page binds the first key column so the database seeks in the key index. `Model.getKeyNames()` and `isCompositeKey()` describe the key. A single-key model refuses a `CompositeKey`.
- `whereRowValues(columns, operator, values)` and `orWhereRowValues(columns, operator, values)` on the model query builder, as on the query builder.
- `Enumerable<T>` in the new package `org.aristonis.diwan.collection`: a read-only result contract that turns into `List`, `Set` and `Map` (`toList`, `toSet`, `toMap`, `groupBy`, `stream`, `count`, `isEmpty`, `findFirst`). It has no dependency on the database packages.
- `EnumerableList<T>` (a read-only `List` that is also an `Enumerable`, with `EnumerableList.of`) and `AbstractEnumerableList<T>` (a base class whose change methods are final and throw `UnsupportedOperationException`; a subclass supplies `get` and `size`, and declares `RandomAccess` itself when `get` is constant-time). `ModelCollection` is now an `EnumerableList`, so model results also have `toMap`, `groupBy`, `toSet`, `findFirst` and `stream`.
- `Row` (one read-only result row with typed getters `getString`, `getInt`, `getLong`, `getDouble`, `getBigDecimal`, `getBoolean`, `get(column, Class)`, plus `has`, `columns`, `toMap`) and `Rows` (a read-only `List<Row>` that is also an `Enumerable<Row>`, with `values(column)`, `keyed(keyColumn, valueColumn)`, `toMaps()`). `Row.of` and `Rows.of` build them from maps.
- `EloquentBuilder.hydrate(Rows)`.
- `ConnectionBuilder.sanitizeDriverCause(boolean)` (default `false`): when on, the driver's own exceptions in a failure's cause chain, its suppressed failures, and what `onCleanupFailure` receives are replaced by safe copies that keep only the original exception class name, the SQL state, the vendor code and the stack trace, so a printed or logged stack trace cannot show database text such as the values of a unique violation. `DriverException.databaseMessage()` still returns the database's text, and the error code and constraint details are unchanged. Off, the driver's exception stays the cause as before.
- PostgreSQL connection option `migration_lock` (`database.connections.<name>.migration_lock`) names the migration lock, so separate applications that share one database can migrate at the same time. Without it the lock keeps the name `diwan-migrations`; a blank value fails with `DatabaseConfigException`.
- `RetryPolicy`, `RetryAttempt` and `RetryKind` decide whether a failed call runs again. `ConnectionBuilder.retryPolicy(RetryPolicy)` sets the policy for a connection (`null` is refused). The policy is asked only after Diwan has classified the failure and checked its own limits, so it can stop a retry but never allow one Diwan refuses. `RetryPolicy.DEFAULT` keeps today's behaviour, except that it does not retry a lost connection with SQL state `08P01` or `08004`, and `RetryPolicy.NEVER` turns retrying off. A policy that throws means no retry: the original failure stays the main one and the policy's exception is added as suppressed.
- `table.check(name)` builds a named check constraint from one column and one rule: `greaterThan`, `in`, `notBlank`, `between` or `length`. It writes the same SQL on SQLite and PostgreSQL, and its values are escaped literals. `notBlank` ignores spaces only. The raw `check(name, sql)` stays available.
- Migration groups: `Migrator.Builder.group(String)` (also on `DatabaseManager.migrator`) lets several modules keep their own migrations in one database. A grouped migrator runs, rolls back, reports status and resets only its own migrations, and its batch numbers count per group. A migrator with no group sees only ungrouped migrations. Migration names must be unique across all groups, all groups share one migration lock, and `fresh()` is refused on a grouped migrator.
- A migrations table created before groups existed gets the group column added automatically the first time a grouped migrator runs against it.

### Changed
- SQLite schema inspection and drop-all (`dropAllTables`, `Migrator.fresh()` and the testing refresh) now leave `room_master_table` alone, as they do `android_metadata`; drop it by name once Room no longer opens the file.
- The `read.*` keys under a connection, which were previously ignored, are now read or rejected: any other key under `read.` fails with `DatabaseConfigException` naming the connection and key.
- **BREAKING**: a serialization failure (SQLSTATE `40001`) raised by `COMMIT` is now retried while `attempts` allow, as a failed statement is, because the server has already rolled the transaction back; the callback runs again, so side effects outside the database repeat. Before, a failed commit was never retried. Other commit failures are still never retried. See the upgrade guide.
- **BREAKING**: the 24 `boolean caseSensitive` overloads of the escaped search methods (12 on the query builder, 12 on the model builder) and `QueryGrammar.searchPattern(String, SearchWhere.Anchor, boolean)` with its overrides on `SQLiteQueryGrammar` and `PostgresQueryGrammar` (27 members in all), deprecated in 0.5.0, are removed. Use `SearchOptions.caseSensitive()` in place of `true`; a grammar that overrides `searchPattern` moves to the `SearchOptions` form. See the upgrade guide.
- **BREAKING**: the SQL aliases Diwan generates were renamed. The related-table alias in a self-relation existence subquery (`has`, `whereHas`, `withCount` and the other aggregates on a relation whose related table is the parent's table, and the self-join of `belongsToMany`) is now `diwan_self_N` instead of `laravel_reserved_N`, with `N` counting from 0 per outer query. The hidden column that `hasOneThrough` and `hasManyThrough` add to read the first key is now `diwan_through_key` instead of `laravel_through_key`; it is removed from the model before it is returned, so it is not an attribute. Code that names the old alias in a raw constraint or compares generated SQL (a query log, a SQL assertion in a test) must use the new name. See the upgrade guide.
- **BREAKING**: thread-bound transactions are on by default. A root `transaction(...)` binds the calling thread, so that thread's root calls (models, queries, relation writes, cursors, `session`, `afterCommit` and `afterRollback`) run inside the transaction. An outermost `beginTransaction()` scope does not bind. A nested root `transaction(...)` is a savepoint: a lock-wait option there throws and `attempts` is ignored. In strict mode such calls no longer throw; in lenient mode root writes no longer commit on their own session. Query events from them report the real transaction level. Other threads are not joined. Opt out per connection with `ConnectionBuilder.threadBoundTransactions(false)` or `thread_bound_transactions=false`. See the upgrade guide.
- On a connection with a read side, `Schema.connection()` returns the connection's write side (`Schema.of` and `on` bind to it), so schema reads see writes at once. Without a read side nothing changes.
- **BREAKING**: a model soft delete fires `softDeleted` only when its UPDATE changed a row; when the row is already gone, `deleting` and `deleted` still fire and `delete()` still returns `true`. Listeners that relied on `softDeleted` for a vanished row should listen to `deleted`. See the upgrade guide.
- **BREAKING**: a relation's own wheres, declared on the relation (such as `hasMany(Post.class).where("published", true).orWhere("pinned", true)`), are added as one nested group after the parent condition whenever they contain an `or`. This covers lazy reads, eager loads, existence queries (`has`, `whereHas`, `doesntHave`), aggregates (`withCount`, `withExists`, `withSum` and the others), and `wherePivot` clauses on a lazy many-to-many read. Before, they were added flat, so the `or` matched rows of other parents, which gave wrong results and counts. Relations without an `or` keep the same SQL. Code that relied on the wider match must state it with an outer query. See the upgrade guide.
- **BREAKING**: `pluck(column)`, `pluck(column, key)` and `value(column)` on the model query builder now return values as `get()` reads them: through the model's accessor, else its cast (including `withCasts`), by the column's result name (the alias, or the part after the last dot). The key column of `pluck(column, key)` is read the same way, so an enum-cast key gives enum keys. When that name has an accessor or cast, one model is built per row and its `retrieved` hook runs. Before, all three returned raw driver values. `toBase().pluck(...)` and `toBase().value(...)` still return raw values. See the upgrade guide.
- **BREAKING**: query builder `get()` returns `Rows`; `first()` and `find()` return `Optional<Row>`; `chunk`/`chunkById`/`chunkByIdDesc` callbacks take `Rows`, `each`/`eachById` take `Row`, `chunkMap` maps a `Row`; `lazy`/`lazyById`/`lazyByIdDesc` return `Enumerable<Row>`; `cursor()` returns `QueryCursor<Row>`; `SimplePage`, `LengthAwarePage` and `CursorPage` `items()` return `Rows`; `Connection.select` returns `Rows`, `selectOne` returns `Optional<Row>`, `cursor` returns `QueryCursor<Row>`. Reading a column that is not in the row now throws `IllegalArgumentException` instead of returning null. Rows read through a cursor are now read-only. See the upgrade guide.
- **BREAKING**: `lazy`, `lazyById` and `lazyByIdDesc` (query builder, model queries and relations) return `Enumerable` instead of `Iterable`; `QueryCursor` is an `Enumerable`, and any one of its methods is the cursor's single read (`isEmpty()` and `findFirst()` close it); `pluck(column)`, `Rows.values(column)` and `ModelCollection.modelKeys()` return `EnumerableList<Object>` instead of `List<Object>`. `ModelCollection` now refuses every change call, even one that would change nothing (for example `clear()` on an empty result, `addAll` of an empty list, or `removeIf` that matches nothing). Existing Java source compiles unchanged; code compiled against the old types must be recompiled. See the upgrade guide.
- `Connection.session(callback)` drops the session instead of handing it back when, after the callback returns normally, a transaction the library did not begin is still open on it (raw `BEGIN` sent through `statement` or `unprepared`), or when a transaction start inside the session failed and could not be undone. On PostgreSQL the connection is aborted, so the server rolls the open transaction back; on Android the transaction is ended without being committed. A transaction that was already open when the session started (one the caller owns) is never touched. SQLite over JDBC cannot see a raw `BEGIN`, so there the session is handed back as before.
- A lost connection whose SQL state is `08P01` or `08004` is no longer retried by default. Set `RetryPolicy` through `ConnectionBuilder.retryPolicy` to change this.
- A failed database assertion now lists only the compared columns of the similar or matching rows, and a model assertion shows the model's key columns; before, a column named `id` was always shown.
- On SQLite, a new boolean column gets a check that allows only 0 and 1. Existing boolean columns, including when a table is rebuilt, are left as they were.

### Fixed
- When a pooled connection cannot be aborted (PostgreSQL JDBC before 42.7.6 on Java 24 or later), a dropped session now rolls the connection back before handing it to the pool, so the next user does not inherit an open transaction; the abort failure is still reported.
- Config errors for the SQLite and Android options `transaction_mode`, `foreign_keys` and `busy_timeout` no longer echo the given value; they name the connection and the key, as documented.
- A joined transaction scope left open on a thread that ended no longer makes every later call on the connection take a lock, and a thread's binding no longer keeps a dropped connection's scope reachable. Root calls look up the thread's transaction without a lock.
- An Android session no longer keeps the thread that began its transaction alive.
- Dropping a pooled connection after a failure no longer reports the pool's own "connection is closed" error: once the connection is aborted, a lost-connection error from handing it back to the pool is expected and ignored.
- `canDeferUntilCommit()` on a thread joined over a caller-owned transaction now answers for that transaction.
- A root statement or cursor that lost its connection now discards the session instead of handing it back to the pool.
- Masked URLs now hide a password that contains `@`, and a `file:` URI with `vfs=memdb` counts as in-memory.
- The multi-column `chunkById`, `chunkByIdDesc`, `eachById`, `lazyById` and `lazyByIdDesc` overloads read a qualified key column such as `t.a` back under `a` when the rows hold no `t.a` key, so the second page no longer fails with "column is not present".
- Eager loading matches date-time key values whatever their Java type: an `Instant` from a `datetime` cast, a `LocalDateTime`, an `OffsetDateTime`, a `java.sql.Timestamp` and date-time text such as `2024-01-01 10:00:00` that name the same moment now match, compared in UTC (the zone Diwan writes model date-times in), with offsets converted. Relations now bind each key's stored value in their queries instead of its cast value, so a key with a `datetime` cast finds its rows on SQLite and Android and on PostgreSQL in any session time zone; every distinct stored spelling of a key is queried. Before, such a relation loaded empty without an error. Single-column and composite keys alike.
- `ModelCollection.fresh()` looks each model up in one map of the reloaded rows instead of scanning them per model, so large collections no longer take seconds; matching and order are unchanged.
- Composite-key eager loads put at most 1000 key groups in one statement (PostgreSQL could reach 5000, slow to plan).
- `sync` with detaching and `toggle` on a many-to-many relation remove every pivot row whose related key names the same value, also when the rows store it with different spellings (such as `2024-01-01T10:00:00` and `2024-01-01 10:00:00`).
- `cursorPaginate` with a cursor over two or more order columns adds a plain bound on the first column (`>=`, or `<=` for a descending first column) before the keyset condition, so SQLite, Android and PostgreSQL can seek in an index instead of reading from the start on deep pages. No extra rows match, and single-column SQL is unchanged. This applies to every query and model, not only composite-key models ordered by their key.
- A factory whose attributes hold a nested factory or model with a composite key is now refused before any nested row for that model row is created; before, nested rows listed earlier in the attributes were already inserted.
- Renaming an `INSTANT` column now works on the SQLite table rebuild path.
- On PostgreSQL, a text value holding a backslash in a column default, a check or an index condition is now written as an escape string, so it reads the same whatever `standard_conforming_strings` is set to.

## [0.5.0] - 2026-11-13

### Added
- `SearchOptions`, the settings of an escaped text search, and a `SearchOptions` overload of the 12 escaped search methods on the query builder and the model builder.
- `QueryGrammar.searchPattern(String, SearchWhere.Anchor, SearchOptions)` and a `validateSearchOptions` hook a grammar overrides to refuse a setting.
- `Casts.collection()` and `Casts.object()`, and the `collection` and `object` cast strings: a stored JSON array reads as a `List`, a stored JSON object as a `Map`, a value of the other shape throws `InvalidCastException`, and null stores SQL NULL. For typed elements, a typed map or a DTO, implement `Cast<T>` yourself.
- `AttributeEncrypter`, `Model.attributeEncrypter()`, `Casts.encrypted()` and `Casts.encrypted(Cast)`, and the `encrypted`, `encrypted:array`, `encrypted:json`, `encrypted:collection` and `encrypted:object` cast strings. Diwan does no cryptography: the model supplies the encrypter, the column must be text, encrypted columns cannot be searched with `where`, and an encrypter failure surfaces as `InvalidCastException` with the original as cause.
- `AttributeHasher`, `Model.attributeHasher()`, `Casts.hashed()` and the `hashed` cast string. Diwan does no hashing: the model supplies the hasher, the column must be text, the cast takes a `String` only, and a hasher failure surfaces as `InvalidCastException` with the original as cause.
- `Casts.binaryUuid()`, `Casts.binaryUlid()`, `BinaryIds.uuidBytes(UUID)`, `BinaryIds.ulidBytes(String)` and the `binary:uuid` and `binary:ulid` cast strings. The attribute is stored as 16 bytes in a `binary()` column: `binary:uuid` reads and writes a `UUID`, `binary:ulid` reads a lower-case 26-character `String` and writes a strict 26-character ULID in any case. A `where` clause on such a column takes the bytes from `BinaryIds`. A stored value that is not exactly 16 bytes throws `InvalidCastException`. Models whose key is binary do not get a generated key.
- `Factory` and `Sequence` in the new exported package `org.aristonis.diwan.database.eloquent.factory`: build models for tests and seeding with `make`, `create`, `raw` and `insert`, with states, `Supplier` and `Function` values, `afterMaking` and `afterCreating` hooks, `connection`, `trashed` and sequences (`Sequence.of`, `byIndex`, `crossJoin`). Diwan holds no fake data: the definition is your own lambda.
- `Factory.has`, `hasAttached` and `forParent` build related models (HasOne, HasMany, MorphOne, MorphMany, BelongsToMany, MorphToMany, BelongsTo, MorphTo) with parent-aware `state`, `afterMaking` and `afterCreating` overloads; `Factory` and `Model` values in a definition become the key of a created or recycled model; `recycle`, `RecycleMode` and `recycleRandom` share saved models across one call; `withoutParents` turns nested factory values into null. Nested factories use the outer factory's connection and stop at 32 levels.

### Deprecated
- The 24 `boolean caseSensitive` overloads of the escaped search methods (12 on the query builder, 12 on the model builder) and `QueryGrammar.searchPattern(String, SearchWhere.Anchor, boolean)`, for removal in 0.6.0. Use `SearchOptions.caseSensitive()` in place of `true`.

## [0.4.0] - 2026-11-11

### Added
- Partial indexes: `where`, `whereNull` and `whereNotNull` on the `IndexDefinition` that `index` and `unique` return.
- Index order and collation: `asc`, `desc` and `collate` on `IndexDefinition`.
- `IndexInfo.orders()`, `IndexInfo.collations()` and `IndexInfo.where()`.
- `DiwanError.table()`, the table a failure concerns, where the driver can name it.
- Schema inspection: `Schema.getColumns` (with `ColumnInfo` and `ColumnGeneration`), `getColumnListing`, `hasColumns`, `getIndexListing` and four `hasIndex` overloads with the `IndexType` filter (`PRIMARY`, `UNIQUE`), on SQLite, PostgreSQL and Android.
- `OffsetTime` as a binding on every driver (SQLite and Android store it as UTC text, `HH:mm:ss+00:00`) and as a cursor value, so cursor pagination works on a PostgreSQL `timetz` column.
- `DriverCapability.ERROR_ABORTS_TRANSACTION`, declared by the PostgreSQL driver for a driver whose failed statement aborts the transaction.
- PostgreSQL `timezone` connection option (for example `UTC`), off by default: sets the session time zone. Use it, or a `timestamptz` column, when `Instant` values go into plain `timestamp` columns.
- `FileMigrationLock`, a `MigrationLock` that locks a `<database>.migrate.lock` file beside a file database.
- SQLite and Android connectors lock file databases during migrations, so two processes do not migrate one file at once. The `lock_wait` option sets the wait, 60 seconds by default; in-memory databases have no lock.
- `MigrationLock.explain(RuntimeException)`, a default method a lock uses to add a note to a failed run.
- `QueryFactory.restartIdentities(tables)`, which sets the identity and `serial` counters of PostgreSQL tables to the value after the highest committed id, or to the start value of an empty table. SQLite and Android do nothing. Needs PostgreSQL 10 or later.
- `RefreshDatabase.rollback(...).restartingIdentities()`, which restarts those counters before each test, so rollback-mode tests get the same ids on every run. Refused with parallel tests and in truncate mode.
- `Blueprint.temporary()`, which makes `schema.create` write `create temporary table` on SQLite and PostgreSQL. A temporary table lives on one connection; on SQLite a change that needs a table rebuild is refused with `IllegalStateException`; plain additions work.
- `Blueprint.rawIndex(expression, name)`, an index over a raw SQL expression such as `lower(email)`, which returns an `IndexDefinition` so `where` can make it partial. The expression is written as given, so it must never come from user input. SQLite table rebuilds keep the index.
- `Blueprint.comment(text)`, a table comment on PostgreSQL. SQLite skips it without an error.
- `Blueprint.foreignIdFor(ForeignKeySource)` and `foreignIdFor(ForeignKeySource, column)`, which add the column for another table's key, typed by the key kind; `constrained()` then references the key's table and column.
- `ForeignKeySource`, the interface that describes another table's key, with `KeyKind` (`INTEGER`, `UUID`, `ULID`), and `ModelKeys.of(...)` in the eloquent module, which builds one from a model.
- `Schema.createDatabase(name)`, `createDatabase(name, template)` and `createDatabase(name, template, CopyStrategy)`, and `dropDatabaseIfExists(name)` and `dropDatabaseIfExists(name, force)`, on PostgreSQL and SQLite. `CopyStrategy` (`FILE_COPY`, `WAL_LOG`) picks how PostgreSQL 15 and later copy a template; `force` needs PostgreSQL 13 and later. On SQLite a name is a file path, and the template is a file that is copied.
- `RefreshDatabase.template(DataSource, Function<String, DatabaseManager>, Function<Connection, Schema>, List<Migration>)`, template mode: each test gets its own copy of a migrated template, so it may commit and run in parallel. The options `strategy(CopyStrategy)` and `dropStaleTemplates()` (PostgreSQL) and `directory(Path)` (SQLite, required there) tune it. PostgreSQL and SQLite file databases are supported; in-memory SQLite and Android are not yet.

### Changed
- `index` and `unique` return `IndexDefinition` instead of `void`. Code compiled against 0.3.0 must be recompiled.
- PostgreSQL: after a failed statement, the next statement, commit or savepoint release in the same transaction is refused with a clear `IllegalStateException` ("The transaction was aborted by a failed statement; roll back (or roll back to the savepoint) first", the first failure as cause) instead of server error 25P02. Rolling back to a savepoint clears it.
- PostgreSQL: when a pool is too small for the migration lock and the migrator, a failed run says the pool needs two sessions, in a suppressed note on the error.

### Fixed
- Android: a commit that fails on a deferred foreign key now rolls back instead of leaving the transaction open.
- PostgreSQL: reading `NaN` or `Infinity` from a `numeric` column now fails with an error that names the column and never shows the value; `float` columns still return `NaN`.

### Internal
- Large classes split by responsibility (schema grammars, JDBC session, SQLite table state); public API unchanged. New `codeSize` task lists main files over 500 code lines.

## [0.3.1] - 2026-11-09

### Fixed
- SQLite and Android: `truncate()` and `truncate(List)` failed with a foreign key violation on a
  table whose key is declared `restrictOnDelete()` and refers to its own table, which also broke
  `RefreshDatabase` truncate mode. When a restrict key links listed tables, the deletes now run outside a
  transaction with enforcement switched off, and `pragma foreign_key_check` refuses any new orphan
  before the commit. Other keys keep their cascade and set-null actions.
- PostgreSQL: SQL state 23001 (`restrict_violation`) is now a foreign key violation, with the
  constraint name in `DriverException.error().key()`.

## [0.3.0] - 2026-11-09

### Added
- `Casts.decimalText(precision, scale)` and `decimalText(precision, scale, RoundingMode)`: the strict decimal cast for a text column, without the SQLite 15-digit limit.

- `Casts.decimal(precision, scale)` and `Casts.decimal(precision, scale, RoundingMode)`, with the
  `decimal:P,S` and `decimal:P,S,MODE` cast strings. The strict decimal refuses too many integer
  digits, and refuses extra decimals unless a rounding mode is given.
- `whereContains`, `whereStartsWith` and `whereEndsWith` on the query builder and the model builder,
  with `or`, `Not` and `orNot` forms and a `caseSensitive` flag. The search value is always literal.
- `DriverException.error()`, which returns a `DiwanError` with a stable `DWN-` code, the constraint
  or index name (`key()`) and the columns (`columns()`).
- `TransactionOptions` with `lockWait(Duration)`, `attempts(int)` and `withLockWait` / `withAttempts`,
  and `Connection.transaction(callback, options)`. A lock wait applies to the outermost transaction
  only: PostgreSQL runs `SET LOCAL lock_timeout` after `BEGIN`, and SQLite and Android set
  `busy_timeout` before `BEGIN` and restore it afterwards. A timeout is a concurrency failure, so
  attempts retry it.
- `lock(LockStrength, Duration)` on the query builder and the model builder, a timed row lock for
  one statement on PostgreSQL.
- `lock_wait` connection option (`5s`, `500ms` or milliseconds), also the `busy_timeout` alias on
  SQLite and a `PRAGMA` on Android.
- `sumDecimal(column, scale)` and `sumDecimal(column, scale, RoundingMode)` on the query builder and
  the model builder.
- Driver SPI: `DriverSession` lock-wait methods and `LockWaitGuard`, and `Driver.exactDecimalDigits()`,
  all with defaults, so an existing driver keeps compiling.
- `DriverFailureKind.CHECK_VIOLATION` and `NOT_NULL_VIOLATION`, with the codes `DWN-CST-0003` and
  `DWN-CST-0004`.

- Testing module `org.aristonis:diwan-database-testing`: the `RefreshDatabase` JUnit 5 extension
  (`rollback` and `truncate` modes, migrations once per run) and `DatabaseAssertions` (`assertHas`,
  `assertMissing`, `assertCount`, `assertEmpty`, `assertModelExists`, `assertModelMissing`,
  `assertSoftDeleted`, `assertNotSoftDeleted`).
- `Schema.getTables()`, `getTableListing()`, `getViews()`, `dropAllTables()` and `dropAllViews()`,
  with the `TableInfo` and `ViewInfo` values, and `Migrator.fresh()`.
- `QueryFactory.truncate(List)` and `truncate(List, boolean cascade)`: several tables in one call,
  native on PostgreSQL, emulated on SQLite and Android.
- `Connection.beginJoinedTransaction`, an `@Internal` hook the testing module uses.

### Fixed

- SQLite `truncate` failed when the `sqlite_sequence` table did not exist.

### Changed

- Driver failure messages and query exception messages end with the Diwan error code, such as
  `[DWN-CST-0001 unique violation: users_email_unique (email)]`. The rest of each message is
  unchanged.
- The strict decimal cast refuses a value with more than 15 significant digits on SQLite, where a
  decimal column is a double. The `InvalidCastException` names the column, not the value. For
  longer exact values use a text column with `Casts.decimalText(precision, scale)`. PostgreSQL is
  unchanged.
- `Connection.transaction(callback, int)` is now a default method that delegates to
  `transaction(callback, TransactionOptions.attempts(n))`.

### Known limitations

- On PostgreSQL the `lock_wait` option bounds every lock wait of the session, including migration
  DDL; the migration lock itself is exempt. PgBouncer transaction pooling may reject the `options`
  startup parameter, so use `TransactionOptions.lockWait` there.
- A transaction opened outside Diwan gets no lock wait.
- A timed lock on a locking cursor bounds only the opening of the cursor.
- On SQLite `sumDecimal` is a double rounded to the scale: approximate for very large sums.
- `RefreshDatabase` rollback mode: work on other threads, executors and `@Timeout(SEPARATE_THREAD)`
  commits for real, and `afterCommit` callbacks never fire. Truncate mode must not run under parallel
  JUnit and does not empty tables a test creates itself.
- `dropAllTables` on PostgreSQL leaves types, sequences and functions. On SQLite before 3.37 the
  table listing is built from `sqlite_master`.

## [0.2.0] - 2026-11-08

### Added

- `Collation` and `ColumnDefinition.collation(...)`, on PostgreSQL and SQLite, for create, add and
  change. `Collation.BINARY` is a portable byte order that each grammar maps to its own name, and
  `Collation.of(name)` names a database collation.
- `constrained(table, column, indexName)` and `references(column, indexName)` to name a foreign key.
- `fillAndInsert`, `fillAndInsertOrIgnore` and `fillAndInsertGetId` on the model builder.
- `whereBelongsTo` and `orWhereBelongsTo` on the model builder.
- Keyed `pluck(column, key)` on the model builder, which returns a map.
- `Casts.instant()`, a cast that stores an `Instant` whatever the model's timestamp format.
- `transaction_mode` SQLite option, on JDBC and Android, choosing how a transaction begins:
  `deferred`, `immediate` or `exclusive`.

### Changed

- SQLite accepts the `NO_KEY_UPDATE` and `KEY_SHARE` row locks as no-ops.
- The SQLite table rebuild keeps a column's collation instead of refusing the table.
- `MigrationChecksumException` advises restoring the migration and adding a new one.
  `repairChecksums` is for recovery only.
- Driver failure messages name the recognised kinds and the SQLite result code, such as
  `Database failure (SQL state unknown, vendor code 5): concurrency, SQLITE_BUSY`.
- `busy_timeout` applies to SQLite file databases when it is set.
- A model whose instant timestamp columns carry the instant cast while it uses the TEXT timestamp
  format fails at first use, naming the column.

### Fixed

- `cursorPaginate` ordered by a date or time column. A cursor can now hold `LocalDate` and
  `LocalTime`.
- SQLite commit no longer starts a new transaction after committing. A commit that landed could be
  reported as busy under `immediate` mode.
- A commit failure that may have landed says "commit outcome unknown" in its message.

## [0.1.0] - 2026-11-07

The first release: a database layer for Java 17 and Android. Behaviours to know up front are listed
in the [design choices guide](https://aristonis.org/open-source/diwan-database/docs/main/differences-from-laravel).

### Added

#### Modules and platforms

- `diwan-database` (core), `diwan-database-sqlite`, `diwan-database-pgsql`,
  `diwan-database-eloquent` and `diwan-database-android`. No runtime dependencies.
- One Java 17 JAR, tested on JDK 17, 21 and 25, and checked against the Android 28 API.
- Databases: SQLite, PostgreSQL, and Android's own SQLite on Android 9 (API 28) and later.
- Java modules: `org.aristonis.diwan.database`, `.sqlite`, `.pgsql` and `.eloquent` ship a
  `module-info` that exports only the API; `internal` packages stay closed. The Android module is
  named `org.aristonis.diwan.database.android` in its manifest.
- Package layout: API packages for users, `event` for listeners and events, `exception` for
  failures, `*.grammar` for dialect grammars, and `internal` for implementation classes marked
  `@Internal`.

#### Connections and transactions

- `Connection` with the methods `statement`, `affectingStatement`, `insert`, `update`,
  `delete`, `select`, `selectOne`, `scalar`, `unprepared`, `transaction`, `beginTransaction`,
  `pretend`, `transactionLevel`, `getName` and `getTablePrefix`, with bindings as varargs or a
  list. `selectOne` and `scalar` return `Optional`; rows are unmodifiable maps in select order.
- `ConnectionBuilder` from a `DataSource`, a `JdbcConnectionProvider` or any `Driver`, with table
  prefix, error-message, strict-transaction and cleanup-failure settings.
- `DatabaseManager` with configuration, so application code names a driver instead of importing a
  database module. Configuration comes from `MapConfigSource`, `PropertiesConfigSource`,
  `EnvConfigSource` or a `LayeredConfigSource` of them, with `${...}` interpolation.
- Nested transactions through savepoints, and `TransactionScope` for try-with-resources.
- Retry of the whole transaction on a deadlock, a serialization failure or a lock that is not
  available (PostgreSQL 55P03). A failed commit is never retried, and a connection lost during a
  commit reports `COMMIT_OUTCOME_UNKNOWN`.
- Rollback-only state once the database may have dropped the transaction; after-rollback
  callbacks run deepest first.
- Joining a transaction owned by someone else, such as Spring's, through a savepoint without ending
  it.
- Strict transactions, on by default: the outer connection refuses calls from inside its own
  transaction. `QueryFactory.on(Connection)`, `Schema.on(Connection)` and
  `ModelQuery.on(Connection)` carry a factory into the transaction; another kind of database is
  refused with `IllegalArgumentException`.
- `Connection.session` to hold one physical connection. A session whose rollback failed or whose
  connection was lost is discarded, not handed back.
- Pretend mode that records each statement as a `LoggedQuery`.
- Events: `listen` for executed and failed queries and for transaction begin, commit and rollback,
  the query log (`enableQueryLog`, `getQueryLog`), `totalQueryDuration` and
  `whenQueryingForLongerThan`; migration, manager and connection-established events.

#### Drivers

- JDBC adapter (`JdbcDriver`, `DataSourceConnectionProvider`) with failure classification per
  database family, plain Java values for large objects, arrays and dates, and correct handling of
  pools that hand out connections with auto-commit off.
- `AndroidSqliteDriver` over Android's `SQLiteDatabase`, with transactions, savepoints and the same
  failure kinds as JDBC.
- A driver interface (`Driver`, `DriverSession`, `DriverInfo`, `DriverCapability`,
  `DriverException`, `DriverFailureKind`) for drivers that do not use JDBC, and `DatabaseFamily` and
  `DatabaseVersion` to tell databases and versions apart.
- Dates read through `java.time` by column type. SQLite stores dates as `yyyy-MM-dd HH:mm:ss`, and
  `Instant` and `OffsetDateTime` as UTC with `+00:00`; `Blueprint.instant` stores moments as whole
  microseconds on SQLite and `timestamptz` on PostgreSQL. PostgreSQL `infinity` reads as `MAX` /
  `MIN`.

#### Errors

- `DatabaseException`, the parent of every database, driver, migration and model failure, and
  `EloquentException` under it for models. All exceptions live in
  `org.aristonis.diwan.database.exception` and `org.aristonis.diwan.database.eloquent.exception`.
  Mistakes in the calling code keep the JDK's `IllegalArgumentException` and
  `IllegalStateException`.
- `QueryException`, `UniqueConstraintViolationException`, `ForeignKeyViolationException` and
  `MultipleColumnsSelectedException`. The message shows the database's reason and vendor code;
  binding values are hidden by default (`showBindingsInErrors` to show them), and messages are
  escaped and shortened.
- NaN and infinite numbers are refused before any SQL.

#### Schema builder

- `Schema` and `Blueprint`: `create`, `table`, `drop`, `dropIfExists`, `rename`, `hasTable`,
  `hasColumn`, `indexes`, `foreignKeys`, `withoutForeignKeyConstraints`, `statement` and `pretend`.
- Every common column type, the `unsigned*` and `*Increments` forms, `uuid`, `ulid`,
  `jsonb`, `enumColumn`, `set`, and the helpers `timestamps`, `timestampsTz`, `softDeletes`,
  `rememberToken`, `foreignId`, `foreignUuid`, `foreignUlid` and the `morphs` family.
- Modifiers `nullable`, `defaultValue`, `useCurrent`, `unique`, `index`, `primary`,
  `autoIncrement`, `unsigned`, `comment`, `precision`, `virtualAs` and `storedAs`, and check
  constraints with `check` and `dropCheck`.
- Indexes and keys: `index`, `unique`, `primary`, `foreign` and `foreignId().constrained()`, their
  drops, and `renameIndex`, `dropColumn` and `renameColumn`. A column still used by an index or key
  is refused.
- `ColumnDefinition.change()` redefines a column in full.
- On SQLite, key and column changes run as a table rebuild that keeps rows, indexes, checks,
  generated columns and the auto-increment counter.

#### Migrations

- `Migration` contract and `Migrator` with `run`, `rollback`, `rollbackSteps`, `rollbackBatch`,
  `reset`, `status` and pretend forms; one transaction per migration with its record inside it
  where the database allows; named connections.
- The migrations table (`id`, unique `migration`, `batch`), through `MigrationRepository`.
- `PostgresMigrationLock` on an advisory lock, and a `MigrationLock` hook for others.
- Optional checksums: `Migration.checksum()` and `MigrationChecksum.of(String)`. A run stops
  before anything runs when a recorded and a declared checksum differ;
  `Migrator.repairChecksums(List)` and `clearChecksums()` fix the records.
- Rollback and reset refuse when a record has no migration in the migrator
  (`MissingMigrationsException`); `allowMissingOnRollback()` undoes the known
  migrations and reports the unknown records instead.

#### Seeding

- `Seeder`, `SeedRunner` with `run` and `call`, `SeedContext`, `SeedOptions` and `SeederListener`.

#### Query builder

- `QueryFactory` and `Builder` with methods for select, where (nested, `in`, `null`,
  `between`, `like`, dates, `whereInstantBetween`, `whereIntegerInRaw`, `whereRowValues`), order,
  group, having, limit, aggregates, insert, `insertGetId`, update, increment, delete and truncate;
  `toSql`, `getBindings` and `toRawSql`.
- Joins, subqueries and unions: every join kind and `JoinClause`, `fromSub`, `selectSub`,
  subqueries in where and order, `union` and `unionAll`, `insertUsing`, and update or delete through
  a join.
- `insertOrIgnore`, `upsert` and `updateOrInsert`.
- Row locks: `lockForUpdate()`, `sharedLock()` and `lock(LockStrength[, LockWait])`. SQLite ignores
  the plain locks and refuses the PostgreSQL-only ones.
- Chunking and streaming: `chunk`, `each`, `chunkById`, `lazy`, `lazyById` and the descending
  forms, and `cursor()` returning a `QueryCursor` that streams and must be closed.
- Pagination: `paginate`, `simplePaginate` and `cursorPaginate`. The count of a `distinct` query
  counts distinct rows.

#### Models

- `Model` configured by overridable methods, with a static `ModelQuery` entry per model built from a
  constructor reference: no reflection, so it works with R8 on Android.
- `EloquentBuilder` with finders, creators, chunking, cursors and pages returning models,
  and `ModelCollection`.
- Dirty tracking, fillable and guarded lists, timestamps, and UUID version 7 and ULID keys.
- Scopes: local scopes and global scopes with `addGlobalScope`, `withoutGlobalScope` and
  `withoutGlobalScopes`.
- Soft deletes with `withTrashed`, `onlyTrashed`, `withoutTrashed`, `restore` and `forceDelete`.
- Model events (`retrieved`, `creating`, `created`, `updating`, `updated`, `saving`, `saved`,
  `deleting`, `deleted`, `restoring`, `restored`, `forceDeleting`, `forceDeleted`, `replicating`),
  `ModelObserver`, and `afterCommit` to run a listener once the transaction commits.
- Casts: `int`, `float`, `decimal:N`, `string`, `bool`, `date`, `datetime`, `timestamp`, `json`,
  `array`, enums, the `immutable_*` aliases and user `Cast` classes; `mergeCasts` and `withCasts`.
  Bad stored data throws `InvalidCastException`; it is never read as `null`, `0` or `true`.
- Accessors and mutators with `Attribute`, and `toMap()` / `toJson()` with `hidden`, `visible` and
  `appends`.
- `JsonCodec` with a strict built-in RFC 8259 codec; Jackson or Gson can plug in without a library
  dependency.
- `touches()`, `touchOwners()`, `withoutTouching` and `push()`.

#### Relations

- `hasOne`, `hasMany`, `belongsTo` and `belongsToMany` with `Pivot`, `withPivot`, `wherePivot`,
  `withTimestamps` and `using`.
- Many-to-many writes: `attach`, `detach`, `sync`, `syncWithoutDetaching`, `syncWithPivotValues`,
  `toggle` and `updateExistingPivot`, with `SyncResult`.
- Through relations: `hasOneThrough` and `hasManyThrough`.
- Polymorphic relations: `morphTo`, `morphOne`, `morphMany`, `morphToMany` and `morphedByMany`,
  the `MorphMap`, morph queries and per-type eager loading options.
- One-of-many relations: `latestOfMany`, `oldestOfMany` and `ofMany`.
- Eager loading with `with`, `load` and `loadMissing`, with dot paths, column lists and constraints;
  `preventLazyLoading`.
- Existence filters `has`, `whereHas`, `doesntHave`, `whereRelation` and their `or` forms.
- Aggregates `withCount`, `withSum`, `withAvg`, `withMin`, `withMax`, `withExists` and the `load*`
  forms for models already fetched.
- Writes through a relation: `save`, `create`, `associate`, `dissociate` and `withDefault`;
  `chaperone()` links children to their parent without a query.
- Eager loads drop null keys, split long key lists to stay under the parameter
  limits, and refuse an inexact integer key instead of truncating it.

### Security

- Binding values are hidden from error messages by default.
- Every value is bound as a parameter; `whereIntegerInRaw` refuses anything that is not exactly an
  integer.
- `cursorPaginate` quotes an order column as a name; only a select alias is written as an
  expression.

### Known limitations

- `upsert` needs SQLite 3.24 or later (Android API 30 and later); a right join needs SQLite 3.39.
- `updateOrInsert` reads, then writes, and is not atomic.
- On SQLite a `decimal()` column turns values into floating-point numbers; store exact amounts as
  integer minor units.

[Unreleased]: https://github.com/diwan-dev/diwan-database/compare/v0.7.0...HEAD
[0.7.0]: https://github.com/diwan-dev/diwan-database/compare/v0.6.0...v0.7.0
[0.6.0]: https://github.com/diwan-dev/diwan-database/compare/v0.5.0...v0.6.0
[0.5.0]: https://github.com/diwan-dev/diwan-database/compare/v0.4.0...v0.5.0
[0.4.0]: https://github.com/diwan-dev/diwan-database/compare/v0.3.1...v0.4.0
[0.3.1]: https://github.com/diwan-dev/diwan-database/compare/v0.3.0...v0.3.1
[0.3.0]: https://github.com/diwan-dev/diwan-database/compare/v0.2.0...v0.3.0
[0.2.0]: https://github.com/diwan-dev/diwan-database/compare/v0.1.0...v0.2.0
[0.1.0]: https://github.com/diwan-dev/diwan-database/releases/tag/v0.1.0
