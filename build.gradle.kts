plugins {
    java
}

group = "com.tricore"
version = "4.12.0"

java {
    // Paper 26.2 runs on Java 25; Gradle provisions this toolchain automatically.
    toolchain {
        languageVersion.set(JavaLanguageVersion.of(25))
    }
}

repositories {
    mavenCentral()
    maven("https://repo.papermc.io/repository/maven-public/")   // Paper API
    maven("https://repo.opencollab.dev/main/")                  // Floodgate API
    maven("https://maven.enginehub.org/repo/")                  // WorldGuard / WorldEdit
    maven("https://repo.dmulloy2.net/repository/public/")       // ProtocolLib
}

dependencies {
    // Provided by the server at runtime — compile against them only.
    compileOnly("io.papermc.paper:paper-api:26.2.build.112-stable")
    compileOnly("org.geysermc.floodgate:api:2.2.5-SNAPSHOT")
    // Compiled against; supplied at runtime via plugin.yml `libraries:` (Paper downloads these,
    // resolving their transitive dependencies from Maven Central automatically).
    compileOnly("org.xerial:sqlite-jdbc:3.47.1.0")
    // JDA drives TriCore's own Discord bot (Discord-based login). Pinned to the 5.x line for a
    // stable, well-known API. The bot token is read from a .env file, never from config.yml.
    compileOnly("net.dv8tion:JDA:5.6.1")
    // log4j-core is the server's logging backend (Paper provides it at runtime). We compile against
    // it to attach a console appender that mirrors console output to a Discord channel.
    compileOnly("org.apache.logging.log4j:log4j-core:2.26.0")
    // LuckPerms API for Discord role -> group sync (optional; softdepend in plugin.yml).
    compileOnly("net.luckperms:api:5.4")
    // MySQL/MariaDB backend (optional, selected by storage.type: mysql). Supplied at runtime via
    // plugin.yml `libraries:` when that backend is used; MariaDB's driver speaks the MySQL protocol.
    compileOnly("com.zaxxer:HikariCP:5.1.0")
    compileOnly("org.mariadb.jdbc:mariadb-java-client:3.4.1")
    // Region-gated /trade (optional; WorldGuard is a runtime softdepend, provided by the server — NOT
    // downloaded via plugin.yml libraries). isTransitive=false pulls only the WG/WE API jars, avoiding
    // their strict guava/gson (etc.) version pins clashing with Paper — all provided at runtime anyway.
    // -core holds WorldGuard/RegionContainer/query types; -bukkit holds BukkitAdapter.
    compileOnly("com.sk89q.worldguard:worldguard-bukkit:7.0.18") { isTransitive = false }
    compileOnly("com.sk89q.worldguard:worldguard-core:7.0.18") { isTransitive = false }
    compileOnly("com.sk89q.worldedit:worldedit-bukkit:7.4.0") { isTransitive = false }
    compileOnly("com.sk89q.worldedit:worldedit-core:7.4.0") { isTransitive = false }
    // ProtocolLib — optional (softdepend). Used only for the packet-based color-changing Core beacon beam;
    // all usage is guarded so the plugin runs fine when ProtocolLib is absent.
    compileOnly("com.comphenix.protocol:ProtocolLib:5.3.0")

    // Unit tests (JUnit 5) over the pure logic.
    testImplementation("org.junit.jupiter:junit-jupiter:5.11.3")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
}

// Tests need the provided (compileOnly) APIs on their classpath too, so classes that merely reference
// Paper/JDA types link when a pure static method on them is exercised.
configurations.named("testImplementation") {
    extendsFrom(configurations.compileOnly.get())
}

tasks.named<Test>("test") {
    useJUnitPlatform()
}

tasks.withType<JavaCompile>().configureEach {
    options.encoding = "UTF-8"
    options.release.set(25)
}

tasks.processResources {
    val props = mapOf("version" to project.version.toString())
    inputs.properties(props)
    filesMatching("plugin.yml") {
        expand(props)
    }
}

tasks.named<Jar>("jar") {
    archiveBaseName.set("TriCore")
}
