package dev.isxander.mtk.multiloader.utils

import org.gradle.api.Project
import org.gradle.kotlin.dsl.*

/**
 * Registers the NeoForge dependency configurations.
 */
internal fun setupNeoforgeConfigurations(target: Project) {
    target.configurations {
        dependencyScope("neoforgeInclude")
        dependencyScope("neoforgeLocalRuntime")

        // Declares `neoforgeApi` and `neoforgeCompileOnlyApi` if mod dev gradle isn't applied
        val neoforge = target.sourceSets.getByName("neoforge")
        listOf(neoforge.apiConfigurationName, neoforge.compileOnlyApiConfigurationName).forEach { name ->
            if (findByName(name) == null) {
                dependencyScope(name)
            }
        }
    }
}
