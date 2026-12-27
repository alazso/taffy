package so.alaz.taffy.gradle

import java.io.File
import org.assertj.core.api.Assertions.assertThat
import org.gradle.testkit.runner.BuildResult
import org.gradle.testkit.runner.GradleRunner
import org.gradle.testkit.runner.TaskOutcome
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir

class PluginBuildChecksTest {

    @TempDir
    lateinit var projectDirectory: File

    private val other = "0.4.0"

    private val plugin = """
        package so.alaz.demo;

        public final class DemoPlugin {
        }
    """

    @Test
    fun aDescriptorThatNamesItsClassesAndListsItsIntegrationsPassesWithoutAWarning() {
        demo("compileOnly(\"me.clip:placeholderapi:2.11.6\")")
        write(
            "src/main/resources/paper-plugin.yml",
            """
            name: Demo
            version: "${'$'}{version}"
            main: so.alaz.demo.DemoPlugin
            dependencies:
              server:
                PlaceholderAPI:
                  load: BEFORE
                  required: false
            """,
        )

        val result = run("verifyPluginDescriptor", "--configuration-cache")

        assertThat(result.task(":verifyPluginDescriptor")?.outcome).isEqualTo(TaskOutcome.SUCCESS)
        assertThat(result.output).doesNotContain("paper-plugin.yml")
    }

    @Test
    fun aDescriptorThatOmitsAnIntegrationOfTheBuildWarnsAndTheBuildGoesOn() {
        demo(
            "compileOnly(\"me.clip:placeholderapi:2.11.6\")",
            "compileOnly(\"com.github.MilkBowl:VaultAPI:1.7.1\")",
            "implementation(\"net.luckperms:api:5.5\")",
        )
        write(
            "src/main/resources/paper-plugin.yml",
            """
            name: Demo
            main: so.alaz.demo.DemoPlugin
            dependencies:
              server:
                VaultUnlocked:
                  load: BEFORE
            """,
        )

        val result = run("verifyPluginDescriptor")

        assertThat(result.task(":verifyPluginDescriptor")?.outcome).isEqualTo(TaskOutcome.SUCCESS)
        assertThat(result.output).contains(
            "The build declares me.clip:placeholderapi, but src/main/resources/paper-plugin.yml does not list " +
                "PlaceholderAPI under dependencies.server, so Paper does not let the plugin see its classes. Add " +
                "PlaceholderAPI with load: BEFORE and required: false. " +
                "https://alaz.so/taffy/docs/gradle-plugins#descriptor-checks",
        )
        assertThat(result.output).contains(
            "The build declares com.github.MilkBowl:VaultAPI, but src/main/resources/paper-plugin.yml does not list " +
                "Vault under dependencies.server",
        )
        assertThat(result.output).doesNotContain("net.luckperms:api")
    }

    @Test
    fun anEntryInAnotherCaseOrThatJoinsNoClasspathDoesNotCount() {
        demo("compileOnly(\"me.clip:placeholderapi:2.11.6\")", "compileOnly(\"com.github.MilkBowl:VaultAPI:1.7.1\")")
        write(
            "src/main/resources/paper-plugin.yml",
            """
            name: Demo
            main: so.alaz.demo.DemoPlugin
            dependencies:
              server:
                placeholderapi:
                  load: BEFORE
                Vault:
                  join-classpath: false
            """,
        )

        val result = run("verifyPluginDescriptor")

        assertThat(result.output).contains(
            "Add PlaceholderAPI with load: BEFORE and required: false. The entry placeholderapi differs in case, " +
                "and Paper compares names in their case.",
        )
        assertThat(result.output).contains("does not list Vault under dependencies.server")
    }

    @Test
    fun anApiSeenThroughAListedPluginWhoseApiTheBuildDeclaresCounts() {
        demo(
            "compileOnly(\"su.nightexpress.excellenteconomy:ExcellentEconomy:2.8.0\")",
            "compileOnly(\"su.nightexpress.nightcore:main:2.13.3\")",
            "compileOnly(\"io.lumine:MythicLib-dist:1.7.1\")",
        )
        write(
            "src/main/resources/paper-plugin.yml",
            """
            name: Demo
            main: so.alaz.demo.DemoPlugin
            dependencies:
              server:
                ExcellentEconomy:
                  load: BEFORE
                MMOItems:
                  load: BEFORE
            """,
        )

        val result = run("verifyPluginDescriptor")

        assertThat(result.output).doesNotContain("su.nightexpress.nightcore:main").contains(
            "The build declares io.lumine:MythicLib-dist, but src/main/resources/paper-plugin.yml does not list " +
                "MythicLib under dependencies.server",
        )
    }

    @Test
    fun aDescriptorIsReadAsPaperReadsItsDependencies() {
        demo("compileOnly(\"me.clip:placeholderapi:2.11.6\")")
        val descriptor = projectDirectory.resolve("src/main/resources/paper-plugin.yml")
        descriptor.parentFile.mkdirs()
        val head = "name: Demo\nmain: so.alaz.demo.DemoPlugin\n"

        val seen = listOf(
            "dependencies:\n  SERVER:\n    PlaceholderAPI:\n      load: BEFORE\n",
            "dependencies:\n  - name: PlaceholderAPI\n    required: false\n",
            "has-open-classloader: true\n",
            "has-open-classloader: 2\n",
            "dependencies:\n  server:\n    PlaceholderAPI:\n      join-classpath: true\n",
        )
        for (text in seen) {
            descriptor.writeText(head + text)
            assertThat(run("verifyPluginDescriptor").output).`as`(text).doesNotContain("me.clip:placeholderapi")
        }

        val hidden = listOf("no", "'false'", "0", "Off").map {
            "dependencies:\n  server:\n    PlaceholderAPI:\n      join-classpath: $it\n"
        } + listOf(
            "dependencies:\n  server:\n    PlaceholderAPI:\n",
            "dependencies:\n  - name: PlaceholderAPI\n    bootstrap: true\n",
        )
        for (text in hidden) {
            descriptor.writeText(head + text)
            assertThat(run("verifyPluginDescriptor").output).`as`(text)
                .contains("does not list PlaceholderAPI under dependencies.server")
        }
    }

    @Test
    fun aDescriptorThatNamesAClassTheJarLacksWarns() {
        demo()
        write(
            "src/main/resources/paper-plugin.yml",
            "name: Demo\nmain: so.alaz.demo.Missing\nloader: 'so.alaz.demo.DemoPlugin'\nbootstrapper: a.B\n",
        )

        val result = run("verifyPluginDescriptor")

        assertThat(result.task(":verifyPluginDescriptor")?.outcome).isEqualTo(TaskOutcome.SUCCESS)
        assertThat(result.output)
            .contains(
                "src/main/resources/paper-plugin.yml names the main class so.alaz.demo.Missing, which is not among " +
                    "the classes the plugin jar is built from, so Paper cannot load the plugin.",
            )
            .contains("src/main/resources/paper-plugin.yml names the bootstrapper class a.B, which is not among")
            .doesNotContain("loader class")
    }

    @Test
    fun aLoaderClassTheJarLacksFailsTheBuildAfterTheWarnings() {
        demo()
        write(
            "src/main/resources/paper-plugin.yml",
            "name: Demo\nmain: so.alaz.demo.Missing\nloader: so.alaz.demo.RuntimeLibraryLoader\n",
        )

        val result = runner("verifyPluginDescriptor").buildAndFail()

        assertThat(result.task(":verifyPluginDescriptor")?.outcome).isEqualTo(TaskOutcome.FAILED)
        assertThat(result.output)
            .contains("src/main/resources/paper-plugin.yml names the main class so.alaz.demo.Missing")
            .contains(
                "src/main/resources/paper-plugin.yml names the loader class so.alaz.demo.RuntimeLibraryLoader, " +
                    "which is not among the classes the plugin jar is built from, so Paper cannot load the plugin. " +
                    "Name the PluginLoader class the plugin compiles, or the one paperPlugin.generateLoader " +
                    "generates: https://alaz.so/taffy/docs/gradle-plugins#runtime-libraries",
            )
    }

    @Test
    fun aProjectWithoutALicenseWarnsThatTheJarCarriesNone() {
        demo()
        projectDirectory.resolve("LICENSE").delete()
        write("src/main/resources/paper-plugin.yml", "name: Demo\nmain: so.alaz.demo.DemoPlugin\n")

        val result = run("verifyPluginDescriptor")

        assertThat(result.task(":verifyPluginDescriptor")?.outcome).isEqualTo(TaskOutcome.SUCCESS)
        assertThat(result.output).contains(
            "The root project has no LICENSE file, so the conventions add no META-INF/LICENSE to the plugin jar; the " +
                "licenses of the jars it shades stay under META-INF/licenses. Add the plugin's license as ",
        ).contains("https://alaz.so/taffy/docs/gradle-plugins#descriptor-checks")

        write("LICENSE", "MIT License\n")

        assertThat(run("verifyPluginDescriptor").output).doesNotContain("no LICENSE file")
    }

    @Test
    fun aChannelIsWrittenToTheMarkerTheMetricsRead() {
        demo()
        val build = projectDirectory.resolve("build.gradle.kts")
        val plain = build.readText()
        val marker = projectDirectory.resolve("build/resources/main/META-INF/taffy/channel")

        run("processResources")
        assertThat(marker).doesNotExist()

        build.writeText(plain + "paperPlugin {\n    channel.set(\"modrinth\")\n}\n")
        run("processResources", "--configuration-cache")
        assertThat(marker).hasContent("modrinth")

        build.writeText(plain)
        run("processResources")
        assertThat(marker).doesNotExist()

        build.writeText(plain + "paperPlugin {\n    channel.set(\"mod rinth\")\n}\n")
        val refused = runner("processResources").buildAndFail()
        assertThat(refused.task(":generatePluginChannel")?.outcome).isEqualTo(TaskOutcome.FAILED)
        assertThat(refused.output).contains(
            "paperPlugin.channel is \"mod rinth\"; use 1 to 32 letters, digits, hyphens and underscores, such as " +
                "modrinth or hangar: https://alaz.so/taffy/docs/gradle-plugins#download-channel",
        )
    }

    @Test
    fun aMainClassFromADependencyTheJarIsBuiltFromCounts() {
        demo("implementation(files(\"libs/core.jar\"))")
        jar("libs/core.jar", "so/alaz/core/CorePlugin.class")
        write("src/main/resources/paper-plugin.yml", "name: Demo\nmain: so.alaz.core.CorePlugin\n")

        val result = run("verifyPluginDescriptor")

        assertThat(result.output).doesNotContain("paper-plugin.yml")
    }

    @Test
    fun aDescriptorWithoutMainOrThatIsNotYamlWarns() {
        demo()
        val descriptor = projectDirectory.resolve("src/main/resources/paper-plugin.yml")
        descriptor.parentFile.mkdirs()

        descriptor.writeText("name: Demo\n")
        assertThat(run("verifyPluginDescriptor").output).contains(
            "src/main/resources/paper-plugin.yml has no main key, so Paper cannot load the plugin. Add main: with " +
                "the name of the plugin's JavaPlugin class.",
        )

        descriptor.writeText("name: Demo\nmain: [so.alaz.demo.DemoPlugin\n")
        assertThat(run("verifyPluginDescriptor").output)
            .contains("src/main/resources/paper-plugin.yml is not valid YAML, so Paper cannot load the plugin:")

        descriptor.writeText("- name: Demo\n")
        assertThat(run("verifyPluginDescriptor").output).contains(
            "src/main/resources/paper-plugin.yml holds no mapping of keys at its top level, so Paper cannot load " +
                "the plugin.",
        )
    }

    @Test
    fun taffyModulesOfTheVersionOfThePluginsPassWithoutAWarning() {
        taffy("taffy-platform", TaffyBuild.VERSION)
        taffy("taffy-hooks", TaffyBuild.VERSION, "taffy-platform" to TaffyBuild.VERSION)
        demo("implementation(\"so.alaz.taffy:taffy-hooks:${TaffyBuild.VERSION}\")")

        val result = run("verifyTaffyVersions", "--configuration-cache")

        assertThat(result.task(":verifyTaffyVersions")?.outcome).isEqualTo(TaskOutcome.SUCCESS)
        assertThat(result.output).doesNotContain("so.alaz.taffy:")
    }

    @Test
    fun taffyModulesOfTwoVersionsWarnNamingBoth() {
        taffy("taffy-platform", other)
        taffy("taffy-hooks", TaffyBuild.VERSION, "taffy-platform" to other)
        demo("implementation(\"so.alaz.taffy:taffy-hooks:${TaffyBuild.VERSION}\")")

        val result = run("verifyTaffyVersions")

        assertThat(result.task(":verifyTaffyVersions")?.outcome).isEqualTo(TaskOutcome.SUCCESS)
        assertThat(result.output).contains(
            "The plugin jar is built from Taffy modules of more than one version, or of another version than the " +
                "Taffy Gradle plugins, which are ${TaffyBuild.VERSION}: so.alaz.taffy:taffy-hooks:" +
                "${TaffyBuild.VERSION}, so.alaz.taffy:taffy-platform:$other. Take every Taffy module at " +
                "${TaffyBuild.VERSION} through the alaz catalog: ${VerifyTaffyVersions.DOCS}",
        )
    }

    @Test
    fun aSnapshotOfAnotherVersionWarns() {
        taffy("taffy-platform", "0.4.0-SNAPSHOT")
        demo("implementation(\"so.alaz.taffy:taffy-platform:0.4.0-SNAPSHOT\")")

        val result = run("verifyTaffyVersions")

        assertThat(result.output).contains(
            "which are ${TaffyBuild.VERSION}: so.alaz.taffy:taffy-platform:0.4.0-SNAPSHOT.",
        )
    }

    @Test
    fun aDynamicVersionWarnsEvenWhenItResolvesToTheVersionOfThePlugins() {
        taffy("taffy-platform", TaffyBuild.VERSION)
        write(
            "repo/so/alaz/taffy/taffy-platform/maven-metadata.xml",
            """
            <metadata>
              <groupId>so.alaz.taffy</groupId>
              <artifactId>taffy-platform</artifactId>
              <versioning>
                <versions>
                  <version>${TaffyBuild.VERSION}</version>
                </versions>
              </versioning>
            </metadata>
            """,
        )
        demo(
            "implementation(\"so.alaz.taffy:taffy-platform:latest.integration\")",
            "implementation(\"so.alaz.taffy:taffy-hooks\") { version { strictly(\"[0.4,1.0)\") } }",
        )
        taffy("taffy-hooks", TaffyBuild.VERSION)
        write(
            "repo/so/alaz/taffy/taffy-hooks/maven-metadata.xml",
            """
            <metadata>
              <groupId>so.alaz.taffy</groupId>
              <artifactId>taffy-hooks</artifactId>
              <versioning>
                <versions>
                  <version>${TaffyBuild.VERSION}</version>
                </versions>
              </versioning>
            </metadata>
            """,
        )

        val result = run("verifyTaffyVersions")

        assertThat(result.output).contains(
            "The build asks for so.alaz.taffy:taffy-hooks:[0.4,1.0), so.alaz.taffy:taffy-platform:" +
                "latest.integration, a version that can change from one build to the next. Use " +
                "${TaffyBuild.VERSION}, the version of the Taffy Gradle plugins, through the alaz catalog: " +
                VerifyTaffyVersions.DOCS,
        )
        assertThat(result.output).doesNotContain("more than one version")
    }

    @Test
    fun checkRunsBothChecks() {
        demo()

        val result = run("check", "--dry-run")

        assertThat(result.output).contains(":verifyPluginDescriptor SKIPPED").contains(":verifyTaffyVersions SKIPPED")
    }

    @Test
    fun dynamicVersionsAreRangesPlusVersionsAndLatestVersions() {
        assertThat(listOf("0.4.+", "+", "latest.release", "[0.4,0.5)", "(,1.0]", "]0.4,0.5["))
            .allMatch(VerifyTaffyVersions::isDynamic)
        assertThat(listOf("0.4.33", "0.4.33-SNAPSHOT", "0.4.33-rc.1")).noneMatch(VerifyTaffyVersions::isDynamic)
    }

    /** A plugin project with the one class `so.alaz.demo.DemoPlugin` and [dependencies], resolved from `repo`. */
    private fun demo(vararg dependencies: String) {
        write("LICENSE", "MIT License\n")
        write("gradle.properties", "group=so.alaz.demo\nversion=1.2.3\n")
        write(
            "settings.gradle.kts",
            """
            rootProject.name = "demo"
            dependencyResolutionManagement {
                repositories {
                    maven(uri("repo"))
                }
            }
            """,
        )
        write(
            "build.gradle.kts",
            "plugins {\n    id(\"so.alaz.taffy.paper-plugin\")\n}\ndependencies {\n" +
                dependencies.joinToString("") { "    $it\n" } + "}\n",
        )
        write("src/main/java/so/alaz/demo/DemoPlugin.java", plugin)
        for ((group, name, version) in listOf(
            Triple("me.clip", "placeholderapi", "2.11.6"),
            Triple("com.github.MilkBowl", "VaultAPI", "1.7.1"),
            Triple("net.luckperms", "api", "5.5"),
            Triple("su.nightexpress.nightcore", "main", "2.13.3"),
            Triple("io.lumine", "MythicLib-dist", "1.7.1"),
            Triple("su.nightexpress.excellenteconomy", "ExcellentEconomy", "2.8.0"),
        )) {
            module(group, name, version)
        }
    }

    private fun taffy(name: String, version: String, vararg dependencies: Pair<String, String>) =
        module("so.alaz.taffy", name, version, *dependencies)

    /** Stores the POM and an empty jar of a module in `repo`, with [dependencies] of the same group. */
    private fun module(group: String, name: String, version: String, vararg dependencies: Pair<String, String>) {
        val directory = "repo/${group.replace('.', '/')}/$name/$version"
        val declared = dependencies.joinToString("") { (dependency, dependencyVersion) ->
            "<dependency><groupId>$group</groupId><artifactId>$dependency</artifactId>" +
                "<version>$dependencyVersion</version></dependency>"
        }
        write(
            "$directory/$name-$version.pom",
            """
            <project xmlns="http://maven.apache.org/POM/4.0.0">
              <modelVersion>4.0.0</modelVersion>
              <groupId>$group</groupId>
              <artifactId>$name</artifactId>
              <version>$version</version>
              <dependencies>$declared</dependencies>
            </project>
            """,
        )
        jar("$directory/$name-$version.jar")
    }

    /** Writes a jar at [path] that holds an empty entry at each of [entries]. */
    private fun jar(path: String, vararg entries: String) {
        val file = projectDirectory.resolve(path)
        file.parentFile.mkdirs()
        java.util.zip.ZipOutputStream(file.outputStream()).use { zip ->
            zip.putNextEntry(java.util.zip.ZipEntry("META-INF/MANIFEST.MF"))
            zip.closeEntry()
            for (entry in entries) {
                zip.putNextEntry(java.util.zip.ZipEntry(entry))
                zip.closeEntry()
            }
        }
    }

    private fun run(vararg arguments: String): BuildResult = runner(*arguments).build()

    private fun runner(vararg arguments: String): GradleRunner =
        GradleRunner.create()
            .withProjectDir(projectDirectory)
            .withPluginClasspath()
            .withArguments(*arguments, "--stacktrace")

    private fun write(path: String, text: String) {
        val file = projectDirectory.resolve(path)
        file.parentFile.mkdirs()
        file.writeText(text.trimIndent().trim('\n') + "\n")
    }
}
