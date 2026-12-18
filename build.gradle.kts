import org.jetbrains.changelog.Changelog
import org.jetbrains.changelog.markdownToHTML
import org.jetbrains.intellij.platform.gradle.TestFrameworkType
import org.jetbrains.intellij.platform.gradle.tasks.GenerateLexerTask
import org.jetbrains.intellij.platform.gradle.tasks.GenerateParserTask

plugins {
    id("java") // Java support
    alias(libs.plugins.intelliJPlatform) // IntelliJ Platform Gradle Plugin
    alias(libs.plugins.changelog) // Gradle Changelog Plugin
    alias(libs.plugins.qodana) // Gradle Qodana Plugin
    alias(libs.plugins.kover) // Gradle Kover Plugin
    alias(libs.plugins.intelliJPlatformGrammarKit) // Grammar-Kit lexer and parser generation, part of the IntelliJ Platform Gradle Plugin
}

group = providers.gradleProperty("pluginGroup").get()
version = providers.gradleProperty("pluginVersion").get()

base {
    archivesName = providers.gradleProperty("pluginName")
}

sourceSets {
    main {
        java {
            srcDirs("src/main/gen")
        }
    }
}

// Set the JVM language level used to build the project.
java {
    toolchain {
        languageVersion = JavaLanguageVersion.of(21)
    }
}


// Configure project's dependencies
repositories {
    mavenLocal()
    mavenCentral()

    // IntelliJ Platform Gradle Plugin Repositories Extension - read more: https://plugins.jetbrains.com/docs/intellij/tools-intellij-platform-gradle-plugin-repositories-extension.html
    intellijPlatform {
        defaultRepositories()
    }

    maven("https://veeva.github.io/vault-api-library/maven")
}

// Dependencies are managed with Gradle version catalog - read more: https://docs.gradle.org/current/userguide/platforms.html#sub:version-catalog
dependencies {
    testImplementation(libs.junit)
    testImplementation(libs.junitParams)

    // IntelliJ Platform Gradle Plugin Dependencies Extension - read more: https://plugins.jetbrains.com/docs/intellij/tools-intellij-platform-gradle-plugin-dependencies-extension.html
    intellijPlatform {
        create(providers.gradleProperty("platformType"), providers.gradleProperty("platformVersion"))

        // Plugin Dependencies. Uses `platformBundledPlugins` property from the gradle.properties file for bundled IntelliJ Platform plugins.
        bundledPlugins(providers.gradleProperty("platformBundledPlugins").map { it.split(',') })

        // Plugin Dependencies. Uses `platformPlugins` property from the gradle.properties file for plugin from JetBrains Marketplace.
        plugins(providers.gradleProperty("platformPlugins").map { it.split(',') })

        pluginVerifier()
        zipSigner()
        testFramework(TestFrameworkType.Platform)
        bundledPlugin("com.intellij.java")
    }
    implementation("com.veeva.vault:vapil:26.3.0") {
        exclude(group = "org.jetbrains.kotlin", module = "kotlin-stdlib-common")
        exclude(group = "org.slf4j", module = "slf4j-api")
        exclude(group = "org.apache.logging.log4j", module = "log4j-slf4j2-impl")
        exclude(group = "org.apache.logging.log4j", module = "log4j-api")
        exclude(group = "org.apache.logging.log4j", module = "log4j-core")
    }
    implementation("com.fasterxml.jackson.core:jackson-core:2.22.1")
    implementation("com.fasterxml.jackson.dataformat:jackson-dataformat-properties:2.22.1")
    implementation("com.fasterxml.jackson.dataformat:jackson-dataformat-xml:2.22.1")
    implementation("org.json:json:20261213")
    implementation("org.xerial:sqlite-jdbc:3.55.0.0")
    implementation("com.opencsv:opencsv:5.12.0")
    implementation("org.jfree:jfreechart:1.5.6")
}

// Configure IntelliJ Platform Gradle Plugin - read more: https://plugins.jetbrains.com/docs/intellij/tools-intellij-platform-gradle-plugin-extension.html
intellijPlatform {
    // Names the zip folder, jar and sandbox directory without spaces; the name users see stays "Vault Toolbox"
    projectName = providers.gradleProperty("pluginName")

    pluginConfiguration {
        id = providers.gradleProperty("pluginGroup")
        name = "Vault Toolbox"
        version = providers.gradleProperty("pluginVersion")

        // Extract the <!-- Plugin description --> section from README.md and provide for the plugin's manifest
        description = providers.fileContents(layout.projectDirectory.file("README.md")).asText.map {
            val start = "<!-- Plugin description -->"
            val end = "<!-- Plugin description end -->"

            with(it.lines()) {
                if (!containsAll(listOf(start, end))) {
                    throw GradleException("Plugin description section not found in README.md:\n$start ... $end")
                }
                subList(indexOf(start) + 1, indexOf(end)).joinToString("\n").let(::markdownToHTML)
            }
        }

        val changelog = project.changelog // local variable for configuration cache compatibility
        // Get the latest available change notes from the changelog file
        changeNotes = providers.gradleProperty("pluginVersion").map { pluginVersion ->
            with(changelog) {
                renderItem(
                    (getOrNull(pluginVersion) ?: getUnreleased())
                        .withHeader(false)
                        .withEmptySections(false),
                    Changelog.OutputType.HTML,
                )
            }
        }

        ideaVersion {
            sinceBuild = providers.gradleProperty("pluginSinceBuild")
            untilBuild = provider { null } // No upper bound, as JetBrains recommends for 2024.3+
        }

        vendor {
            name = providers.gradleProperty("pluginVendorName")
            email = providers.gradleProperty("pluginVendorEmail")
            url = providers.gradleProperty("pluginVendorUrl")
        }
    }

    signing {
        certificateChain = providers.environmentVariable("CERTIFICATE_CHAIN")
        privateKey = providers.environmentVariable("PRIVATE_KEY")
        password = providers.environmentVariable("PRIVATE_KEY_PASSWORD")
    }

    publishing {
        token = providers.environmentVariable("PUBLISH_TOKEN")
        // The pluginVersion is based on the SemVer (https://semver.org) and supports pre-release labels, like 2.1.7-alpha.3
        // Specify pre-release label to publish the plugin in a custom Release Channel automatically. Read more:
        // https://plugins.jetbrains.com/docs/intellij/deployment.html#specifying-a-release-channel
        channels = providers.gradleProperty("pluginVersion").map { listOf(it.substringAfter('-', "").substringBefore('.').ifEmpty { "default" }) }
    }

    pluginVerification {
        ides {
            create(providers.gradleProperty("platformType"), providers.gradleProperty("platformVersion"))
            val installedIntelliJ = file("/Applications/IntelliJ IDEA.app/Contents")
            if (installedIntelliJ.exists()) {
                local(installedIntelliJ) // Also verify against the IntelliJ IDEA installed on this machine, when there is one
            }
            latest() // Newest IntelliJ release, since there is no until-build to stop users installing on it
        }
    }
}

// Configure Gradle Changelog Plugin - read more: https://github.com/JetBrains/gradle-changelog-plugin
changelog {
    groups.empty()
    repositoryUrl = providers.gradleProperty("pluginRepositoryUrl")
}

// Configure Gradle Kover Plugin - read more: https://github.com/Kotlin/kotlinx-kover#configuration
kover {
    reports {
        total {
            xml {
                onCheck = true
            }
        }
    }
}


tasks {
    wrapper {
        gradleVersion = providers.gradleProperty("gradleVersion").get()
    }

    // Test-only fix: the IntelliJ Platform test sandbox bundles both a
    // log4j-to-slf4j (Log4j2 API -> SLF4J) and a log4j-slf4j2-impl
    // (SLF4J -> Log4j2) bridge on the test runtime. Any plain unit test that
    // calls org.slf4j.LoggerFactory.getLogger(...) (every core/ class here
    // does, via a `private static final Logger logger` field) resolves to
    // the log4j-slf4j2-impl provider, which refuses to initialize once it
    // detects Log4j2's own LogManager is itself routed back through SLF4J
    // (a circular bridge) - see org.apache.logging.slf4j.Log4jLoggerFactory
    // #validateContext. Forcing Log4j2's LoggerContextFactory to the plain,
    // dependency-free SimpleLoggerContextFactory (always bundled in
    // log4j-api) breaks that circularity so core/ unit tests can log
    // normally. This has no effect on `src/main` code or runtime plugin
    // behavior; it only applies to the `test` task's forked JVM.
    test {
        systemProperty("log4j2.loggerContextFactory", "org.apache.logging.log4j.simple.SimpleLoggerContextFactory")

        // Forward `-Dgolden.update=true` from the Gradle invocation into the
        // forked test JVM. Gradle's own `-D` only sets a system property on
        // the Gradle daemon/CLI process, not on the separate JVM that runs
        // the tests, so without this the golden recorder could never be
        // switched into record mode from the command line.
        systemProperty("golden.update", providers.systemProperty("golden.update").getOrElse("false"))
    }

    publishPlugin {
        dependsOn(patchChangelog)
    }

    composedJar {
        archiveBaseName = providers.gradleProperty("pluginName")
    }

    withType<GenerateParserTask> {
        sourceFile.set(file("src/main/java/com/veeva/vault/toolbox/intellij/language/Mdl.bnf"))
        targetRootOutputDir.set(file("src/main/gen"))
        // The lexer shares src/main/gen, and purging there deletes MdlLexer.java
        purgeOldFiles.set(false)
    }

    withType<GenerateLexerTask> {
        sourceFile.set(file("src/main/java/com/veeva/vault/toolbox/intellij/language/Mdl.flex"))
        targetRootOutputDir.set(file("src/main/gen"))
        packageName.set("com.veeva.vault.toolbox.intellij.language")
    }
}

intellijPlatformTesting {
    runIde {
        register("runIdeForUiTests") {
            task {
                jvmArgumentProviders += CommandLineArgumentProvider {
                    listOf(
                        "-Drobot-server.port=8082",
                        "-Dide.mac.message.dialogs.as.sheets=false",
                        "-Djb.privacy.policy.text=<!--999.999-->",
                        "-Djb.consents.confirmation.enabled=false",
                    )
                }
            }

            plugins {
                robotServerPlugin()
            }
        }
    }
}

// End of file

