<p align="center"><img src="assets/logo/diwan-database.svg" alt="Diwan Database logo" width="128"></p>

<p align="center">
  <a href="https://github.com/diwan-dev/diwan-database/actions/workflows/ci.yml"><img src="https://github.com/diwan-dev/diwan-database/actions/workflows/ci.yml/badge.svg" alt="Build"></a>
  <a href="https://central.sonatype.com/artifact/org.aristonis/diwan-database"><img src="https://img.shields.io/maven-central/v/org.aristonis/diwan-database?label=Maven%20Central" alt="Maven Central"></a>
  <a href="https://central.sonatype.com/artifact/org.aristonis/diwan-database"><img src="https://api.scarf.sh/v2/packages/Aristonis/38feb6f4-49b9-4585-95b3-bd1d102da89b/downloads-badge" alt="Maven Central downloads (core module)"></a>
  <a href="https://github.com/diwan-dev/diwan-database/releases/latest"><img src="https://img.shields.io/github/v/release/diwan-dev/diwan-database?label=release" alt="Latest release"></a>
  <a href="https://github.com/diwan-dev/diwan-database/releases"><img src="https://img.shields.io/github/downloads/diwan-dev/diwan-database/total?label=GitHub%20downloads" alt="GitHub downloads"></a>
  <a href="https://github.com/diwan-dev/diwan-database/stargazers"><img src="https://img.shields.io/github/stars/diwan-dev/diwan-database?style=flat" alt="GitHub stars"></a>
  <a href="https://javadoc.io/doc/org.aristonis/diwan-database"><img src="https://javadoc.io/badge2/org.aristonis/diwan-database/javadoc.svg" alt="Javadoc"></a>
  <a href="https://github.com/diwan-dev/diwan-database/commits"><img src="https://img.shields.io/github/last-commit/diwan-dev/diwan-database" alt="Last commit"></a>
  <a href="https://github.com/diwan-dev/diwan-database/issues"><img src="https://img.shields.io/github/issues/diwan-dev/diwan-database" alt="Open issues"></a>
  <a href="https://github.com/diwan-dev/diwan-database/graphs/contributors"><img src="https://img.shields.io/github/contributors/diwan-dev/diwan-database" alt="Contributors"></a>
  <a href="LICENSE"><img src="https://img.shields.io/badge/license-MIT-blue" alt="License: MIT"></a>
  <img src="https://img.shields.io/badge/Java-17%2B-orange" alt="Java 17+">
  <img src="https://img.shields.io/badge/Android-API%2028%2B-3DDC84" alt="Android API 28+">
  <a href="https://aristonis.org/open-source/diwan-database/docs/main/home"><img src="https://img.shields.io/badge/docs-site-indigo" alt="Docs"></a>
</p>

# Diwan Database

Diwan Database is a database layer for Java. It uses Java's own idioms (`Optional`,
`java.time`, try-with-resources, unchecked exceptions).

It covers a connection with nested transactions and savepoints, a schema builder, a query builder,
migrations, and models with relations. It has no runtime dependency.

## Modules

| Module | Adds |
|---|---|
| `diwan-database` | Connection, JDBC adapter, schema and query builders, migrator. |
| `diwan-database-sqlite` | The SQLite grammars. |
| `diwan-database-pgsql` | The PostgreSQL grammars and the migration lock. |
| `diwan-database-eloquent` | Models, relations, eager loading, scopes and soft deletes. |
| `diwan-database-android` | A driver over Android's own `SQLiteDatabase`. |

`diwan-database` brings in `diwan-collections` and `diwan-contracts`; no extra dependency lines are needed.

All of them are published as `org.aristonis:<module>:0.7.0`.

```kotlin
implementation("org.aristonis:diwan-database:0.7.0")
implementation("org.aristonis:diwan-database-sqlite:0.7.0")   // or -pgsql, plus the PostgreSQL JDBC driver
implementation("org.aristonis:diwan-database-eloquent:0.7.0") // optional
```

```xml
<dependency>
  <groupId>org.aristonis</groupId>
  <artifactId>diwan-database</artifactId>
  <version>0.7.0</version>
</dependency>
```

## Platforms

- Java 17 or later. The JAR is plain Java 17 bytecode, tested on JDK 17, 21 and 25.
- Android 9 (API 28) or later, through `diwan-database-android`. The build checks the core against
  the Android 28 API.
- Spring, through a `JdbcConnectionProvider` that reports Spring's transaction, so Diwan nests
  inside it with savepoints instead of committing it.
- Databases: SQLite, PostgreSQL and Android's SQLite.

## Quick start

```java
// Configuration names the driver, so this code never imports a SQLite or PostgreSQL class.
DatabaseManager manager = DatabaseManager.builder()
        .config(DatabaseConfig.from(MapConfigSource.of(Map.of(
                "database.default", "main",
                "database.connections.main.driver", "sqlite",
                "database.connections.main.database", "app.db"))))
        .connector(new SQLiteConnector())
        .build();

// Migration: run what is pending, one transaction per migration.
manager.migrator("main").add(new CreateUsersTable()).build().run();

// Query builder.
QueryFactory db = manager.query();
db.table("users").insert(Map.of("email", "ada@example.com"));
Rows rows = db.table("users")
        .where("email", "like", "%@example.com")
        .orderByDesc("id")
        .get();

// Model: one class per table, no reflection or annotations.
public final class User extends Model {
    public static final ModelQuery<User> query = ModelQuery.of(User.class, User::new);

    @Override
    protected List<String> fillable() {
        return List.of("name", "email");
    }
}
User ada = User.query.on(db).create(Map.of("name", "Ada", "email", "ada@example.com"));
```

Switching to PostgreSQL changes the `driver` and adds a host in the configuration, and registers
`PostgresConnector`. Nothing else changes. Without a manager, build a `Connection` and take the
factories from the grammar module: `SQLiteQuery.of(connection)`, `SQLiteSchema.of(connection)`,
`PostgresQuery.of(connection)`, `PostgresSchema.of(connection)`.

Inside a transaction, pass the connection you were handed (`tx`) to everything the work calls. The
outer connection refuses calls from inside its own transaction, because they would run outside it.
Always open a cursor in try-with-resources: one that is neither read to the end nor closed keeps
its connection.

## Documentation

The guides live at <https://aristonis.org/open-source/diwan-database/docs/main/home>.

| Guide | Covers |
|---|---|
| [Connections](https://aristonis.org/open-source/diwan-database/docs/main/connections-and-transactions) | Running SQL, transactions, pretend mode, the manager. |
| [Query builder](https://aristonis.org/open-source/diwan-database/docs/main/query-builder) | Reads, writes, joins, pagination, cursors. |
| [Schema](https://aristonis.org/open-source/diwan-database/docs/main/schema-builder) | Tables, columns, indexes, checks, `change()`. |
| [Migrations](https://aristonis.org/open-source/diwan-database/docs/main/migrations) | The migrator, rollback, status, locks. |
| [Models](https://aristonis.org/open-source/diwan-database/docs/main/models) | Casts, accessors, events, scopes. |
| [Relations](https://aristonis.org/open-source/diwan-database/docs/main/relations) | Has-many, many-to-many, morph, eager loading. |
| [Android](https://aristonis.org/open-source/diwan-database/docs/main/android) | The driver, R8, thread rules. |
| [Design choices](https://aristonis.org/open-source/diwan-database/docs/main/differences-from-laravel) | Behaviours to know up front. |
| [Errors](https://aristonis.org/open-source/diwan-database/docs/main/errors-and-exceptions) | Exception types and how to handle them. |

In this repository, `docs/` holds the living behavior pages, the requirements, the design and the
decision records:

- [System design](docs/architecture/system-design.md) and [connection design](docs/architecture/connection-design.md)
- Behavior: [connection](docs/behavior/connection/README.md), [schema](docs/behavior/schema/README.md),
  [query](docs/behavior/query/README.md), [migrations](docs/behavior/migrations/README.md),
  [migrator](docs/behavior/migrator/README.md), [models](docs/behavior/eloquent/README.md)
- [Decision records](docs/adr/)
- [Documentation standard](docs/documentation-standard.md)

## For coding agents

The [`ai/`](ai/README.md) folder has an `AGENTS.md` rules file and one skill per task (usage, query
builder, migrations, models and relations, Android, reporting an issue). Copy them into your
project so an agent writes correct Diwan code. The same material is at
<https://aristonis.org/open-source/diwan-database/docs/main/overview>.

## Security

Report a vulnerability privately through [GitHub private vulnerability reporting](https://github.com/diwan-dev/diwan-database/security/advisories/new), never as a public issue. See [SECURITY.md](SECURITY.md).

## Project

- [Changelog](CHANGELOG.md) and [releases](https://github.com/diwan-dev/diwan-database/releases)
- [Roadmap](ROADMAP.md): what is planned next
- License: MIT, see [LICENSE](LICENSE).
- Contributing: see [CONTRIBUTING.md](CONTRIBUTING.md) and the [code of conduct](CODE_OF_CONDUCT.md). Build and test with `./gradlew check`; Javadoc and docs follow the
  [documentation standard](docs/documentation-standard.md).

## Notes

AI AGENT (claude) help to build this and write code
