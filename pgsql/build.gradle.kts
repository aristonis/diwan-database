plugins {
    id("diwan.java-library")
    `java-test-fixtures`
}

description = "Diwan Database PostgreSQL: the PostgreSQL query and schema grammars, the connector and the migration lock."

dependencies {
    api(project(":core"))
    testFixturesImplementation(platform("org.junit:junit-bom:6.1.3"))
    testFixturesImplementation("org.junit.jupiter:junit-jupiter-api")
    // dataSource() returns the driver's PGSimpleDataSource, so the driver is part of the fixture's API.
    testFixturesApi("org.postgresql:postgresql:42.7.14")
    testImplementation("org.postgresql:postgresql:42.7.14")
    testImplementation("com.zaxxer:HikariCP:5.1.0")
}

// HikariCP checks a connection idle for over 500 ms before handing it out and silently replaces a dead
// one; the lost-connection tests need the library's own retry to meet the dead connection instead.
tasks.withType<Test>().configureEach {
    systemProperty("com.zaxxer.hikari.aliveBypassWindowMs", "600000")
}

// Test helpers never ship. The publish plugin adds the fixture sources variant only after
// evaluation, so the skips run then.
afterEvaluate {
    val javaComponent = components["java"] as AdhocComponentWithVariants
    listOf("testFixturesApiElements", "testFixturesRuntimeElements", "testFixturesSourcesElements").forEach {
        javaComponent.withVariantsFromConfiguration(configurations[it]) { skip() }
    }
}
