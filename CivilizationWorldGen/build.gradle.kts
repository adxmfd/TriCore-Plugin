plugins {
    java
}

group = "com.civworld"
version = "0.1.1"

java {
    // Paper 26.2 runs on Java 25; Gradle provisions this toolchain automatically.
    toolchain {
        languageVersion.set(JavaLanguageVersion.of(25))
    }
}

repositories {
    mavenCentral()
    maven("https://repo.papermc.io/repository/maven-public/") // Paper API
}

dependencies {
    // Provided by the server at runtime — compile against it only. Same build TriCore targets.
    compileOnly("io.papermc.paper:paper-api:26.2.build.112-stable")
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
    archiveBaseName.set("CivilizationWorldGen")
}
