// SPDX-FileCopyrightText: 2026 KeyWords IME contributors
//
// SPDX-License-Identifier: GPL-3.0-or-later

import com.android.build.api.variant.ApplicationAndroidComponentsExtension
import org.gradle.api.DefaultTask
import org.gradle.api.Plugin
import org.gradle.api.Project
import org.gradle.api.file.DirectoryProperty
import org.gradle.api.file.RegularFileProperty
import org.gradle.api.provider.ListProperty
import org.gradle.api.provider.Property
import org.gradle.api.tasks.CacheableTask
import org.gradle.api.tasks.Input
import org.gradle.api.tasks.InputDirectory
import org.gradle.api.tasks.InputFile
import org.gradle.api.tasks.OutputDirectory
import org.gradle.api.tasks.PathSensitive
import org.gradle.api.tasks.PathSensitivity
import org.gradle.api.tasks.TaskAction
import org.gradle.kotlin.dsl.configure
import org.gradle.kotlin.dsl.register
import org.gradle.process.ExecOperations
import javax.inject.Inject

/**
 * 把青简 Qingjian 的释义表转成 .hhdict 打进 APK。
 *
 * 与 [CedictDictionaryPlugin] 并行存在：那一条产出原版 CC-CEDICT 词典，
 * 这一条产出多语言词典，两者文件名不同，运行时由用户偏好选择。
 *
 * 转换逻辑在仓库外的 tools/glossary_to_hhdict.py（Python）。
 * 这里只在 Gradle 里调用它并做输入校验，不重复实现二进制布局——
 * 布局的权威定义是 Kotlin 侧的 CedictDictionaryGenerator.writeDictionary，
 * 交叉校验由 QingjianGlossaryDictionaryTest 负责。
 */
class QingjianGlossaryPlugin : Plugin<Project> {
    override fun apply(target: Project) {
        val generateTask =
            target.tasks.register<GenerateQingjianGlossaryTask>(TASK_NAME) {
                glossaryDirectory.set(target.layout.projectDirectory.dir("dictionary/qingjian-glossary"))
                // 脚本在仓库根的 tools/ 下；app 模块的 projectDirectory 是 app/
                scriptFile.set(target.layout.projectDirectory.file("../tools/glossary_to_hhdict.py"))
                pythonExecutable.set(
                    target.providers.environmentVariable("PYTHON").orElse("python"),
                )
                releaseStamp.set(
                    target.providers.gradleProperty("qingjianGlossaryRelease").orElse("2026-09-05"),
                )
                // 与 BilingualCandidateSource 一一对应；缺表会在执行期跳过而非报错
                languages.set(listOf("en"))
                outputDirectory.set(target.layout.buildDirectory.dir("generated/assets/qingjian-glossary"))
            }
        target.extensions.configure<ApplicationAndroidComponentsExtension> {
            onVariants(selector().all()) { variant ->
                variant.sources.assets?.addGeneratedSourceDirectory(
                    generateTask,
                    GenerateQingjianGlossaryTask::outputDirectory,
                )
            }
        }
    }

    companion object {
        const val TASK_NAME = "generateQingjianGlossary"
    }
}

@CacheableTask
abstract class GenerateQingjianGlossaryTask : DefaultTask() {
    @get:Inject
    abstract val execOperations: ExecOperations

    /** 语言代码到资产名的映射。输出名必须是 BilingualCandidateSource.assetName。 */
    @get:Input
    abstract val languages: ListProperty<String>

    @get:InputDirectory
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val glossaryDirectory: DirectoryProperty

    @get:InputFile
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val scriptFile: RegularFileProperty

    @get:Input
    abstract val pythonExecutable: Property<String>

    @get:Input
    abstract val releaseStamp: Property<String>

    @get:OutputDirectory
    abstract val outputDirectory: DirectoryProperty

    @TaskAction
    fun generate() {
        val languages = languages.get()
        if (languages.isEmpty()) {
            logger.lifecycle("No Qingjian glossary language configured, skipping")
            return
        }
        val script = scriptFile.get().asFile
        val outputDir = outputDirectory.get().asFile.apply { mkdirs() }
        val python = pythonExecutable.get()

        languages.forEach { language ->
            val source = glossaryDirectory.get().asFile.resolve("glossary-$language.tsv")
            if (!source.isFile) {
                // 缺表不阻断构建：至少要有默认语言可用，否则输入法会全无译词
                logger.warn("Qingjian glossary source missing, skipped: $source")
                return@forEach
            }
            val entryCount = countLines(source)
            val output = outputDir.resolve("bilingual_qingjian_$language.hhdict")
            val release = "qingjian-${releaseStamp.get()}-$language"

            execOperations.exec {
                commandLine(
                    listOf(
                        python, script.absolutePath,
                        "--source", source.absolutePath,
                        "--output", output.absolutePath,
                        "--release", release,
                        // 不传这个参数会退回 en，日语表会被拉丁字符集拒掉 99%
                        "--language", language,
                    ),
                )
                // 脚本失败就让构建失败：静默产出空词典会在手机上表现为「译词全没了」
                isIgnoreExitValue = false
            }
            if (!output.isFile || output.length() == 0L) {
                error("Qingjian glossary generation produced no output: $output")
            }
            logger.lifecycle(
                "Qingjian $language: $entryCount source lines -> ${output.length()} bytes ($release)",
            )
        }
    }

    private fun countLines(file: java.io.File): Int {
        var count = 0
        file.bufferedReader(Charsets.UTF_8).useLines { lines ->
            lines.forEach { if (it.isNotBlank() && !it.startsWith("#")) count++ }
        }
        return count
    }
}
