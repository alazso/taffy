package so.alaz.taffy.gradle

import java.io.File
import java.util.concurrent.TimeUnit
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir

/**
 * The reusable workflows .github/workflows/plugin-release.yml and plugin-ci.yml that plugins call, and the scripts
 * stage-plugin-release.sh and publish-plugin-release.sh that the release workflow runs, run by bash in a directory
 * of their own. On Windows a test that runs a script is skipped when no bash.exe of Git for Windows is found.
 */
class PluginWorkflowsTest {

    @TempDir
    lateinit var directory: File

    private val sourceRoot = File(System.getProperty("taffy.sourceRoot"))

    private val scripts = sourceRoot.resolve(".github/scripts")

    private val release = sourceRoot.resolve(".github/workflows/plugin-release.yml")

    private val ci = sourceRoot.resolve(".github/workflows/plugin-ci.yml")

    private lateinit var checkout: File

    private lateinit var staging: File

    private class Result(val exitCode: Int, val output: String)

    @BeforeEach
    fun createACheckout() {
        checkout = directory.resolve("checkout").apply { mkdirs() }
        staging = directory.resolve("staging")
    }

    @Test
    fun theStageScriptCopiesTheJarOfTheVersionAndTheChangelogSectionOfTheVersion() {
        file("build/libs/demo-1.2.3.jar", "jar")
        file("build/libs/demo-1.2.2.jar", "old jar")
        file(
            "CHANGELOG.md",
            "# Changelog\n\n## [Unreleased]\n\n## [1.2.30] - 2026-12-26\n\n- Later.\n\n" +
                "## [1x2x3] - 2026-12-25\n\n- Not this one.\n\n## [1.2.3] - 2026-12-25\n\n### Fixed\n\n" +
                "- A fix.\n\n## [1.2.2] - 2026-12-24\n\n- Earlier.\n",
        )

        val result = stage(version = "1.2.3", jar = "build/libs/demo-{version}.jar")

        assertThat(result.exitCode).isZero()
        assertThat(staging.resolve("files").list()).containsExactly("demo-1.2.3.jar")
        assertThat(staging.resolve("files/demo-1.2.3.jar").readText()).isEqualTo("jar")
        assertThat(staging.resolve("notes.md").readText()).isEqualTo("\n### Fixed\n\n- A fix.\n\n")
        assertThat(result.output).doesNotContain("::notice::")
    }

    @Test
    fun theStageScriptWritesEmptyNotesWithoutAChangelogSection() {
        file("build/libs/demo.jar", "jar")
        val withoutChangelog = stage(version = "1.2.3", jar = "build/libs/demo.jar")
        file("CHANGELOG.md", "# Changelog\n\n## [1.2.2] - 2026-12-24\n\n- Earlier.\n")
        val withoutSection = stage(version = "1.2.3", jar = "build/libs/demo.jar")

        assertThat(withoutChangelog.exitCode).isZero()
        assertThat(withoutChangelog.output).contains("::notice::CHANGELOG.md has no section for 1.2.3")
        assertThat(withoutSection.exitCode).isZero()
        assertThat(staging.resolve("notes.md")).isEmpty()
        assertThat(staging.resolve("files/demo.jar")).hasContent("jar")
    }

    @Test
    fun theStageScriptFailsWithoutTheJarOrWithAPathOutsideTheCheckout() {
        file("demo.jar", "jar")
        val missing = stage(version = "1.2.3", jar = "build/libs/demo-{version}.jar")
        val absolute = stage(version = "1.2.3", jar = checkout.resolve("demo.jar").invariantSeparatorsPath)
        val parent = stage(version = "1.2.3", jar = "build/../demo.jar")
        val noVersion = stage(version = "", jar = "demo.jar")

        assertThat(missing.exitCode).isEqualTo(1)
        assertThat(missing.output).contains("::error::The build made no file build/libs/demo-1.2.3.jar.")
        assertThat(absolute.exitCode).isEqualTo(1)
        assertThat(absolute.output).contains("must be relative to the checkout and hold no .. segment")
        assertThat(parent.exitCode).isEqualTo(1)
        assertThat(parent.output).contains("must be relative to the checkout and hold no .. segment")
        assertThat(noVersion.exitCode).isEqualTo(1)
        assertThat(noVersion.output).contains("::error::VERSION and JAR must both be set.")
        assertThat(staging).doesNotExist()
    }

    @Test
    fun thePublishScriptCreatesTheReleaseWithTheNotesAndTheStagedFiles() {
        staged(notes = "- A fix.\n")

        val result = publish()

        assertThat(result.exitCode).isZero()
        assertThat(ghArguments()).containsExactly(
            "release", "create", "v1.2.3", "--repo", "alazso/demo", "--verify-tag", "--title", "v1.2.3",
            "--notes-file", "${staging.invariantSeparatorsPath}/notes.md",
            "${staging.invariantSeparatorsPath}/files/demo-1.2.3.jar",
        )
    }

    @Test
    fun thePublishScriptLetsGitHubGenerateTheNotesWhenTheNotesAreEmpty() {
        staged(notes = "")

        val result = publish()

        assertThat(result.exitCode).isZero()
        assertThat(ghArguments()).contains("--generate-notes").doesNotContain("--notes-file")
    }

    @Test
    fun thePublishScriptFailsWithoutAFileAndWithTheExitCodeOfGh() {
        staging.resolve("files").mkdirs()
        staging.resolve("notes.md").writeText("")
        val empty = publish()
        staged(notes = "- A fix.\n")
        val refused = publish(ghExit = 4)

        assertThat(empty.exitCode).isEqualTo(1)
        assertThat(empty.output).contains("files holds no file to attach to the release v1.2.3")
        assertThat(refused.exitCode).isEqualTo(4)
    }

    @Test
    fun bothWorkflowsRunOnlyWhenAnotherWorkflowCallsThem() {
        for (workflow in listOf(release, ci)) {
            val lines = workflow.readLines()
            val triggers = lines.dropWhile { it != "on:" }.drop(1).takeWhile { it.isEmpty() || it.startsWith(" ") }
                .filter { it.matches(Regex(" {2}\\S.*")) }

            assertThat(triggers).describedAs(workflow.name).containsExactly("  workflow_call:")
            assertThat(lines).contains("permissions:", "  contents: read")
        }
    }

    @Test
    fun everyActionIsPinnedToACommitWithItsVersionInAComment() {
        for (workflow in listOf(release, ci)) {
            val uses = workflow.readLines().map { it.trim() }.filter { it.startsWith("uses:") }

            assertThat(uses).describedAs(workflow.name).isNotEmpty()
                .allMatch { it.matches(Regex("uses: [\\w.-]+/[\\w./-]+@[0-9a-f]{40} # v\\d+\\.\\d+\\.\\d+")) }
        }
    }

    @Test
    fun noExpressionIsWrittenIntoTheTextOfAScript() {
        for (workflow in listOf(release, ci)) {
            val lines = workflow.readLines()
            val scriptLines = mutableListOf<String>()
            var blockIndent = -1
            for (line in lines) {
                val indent = line.length - line.trimStart().length
                if (blockIndent >= 0 && (line.isBlank() || indent > blockIndent)) {
                    scriptLines += line
                    continue
                }
                blockIndent = -1
                val trimmed = line.trim()
                if (trimmed == "run: |") {
                    blockIndent = indent
                } else if (trimmed.startsWith("run: ")) {
                    scriptLines += line
                }
            }

            assertThat(scriptLines).describedAs(workflow.name).isNotEmpty().noneMatch { it.contains("\${{") }
        }
    }

    @Test
    fun theReleaseWorkflowRunsTaffysScriptsAtTheCommitOfTheWorkflow() {
        val lines = release.readLines()
        val checkouts = steps(lines, "Checkout the release scripts")
        val moves = steps(lines, "Move the release scripts out of the checkout")
        val names = lines.map { it.trim() }.filter { it.startsWith("- name: ") }
        val scriptRuns = lines.map { it.trim() }.filter { it.startsWith("run: bash ") }

        assertThat(checkouts).hasSize(2).allSatisfy { step ->
            assertThat(step).containsSequence(
                "repository: \${{ job.workflow_repository }}",
                "ref: \${{ job.workflow_sha }}",
                "path: .taffy-release",
                "sparse-checkout: |",
                "/.github/scripts/",
                "/gradle/skip-published-releases.gradle.kts",
                "sparse-checkout-cone-mode: false",
                "persist-credentials: false",
            )
        }
        assertThat(moves).hasSize(2).allSatisfy { step ->
            assertThat(step).contains("rm -rf .taffy-release")
        }
        assertThat(names.indices.filter { names[it] == "- name: Checkout the release scripts" }.map { names[it + 1] })
            .containsOnly("- name: Move the release scripts out of the checkout")
        assertThat(lines).noneMatch { it.contains(".taffy-release/") && !it.contains("cp .taffy-release/") }
        assertThat(scriptRuns).containsExactly(
            "run: bash \"\$RUNNER_TEMP/taffy-release-scripts/resolve-release-version.sh\"",
            "run: bash \"\$RUNNER_TEMP/taffy-release-scripts/release-published.sh\"",
            "run: bash \"\$RUNNER_TEMP/taffy-release-scripts/stage-plugin-release.sh\"",
            "run: bash \"\$RUNNER_TEMP/taffy-release-scripts/publish-plugin-release.sh\"",
        )
        for (run in scriptRuns) {
            assertThat(scripts.resolve(run.substringAfterLast('/').removeSuffix("\""))).isFile()
        }
        assertThat(steps(lines, "Publish to repo.alaz.so").single()).contains(
            "TAFFY_RELEASE_SCRIPTS: \${{ runner.temp }}/taffy-release-scripts",
            "./gradlew --init-script \"\$TAFFY_RELEASE_SCRIPTS/skip-published-releases.init.gradle.kts\" \\",
        )
        assertThat(scripts.resolve("skip-published-releases.init.gradle.kts")).isFile()
        assertThat(steps(lines, "Find the commit of this workflow").single()).contains(
            "WORKFLOW_REPOSITORY: \${{ job.workflow_repository }}",
            "WORKFLOW_SHA: \${{ job.workflow_sha }}",
        )
    }

    @Test
    fun theReleaseWorkflowBuildsWithoutSecretsAndPublishesTheGitHubReleaseLast() {
        val lines = release.readLines()
        val verify = lines.dropWhile { it != "  verify:" }.takeWhile { it != "  publish:" }
        val publish = lines.dropWhile { it != "  publish:" }
        val names = publish.map { it.trim() }.filter { it.startsWith("- name: ") }

        assertThat(verify).isNotEmpty().noneMatch { it.contains("secrets.") }
        assertThat(verify).contains("    concurrency:", "      cancel-in-progress: false")
        assertThat(publish).containsSequence("      cancel-in-progress: false", "      queue: max")
        assertThat(publish).contains("    needs: verify", "    permissions:", "      contents: write")
        assertThat(names.indexOf("- name: Publish to repo.alaz.so")).isPositive()
            .isLessThan(names.indexOf("- name: Publish to Modrinth"))
        assertThat(names.last()).isEqualTo("- name: Publish GitHub Release")
        val modrinth = steps(lines, "Publish to Modrinth").single()
        assertThat(modrinth).noneMatch { it.startsWith("github-") || it.startsWith("curseforge-") }
            .contains("modrinth-token: \${{ secrets.MODRINTH_TOKEN }}")
    }

    /** The trimmed lines of each step named [name], without its name line, up to the next step or job. */
    private fun steps(lines: List<String>, name: String): List<List<String>> {
        val starts = lines.indices.filter { lines[it].trim() == "- name: $name" }
        return starts.map { start ->
            lines.drop(start + 1).takeWhile { !it.trim().startsWith("- name:") && !it.matches(Regex(" {2}\\S.*")) }
                .map { it.trim() }.filter { it.isNotEmpty() }
        }
    }

    private fun file(path: String, text: String) {
        val file = checkout.resolve(path)
        file.parentFile.mkdirs()
        file.writeText(text)
    }

    private fun staged(notes: String) {
        staging.deleteRecursively()
        staging.resolve("files").mkdirs()
        staging.resolve("files/demo-1.2.3.jar").writeText("jar")
        staging.resolve("notes.md").writeText(notes)
    }

    private fun stage(version: String, jar: String): Result = execute(
        "stage-plugin-release.sh",
        mapOf("VERSION" to version, "JAR" to jar, "STAGING" to staging.invariantSeparatorsPath),
    )

    /** Runs publish-plugin-release.sh for v1.2.3 of alazso/demo with a gh on the PATH that exits with [ghExit]. */
    private fun publish(ghExit: Int = 0): Result {
        val stubs = directory.resolve("stubs").apply { mkdirs() }
        stubs.resolve("gh").apply {
            writeText("#!/usr/bin/env bash\nprintf '%s\\n' \"\$@\" > \"\$GH_ARGUMENTS\"\nexit \"\$GH_EXIT\"\n")
            setExecutable(true)
        }
        directory.resolve("gh-arguments").delete()
        return execute(
            "publish-plugin-release.sh",
            mapOf(
                "PATH" to stubs.path + File.pathSeparator + System.getenv("PATH"),
                "TAG" to "v1.2.3",
                "VERSION" to "1.2.3",
                "STAGING" to staging.invariantSeparatorsPath,
                "GITHUB_REPOSITORY" to "alazso/demo",
                "GH_TOKEN" to "token",
                "GH_ARGUMENTS" to directory.resolve("gh-arguments").invariantSeparatorsPath,
                "GH_EXIT" to ghExit.toString(),
            ),
        )
    }

    private fun ghArguments(): List<String> = directory.resolve("gh-arguments").readLines()

    /** Runs [script] of .github/scripts in the checkout and returns its exit code and its output and errors. */
    private fun execute(script: String, variables: Map<String, String>): Result {
        val output = directory.resolve("output")
        val builder = ProcessBuilder(bash(System.getenv("PATH")), scripts.resolve(script).invariantSeparatorsPath)
            .directory(checkout).redirectErrorStream(true).redirectOutput(output)
        val environment = builder.environment()
        environment.keys.removeIf { it.startsWith("GITHUB_") || it.startsWith("GH_") }
        environment.putAll(variables)
        val process = builder.start()
        check(process.waitFor(60, TimeUnit.SECONDS)) { "$script did not exit within 60 seconds" }
        return Result(process.exitValue(), output.readText())
    }

    private val windows = System.getProperty("os.name").startsWith("Windows")

    /** The bash to run, found through the directories of [path] on Windows, where a test without one is skipped. */
    private fun bash(path: String): String {
        if (!windows) {
            return "bash"
        }
        // A bash.exe on a Windows PATH can be the WSL launcher, which does not read Windows paths. Git for Windows
        // keeps its bash.exe in the bin directory beside the cmd and mingw64 directories that hold git.exe.
        val found = path.split(File.pathSeparator)
            .filter { File(it, "git.exe").isFile }
            .flatMap { listOf(File(it, "../bin/bash.exe"), File(it, "../../bin/bash.exe")) }
            .firstOrNull { it.isFile }
        assumeTrue(found != null, "no bash.exe of Git for Windows beside a git.exe on the PATH")
        return found!!.canonicalPath
    }
}
