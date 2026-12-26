// Applies skip-published-releases.gradle.kts from the directory TAFFY_RELEASE_SCRIPTS names to every project of
// the build once the project is evaluated, so a release publish to the repository named alazso is skipped when
// that repository already has the release complete.
val scripts = System.getenv("TAFFY_RELEASE_SCRIPTS")
    ?: throw GradleException("TAFFY_RELEASE_SCRIPTS names no directory that holds skip-published-releases.gradle.kts.")
val skipPublishedReleases = File(scripts, "skip-published-releases.gradle.kts")
if (!skipPublishedReleases.isFile) {
    throw GradleException("$skipPublishedReleases does not exist.")
}
// A Kotlin script plugin compiles against a project's classpath only once the project's build script has run.
gradle.afterProject {
    apply(from = skipPublishedReleases)
}
