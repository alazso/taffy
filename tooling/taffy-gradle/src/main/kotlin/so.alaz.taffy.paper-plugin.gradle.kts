import com.github.jengelman.gradle.plugins.shadow.tasks.ShadowJar
import so.alaz.taffy.gradle.CoverageExtension
import so.alaz.taffy.gradle.CollectDependencyLicenses
import so.alaz.taffy.gradle.GeneratePluginChannel
import so.alaz.taffy.gradle.GenerateRuntimeLibraries
import so.alaz.taffy.gradle.MinimumGradle
import so.alaz.taffy.gradle.PaperPluginExtension
import so.alaz.taffy.gradle.PluginGroup
import so.alaz.taffy.gradle.TaffyBuild
import so.alaz.taffy.gradle.VerifyPluginDescriptor
import so.alaz.taffy.gradle.VerifyPluginLoader
import so.alaz.taffy.gradle.VerifyTaffyVersions
import org.gradle.api.artifacts.ExternalDependency
import org.gradle.api.artifacts.component.ModuleComponentIdentifier
import org.gradle.api.artifacts.result.ResolvedComponentResult
import org.gradle.api.artifacts.result.ResolvedDependencyResult

plugins {
    id("so.alaz.taffy.coverage")
}

MinimumGradle.require("so.alaz.taffy.paper-plugin")

// Shadow fails with a NoSuchMethodError when it is applied on a Gradle older than the minimum.
apply(plugin = "com.gradleup.shadow")

val paperPlugin = extensions.create<PaperPluginExtension>("paperPlugin")
// shadowJar takes the relocation targets as strings when it is configured, so a later value would not reach them.
paperPlugin.basePackage.finalizeValueOnRead()
val pluginPackage = paperPlugin.basePackage.orElse(provider { project.group.toString() })

extensions.configure<CoverageExtension> {
    conventionExclusions.add("**/RuntimeLibraries.class")
    conventionExclusions.addAll(
        paperPlugin.generateLoader.map { generated ->
            if (generated) listOf("**/" + GenerateRuntimeLibraries.LOADER_NAME + ".class") else emptyList()
        },
    )
}

tasks.withType<JavaCompile>().configureEach {
    // Kotlin-compiled integration APIs are declared non-transitively, so their kotlin.* annotation types are absent.
    options.compilerArgs.add("-Xlint:-classfile")
}

val generateRuntimeLibraries = tasks.register<GenerateRuntimeLibraries>("generateRuntimeLibraries") {
    packageName.set(pluginPackage)
    fromBasePackage.set(paperPlugin.basePackage.map { true }.orElse(false))
    coordinates.set(paperPlugin.runtimeLibraries)
    generateLoader.set(paperPlugin.generateLoader)
    outputDirectory.set(layout.buildDirectory.dir("generated/sources/runtimeLibraries/java/main"))
}

sourceSets.named("main") {
    java.srcDir(generateRuntimeLibraries)
}

// Resolves what compileClasspath resolves, with every paper-api request answered by the floor build.
val paperFloorCompileClasspath = configurations.create("paperFloorCompileClasspath") {
    isCanBeConsumed = false
    isCanBeResolved = true
    extendsFrom(configurations.getByName("compileOnly"), configurations.getByName("implementation"))
    attributes {
        attribute(Usage.USAGE_ATTRIBUTE, objects.named(Usage.JAVA_API))
        attribute(Category.CATEGORY_ATTRIBUTE, objects.named(Category.LIBRARY))
        attribute(Bundling.BUNDLING_ATTRIBUTE, objects.named(Bundling.EXTERNAL))
        attribute(LibraryElements.LIBRARY_ELEMENTS_ATTRIBUTE, objects.named(LibraryElements.JAR))
        attribute(
            TargetJvmEnvironment.TARGET_JVM_ENVIRONMENT_ATTRIBUTE,
            objects.named(TargetJvmEnvironment.STANDARD_JVM),
        )
        attribute(TargetJvmVersion.TARGET_JVM_VERSION_ATTRIBUTE, 25)
    }
    resolutionStrategy.eachDependency {
        if (requested.group == "io.papermc.paper" && requested.name == "paper-api") {
            useVersion(TaffyBuild.PAPER_FLOOR)
            because("the oldest Paper build Taffy supports")
        }
    }
}

tasks.register<JavaCompile>("compileAgainstPaperFloor") {
    group = "verification"
    description = "Compiles the main Java sources against paper-api " + TaffyBuild.PAPER_FLOOR +
        ", the oldest Paper build Taffy supports."
    source = sourceSets.named("main").get().java
    classpath = paperFloorCompileClasspath
    javaCompiler.set(javaToolchains.compilerFor(java.toolchain))
    options.annotationProcessorPath = configurations.getByName("annotationProcessor")
    destinationDirectory.set(layout.buildDirectory.dir("classes/java/paperFloor"))
}

val verifyPluginLoader = tasks.register<VerifyPluginLoader>("verifyPluginLoader") {
    group = "verification"
    description = "Fails when runtime libraries are listed and there is no paper-plugin.yml or it has no loader key."
    coordinates.set(paperPlugin.runtimeLibraries)
    generatedLoader.set(
        provider {
            if (paperPlugin.generateLoader.get()) {
                pluginPackage.get() + "." + GenerateRuntimeLibraries.LOADER_NAME
            } else {
                null
            }
        },
    )
    descriptors.from(
        sourceSets.named("main").map { main -> main.resources.matching { include("paper-plugin.yml") } },
    )
    projectDirectory.set(layout.projectDirectory)
}

val generatePluginChannel = tasks.register<GeneratePluginChannel>("generatePluginChannel") {
    channel.set(paperPlugin.channel)
    outputDirectory.set(layout.buildDirectory.dir("generated/resources/pluginChannel"))
}

tasks.named<ProcessResources>("processResources") {
    dependsOn(verifyPluginLoader)
    from(generatePluginChannel)
    val props = mapOf("version" to project.version.toString())
    inputs.properties(props)
    filesMatching("paper-plugin.yml") {
        expand(props) {
            escapeBackslash.set(true)
        }
    }
}

val verifyPluginDescriptor = tasks.register<VerifyPluginDescriptor>("verifyPluginDescriptor") {
    group = "verification"
    description = "Fails on a loader class the jar lacks, and warns on other missing classes, integrations and LICENSE."
    descriptors.from(
        sourceSets.named("main").map { main -> main.resources.matching { include("paper-plugin.yml") } },
    )
    classes.from(sourceSets.named("main").map { it.output.classesDirs })
    classes.from(configurations.named("runtimeClasspath"))
    integrations.set(
        provider {
            fun modules(name: String): Set<String> =
                configurations.getByName(name).allDependencies.withType(ExternalDependency::class.java)
                    .mapNotNull { dependency -> dependency.group?.let { "$it:${dependency.name}" } }.toSet()
            (modules("compileClasspath") - modules("runtimeClasspath")).toList()
        },
    )
    projectDirectory.set(layout.projectDirectory)
    license.set(rootProject.layout.projectDirectory.file("LICENSE"))
}

val verifyTaffyVersions = tasks.register<VerifyTaffyVersions>("verifyTaffyVersions") {
    group = "verification"
    description = "Warns when the plugin jar takes Taffy modules of another version than the Taffy Gradle plugins."
    expected.set(TaffyBuild.VERSION)
    resolved.set(
        configurations.named("runtimeClasspath").flatMap { it.incoming.resolutionResult.rootComponent }.map { root ->
            val seen = mutableSetOf<ResolvedComponentResult>()
            val queue = ArrayDeque(listOf(root))
            while (queue.isNotEmpty()) {
                val component = queue.removeFirst()
                if (seen.add(component)) {
                    component.dependencies.filterIsInstance<ResolvedDependencyResult>().forEach { queue += it.selected }
                }
            }
            seen.mapNotNull { component ->
                (component.id as? ModuleComponentIdentifier)?.takeIf { it.group == "so.alaz.taffy" }
                    ?.let { "${it.module}:${it.version}" }
            }
        },
    )
    declared.set(
        provider {
            configurations.getByName("runtimeClasspath").allDependencies.withType(ExternalDependency::class.java)
                .filter { it.group == "so.alaz.taffy" }
                .flatMap { dependency ->
                    val constraint = dependency.versionConstraint
                    listOf(constraint.strictVersion, constraint.requiredVersion, constraint.preferredVersion)
                        .filter { it.isNotEmpty() }.distinct().map { "${dependency.name}:$it" }
                }
        },
    )
}

val collectDependencyLicenses = tasks.register<CollectDependencyLicenses>("collectDependencyLicenses") {
    description = "Copies the license and notice files of the shaded dependency jars to META-INF/licenses/<jar name>/."
    // A provider mapped from the shadowJar task would make this task depend on it.
    jars.from(provider { tasks.named<ShadowJar>("shadowJar").get().includedDependencies })
    outputDirectory.set(layout.buildDirectory.dir("generated/resources/dependencyLicenses"))
}

tasks.named<ShadowJar>("shadowJar") {
    archiveClassifier.set("")
    duplicatesStrategy = DuplicatesStrategy.EXCLUDE
    mergeServiceFiles()
    filesMatching("META-INF/services/**") {
        // ServiceFileTransformer does not take this descriptor, so a second copy of it would be a second jar entry.
        if (name != "org.codehaus.groovy.runtime.ExtensionModule") {
            duplicatesStrategy = DuplicatesStrategy.INCLUDE
        }
    }
    eachFile(CollectDependencyLicenses.DropShadedCopies(layout.buildDirectory.dir("tmp/.cache/expanded")))
    from(collectDependencyLicenses)
    val libraries = PluginGroup.require(project.group.toString(), paperPlugin.basePackage.orNull) + ".libs"
    relocate("org.bstats", "$libraries.bstats") {
        include("org.bstats.**")
    }
    relocate("dev.faststats", "$libraries.faststats") {
        include("dev.faststats.**")
    }
    relocate("so.alaz.taffy", "$libraries.taffy") {
        include("so.alaz.taffy.**")
    }
}

tasks.named<Jar>("jar") {
    enabled = false
}

tasks.named("check") {
    dependsOn(verifyPluginDescriptor, verifyTaffyVersions)
}

tasks.named("assemble") {
    dependsOn(tasks.named("shadowJar"))
}
