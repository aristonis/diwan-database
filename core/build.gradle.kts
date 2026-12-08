plugins {
    id("diwan.java-library")
}

description = "Diwan Database core: connections and transactions, the JDBC adapter, the query and schema builders, and migrations."

dependencies {
    // An api dependency, because collection types appear in core's public signatures (Rows,
    // QueryCursor, pluck). The version lives in gradle.properties.
    api("org.aristonis:diwan-collections:${property("diwanCollectionsVersion")}")

    // An api dependency, because contract types (Arrayable) appear in core's public signatures (Row).
    // The version lives in gradle.properties.
    api("org.aristonis:diwan-contracts:${property("diwanContractsVersion")}")

    // Migrator behaviour is tested against real SQLite DDL; core's main code never sees the module.
    testImplementation(project(":sqlite"))
}
