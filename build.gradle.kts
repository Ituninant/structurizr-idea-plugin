import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    id("java")
    id("org.jetbrains.kotlin.jvm") version "2.4.20"
    id("org.jetbrains.intellij.platform") version "2.19.0"
}

group = providers.gradleProperty("pluginGroup").get()
version = providers.gradleProperty("pluginVersion").get()

// Bytecode level 21: loads in IDEs from 2024.2 onwards (2026.x runs on JBR 25, which is fine with 21).
// The build itself may run on any newer JDK; a missing JDK 21 is downloaded by Gradle (see settings.gradle.kts).
java {
    sourceCompatibility = JavaVersion.VERSION_21
    targetCompatibility = JavaVersion.VERSION_21
}

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_21)
        freeCompilerArgs.add("-Xjdk-release=21")
    }
}

// --- IntelliJ Platform dependency --------------------------------------------------------------
// The IDE archives are large and are served slowly (or not at all) from some networks, so the build prefers
// an IDE that is already installed on the machine. Set `platformLocalPath` in gradle.properties to name one
// explicitly; otherwise the usual macOS install locations are checked, and the IntelliJ Maven repository is
// used as a last resort.

val platformVersion: String = providers.gradleProperty("platformVersion").get()

fun ideVersion(appDirectory: File): String? = runCatching {
    Regex("\"version\"\\s*:\\s*\"([^\"]+)\"")
        .find(File(appDirectory, "Contents/Resources/product-info.json").readText())
        ?.groupValues?.get(1)
}.getOrNull()

fun findLocalIde(): File? {
    val home = System.getProperty("user.home")
    val candidates = buildList {
        providers.gradleProperty("platformLocalPath").orNull?.let { add(File(it)) }
        addAll(
            listOf(
                "/Applications/IntelliJ IDEA CE.app",
                "/Applications/IntelliJ IDEA.app",
                "$home/Applications/IntelliJ IDEA CE.app",
                "$home/Applications/IntelliJ IDEA.app",
            ).map(::File),
        )
    }
    return candidates.firstOrNull { it.isDirectory && ideVersion(it) == platformVersion }
}

repositories {
    mavenCentral()

    // IntelliJ Platform Gradle Plugin Repositories Extension -> https://plugins.jetbrains.com/docs/intellij/tools-intellij-platform-gradle-plugin-repositories-extension.html
    intellijPlatform {
        defaultRepositories()
        // JetBrains Runtime for the sandbox IDE and tests: multi-OS archives do not bundle it.
        jetbrainsRuntime()
    }
}

dependencies {
    testImplementation("junit:junit:4.13.2")

    // IntelliJ Platform Gradle Plugin Dependencies Extension -> https://plugins.jetbrains.com/docs/intellij/tools-intellij-platform-gradle-plugin-dependencies-extension.html
    intellijPlatform {
        val localIde = findLocalIde()
        if (localIde != null) {
            logger.lifecycle("Using the locally installed IDE as the IntelliJ Platform: $localIde")
            local(localIde.absolutePath)
        } else {
            // The multi-OS archive from the IntelliJ Maven repository, not the installer from
            // download.jetbrains.com (that CDN is unavailable from some networks).
            intellijIdea(platformVersion) {
                useInstaller = false
            }
        }
    }
}

// IntelliJ Platform Gradle Plugin Extension -> https://plugins.jetbrains.com/docs/intellij/tools-intellij-platform-gradle-plugin-extension.html
intellijPlatform {
    pluginConfiguration {
        name.set(providers.gradleProperty("pluginName"))
        version.set(providers.gradleProperty("pluginVersion"))

        ideaVersion {
            sinceBuild.set(providers.gradleProperty("pluginSinceBuild"))
        }
    }
}

tasks {
    // No GUI forms in this plugin, so there is nothing to instrument; the task only needs an extra download.
    listOf("instrumentCode", "instrumentTestCode").forEach { name ->
        named(name) {
            enabled = false
        }
    }

    // No settings dialog yet, so there is nothing to index.
    named("buildSearchableOptions") {
        enabled = false
    }
}
