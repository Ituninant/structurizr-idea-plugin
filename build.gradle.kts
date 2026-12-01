import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    id("java")
    id("org.jetbrains.kotlin.jvm") version "2.4.20"
    id("org.jetbrains.intellij.platform") version "2.19.0"
}

group = providers.gradleProperty("pluginGroup").get()
version = providers.gradleProperty("pluginVersion").get()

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

    intellijPlatform {
        defaultRepositories()
        jetbrainsRuntime()
    }
}

dependencies {
    testImplementation("junit:junit:4.13.2")

    intellijPlatform {
        val localIde = findLocalIde()
        if (localIde != null) {
            logger.lifecycle("Using the locally installed IDE as the IntelliJ Platform: $localIde")
            local(localIde.absolutePath)
        } else {
            intellijIdea(platformVersion) {
                useInstaller = false
            }
        }
    }
}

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
    listOf("instrumentCode", "instrumentTestCode").forEach { name ->
        named(name) {
            enabled = false
        }
    }

    named("buildSearchableOptions") {
        enabled = false
    }
}
