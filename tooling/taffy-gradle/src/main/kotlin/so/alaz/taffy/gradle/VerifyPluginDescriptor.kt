package so.alaz.taffy.gradle

import java.io.File
import java.io.IOException
import java.util.Locale
import java.util.zip.ZipFile
import org.gradle.api.DefaultTask
import org.gradle.api.GradleException
import org.gradle.api.file.ConfigurableFileCollection
import org.gradle.api.file.DirectoryProperty
import org.gradle.api.file.RegularFileProperty
import org.gradle.api.provider.ListProperty
import org.gradle.api.tasks.Classpath
import org.gradle.api.tasks.Input
import org.gradle.api.tasks.InputFiles
import org.gradle.api.tasks.Internal
import org.gradle.api.tasks.PathSensitive
import org.gradle.api.tasks.PathSensitivity
import org.gradle.api.tasks.TaskAction
import org.gradle.work.DisableCachingByDefault
import org.snakeyaml.engine.v2.api.Load
import org.snakeyaml.engine.v2.api.LoadSettings
import org.snakeyaml.engine.v2.exceptions.YamlEngineException

/**
 * Warns about each file of [descriptors], a `paper-plugin.yml`, that Paper would refuse or that hides an
 * integration from the plugin:
 *
 * - a file that is not valid YAML, or whose top level is not a mapping;
 * - a file without a `main` key;
 * - a `main` or `bootstrapper` value that names no class in [classes], the compiled classes and the jars the plugin
 *   jar is built from;
 * - an integration API of [integrations], given as `group:name`, whose Paper plugin name in
 *   [Integrations.PLUGINS] is not listed under `dependencies.server` in the same case without
 *   `join-classpath: false`, and that is not seen through a listed plugin as [Integrations.SEEN_THROUGH] says.
 *   Without the entry Paper does not let the plugin see the integration's classes. A file that sets
 *   `has-open-classloader` to true sees every plugin's classes and is not checked for this.
 *
 * A `loader` value that names no class in [classes] fails the build, after the warnings are logged. It also warns
 * when [license] is not a file, since the conventions then add no `META-INF/LICENSE` to the plugin jar.
 *
 * A file of [descriptors] that does not exist is not checked.
 */
@DisableCachingByDefault(because = "Writes only warnings")
abstract class VerifyPluginDescriptor : DefaultTask() {

    @get:InputFiles
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val descriptors: ConfigurableFileCollection

    @get:Classpath
    abstract val classes: ConfigurableFileCollection

    /**
     * The `group:name` of each dependency the build declares for the compile classpath and not for the runtime
     * classpath, such as a `compileOnly` dependency: an API the server provides at run time.
     */
    @get:Input
    abstract val integrations: ListProperty<String>

    /** The directory a warning names a descriptor relative to. */
    @get:Internal
    abstract val projectDirectory: DirectoryProperty

    /** The license file of the root project, which the jar carries as `META-INF/LICENSE` when it exists. */
    @get:Internal
    abstract val license: RegularFileProperty

    @TaskAction
    fun verify() {
        val license = license.get().asFile
        if (!license.isFile) {
            logger.warn(
                "The root project has no LICENSE file, so the conventions add no META-INF/LICENSE to the plugin jar; " +
                    "the licenses of the jars it shades stay under META-INF/licenses. Add the plugin's license as " +
                    "${license.absolutePath}. https://alaz.so/taffy/docs/gradle-plugins#descriptor-checks",
            )
        }
        val failures = mutableListOf<String>()
        for (descriptor in descriptors.files.filter { it.isFile }) {
            val path = descriptor.relativeToOrNull(projectDirectory.get().asFile)?.invariantSeparatorsPath
                ?: descriptor.absolutePath
            warnings(path, descriptor.readText().removePrefix("\uFEFF"), failures).forEach { logger.warn(it) }
        }
        if (failures.isNotEmpty()) {
            throw GradleException(failures.joinToString(" "))
        }
    }

    private fun warnings(path: String, text: String, failures: MutableList<String>): List<String> {
        val root = try {
            Load(LoadSettings.builder().setLabel(path).setAllowDuplicateKeys(true).build()).loadFromString(text)
        } catch (failure: YamlEngineException) {
            return listOf("$path is not valid YAML, so Paper cannot load the plugin: ${failure.message}")
        }
        if (root !is Map<*, *>) {
            return listOf("$path holds no mapping of keys at its top level, so Paper cannot load the plugin.")
        }
        val warnings = mutableListOf<String>()
        if (root["main"] == null) {
            warnings += "$path has no main key, so Paper cannot load the plugin. " +
                "Add main: with the name of the plugin's JavaPlugin class."
        }
        val names = classNames()
        for (key in listOf("main", "loader", "bootstrapper")) {
            val value = (root[key] as? String)?.trim()?.takeIf { it.isNotEmpty() } ?: continue
            if (value.replace('.', '/') + ".class" !in names) {
                val problem = "$path names the $key class $value, which is not among the classes the plugin jar " +
                    "is built from, so Paper cannot load the plugin."
                if (key == "loader") {
                    failures += "$problem Name the PluginLoader class the plugin compiles, or the one " +
                        "paperPlugin.generateLoader generates: " +
                        "https://alaz.so/taffy/docs/gradle-plugins#runtime-libraries"
                } else {
                    warnings += problem
                }
            }
        }
        if (isTrue(root["has-open-classloader"])) {
            return warnings
        }
        val listed = serverDependencies(root["dependencies"])
        val declared = integrations.get().toSet()
        for (integration in declared.sorted()) {
            val plugins = Integrations.PLUGINS[integration] ?: continue
            val through = Integrations.SEEN_THROUGH[integration]
                ?.takeIf { (plugin, apis) -> plugin in listed && apis.any { it in declared } }
            if (through == null && plugins.none { it in listed }) {
                val near = listed.filter { key -> plugins.any { it.equals(key, ignoreCase = true) } }.sorted()
                    .joinToString("") { " The entry $it differs in case, and Paper compares names in their case." }
                warnings += "The build declares $integration, but $path does not list " +
                    plugins.joinToString(" or ") + " under dependencies.server, so Paper does not let the plugin " +
                    "see its classes. Add ${plugins.first()} with load: BEFORE and required: false." + near +
                    " https://alaz.so/taffy/docs/gradle-plugins#descriptor-checks"
            }
        }
        return warnings
    }

    /**
     * The names of the plugins whose classes Paper lets the plugin see through [dependencies]: the keys of its
     * `server` map, the key compared without case, whose entry is a mapping that does not set `join-classpath` to
     * false, or each `name` of the older list form whose entry does not set `bootstrap` to true. Paper drops an
     * entry without a value, and reads one of the list form as joining the class path.
     */
    private fun serverDependencies(dependencies: Any?): Set<String> = when (dependencies) {
        is Map<*, *> -> dependencies.entries
            .filter { it.key.toString().equals("server", ignoreCase = true) }
            .flatMap { (it.value as? Map<*, *>).orEmpty().entries }
            .filter { (_, entry) -> entry is Map<*, *> && !isFalse(entry["join-classpath"]) }
            .map { it.key.toString() }.toSet()
        is List<*> -> dependencies.filterIsInstance<Map<*, *>>().filter { !isTrue(it["bootstrap"]) }
            .mapNotNull { it["name"]?.toString() }.toSet()
        else -> emptySet()
    }

    /**
     * Whether Paper reads [value] as true: a number other than 0, or `true`, `t`, `yes`, `y`, `on` or `1`, case
     * ignored. `on` and `off` are booleans in the YAML Paper reads.
     */
    private fun isTrue(value: Any?): Boolean = when (value) {
        is Number -> value.toDouble() != 0.0
        is String, is Boolean -> value.toString().lowercase(Locale.ROOT) in TRUE
        else -> false
    }

    /** Whether Paper reads [value] as false: the number 0, or `false`, `f`, `no`, `n`, `off` or `0`, case ignored. */
    private fun isFalse(value: Any?): Boolean = when (value) {
        is Number -> value.toDouble() == 0.0
        is String, is Boolean -> value.toString().lowercase(Locale.ROOT) in FALSE
        else -> false
    }

    /** Each class file in [classes] as a path such as `so/alaz/demo/Demo.class`. */
    private fun classNames(): Set<String> {
        val names = mutableSetOf<String>()
        for (entry in classes.files) {
            when {
                entry.isDirectory -> entry.walkTopDown().filter { it.isFile && it.name.endsWith(".class") }
                    .forEach { names += it.relativeTo(entry).invariantSeparatorsPath }
                entry.isFile && entry.name.endsWith(".jar") -> jarClasses(entry, names)
            }
        }
        return names
    }

    /** Adds the class files of [jar] to [names]; a jar that cannot be read adds none. */
    private fun jarClasses(jar: File, names: MutableSet<String>) {
        try {
            ZipFile(jar).use { zip ->
                zip.entries().asSequence().filter { !it.isDirectory && it.name.endsWith(".class") }
                    .forEach { names += it.name }
            }
        } catch (failure: IOException) {
            logger.info("{} could not be read as a jar, so its classes are not compared: {}", jar, failure.toString())
        }
    }

    private companion object {
        val TRUE = setOf("true", "yes", "on", "y", "t", "1")
        val FALSE = setOf("false", "no", "off", "n", "f", "0")
    }
}
