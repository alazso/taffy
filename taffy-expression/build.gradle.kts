plugins {
    id("so.alaz.taffy.library")
}

description = "Taffy expression: number formulas compiled once and evaluated with the plugin's inputs"

dependencies {
    testImplementation(project(":taffy-test"))
    testImplementation(libs.paper.api)
    testImplementation(libs.junit.jupiter)
    testImplementation(libs.assertj.core)
    testRuntimeOnly(libs.junit.platform.launcher)
}
