plugins {
    id("diwan.java-library")
}

description = "Diwan Database core: connections and transactions, the JDBC adapter, the query and schema builders, and migrations."

dependencies {
    // An api dependency, because collection types appear in core's public signatures (Rows,
    // QueryCursor, pluck). Keep the version equal to the one in diwan-collections' gradle.properties.
    api("org.aristonis:diwan-collections:0.1.0-SNAPSHOT")

    // An api dependency, because contract types (Arrayable) appear in core's public signatures (Row).
    // Keep the version equal to the one in diwan-contracts' gradle.properties.
    api("org.aristonis:diwan-contracts:0.1.0-SNAPSHOT")

    // Migrator behaviour is tested against real SQLite DDL; core's main code never sees the module.
    testImplementation(project(":sqlite"))
}
