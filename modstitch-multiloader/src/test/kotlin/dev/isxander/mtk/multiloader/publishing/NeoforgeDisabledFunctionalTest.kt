package dev.isxander.mtk.multiloader.publishing

import dev.isxander.mtk.multiloader.utils.setupNeoforgeConfigurations
import org.gradle.api.Plugin
import org.gradle.api.Project
import org.gradle.testkit.runner.GradleRunner
import org.junit.jupiter.api.io.TempDir
import tools.jackson.databind.json.JsonMapper
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

// See PublicationCapabilitiesFunctionalTest
class NeoforgeDisabledFixturePlugin : Plugin<Project> {
    override fun apply(project: Project) {
        project.pluginManager.apply("java-library")
        setupFeatures(project, neoforgeEnabled = false)
        setupNeoforgeConfigurations(project)
        configurePublicationCapabilities(project, neoforgeEnabled = false)
    }
}

class NeoforgeDisabledFunctionalTest {
    @TempDir
    lateinit var projectDir: File

    @Test
    fun `disabled neoforge keeps declarations valid but publishes only common and fabric`() {
        projectDir.resolve("settings.gradle.kts").writeText("""rootProject.name = "disabled-neoforge"""")
        projectDir.resolve("build.gradle.kts").writeText(
            """
            import org.gradle.api.tasks.SourceSetContainer

            plugins {
                id("dev.isxander.mtk.multiloader") apply false
                `maven-publish`
            }
            apply<dev.isxander.mtk.multiloader.publishing.NeoforgeDisabledFixturePlugin>()
            group = "dev.isxander"
            version = "1.0"

            val sourceSets = extensions.getByName("sourceSets") as SourceSetContainer
            check(sourceSets.findByName("neoforge") != null) { "neoforge source set missing" }
            listOf(
                "neoforgeImplementation",
                "neoforgeCompileOnly",
                "neoforgeRuntimeOnly",
                "neoforgeApi",
                "neoforgeCompileOnlyApi",
                "neoforgeInclude",
                "neoforgeLocalRuntime",
            ).forEach { name ->
                check(configurations.findByName(name) != null) { "missing configuration " + name }
            }
            check(tasks.findByName("neoforgeJar") == null) { "neoforgeJar should not exist" }

            publishing {
                publications {
                    create<MavenPublication>("mod") {
                        from(components["java"])
                    }
                }
                repositories { maven { url = uri("repo") } }
            }
            """.trimIndent()
        )

        val runner = GradleRunner.create().withProjectDir(projectDir).withPluginClasspath()
        runner.withPluginClasspath(runner.pluginClasspath + File(NeoforgeDisabledFixturePlugin::class.java.protectionDomain.codeSource.location.toURI()))
        runner.withArguments("publish", "--configuration-cache", "--stacktrace").build()
        val cached = runner.withArguments("publish", "--configuration-cache", "--rerun-tasks", "--stacktrace").build()
        assertTrue(cached.output.contains("Reusing configuration cache."))

        val metadata = JsonMapper.builder().build().readTree(projectDir.resolve("repo/dev/isxander/disabled-neoforge/1.0/disabled-neoforge-1.0.module"))
        val variants = metadata.path("variants").values().toList()
        assertEquals(8, variants.size)
        for (variant in variants) {
            val loader = variant.path("attributes").path("io.github.mcgradleconventions.loader").stringValue()
            assertTrue(loader in setOf("common", "fabric"), "unexpected loader variant $loader")
            val capabilities = variant.path("capabilities").values().map {
                "${it.path("group").stringValue()}:${it.path("name").stringValue()}:${it.path("version").stringValue()}"
            }.toSet()
            assertEquals(
                setOf(
                    "dev.isxander:disabled-neoforge:1.0",
                    "dev.isxander:disabled-neoforge-$loader:1.0",
                ),
                capabilities,
                variant.path("name").stringValue(),
            )
        }
    }
}
