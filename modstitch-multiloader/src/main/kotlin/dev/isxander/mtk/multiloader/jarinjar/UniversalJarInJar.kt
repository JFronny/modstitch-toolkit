package dev.isxander.mtk.multiloader.jarinjar

import dev.isxander.mtk.multiloader.utils.sourceSets
import org.gradle.api.NamedDomainObjectProvider
import org.gradle.api.Project
import org.gradle.api.artifacts.Configuration
import org.gradle.api.artifacts.Dependency
import org.gradle.api.artifacts.ModuleDependency
import org.gradle.api.attributes.*
import org.gradle.api.file.DuplicatesStrategy
import org.gradle.api.tasks.SourceSet
import org.gradle.api.tasks.TaskProvider
import org.gradle.api.tasks.bundling.Jar
import org.gradle.kotlin.dsl.assign
import org.gradle.kotlin.dsl.invoke
import org.gradle.kotlin.dsl.named
import org.gradle.kotlin.dsl.register
import org.gradle.language.jvm.tasks.ProcessResources
import javax.inject.Inject

abstract class UniversalJarInJar @Inject constructor() {
    fun setup(
        target: Project,
        universalJar: TaskProvider<out Jar>,
        neoforgeEnabled: Boolean,
        splitSources: Boolean,
    ) {
        val fabricIncludeConfig = target.configurations.named("fabricInclude")
        val commonIncludeConfig = target.configurations.dependencyScope("commonInclude")

        fabricIncludeConfig {
            extendsFrom(commonIncludeConfig.get())
        }

        val neoforgeIncludeConfig = if (neoforgeEnabled) {
            target.configurations.named("neoforgeInclude") {
                extendsFrom(commonIncludeConfig.get())
            }
        } else {
            null
        }

        val embeddedInternalConfig = if (neoforgeIncludeConfig != null) {
            includeInternalConfig(target, fabricIncludeConfig, neoforgeIncludeConfig)
        } else {
            includeInternalConfig(target, fabricIncludeConfig)
        }
        val fabricMetadataInternalConfig = includeInternalConfig(
            target,
            fabricIncludeConfig,
        )
        val neoforgeMetadataInternalConfig = neoforgeIncludeConfig?.let {
            includeInternalConfig(target, it)
        }

        val resolveJarsTask = target.tasks.register<ResolveJarsTask>("resolveEmbeddedJarsJars") {
            group = "modstitch/multiloader"

            embeddedFrom(embeddedInternalConfig)
            fabricFrom(fabricMetadataInternalConfig)
            neoforgeMetadataInternalConfig?.let { neoforgeFrom(it) }
            outputDirectory = target.layout.buildDirectory.dir("modstitch-multiloader/embedjars/jars")
            fabricResolvedJarsFile =
                target.layout.buildDirectory.file("modstitch-multiloader/embedjars/fabric-resolved-jars.json")
            neoforgeResolvedJarsFile =
                target.layout.buildDirectory.file("modstitch-multiloader/embedjars/neoforge-resolved-jars.json")
        }

        val generateJarJarMetadataTask = if (neoforgeEnabled) {
            target.tasks.register<GenerateJarJarMetadataTask>("generateJarJarMetadata") {
                group = "modstitch/multiloader"

                resolvedJarsFile = resolveJarsTask.flatMap { it.neoforgeResolvedJarsFile }
                metadataFile = target.layout.buildDirectory.file("modstitch-multiloader/embedjars/metadata.json")
            }
        } else {
            null
        }

        val main = target.sourceSets.getByName(SourceSet.MAIN_SOURCE_SET_NAME)
        val client = if (splitSources) target.sourceSets.getByName("client") else null
        val fabric = target.sourceSets.getByName("fabric")
        val processMainResources = target.tasks.named<ProcessResources>(main.processResourcesTaskName)
        val processClientResources = client?.let {
            target.tasks.named<ProcessResources>(it.processResourcesTaskName)
        }
        val processFabricResources = target.tasks.named<ProcessResources>(fabric.processResourcesTaskName)
        val fabricModJson = target.layout.file(
            processFabricResources.map { it.destinationDir.resolve("fabric.mod.json") },
        )

        val patchFabricModJsonTask = target.tasks.register<PatchFabricModJsonTask>("patchFabricModJson") {
            group = "modstitch/multiloader"

            resolvedJarsFile = resolveJarsTask.flatMap { it.fabricResolvedJarsFile }

            inputFabricModJson = fabricModJson

            outputFabricModJson = target.layout.buildDirectory.file("modstitch-multiloader/embedjars/fabric.mod.json")
        }

        val processUniversalResources = target.tasks.register<ProcessResources>("processUniversalResources") {
            group = "modstitch/multiloader"

            duplicatesStrategy = DuplicatesStrategy.FAIL
            destinationDir = target.layout.buildDirectory.dir("modstitch-multiloader/universal-resources").get().asFile

            from(processMainResources.map { it.destinationDir })
            if (processClientResources != null) {
                from(processClientResources.map { it.destinationDir })
            }
            from(processFabricResources.map { it.destinationDir }) {
                exclude("fabric.mod.json")
            }
            if (neoforgeEnabled) {
                val neoforge = target.sourceSets.getByName("neoforge")
                from(target.tasks.named<ProcessResources>(neoforge.processResourcesTaskName).map { it.destinationDir })
            }

            from(resolveJarsTask.flatMap { it.outputDirectory })
            if (generateJarJarMetadataTask != null) {
                from(generateJarJarMetadataTask.flatMap { it.metadataFile }) {
                    into("META-INF/jarjar")
                    rename { "metadata.json" }
                }
            }
            from(patchFabricModJsonTask.flatMap { it.outputFabricModJson }) {
                into("")
                rename { "fabric.mod.json" }
            }
        }

        universalJar.configure {
            from(processUniversalResources)
        }
    }

    private fun includeInternalConfig(
        target: Project,
        vararg sourceConfigurations: NamedDomainObjectProvider<out Configuration>,
    ): Configuration = target.configurations.detachedConfiguration().apply {
        isCanBeResolved = true
        isCanBeConsumed = false

        dependencies.addAllLater(target.provider {
            sourceConfigurations.flatMap { sourceConfiguration ->
                sourceConfiguration.get().allDependencies.map { dependency ->
                    dependency.copyForIncludeResolution()
                }
            }
        })

        attributes {
            attribute(Usage.USAGE_ATTRIBUTE, target.objects.named(Usage::class.java, Usage.JAVA_RUNTIME))
            attribute(
                LibraryElements.LIBRARY_ELEMENTS_ATTRIBUTE,
                target.objects.named(LibraryElements::class.java, LibraryElements.JAR),
            )
            attribute(Category.CATEGORY_ATTRIBUTE, target.objects.named(Category::class.java, Category.LIBRARY))
            attribute(Bundling.BUNDLING_ATTRIBUTE, target.objects.named(Bundling::class.java, Bundling.EXTERNAL))
        }
    }

    private val Dependency.isPlatformDependency: Boolean
        get() = (this as? HasConfigurableAttributes<*>)
            ?.attributes
            ?.getAttribute(Category.CATEGORY_ATTRIBUTE)
            ?.name
            ?.let { it in listOf(Category.ENFORCED_PLATFORM, Category.REGULAR_PLATFORM) } == true

    private fun Dependency.copyForIncludeResolution(): Dependency =
        when {
            isPlatformDependency -> copy()
            this is ModuleDependency -> copy().apply { isTransitive = false }
            else -> copy()
        }
}
