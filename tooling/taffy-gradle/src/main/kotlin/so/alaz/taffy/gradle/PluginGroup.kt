package so.alaz.taffy.gradle

import javax.lang.model.SourceVersion
import org.gradle.api.GradleException

/**
 * Checks of the package `so.alaz.taffy.paper-plugin` relocates under and generates `RuntimeLibraries` in: the
 * project group, or `paperPlugin.basePackage` when that is set.
 */
internal object PluginGroup {

    private const val TAFFY = "so.alaz.taffy"

    private const val BASE_PACKAGE_EXAMPLE = "for example paperPlugin { basePackage.set(\"com.example.myplugin\") }."

    /**
     * Returns [group] when it has at least one segment and none of its dot-separated segments is blank.
     *
     * @throws GradleException for any other group, with a message that names `group` in `gradle.properties`
     */
    fun requireSegments(group: String): String {
        if (group.split('.').any { it.isBlank() }) {
            throw GradleException(
                "so.alaz.taffy.paper-plugin relocates Taffy under <group>.libs, and the project group \"$group\" " +
                    "is blank or has an empty segment. Set group in gradle.properties, for example " +
                    "group=com.example.myplugin."
            )
        }
        return group
    }

    /**
     * Returns [group] when it is neither `so.alaz.taffy` nor a package inside it.
     *
     * @throws GradleException for any other group, with a message that names the group and `gradle.properties`
     */
    fun requireOutsideTaffy(group: String): String {
        if (insideTaffy(group)) {
            throw GradleException(
                "so.alaz.taffy.paper-plugin relocates Taffy under <group>.libs, and the project group \"$group\" " +
                    "is so.alaz.taffy or inside it, so the relocated copy would still be inside so.alaz.taffy and " +
                    "Taffy refuses it when the plugin enables. Set group in gradle.properties to a package " +
                    "outside so.alaz.taffy, for example group=com.example.myplugin."
            )
        }
        return group
    }

    /**
     * Returns [group] when it is a Java package name: dot-separated identifiers, none of them a keyword.
     *
     * @throws GradleException for any other group, with a message that names `group` in `gradle.properties`
     */
    fun requireJavaPackage(group: String): String {
        if (!SourceVersion.isName(group)) {
            throw GradleException(
                "paperPlugin.runtimeLibraries generates RuntimeLibraries in the package named by the project " +
                    "group, and \"$group\" is not a Java package name. Set group in gradle.properties to one, " +
                    "for example group=com.example.myplugin, or set paperPlugin.basePackage."
            )
        }
        return group
    }

    /**
     * Returns [basePackage] when it is a Java package name outside `so.alaz.taffy`.
     *
     * @throws GradleException for any other value, with a message that names `paperPlugin.basePackage`
     */
    fun requireBasePackage(basePackage: String): String {
        if (!SourceVersion.isName(basePackage)) {
            throw GradleException(
                "so.alaz.taffy.paper-plugin relocates Taffy under <basePackage>.libs and generates " +
                    "RuntimeLibraries in it, and paperPlugin.basePackage \"$basePackage\" is not a Java package " +
                    "name. Set it to one, " + BASE_PACKAGE_EXAMPLE
            )
        }
        if (insideTaffy(basePackage)) {
            throw GradleException(
                "so.alaz.taffy.paper-plugin relocates Taffy under <basePackage>.libs, and paperPlugin.basePackage " +
                    "\"$basePackage\" is so.alaz.taffy or inside it, so the relocated copy would still be inside " +
                    "so.alaz.taffy and Taffy refuses it when the plugin enables. Set it to a package outside " +
                    "so.alaz.taffy, " + BASE_PACKAGE_EXAMPLE
            )
        }
        return basePackage
    }

    /**
     * Returns the package to relocate under and generate in: [basePackage] when it is set, checked with
     * [requireBasePackage], or else [group], checked with [requireSegments] and [requireOutsideTaffy].
     */
    fun require(group: String, basePackage: String?): String =
        if (basePackage != null) {
            requireBasePackage(basePackage)
        } else {
            requireOutsideTaffy(requireSegments(group))
        }

    private fun insideTaffy(name: String): Boolean = name == TAFFY || name.startsWith("$TAFFY.")
}
