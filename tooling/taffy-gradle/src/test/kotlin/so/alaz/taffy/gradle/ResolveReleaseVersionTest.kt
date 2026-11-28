package so.alaz.taffy.gradle

import java.io.File
import java.util.concurrent.TimeUnit
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.opentest4j.TestAbortedException

/**
 * Taffy's own scripts under .github/scripts, run by bash in a git checkout of its own, and the lines of
 * .github/workflows/release.yml and ci.yml that call them, create the GitHub Release and publish a snapshot. On
 * Windows a test that runs a script is skipped when no bash.exe of Git for Windows is found.
 */
class ResolveReleaseVersionTest {

    @TempDir
    lateinit var directory: File

    private val sourceRoot = File(System.getProperty("taffy.sourceRoot"))

    private val script = sourceRoot.resolve(".github/scripts/resolve-release-version.sh")

    private val publishedScript = sourceRoot.resolve(".github/scripts/release-published.sh")

    private val containerSuitesScript = sourceRoot.resolve(".github/scripts/require-container-suites.sh")

    private val snapshotGateScript = sourceRoot.resolve(".github/scripts/snapshot-gate.sh")

    private val workflow = sourceRoot.resolve(".github/workflows/release.yml")

    private val ciWorkflow = sourceRoot.resolve(".github/workflows/ci.yml")

    private lateinit var checkout: File

    private lateinit var output: File

    private lateinit var first: String

    private lateinit var head: String

    private class Result(val exitCode: Int, val error: String, val output: String, val message: String = "")

    @BeforeEach
    fun createACheckoutWithTwoCommits() {
        checkout = directory.resolve("checkout").apply { mkdirs() }
        output = directory.resolve("github-output")
        directory.resolve("gitconfig").writeText("")
        git("init", "--quiet")
        val tree = git("write-tree")
        first = git("commit-tree", tree, "-m", "first")
        head = git("commit-tree", tree, "-p", first, "-m", "second")
        git("update-ref", "HEAD", head)
    }

    @Test
    fun aPushedTagThatEqualsTheVersionGivesTheVersionAndTheTag() {
        version("1.2.3")

        val result = resolve(event = "push", dryRun = "false", ref = "v1.2.3")

        assertThat(result.error).isEmpty()
        assertThat(result.exitCode).isZero()
        assertThat(result.output).isEqualTo("version=1.2.3\ntag=v1.2.3\n")
    }

    @Test
    fun aVersionLineThatEndsWithACarriageReturnIsReadWithoutIt() {
        checkout.resolve("gradle.properties").writeText("group=so.alaz.demo\r\nversion=1.2.3\r\n")

        val result = resolve(event = "push", dryRun = "false", ref = "v1.2.3")

        assertThat(result.exitCode).isZero()
        assertThat(result.output).isEqualTo("version=1.2.3\ntag=v1.2.3\n")
    }

    @Test
    fun aVersionWithASpaceOrATabIsRefused() {
        version("1.2.3 ")
        val release = resolve(event = "push", dryRun = "false", ref = "v1.2.3")
        version("1.2.3-SNAPSHOT\t")
        val snapshot = resolve(event = "workflow_dispatch", dryRun = "true")
        version(" 1.2.3")
        val leading = resolve(event = "push", dryRun = "false", ref = "v1.2.3")

        assertThat(release.exitCode).isEqualTo(1)
        assertThat(release.error)
            .contains("The version line of gradle.properties holds whitespace: [1.2.3 ]. Remove it.")
        assertThat(snapshot.exitCode).isEqualTo(1)
        assertThat(snapshot.error)
            .contains("The version line of gradle.properties holds whitespace: [1.2.3-SNAPSHOT\t]")
        assertThat(leading.exitCode).isEqualTo(1)
        assertThat(leading.error).contains("The version line of gradle.properties holds whitespace: [ 1.2.3]")
        assertThat(output).doesNotExist()
    }

    @Test
    fun gradlePropertiesWithoutAVersionIsRefused() {
        checkout.resolve("gradle.properties").writeText("group=so.alaz.demo\n")

        val result = resolve(event = "push", dryRun = "false", ref = "v")

        assertThat(result.exitCode).isEqualTo(1)
        assertThat(result.error).contains("Could not read version from gradle.properties")
        assertThat(result.output).isEmpty()
    }

    @Test
    fun aPushedTagOfASnapshotVersionIsRefused() {
        version("1.2.3-SNAPSHOT")

        val result = resolve(event = "push", dryRun = "false", ref = "v1.2.3-SNAPSHOT")

        assertThat(result.exitCode).isEqualTo(1)
        assertThat(result.error).contains(
            "gradle.properties has the snapshot version 1.2.3-SNAPSHOT; the CI workflow publishes snapshots.",
        )
        assertThat(result.output).isEmpty()
    }

    @Test
    fun aManualRunThatPublishesASnapshotVersionIsRefusedEvenWithItsTagOnHead() {
        version("1.2.3-SNAPSHOT")
        tag("v1.2.3-SNAPSHOT", head)

        val result = resolve(event = "workflow_dispatch", dryRun = "false")

        assertThat(result.exitCode).isEqualTo(1)
        assertThat(result.error).contains("gradle.properties has the snapshot version 1.2.3-SNAPSHOT")
        assertThat(result.output).isEmpty()
    }

    @Test
    fun aSnapshotVersionInAnotherLetterCaseIsRefusedWithItsTag() {
        version("1.2.3-snapshot")
        tag("v1.2.3-snapshot", head)

        val pushed = resolve(event = "push", dryRun = "false", ref = "v1.2.3-snapshot")
        val manual = resolve(event = "workflow_dispatch", dryRun = "false")
        version("1.2.3-Snapshot")
        val mixed = resolve(event = "push", dryRun = "false", ref = "v1.2.3-Snapshot")

        assertThat(pushed.exitCode).isEqualTo(1)
        assertThat(pushed.error).contains("gradle.properties has the snapshot version 1.2.3-snapshot")
        assertThat(manual.exitCode).isEqualTo(1)
        assertThat(manual.error).contains("gradle.properties has the snapshot version 1.2.3-snapshot")
        assertThat(mixed.exitCode).isEqualTo(1)
        assertThat(mixed.error).contains("gradle.properties has the snapshot version 1.2.3-Snapshot")
        assertThat(output).doesNotExist()
    }

    @Test
    fun aPushedTagThatDoesNotEqualTheVersionIsRefused() {
        version("1.2.3")

        val other = resolve(event = "push", dryRun = "false", ref = "v9.9.9")
        val longer = resolve(event = "push", dryRun = "false", ref = "v1.2.3-rc1")

        assertThat(other.exitCode).isEqualTo(1)
        assertThat(other.error).contains("Tag v9.9.9 (9.9.9) does not match gradle.properties (1.2.3)")
        assertThat(longer.exitCode).isEqualTo(1)
        assertThat(longer.error)
            .contains("Tag v1.2.3-rc1 (1.2.3-rc1) does not match gradle.properties (1.2.3)")
        assertThat(output).doesNotExist()
    }

    @Test
    fun aManualRunThatPublishesIsRefusedWithoutTheTagOfTheVersion() {
        version("1.2.3")
        tag("v1.2.2", head)

        val result = resolve(event = "workflow_dispatch", dryRun = "false")

        assertThat(result.exitCode).isEqualTo(1)
        assertThat(result.error).contains("Tag v1.2.3 does not exist; push it before publishing 1.2.3.")
        assertThat(result.output).isEmpty()
    }

    @Test
    fun aManualRunThatPublishesIsRefusedWhenTheTagIsOnAnotherCommit() {
        version("1.2.3")
        tag("v1.2.3", first)

        val result = resolve(event = "workflow_dispatch", dryRun = "false")

        assertThat(result.exitCode).isEqualTo(1)
        assertThat(result.error)
            .contains("Tag v1.2.3 is at $first, not at the commit being built; run the workflow on the tag.")
        assertThat(result.output).isEmpty()
    }

    @Test
    fun aManualRunThatPublishesGivesTheVersionAndTheTagWhenTheTagIsOnHead() {
        version("1.2.3")
        tag("v1.2.3", head)

        val result = resolve(event = "workflow_dispatch", dryRun = "false")

        assertThat(result.error).isEmpty()
        assertThat(result.exitCode).isZero()
        assertThat(result.output).isEqualTo("version=1.2.3\ntag=v1.2.3\n")
    }

    @Test
    fun aDryRunGivesTheVersionAndTheTagOfASnapshotVersionWithoutATag() {
        version("1.2.3-SNAPSHOT")

        val result = resolve(event = "workflow_dispatch", dryRun = "true")

        assertThat(result.error).isEmpty()
        assertThat(result.exitCode).isZero()
        assertThat(result.output).isEqualTo("version=1.2.3-SNAPSHOT\ntag=v1.2.3-SNAPSHOT\n")
    }

    @Test
    fun theReleaseWorkflowResolvesItsVersionWithTheScriptAndCreatesNoTag() {
        val lines = workflow.readLines()
        val step = lines.dropWhile { it.trim() != "- name: Resolve version" }.drop(1)
            .takeWhile { !it.trim().startsWith("- name:") }.map { it.trim() }

        assertThat(step).contains(
            "id: version",
            "EVENT_NAME: \${{ github.event_name }}",
            "DRY_RUN: \${{ github.event_name == 'workflow_dispatch' && inputs.dry_run }}",
            "run: bash .github/scripts/resolve-release-version.sh",
        )
        assertThat(lines).contains(
            "      version: \${{ steps.version.outputs.version }}",
            "      tag: \${{ steps.version.outputs.tag }}",
            "          fetch-depth: 0",
        )
        assertThat(lines.filter { it.contains("gh release create") }).hasSize(2).allMatch {
            it.trim().startsWith("gh release create \"\$TAG\" --verify-tag ")
        }
    }

    @Test
    fun aReleaseGitHubHasIsSkipped() {
        val result = published(answer = "true\n")

        assertThat(result.error).isEmpty()
        assertThat(result.exitCode).isZero()
        assertThat(result.output).isEqualTo("skip=true\n")
        assertThat(directory.resolve("gh-arguments").readLines()).startsWith("api", "graphql").contains(
            "owner=alazso",
            "name=taffy",
            "tag=v1.2.3",
            ".data.repository.release != null",
        )
    }

    @Test
    fun aReleaseGitHubDoesNotHaveIsNotSkipped() {
        val result = published(answer = "false\n")

        assertThat(result.error).isEmpty()
        assertThat(result.exitCode).isZero()
        assertThat(result.output).isEqualTo("skip=false\n")
    }

    @Test
    fun aLookupThatFailsStopsTheStepAndIsNotReadAsAMissingRelease() {
        val limited = published(answer = "", exitCode = 1, error = "gh: API rate limit exceeded (HTTP 403)\n")
        val unavailable = published(
            answer = "{\"message\":\"Server Error\"}",
            exitCode = 1,
            error = "gh: Server Error (HTTP 502)\n",
        )
        val refused = published(answer = "", exitCode = 4, error = "gh: Bad credentials (HTTP 401)\n")

        assertThat(limited.exitCode).isEqualTo(1)
        assertThat(limited.error).contains(
            "gh: API rate limit exceeded (HTTP 403)",
            "Could not ask GitHub whether the release v1.2.3 exists; run the workflow again.",
        )
        assertThat(unavailable.exitCode).isEqualTo(1)
        assertThat(unavailable.error).contains("gh: Server Error (HTTP 502)", "Could not ask GitHub")
        assertThat(refused.exitCode).isEqualTo(1)
        assertThat(refused.error).contains("gh: Bad credentials (HTTP 401)", "Could not ask GitHub")
        assertThat(output).doesNotExist()
    }

    @Test
    fun anAnswerThatIsNeitherTrueNorFalseStopsTheStep() {
        val empty = published(answer = "")
        val other = published(answer = "null\n")

        assertThat(empty.exitCode).isEqualTo(1)
        assertThat(empty.error).contains("GitHub gave no yes or no for the release v1.2.3")
        assertThat(other.exitCode).isEqualTo(1)
        assertThat(other.error).contains("GitHub gave no yes or no for the release v1.2.3: null")
        assertThat(output).doesNotExist()
    }

    @Test
    fun theReleaseWorkflowAsksTheScriptWhetherTheReleaseIsPublished() {
        val lines = workflow.readLines()
        val step = lines.dropWhile { it.trim() != "- name: Skip if release already published" }.drop(1)
            .takeWhile { it.isNotBlank() && !it.trim().startsWith("- name:") }.map { it.trim() }

        assertThat(step).containsExactly(
            "id: published",
            "env:",
            "GH_TOKEN: \${{ github.token }}",
            "TAG: \${{ steps.version.outputs.tag }}",
            "run: bash .github/scripts/release-published.sh",
        )
        assertThat(lines).noneMatch { it.contains("gh release view") }
    }

    @Test
    fun theContainerSuitesThatRanPass() {
        suite("test", "MySqlStorageTest", tests = 67, skipped = 0)
        suite("test", "MariaDbStorageTest", tests = 67, skipped = 0)
        suite("test", "PostgresStorageTest", tests = 65, skipped = 2)
        suite("sslTest", "SslModesTest", tests = 8, skipped = 0)

        val result = execute(listOf(bash(System.getenv("PATH")), containerSuitesScript.invariantSeparatorsPath))

        assertThat(result.second).contains("PostgresStorageTest ran 63 of its 65 tests.")
        assertThat(result.first).isZero()
    }

    @Test
    fun aContainerSuiteThatSkippedEveryTestFailsTheStep() {
        suite("test", "MySqlStorageTest", tests = 63, skipped = 63)
        suite("test", "MariaDbStorageTest", tests = 67, skipped = 0)
        suite("test", "PostgresStorageTest", tests = 65, skipped = 0)
        suite("sslTest", "SslModesTest", tests = 8, skipped = 8)

        val result = execute(listOf(bash(System.getenv("PATH")), containerSuitesScript.invariantSeparatorsPath))

        assertThat(result.first).isEqualTo(1)
        assertThat(result.second).contains(
            "::error::MySqlStorageTest did not run: 63 of its 63 tests were skipped. The runner needs Docker.",
            "MariaDbStorageTest ran 67 of its 67 tests.",
            "::error::SslModesTest did not run: 8 of its 8 tests were skipped. The runner needs Docker.",
        )
    }

    @Test
    fun aContainerSuiteWithoutAResultOrWithoutATestFailsTheStep() {
        suite("test", "MySqlStorageTest", tests = 67, skipped = 0)
        suite("test", "MariaDbStorageTest", tests = 0, skipped = 0)
        suite("test", "PostgresStorageTest", tests = 65, skipped = 0)

        val result = execute(listOf(bash(System.getenv("PATH")), containerSuitesScript.invariantSeparatorsPath))

        assertThat(result.first).isEqualTo(1)
        assertThat(result.second).contains(
            "::error::MariaDbStorageTest did not run: 0 of its 0 tests were skipped.",
            "::error::SslModesTest did not run: taffy-storage/build/test-results/sslTest/" +
                "TEST-so.alaz.taffy.storage.SslModesTest.xml does not exist.",
        )
    }

    @Test
    fun theCiWorkflowBuildsReleaseBranchesAndPublishesASnapshotFromMainOnly() {
        val lines = ciWorkflow.readLines()
        val build = lines.dropWhile { it != "  build:" }.takeWhile { it != "  paper-floor:" }.map { it.trim() }
        val snapshot = lines.dropWhile { it != "  snapshot:" }.map { it.trim() }

        assertThat(lines.dropWhile { it != "  push:" }[1]).isEqualTo("    branches: [ main, \"release/**\" ]")
        assertThat(build.dropWhile { it != "- name: Build & test" }.filter { it.startsWith("run:") }.take(2))
            .containsExactly(
                "run: ./gradlew build --no-configuration-cache --stacktrace",
                "run: bash .github/scripts/require-container-suites.sh",
            )
        assertThat(snapshot).contains("if: github.event_name == 'push' && github.ref == 'refs/heads/main'")
        assertThat(snapshot.dropWhile { it != "- name: Check version and credentials" }.take(6)).containsExactly(
            "- name: Check version and credentials",
            "id: gate",
            "env:",
            "ALAZSO_REPO_USER: \${{ secrets.ALAZSO_REPO_USER }}",
            "ALAZSO_REPO_TOKEN: \${{ secrets.ALAZSO_REPO_TOKEN }}",
            "run: bash .github/scripts/snapshot-gate.sh",
        )
        assertThat(snapshot.filter { it.startsWith("if: steps.gate.outputs.publish") })
            .hasSize(3)
            .containsOnly("if: steps.gate.outputs.publish == 'true'")
        assertThat(lines.filter { it.contains("publishAllPublicationsToAlazsoRepository") }).hasSize(1)
        assertThat(snapshot).anyMatch { it.contains("publishAllPublicationsToAlazsoRepository") }
    }

    @Test
    fun aSnapshotVersionWithBothCredentialsIsPublished() {
        version("1.2.3-SNAPSHOT")

        val result = snapshotGate(user = "user", token = "token")

        assertThat(result.exitCode).isZero()
        assertThat(result.output).isEqualTo("publish=true\n")
    }

    @Test
    fun aSnapshotVersionWithoutACredentialIsNotPublished() {
        version("1.2.3-SNAPSHOT")

        val withoutUser = snapshotGate(user = "", token = "token")
        val withoutToken = snapshotGate(user = "user", token = "")

        assertThat(withoutUser.exitCode).isZero()
        assertThat(withoutUser.message).contains(
            "::notice::ALAZSO_REPO_USER or ALAZSO_REPO_TOKEN is not set; 1.2.3-SNAPSHOT is not published.",
        )
        assertThat(withoutToken.exitCode).isZero()
        assertThat(withoutToken.output).isEqualTo("publish=false\npublish=false\n")
    }

    @Test
    fun aReleaseVersionIsNotPublishedAsASnapshot() {
        version("1.2.3")

        val result = snapshotGate(user = "user", token = "token")

        assertThat(result.exitCode).isZero()
        assertThat(result.message)
            .contains("::notice::1.2.3 is not a snapshot; the Release workflow publishes it from its tag.")
        assertThat(result.output).isEqualTo("publish=false\n")
    }

    @Test
    fun aSnapshotSuffixInAnotherLetterCaseFailsTheSnapshotGate() {
        version("1.2.3-snapshot")
        val lower = snapshotGate(user = "user", token = "token")
        version("1.2.3-Snapshot")
        val mixed = snapshotGate(user = "", token = "")

        assertThat(lower.exitCode).isEqualTo(1)
        assertThat(lower.message).contains(
            "::error::1.2.3-snapshot is published nowhere: write its suffix as -SNAPSHOT in upper case.",
        )
        assertThat(mixed.exitCode).isEqualTo(1)
        assertThat(mixed.message).contains("::error::1.2.3-Snapshot is published nowhere")
        assertThat(output).doesNotExist()
    }

    @Test
    fun aVersionWithASpaceOrATabOrNoVersionFailsTheSnapshotGate() {
        version("1.2.3-SNAPSHOT ")
        val space = snapshotGate(user = "user", token = "token")
        version("1.2.3\t")
        val tab = snapshotGate(user = "user", token = "token")
        checkout.resolve("gradle.properties").writeText("group=so.alaz.demo\n")
        val missing = snapshotGate(user = "user", token = "token")

        assertThat(space.exitCode).isEqualTo(1)
        assertThat(space.message).contains(
            "::error::The version line of gradle.properties holds whitespace: [1.2.3-SNAPSHOT ]. Remove it.",
        )
        assertThat(tab.exitCode).isEqualTo(1)
        assertThat(tab.message)
            .contains("::error::The version line of gradle.properties holds whitespace: [1.2.3\t]")
        assertThat(missing.exitCode).isEqualTo(1)
        assertThat(missing.message).contains("::error::Could not read version from gradle.properties.")
        assertThat(output).doesNotExist()
    }

    @Test
    fun theSnapshotGateReadsAVersionLineThatEndsWithACarriageReturnWithoutIt() {
        checkout.resolve("gradle.properties").writeText("group=so.alaz.demo\r\nversion=1.2.3-SNAPSHOT\r\n")

        val result = snapshotGate(user = "user", token = "token")

        assertThat(result.exitCode).isZero()
        assertThat(result.output).isEqualTo("publish=true\n")
    }

    @Test
    fun onWindowsAPathWithoutGitForWindowsSkipsTheTest() {
        assumeTrue(windows)

        assertThatThrownBy { bash(directory.path) }.isInstanceOf(TestAbortedException::class.java)
        assertThat(File(bash(System.getenv("PATH")))).isFile()
    }

    private fun version(version: String) {
        checkout.resolve("gradle.properties").writeText("group=so.alaz.demo\nversion=$version\n")
    }

    private fun tag(name: String, commit: String) {
        git("update-ref", "refs/tags/$name", commit)
    }

    private fun resolve(event: String, dryRun: String, ref: String? = null): Result {
        val variables = mutableMapOf(
            "EVENT_NAME" to event,
            "DRY_RUN" to dryRun,
            "GITHUB_OUTPUT" to output.invariantSeparatorsPath,
        )
        if (ref != null) {
            variables["GITHUB_REF_NAME"] = ref
        }
        val result = execute(listOf(bash(System.getenv("PATH")), script.invariantSeparatorsPath), variables)
        return Result(result.first, result.third, if (output.isFile) output.readText() else "")
    }

    /** Runs snapshot-gate.sh with the two credentials. */
    private fun snapshotGate(user: String, token: String): Result {
        val variables = mapOf(
            "ALAZSO_REPO_USER" to user,
            "ALAZSO_REPO_TOKEN" to token,
            "GITHUB_OUTPUT" to output.invariantSeparatorsPath,
        )
        val result =
            execute(listOf(bash(System.getenv("PATH")), snapshotGateScript.invariantSeparatorsPath), variables)
        return Result(result.first, result.third, if (output.isFile) output.readText() else "", result.second)
    }

    /** Runs release-published.sh for the tag v1.2.3 of alazso/taffy with a gh on the PATH that gives [answer]. */
    private fun published(answer: String, exitCode: Int = 0, error: String = ""): Result {
        val stubs = directory.resolve("stubs").apply { mkdirs() }
        stubs.resolve("gh").apply {
            writeText(
                "#!/usr/bin/env bash\n" +
                    "printf '%s\\n' \"\$@\" > \"\$GH_ARGUMENTS\"\n" +
                    "printf '%s' \"\$GH_ANSWER\"\n" +
                    "printf '%s' \"\$GH_ERROR\" >&2\n" +
                    "exit \"\$GH_EXIT\"\n",
            )
            setExecutable(true)
        }
        val variables = mapOf(
            "PATH" to stubs.path + File.pathSeparator + System.getenv("PATH"),
            "TAG" to "v1.2.3",
            "GITHUB_REPOSITORY" to "alazso/taffy",
            "GITHUB_OUTPUT" to output.invariantSeparatorsPath,
            "GH_ARGUMENTS" to directory.resolve("gh-arguments").invariantSeparatorsPath,
            "GH_ANSWER" to answer,
            "GH_ERROR" to error,
            "GH_EXIT" to exitCode.toString(),
        )
        val result = execute(listOf(bash(System.getenv("PATH")), publishedScript.invariantSeparatorsPath), variables)
        return Result(result.first, result.third, if (output.isFile) output.readText() else "")
    }

    /** Writes the JUnit XML result of a taffy-storage suite into the checkout, as the [task] of a build does. */
    private fun suite(task: String, name: String, tests: Int, skipped: Int) {
        val file = checkout.resolve("taffy-storage/build/test-results/$task/TEST-so.alaz.taffy.storage.$name.xml")
        file.parentFile.mkdirs()
        file.writeText(
            "<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n" +
                "<testsuite name=\"so.alaz.taffy.storage.$name\" tests=\"$tests\" skipped=\"$skipped\"" +
                " failures=\"0\" errors=\"0\" timestamp=\"2026-11-28T18:50:23.691Z\" hostname=\"demo\"" +
                " time=\"0.01\">\n  <properties/>\n</testsuite>\n",
        )
    }

    private fun git(vararg arguments: String): String {
        val result = execute(listOf("git", *arguments), emptyMap())
        check(result.first == 0) { "git ${arguments.joinToString(" ")} exited with ${result.first}: ${result.third}" }
        return result.second.trim()
    }

    /** Runs [command] in the checkout and returns its exit code, standard output and standard error. */
    private fun execute(
        command: List<String>,
        variables: Map<String, String> = emptyMap(),
    ): Triple<Int, String, String> {
        val standardOutput = directory.resolve("stdout")
        val standardError = directory.resolve("stderr")
        val builder = ProcessBuilder(command).directory(checkout)
            .redirectOutput(standardOutput).redirectError(standardError)
        val environment = builder.environment()
        environment.keys.removeIf { it.startsWith("GIT_") || it.startsWith("GITHUB_") }
        environment.remove("EVENT_NAME")
        environment.remove("DRY_RUN")
        // The checkout reads no git configuration of the machine, so no commit hook, signing or template applies.
        environment["GIT_CONFIG_GLOBAL"] = directory.resolve("gitconfig").path
        environment["GIT_CONFIG_NOSYSTEM"] = "1"
        environment["GIT_AUTHOR_NAME"] = "Demo"
        environment["GIT_AUTHOR_EMAIL"] = "demo@example.com"
        environment["GIT_COMMITTER_NAME"] = "Demo"
        environment["GIT_COMMITTER_EMAIL"] = "demo@example.com"
        environment.putAll(variables)
        val process = builder.start()
        check(process.waitFor(60, TimeUnit.SECONDS)) { "${command.first()} did not exit within 60 seconds" }
        return Triple(process.exitValue(), standardOutput.readText(), standardError.readText())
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
