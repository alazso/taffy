package so.alaz.taffy.gradle

import java.io.File
import java.net.InetAddress
import java.net.ServerSocket
import org.assertj.core.api.Assertions.assertThat
import org.gradle.testkit.runner.BuildResult
import org.gradle.testkit.runner.GradleRunner
import org.gradle.testkit.runner.TaskOutcome
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir

/**
 * Taffy's own gradle/skip-published-releases.gradle.kts, applied to a build that publishes to [repository] by the
 * build itself or by .github/scripts/skip-published-releases.init.gradle.kts, the init script of the plugin release
 * workflow.
 */
class SkipPublishedReleasesTest {

    @TempDir
    lateinit var projectDirectory: File

    private val repository = FakeMavenRepository()

    private val script = File(System.getProperty("taffy.sourceRoot"))
        .resolve("gradle/skip-published-releases.gradle.kts")

    private val initScript = File(System.getProperty("taffy.sourceRoot"))
        .resolve(".github/scripts/skip-published-releases.init.gradle.kts")

    private val module = "so/alaz/demo/demo"

    private val metadata = "$module/maven-metadata.xml"

    private val publishToAlazso = ":publishLibraryPublicationToAlazsoRepository"

    @AfterEach
    fun stopRepository() {
        repository.close()
    }

    @Test
    fun aReleaseIsUploadedWithItsMetadataLastAndARerunSkipsIt() {
        demo("1.2.3")

        val first = run(publishToAlazso, "--configuration-cache")

        assertThat(first.task(publishToAlazso)?.outcome).isEqualTo(TaskOutcome.SUCCESS)
        assertThat(repository.uploadedFiles()).containsExactly(
            "$module/1.2.3/demo-1.2.3.jar",
            "$module/1.2.3/demo-1.2.3.pom",
            "$module/1.2.3/demo-1.2.3.module",
            metadata,
        )
        assertThat(repository.uploaded().takeLast(5)).containsExactly(
            metadata,
            "$metadata.sha1",
            "$metadata.md5",
            "$metadata.sha256",
            "$metadata.sha512",
        )
        repository.clearUploads()

        val second = run(publishToAlazso, "--configuration-cache")

        assertThat(second.output).contains("Reusing configuration cache.")
        assertThat(second.task(publishToAlazso)?.outcome).isEqualTo(TaskOutcome.SKIPPED)
        assertThat(second.output).contains("$module/1.2.3/demo-1.2.3.pom is already complete in the alazso repository")
        assertThat(repository.uploaded()).isEmpty()
    }

    @Test
    fun aReleaseInterruptedBeforeItsMetadataIsUploadedAgain() {
        repository.put("$module/1.2.3/demo-1.2.3.jar")
        repository.putPom("so/alaz/demo", "demo", "1.2.3")
        repository.putMetadata("so/alaz/demo", "demo", "1.2.2")
        repository.putSha512(metadata)
        demo("1.2.3")

        val result = run(publishToAlazso)

        assertThat(result.task(publishToAlazso)?.outcome).isEqualTo(TaskOutcome.SUCCESS)
        assertThat(repository.uploadedFiles()).contains("$module/1.2.3/demo-1.2.3.module", metadata)
    }

    @Test
    fun aReleaseInterruptedBeforeTheChecksumsOfItsMetadataIsUploadedAgain() {
        repository.putPom("so/alaz/demo", "demo", "1.2.3")
        repository.putMetadata("so/alaz/demo", "demo", "1.2.3")
        demo("1.2.3")

        val result = run(publishToAlazso)

        assertThat(result.task(publishToAlazso)?.outcome).isEqualTo(TaskOutcome.SUCCESS)
        assertThat(result.output).doesNotContain("is already complete in the alazso repository")
        assertThat(repository.uploaded()).contains("$module/1.2.3/demo-1.2.3.jar", "$metadata.sha512")
    }

    @Test
    fun aReleaseWhoseMetadataSha512IsOfTheMetadataBeforeItIsUploadedAgain() {
        repository.putMetadata("so/alaz/demo", "demo", "1.2.2")
        repository.putSha512(metadata)
        repository.putMetadata("so/alaz/demo", "demo", "1.2.2", "1.2.3")
        repository.putPom("so/alaz/demo", "demo", "1.2.3")
        demo("1.2.3")

        val result = run(publishToAlazso)

        assertThat(result.task(publishToAlazso)?.outcome).isEqualTo(TaskOutcome.SUCCESS)
        assertThat(result.output).doesNotContain("is already complete in the alazso repository")
        assertThat(repository.uploaded()).contains("$module/1.2.3/demo-1.2.3.jar", "$metadata.sha512")
    }

    @Test
    fun aReleaseListedInTheMetadataWithoutItsPomIsUploadedAgain() {
        repository.putMetadata("so/alaz/demo", "demo", "1.2.3")
        repository.putSha512(metadata)
        demo("1.2.3")

        val result = run(publishToAlazso)

        assertThat(result.task(publishToAlazso)?.outcome).isEqualTo(TaskOutcome.SUCCESS)
        assertThat(repository.uploadedFiles()).contains("$module/1.2.3/demo-1.2.3.pom")
    }

    @Test
    fun aReleaseIsUploadedWhenTheRepositoryAnswersAGetWith500() {
        repository.putRelease("so/alaz/demo", "demo", "1.2.3")
        repository.failNextGets(500)
        demo("1.2.3")

        val result = run(publishToAlazso)

        assertThat(result.task(publishToAlazso)?.outcome).isEqualTo(TaskOutcome.SUCCESS)
        assertThat(result.output).doesNotContain("is already complete in the alazso repository")
        assertThat(repository.uploadedFiles()).contains("$module/1.2.3/demo-1.2.3.jar", metadata)
    }

    @Test
    fun aReleaseIsPublishedWithAWarningWhenTheRepositoryCannotBeReached() {
        val closed = ServerSocket(0, 0, InetAddress.getByName("127.0.0.1")).use { socket ->
            "http://127.0.0.1:${socket.localPort}/releases"
        }
        demo("1.2.3", url = closed)

        val result = runner(publishToAlazso).buildAndFail()

        assertThat(result.task(publishToAlazso)?.outcome).isEqualTo(TaskOutcome.FAILED)
        assertThat(result.output).contains(
            "Could not check $closed/$module/1.2.3/demo-1.2.3.pom in the alazso repository, so $publishToAlazso runs",
            "Failed to publish publication 'library' to repository 'alazso'",
        )
    }

    @Test
    fun aSnapshotIsUploadedEvenWhenTheRepositoryHasIt() {
        repository.putRelease("so/alaz/demo", "demo", "1.2.3-SNAPSHOT")
        demo("1.2.3-SNAPSHOT")

        val result = run(publishToAlazso)

        assertThat(result.task(publishToAlazso)?.outcome).isEqualTo(TaskOutcome.SUCCESS)
        assertThat(repository.uploadedFiles()).anyMatch { it.startsWith("$module/1.2.3-SNAPSHOT/demo-1.2.3-") }
    }

    @Test
    fun aSnapshotInLowerCaseIsUploadedEvenWhenTheRepositoryHasIt() {
        repository.putRelease("so/alaz/demo", "demo", "1.2.3-snapshot")
        demo("1.2.3-snapshot")

        val result = run(publishToAlazso)

        assertThat(result.task(publishToAlazso)?.outcome).isEqualTo(TaskOutcome.SUCCESS)
        assertThat(result.output).doesNotContain("is already complete in the alazso repository")
        assertThat(repository.uploadedFiles()).contains("$module/1.2.3-snapshot/demo-1.2.3-snapshot.jar")
    }

    @Test
    fun aRepositoryWithAnotherNameIsUploadedToEvenWhenItHasTheRelease() {
        repository.putRelease("so/alaz/demo", "demo", "1.2.3")
        demo("1.2.3", repositoryName = "mirror")

        val result = run(":publishLibraryPublicationToMirrorRepository")

        assertThat(result.task(":publishLibraryPublicationToMirrorRepository")?.outcome).isEqualTo(TaskOutcome.SUCCESS)
        assertThat(repository.uploadedFiles()).contains("$module/1.2.3/demo-1.2.3.jar")
    }

    @Test
    fun theInitScriptAppliesTheScriptToABuildThatDoesNotApplyItAndARerunSkipsTheRelease() {
        demo("1.2.3", applyScript = false)
        val scripts = projectDirectory.resolve("release-scripts").apply { mkdirs() }
        script.copyTo(scripts.resolve("skip-published-releases.gradle.kts"))
        val environment = System.getenv() + ("TAFFY_RELEASE_SCRIPTS" to scripts.path)

        val first = runner(publishToAlazso, "--init-script", initScript.path).withEnvironment(environment).build()
        repository.clearUploads()
        val second = runner(publishToAlazso, "--init-script", initScript.path).withEnvironment(environment).build()

        assertThat(first.task(publishToAlazso)?.outcome).isEqualTo(TaskOutcome.SUCCESS)
        assertThat(second.task(publishToAlazso)?.outcome).isEqualTo(TaskOutcome.SKIPPED)
        assertThat(second.output).contains("$module/1.2.3/demo-1.2.3.pom is already complete in the alazso repository")
        assertThat(repository.uploaded()).isEmpty()
    }

    @Test
    fun theInitScriptFailsTheBuildWithoutTheDirectoryOfTheScript() {
        demo("1.2.3", applyScript = false)
        val unset = System.getenv() - "TAFFY_RELEASE_SCRIPTS"
        val empty = System.getenv() + ("TAFFY_RELEASE_SCRIPTS" to projectDirectory.resolve("none").path)

        val withoutVariable = runner("help", "--init-script", initScript.path).withEnvironment(unset).buildAndFail()
        val withoutScript = runner("help", "--init-script", initScript.path).withEnvironment(empty).buildAndFail()

        assertThat(withoutVariable.output)
            .contains("TAFFY_RELEASE_SCRIPTS names no directory that holds skip-published-releases.gradle.kts.")
        assertThat(withoutScript.output).contains("skip-published-releases.gradle.kts does not exist.")
    }

    private fun demo(
        version: String,
        repositoryName: String = "alazso",
        url: String = repository.url,
        applyScript: Boolean = true,
    ) {
        write("settings.gradle.kts", "rootProject.name = \"demo\"\n")
        write(
            "build.gradle.kts",
            """
            plugins {
                `java-library`
                `maven-publish`
            }
            group = "so.alaz.demo"
            version = "$version"
            publishing {
                publications {
                    create<MavenPublication>("library") {
                        from(components["java"])
                    }
                }
                repositories {
                    maven("$url") {
                        name = "$repositoryName"
                        isAllowInsecureProtocol = true
                    }
                }
            }
            """.trimIndent() + "\n" + if (applyScript) "apply(from = \"${script.invariantSeparatorsPath}\")\n" else "",
        )
        write("src/main/java/so/alaz/demo/Demo.java", "package so.alaz.demo;\n\npublic interface Demo {\n}\n")
    }

    private fun run(vararg arguments: String): BuildResult = runner(*arguments).build()

    private fun runner(vararg arguments: String): GradleRunner =
        GradleRunner.create()
            .withProjectDir(projectDirectory)
            .withArguments(*arguments, "--stacktrace")

    private fun write(path: String, content: String) {
        val file = projectDirectory.resolve(path)
        file.parentFile.mkdirs()
        file.writeText(content)
    }
}
