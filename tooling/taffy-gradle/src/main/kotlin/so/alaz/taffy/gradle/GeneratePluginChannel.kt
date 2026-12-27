package so.alaz.taffy.gradle

import org.gradle.api.DefaultTask
import org.gradle.api.GradleException
import org.gradle.api.file.DirectoryProperty
import org.gradle.api.provider.Property
import org.gradle.api.tasks.CacheableTask
import org.gradle.api.tasks.Input
import org.gradle.api.tasks.Optional
import org.gradle.api.tasks.OutputDirectory
import org.gradle.api.tasks.TaskAction

/**
 * Writes [channel], when it is set, to `META-INF/taffy/channel` under [outputDirectory], as one line, for
 * `MetricsBuilder.downloadSource()` to read from the plugin jar. With no channel set the directory is left empty.
 *
 * The task fails, and writes nothing, when the channel is not 1 to [MAX_LENGTH] letters, digits, hyphens and
 * underscores.
 */
@CacheableTask
abstract class GeneratePluginChannel : DefaultTask() {

    @get:Input
    @get:Optional
    abstract val channel: Property<String>

    @get:OutputDirectory
    abstract val outputDirectory: DirectoryProperty

    @TaskAction
    fun generate() {
        val value = channel.orNull
        if (value != null && !CHANNEL.matches(value)) {
            throw GradleException(
                "paperPlugin.channel is \"$value\"; use 1 to $MAX_LENGTH letters, digits, hyphens and underscores, " +
                    "such as modrinth or hangar: https://alaz.so/taffy/docs/gradle-plugins#download-channel"
            )
        }
        val root = outputDirectory.get().asFile
        root.deleteRecursively()
        root.mkdirs()
        if (value == null) {
            return
        }
        val file = root.resolve(PATH)
        file.parentFile.mkdirs()
        file.writeText(value + "\n")
    }

    companion object {
        /** The path of the marker in the plugin jar. */
        const val PATH = "META-INF/taffy/channel"

        /** The most characters a channel holds. */
        const val MAX_LENGTH = 32

        private val CHANNEL = Regex("[A-Za-z0-9_-]{1,$MAX_LENGTH}")
    }
}
