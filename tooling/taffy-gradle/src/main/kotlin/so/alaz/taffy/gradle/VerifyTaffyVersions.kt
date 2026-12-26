package so.alaz.taffy.gradle

import org.gradle.api.DefaultTask
import org.gradle.api.provider.ListProperty
import org.gradle.api.provider.Property
import org.gradle.api.tasks.Input
import org.gradle.api.tasks.TaskAction
import org.gradle.work.DisableCachingByDefault

/**
 * Warns when the plugin jar is built from Taffy modules of another version than [expected], the version of the
 * Taffy Gradle plugins, and when the build asks for a Taffy module by a version range, a `+` or a `latest.` version.
 * It never fails the build.
 *
 * [resolved] holds each `so.alaz.taffy` module of the runtime classpath as `name:version`, and [declared] each
 * `so.alaz.taffy` dependency the runtime classpath declares as `name:version`, with the version as declared.
 */
@DisableCachingByDefault(because = "Writes only warnings")
abstract class VerifyTaffyVersions : DefaultTask() {

    @get:Input
    abstract val expected: Property<String>

    @get:Input
    abstract val resolved: ListProperty<String>

    @get:Input
    abstract val declared: ListProperty<String>

    @TaskAction
    fun verify() {
        val version = expected.get()
        val dynamic = declared.get().distinct().sorted().filter { isDynamic(it.substringAfter(':')) }
        if (dynamic.isNotEmpty()) {
            logger.warn(
                "The build asks for " + dynamic.joinToString(", ") { "so.alaz.taffy:$it" } + ", a version that " +
                    "can change from one build to the next. Use $version, the version of the Taffy Gradle " +
                    "plugins, through the alaz catalog: $DOCS",
            )
        }
        val modules = resolved.get().distinct().sorted()
        val other = modules.filter { it.substringAfter(':') != version }
        if (other.isNotEmpty()) {
            logger.warn(
                "The plugin jar is built from Taffy modules of more than one version, or of another version than " +
                    "the Taffy Gradle plugins, which are $version: " +
                    modules.joinToString(", ") { "so.alaz.taffy:$it" } + ". Take every Taffy module at $version " +
                    "through the alaz catalog: $DOCS",
            )
        }
    }

    internal companion object {

        const val DOCS = "https://alaz.so/taffy/docs/versioning#one-version-for-plugins-catalog-and-modules"

        /** Whether [version], as declared, is a range, a `+` version or a `latest.` version. */
        fun isDynamic(version: String): Boolean = version.contains('+') || version.startsWith("latest.") ||
            version.startsWith('[') || version.startsWith('(') || version.startsWith(']')
    }
}
