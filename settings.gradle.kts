plugins {
    // Downloads a JDK into ~/.gradle/jdks when the toolchain version the build needs is not installed locally.
    id("org.gradle.toolchains.foojay-resolver-convention") version "1.0.0"
}

rootProject.name = "structurizr-idea-plugin"
