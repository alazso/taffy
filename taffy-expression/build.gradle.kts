plugins {
    id("so.alaz.taffy.library")
}

description = "Taffy expression: number formulas compiled once and evaluated with the plugin's inputs"

// JMH benchmarks of compile and evaluate. The source set is outside the java component, so the published jars, the
// javadoc, the coverage gate and PublicApiRulesTest do not see it.
val jmh: SourceSet = sourceSets.create("jmh") {
    compileClasspath += sourceSets.main.get().output
    runtimeClasspath += sourceSets.main.get().output
}

dependencies {
    testImplementation(project(":taffy-test"))
    testImplementation(libs.paper.api)
    testImplementation(libs.junit.jupiter)
    testImplementation(libs.assertj.core)
    testRuntimeOnly(libs.junit.platform.launcher)

    add(jmh.implementationConfigurationName, libs.jmh.core)
    add(jmh.annotationProcessorConfigurationName, libs.jmh.generator.annprocess)
}

tasks.named("check") {
    dependsOn(jmh.classesTaskName)
}

val jmhResults = layout.buildDirectory.file("reports/jmh/results.json")

tasks.register<JavaExec>("jmh") {
    description = "Runs the JMH benchmarks of compile and evaluate with the GC profiler, writing JSON results."
    group = "verification"
    classpath = jmh.runtimeClasspath
    mainClass.set("org.openjdk.jmh.Main")
    val results = jmhResults.get().asFile
    argumentProviders.add(CommandLineArgumentProvider {
        listOf("-prof", "gc", "-rf", "json", "-rff", results.absolutePath)
    })
    doFirst {
        results.parentFile.mkdirs()
    }
}
