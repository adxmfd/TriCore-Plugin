plugins {
    // Auto-provisions the Java 25 toolchain so `./gradlew build` works even if only
    // an older JDK is installed locally (Gradle downloads the right JDK on demand).
    id("org.gradle.toolchains.foojay-resolver-convention") version "1.0.0"
}

rootProject.name = "TriCore"
