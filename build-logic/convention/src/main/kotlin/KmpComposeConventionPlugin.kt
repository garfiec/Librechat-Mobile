import org.gradle.api.Plugin
import org.gradle.api.Project
import org.gradle.api.file.Directory
import org.gradle.api.provider.Provider
import org.gradle.api.tasks.Sync
import org.gradle.kotlin.dsl.configure
import org.gradle.kotlin.dsl.getByType
import org.gradle.kotlin.dsl.register
import org.jetbrains.compose.ComposeExtension
import org.jetbrains.compose.resources.ResourcesExtension
import org.jetbrains.kotlin.compose.compiler.gradle.ComposeCompilerGradlePluginExtension
import org.jetbrains.kotlin.gradle.dsl.KotlinMultiplatformExtension

class KmpComposeConventionPlugin : Plugin<Project> {
    override fun apply(target: Project) {
        with(target) {
            pluginManager.apply("org.jetbrains.compose")
            pluginManager.apply("org.jetbrains.kotlin.plugin.compose")

            // Apply the shared stability config to every target (JVM, Android, iOS). The Android
            // convention plugin wires this via KotlinCompile freeCompilerArgs, which only reaches
            // JVM/Android compilations — KMP modules need the compose-compiler extension to also
            // cover native, so commonMain composables get the configured stable types.
            extensions.configure<ComposeCompilerGradlePluginExtension> {
                val stabilityConfig = rootProject.layout.projectDirectory.file("compose-stability.conf")
                if (stabilityConfig.asFile.exists()) {
                    stabilityConfigurationFiles.add(stabilityConfig)
                }
                if (providers.gradleProperty("enableComposeCompilerReports").orNull == "true") {
                    val reportsDir = layout.buildDirectory.dir("compose_metrics")
                    reportsDestination.set(reportsDir)
                    metricsDestination.set(reportsDir)
                }
            }

            val composeExtension = extensions.getByType<ComposeExtension>()
            val compose = composeExtension.dependencies

            // Override Compose Resources' default package. ResourcesExtension is a
            // sub-extension of ComposeExtension — `extensions.configure<ResourcesExtension>`
            // at project level throws "extension does not exist".
            composeExtension.extensions.configure<ResourcesExtension> {
                val modulePath = project.path.removePrefix(":").replace(":", ".")
                packageOfResClass = "com.garfiec.librechat.$modulePath.resources"
                legacyLanguageFolders()?.let { customDirectory("commonMain", it) }
            }

            extensions.configure<KotlinMultiplatformExtension> {
                sourceSets.commonMain.dependencies {
                    implementation(compose.runtime)
                    implementation(compose.foundation)
                    implementation(compose.material3)
                    implementation(compose.materialIconsExtended)
                    implementation(compose.ui)
                    implementation(compose.animation)
                    @Suppress("DEPRECATION")
                    implementation(compose.components.resources)
                    @Suppress("DEPRECATION")
                    implementation(compose.components.uiToolingPreview)
                }
            }

            // Android Studio renders @Preview with this; no code references it.
            @Suppress("DEPRECATION")
            dependencies.add("debugImplementation", compose.uiTooling)
        }
    }

    // Compose resources match Locale.getLanguage() literally, which is the legacy code (in, iw, ji) on
    // Android before 15, so each values-<new> folder also ships as values-<legacy>.
    private fun Project.legacyLanguageFolders(): Provider<Directory>? {
        val source = layout.projectDirectory.dir("src/commonMain/composeResources")
        if (!source.asFile.isDirectory) return null
        val output = layout.buildDirectory.dir("generated/composeResourcesWithLegacyLanguages/commonMain")
        val sync = tasks.register<Sync>("syncComposeResourcesWithLegacyLanguages") {
            from(source)
            LEGACY_LANGUAGE_CODES.forEach { (current, legacy) ->
                from(source.dir("values-$current")) { into("values-$legacy") }
            }
            into(output)
        }
        return sync.map { output.get() }
    }

    private companion object {
        val LEGACY_LANGUAGE_CODES = mapOf("id" to "in", "he" to "iw", "yi" to "ji")
    }
}
