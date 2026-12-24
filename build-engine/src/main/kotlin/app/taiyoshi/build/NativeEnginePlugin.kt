package app.taiyoshi.build

import java.io.File
import org.gradle.api.Action
import org.gradle.api.Plugin
import org.gradle.api.Project
import org.gradle.api.tasks.Exec

/**
 * Convention plugin that cross-compiles the Rust engine before assembly
 * and exposes its outputs as `jniLibs`.
 *
 * - `scripts/compile-native.sh` produces
 *   `build/native-libs/<abi>/libtaiyoshi-engine.so`.
 * - The app module points `sourceSets.main.jniLibs` at that directory
 *   (declared in app/build.gradle.kts).
 * - `-Ptaiyoshi.skipNative=true` (or `taiyoshi.skipNative=true` in
 *   gradle.properties) skips native compilation, e.g. for JVM-only jobs.
 *
 * Skipping means the resulting APKs will NOT contain the native library;
 * the app then runs on the Kotlin fallback (NativeEngine.available=false).
 */
class NativeEnginePlugin : Plugin<Project> {

    override fun apply(project: Project) {
        val extension = project.extensions.create(
            "nativeEngine",
            NativeEngineExtension::class.java,
        )

        val rootDir = project.rootProject.projectDir
        val nativeLibsDir = File(rootDir, "build/native-libs")

        // Explicit Action SAM constructors: the kotlin-dsl bundle also
        // exposes vararg/receiver-lambda overloads that make trailing
        // lambdas ambiguous (and illegal for vararg positions).
        val buildTask = project.tasks.register(
            "buildNativeEngine",
            Exec::class.java,
            Action { task ->
                task.group = "native"
                task.description = "Cross-compiles libtaiyoshi-engine.so for all Android ABIs"
                task.workingDir = rootDir
                task.commandLine("bash", "scripts/compile-native.sh")
                task.inputs.file(File(rootDir, "scripts/compile-native.sh"))
                task.inputs.dir(File(rootDir, "native/taiyoshi-engine/src"))
                task.inputs.file(File(rootDir, "native/taiyoshi-engine/Cargo.toml"))
                task.outputs.dir(nativeLibsDir)
            },
        )

        project.tasks.matching { it.name == "preBuild" }.configureEach(Action { preBuild ->
            val skipProperty = project.providers
                .gradleProperty("taiyoshi.skipNative")
                .map(String::toBoolean)
                .orElse(false)
            preBuild.dependsOn(project.provider {
                if (skipProperty.get() || extension.skip) {
                    emptyList<Any>()
                } else {
                    listOf(buildTask)
                }
            })
        })
    }
}

abstract class NativeEngineExtension {
    /** Set in the app build script to force-disable native compilation. */
    var skip: Boolean = false
}
