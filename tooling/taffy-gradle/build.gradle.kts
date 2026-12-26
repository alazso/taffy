import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    `kotlin-dsl`
    `maven-publish`
}

description = "Gradle convention plugins shared by the so.alaz plugins"

// Gradle loads these plugins into its own JVM, so a build that applies them runs Gradle on Java 25.
kotlin {
    jvmToolchain(25)
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_25)
        freeCompilerArgs.add("-Xjdk-release=25")
    }
}

tasks.withType<JavaCompile>().configureEach {
    options.release.set(25)
}

dependencies {
    implementation(libs.shadow.gradle.plugin)
    implementation(libs.foojay.resolver)
    implementation(libs.snakeyaml.engine)

    testImplementation(gradleTestKit())
    testImplementation(alaz.junit.jupiter)
    testImplementation(alaz.assertj.core)
    testRuntimeOnly(alaz.junit.platform.launcher)
}

val generatedSourcesDirectory: Provider<Directory> =
    layout.buildDirectory.dir("generated/sources/taffyBuild/kotlin/main")

val paperFloor: String = providers.fileContents(rootProject.layout.projectDirectory.file("../gradle.properties"))
    .asText.get().lineSequence().first { it.startsWith("taffy.paperFloor=") }.substringAfter('=').trim()

val generateTaffyBuild = tasks.register("generateTaffyBuild") {
    val taffyVersion = project.version.toString()
    val paperFloorVersion = paperFloor
    val outputDirectory = generatedSourcesDirectory
    inputs.property("version", taffyVersion)
    inputs.property("paperFloor", paperFloorVersion)
    outputs.dir(outputDirectory)
    doLast {
        val source = listOf(
            "package so.alaz.taffy.gradle",
            "",
            "/** Generated from gradle.properties at build time. Do not edit. */",
            "internal object TaffyBuild {",
            "    const val VERSION: String = \"$taffyVersion\"",
            "    const val PAPER_FLOOR: String = \"$paperFloorVersion\"",
            "}",
            ""
        ).joinToString("\n")
        val file = outputDirectory.get().file("so/alaz/taffy/gradle/TaffyBuild.kt").asFile
        file.parentFile.mkdirs()
        file.writeText(source)
    }
}

kotlin.sourceSets.named("main") {
    kotlin.srcDir(generateTaffyBuild)
}

tasks.withType<Jar>().configureEach {
    from(rootProject.layout.projectDirectory.file("../LICENSE")) {
        into("META-INF")
    }
}

val testRepository: Provider<Directory> = rootProject.layout.buildDirectory.dir("test-repo")

tasks.withType<Test>().configureEach {
    useJUnitPlatform()
    testLogging {
        events("passed", "skipped", "failed")
    }
    dependsOn(":taffy-catalog:publishCatalogPublicationToTestRepository")
    inputs.file(rootProject.layout.projectDirectory.file("../gradle/libs.versions.toml"))
        .withPropertyName("publishedCatalog").withPathSensitivity(PathSensitivity.NONE)
    inputs.file(rootProject.layout.projectDirectory.file("taffy-catalog/build.gradle.kts"))
        .withPropertyName("catalogBuildScript").withPathSensitivity(PathSensitivity.NONE)
    inputs.file(rootProject.layout.projectDirectory.file("../gradle.properties"))
        .withPropertyName("taffyProperties").withPathSensitivity(PathSensitivity.NONE)
    val repositoryUri = testRepository.map { it.asFile.toURI().toString().trimEnd('/') + "/" }
    jvmArgumentProviders.add(CommandLineArgumentProvider { listOf("-Dtaffy.testRepository=" + repositoryUri.get()) })
    // A test builds and publishes copies of these runtime modules in its own directory.
    val taffyRoot = rootProject.layout.projectDirectory.dir("..")
    inputs.files(
        taffyRoot.file("taffy-platform/build.gradle.kts"),
        taffyRoot.dir("taffy-platform/src/main"),
        taffyRoot.file("taffy-metrics/build.gradle.kts"),
        taffyRoot.dir("taffy-metrics/src/main"),
        taffyRoot.file("taffy-config/build.gradle.kts"),
        taffyRoot.dir("taffy-config/src/main"),
        taffyRoot.file("taffy-comficonf/build.gradle.kts"),
        taffyRoot.dir("taffy-comficonf/src/main"),
        taffyRoot.file("taffy-gui/build.gradle.kts"),
        taffyRoot.dir("taffy-gui/src/main"),
        taffyRoot.file("taffy-hooks/build.gradle.kts"),
        taffyRoot.dir("taffy-hooks/src/main"),
    ).withPropertyName("shadedModules").withPathSensitivity(PathSensitivity.RELATIVE)
    // A test applies this script of Taffy's own build to a build in its own directory.
    inputs.file(taffyRoot.file("gradle/skip-published-releases.gradle.kts"))
        .withPropertyName("skipPublishedReleases").withPathSensitivity(PathSensitivity.NONE)
    // A test runs these scripts and reads the workflows that call them.
    inputs.dir(taffyRoot.dir(".github/scripts"))
        .withPropertyName("workflowScripts").withPathSensitivity(PathSensitivity.RELATIVE)
    inputs.dir(taffyRoot.dir(".github/workflows"))
        .withPropertyName("workflows").withPathSensitivity(PathSensitivity.RELATIVE)
    // A test reads the plugin repositories of this build and of the root build, and the publish repository of this
    // build's script.
    inputs.file(rootProject.layout.projectDirectory.file("settings.gradle.kts"))
        .withPropertyName("toolingSettings").withPathSensitivity(PathSensitivity.NONE)
    inputs.file(rootProject.layout.projectDirectory.file("build.gradle.kts"))
        .withPropertyName("toolingBuildScript").withPathSensitivity(PathSensitivity.NONE)
    inputs.file(taffyRoot.file("settings.gradle.kts"))
        .withPropertyName("rootSettings").withPathSensitivity(PathSensitivity.NONE)
    val taffyRootPath = taffyRoot.asFile.canonicalPath
    jvmArgumentProviders.add(CommandLineArgumentProvider { listOf("-Dtaffy.sourceRoot=$taffyRootPath") })
    // GradleRunner uses this directory as the Gradle user home of every TestKit build. CI caches its caches/modules-2.
    val testKitDirectory = gradle.gradleUserHomeDir.resolve("taffy-test-kit").absolutePath
    jvmArgumentProviders.add(CommandLineArgumentProvider { listOf("-Dorg.gradle.testkit.dir=$testKitDirectory") })
}

publishing {
    publications.withType<MavenPublication>().configureEach {
        pom {
            name.set("Taffy Gradle")
            description.set(project.description)
        }
    }
}
