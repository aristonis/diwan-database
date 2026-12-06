plugins {
    id("diwan.java-library")
}

description = "Diwan Database PostgreSQL: the PostgreSQL query and schema grammars, the connector and the migration lock."

dependencies {
    api(project(":core"))
    testImplementation("org.postgresql:postgresql:42.7.5")
    testImplementation("com.zaxxer:HikariCP:5.1.0")
}

// HikariCP checks a connection idle for over 500 ms before handing it out and silently replaces a dead
// one; the lost-connection tests need the library's own retry to meet the dead connection instead.
tasks.withType<Test>().configureEach {
    systemProperty("com.zaxxer.hikari.aliveBypassWindowMs", "600000")
}
