package so.alaz.taffy.gradle

import org.gradle.api.artifacts.MinimalExternalModuleDependency
import org.gradle.api.provider.ListProperty
import org.gradle.api.provider.Property
import org.gradle.api.provider.Provider

/** Settings of the `so.alaz.taffy.paper-plugin` convention, exposed as `paperPlugin`. */
abstract class PaperPluginExtension {

    /**
     * Maven coordinates Paper downloads before the plugin loads, in resolution order, each as `group:name:version`. A
     * non-empty list generates `RuntimeLibraries.COORDINATES` in [basePackage], or while that is unset in the package
     * named by the project group, which must then be a Java package name, and makes the build fail when
     * `paper-plugin.yml` has no top-level `loader` key. `generateRuntimeLibraries` fails on an entry of any other form.
     */
    abstract val runtimeLibraries: ListProperty<String>

    /**
     * Whether a non-empty [runtimeLibraries] also generates `RuntimeLibrariesLoader` in [basePackage], or while that is
     * unset in the package named by the project group: a package-private Paper `PluginLoader` that has Paper download
     * `RuntimeLibraries.COORDINATES` from `MavenLibraryResolver.MAVEN_CENTRAL_DEFAULT_MIRROR`. False unless set. The
     * plugin names the class in the `loader` key of its `paper-plugin.yml` and has paper-api on its compile classpath.
     * While true, a class file named `RuntimeLibrariesLoader.class` is outside the coverage gate, and with an empty
     * [runtimeLibraries] the build fails when the `loader` key names the class, which is then not generated.
     */
    abstract val generateLoader: Property<Boolean>

    /**
     * The Java package of the plugin's code: Taffy, bStats and FastStats are relocated under `<basePackage>.libs`,
     * and `RuntimeLibraries` and `RuntimeLibrariesLoader` are generated in it. It has no value unless set, and the
     * project group is then used in its place, for a plugin whose code is in its Maven group. Set, it must be a Java
     * package name outside `so.alaz.taffy`, or `shadowJar` and `generateRuntimeLibraries` fail, and the project group
     * is then not checked. Its value is final once read, which configuring `shadowJar` does, so setting it after
     * that fails the build.
     */
    abstract val basePackage: Property<String>

    /**
     * The place this build of the plugin is published to, such as `modrinth`, `hangar`, `spigotmc`, `polymart`,
     * `builtbybit` or `github`: 1 to 32 letters, digits, hyphens and underscores. When set, `processResources`
     * writes it to `META-INF/taffy/channel` in the plugin jar, where `MetricsBuilder.downloadSource()` reads it.
     * It has no default, and a jar without the marker reports `other`. `generatePluginChannel` fails on a value of
     * any other form.
     */
    abstract val channel: Property<String>

    init {
        generateLoader.convention(false)
    }

    /**
     * Adds a version catalog entry to [runtimeLibraries] as `group:name:version`, with the version the catalog
     * requires. An entry the catalog gives no version fails `generateRuntimeLibraries`.
     */
    fun runtimeLibrary(library: Provider<MinimalExternalModuleDependency>) {
        runtimeLibraries.add(
            library.map { dependency ->
                dependency.module.group + ":" + dependency.module.name + ":" +
                    dependency.versionConstraint.requiredVersion
            },
        )
    }
}
