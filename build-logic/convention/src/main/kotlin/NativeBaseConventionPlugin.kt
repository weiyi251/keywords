/*
 * SPDX-FileCopyrightText: 2015 - 2026 Rime community
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
import com.android.build.api.dsl.CommonExtension
import org.gradle.api.Plugin
import org.gradle.api.Project
import org.gradle.api.tasks.Delete
import org.gradle.kotlin.dsl.configure
import org.gradle.kotlin.dsl.register

open class NativeBaseConventionPlugin : Plugin<Project> {
    override fun apply(target: Project) {
        target.extensions.configure<CommonExtension> {
            ndkVersion = target.ndkVersion
            defaultConfig.apply {
                @Suppress("UnstableApiUsage")
                externalNativeBuild {
                    cmake {
                        arguments("-DANDROID_STL=c++_static")
                        // 2026-10-03：librime-lua 依赖 boost 1.89，在 Windows 上
                        // 仅configure 就要 20 分钟以上、编译以小时计。
                        // 用 -Ptrime.withLua=false 跳过，默认 ON 与上游一致。
                        val withLua =
                            target.providers.gradleProperty("trime.withLua").orNull?.toBoolean() ?: true
                        if (!withLua) {
                            arguments("-DTRIME_WITH_LUA=OFF")
                        }
                        // OpenCC 的数据生成用 FindPythonInterp 找解释器；Gradle 进程的 PATH
                        // 里通常没有 python（Windows 上是空壳），新变体首次 configure 会直接失败。
                        // 把 dev.py 已设好的 PYTHON 显式传进去，debug/preview 都能复用。
                        val python =
                            System.getenv("PYTHON")?.takeIf { it.isNotBlank() }
                                ?: target.providers.gradleProperty("python.executable").orNull
                        if (!python.isNullOrBlank()) {
                            arguments("-DPYTHON_EXECUTABLE=$python")
                        }
                    }
                }
            }
            // Use prebuilt JNI library if the "app/prebuilt" exists
            //
            // Steps to generate the prebuilt directory:
            // $ ./gradlew app:assembleRelease
            // $ cp --recursive app/build/intermediates/stripped_native_libs/universalRelease/out/lib app/prebuilt
            if (target.file("prebuilt").exists()) {
                sourceSets.getByName("main").jniLibs.srcDirs(setOf("prebuilt"))
            } else {
                externalNativeBuild.apply {
                    cmake {
                        version = target.cmakeVersion
                        path("src/main/jni/CMakeLists.txt")
                    }
                }
            }

            splits.abi {
                isEnable = true
                isUniversalApk = false
                reset()
                (target.buildAbiOverride?.split(",") ?: Versions.supportedAbis).forEach {
                    include(it)
                }
            }
        }
        registerCleanCxxTask(target)
    }

    private fun registerCleanCxxTask(project: Project) {
        project
            .tasks.register<Delete>("cleanCxxIntermediates") {
                delete(project.file(".cxx"))
            }.also {
                project.cleanTask.dependsOn(it)
            }
    }
}
