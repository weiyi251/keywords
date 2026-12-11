/*
 * SPDX-FileCopyrightText: 2026 KeyWords IME contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.ime.candidates.emoji

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import java.io.File

/**
 * 源码字面量守卫：emoji 接线里三处「删掉也不会报错、只会静默失效」的地方。
 *
 * 这类守卫在本项目是既有范式（见 `EnglishGlossPolicyTest`）——因为这几件事
 * **装机才发现、单测测不出**：
 *
 * 1. 点选分支：emoji 下标若漏了拦截，会把它当真实下标交给 Rime 的
 *    `selectCandidate`，表现是「点 emoji 上屏了一个不相干的中文词」。
 * 2. 长按拦截：漏了会给 emoji 弹「加入收藏／忘记该词」，点了还会改到用户词库。
 * 3. 注册表清空：候选变空时不清，会残留上一帧的 emoji，点到的和看到的不一致。
 *
 * 用字面量而不是行为测试，是因为这三处都在 Android / Rime 的边界上，
 * 单测里没有 InputMethodService 也没有 Rime 会话。
 */
class EmojiWiringGuardTest :
    FunSpec({

        val repoRoot = findRepoRoot()

        fun read(relative: String): String {
            val file = File(repoRoot, relative)
            file.exists() shouldBe true
            return file.readText()
        }

        test("点选入口必须拦下 emoji 哨兵下标，不能交给 Rime 的 selectCandidate") {
            val source = read("app/src/main/java/com/osfans/trime/ime/core/TrimeInputMethodService.kt")
            // 判据落在「真的存在一个以 isEmojiCandidateIndex 开头的 if 分支」上，
            // 而不是「文件里含这个字符串」——后者对 `if (false && ...)` 也放行，
            // 反向验证时第一次就漏了。
            val branchPattern = Regex("""if \(isEmojiCandidateIndex\(index\)\) \{""")
            (branchPattern.containsMatchIn(source)) shouldBe true
            (source.contains("EmojiCandidateRegistry.emojiAt(index)")) shouldBe true
            // 顺序：emoji 分支要出现在 postCandidateOperation 之前
            val emojiBranch = source.indexOf("if (isEmojiCandidateIndex(index))")
            val relay = source.indexOf("postCandidateOperation(expectedVersion)", emojiBranch)
            (emojiBranch in 0 until relay) shouldBe true
        }

        test("长按 emoji 格子必须吞掉事件，不弹中文词菜单") {
            val source = read("app/src/main/java/com/osfans/trime/ime/candidates/compact/CompactCandidateDelegate.kt")
            // 同一条教训：判据要落在「真的有一句 if (...) return true」上。
            // 用子串而不是正则：标签 `return@setOnItemLongClickListener` 里的 @ 与
            // 括号在正则里都要转义，写错会静默匹配不到（第一版就栽在这里）。
            val guardLine = "if (isEmojiCandidateIndex(item.globalIndex)) return@setOnItemLongClickListener true"
            (source.contains(guardLine)) shouldBe true
            val longClick = source.indexOf("setOnItemLongClickListener")
            val guard = source.indexOf(guardLine)
            val menu = source.indexOf("showCandidateActionMenu", longClick)
            // 守卫必须在 setOnItemLongClickListener 之后、弹菜单之前。
            (longClick in 0 until guard) shouldBe true
            (guard in 0 until menu) shouldBe true
        }

        test("emoji 候选为空时必须清空注册表，不能残留上一帧") {
            val source = read("app/src/main/java/com/osfans/trime/ime/candidates/compact/CompactCandidateDelegate.kt")
            (source.contains("EmojiCandidateRegistry.clear()")) shouldBe true
        }

        test("自定义表情覆盖必须在查内置表与缓存之前生效") {
            // 2026-12-12：用户可给某个词指定 emoji 与顺序。若 of() 先读缓存/内置表，
            // 自定义顺序会被旧值挡住，表现是「改了没反应」。
            val source = read("app/src/main/java/com/osfans/trime/ime/candidates/emoji/EmojiCandidateIndex.kt")
            val ofStart = source.indexOf("fun of(word: String)")
            val custom = source.indexOf("EmojiCustomization.overrideFor(word)", ofStart)
            val cache = source.indexOf("val hit = cache[word]", ofStart)
            (ofStart in 0 until custom) shouldBe true
            (custom in 0 until cache) shouldBe true
        }

        test("改 emoji 数量必须立刻重绘候选栏，不能等下一次候选刷新") {
            val source = read("app/src/main/java/com/osfans/trime/ime/candidates/compact/CompactCandidateDelegate.kt")
            // 2026-12-11：renderCandidates 虽然每帧读 emojiCandidateCount，
            // 但改偏好本身不触发重绘，用户改完当下看不到变化。必须像译词开关那样
            // 注册 OnChangeListener → clearWidthCache + renderCandidates。
            (source.contains("private val emojiCountListener")) shouldBe true
            (source.contains("PreferenceDelegate.OnChangeListener<Int>")) shouldBe true
            (source.contains("registerOnChangeListener(emojiCountListener)")) shouldBe true
            (source.contains("unregisterOnChangeListener(emojiCountListener)")) shouldBe true
        }

        test("emoji 格子不能参与译词查库") {
            val source = read("app/src/main/java/com/osfans/trime/ime/candidates/compact/CompactCandidateDelegate.kt")
            // presentations 那段必须有 emoji 短路分支，否则会拿 emoji 当中文词查词典。
            val presentations = source.indexOf("val presentations =")
            val shortCircuit = source.indexOf("isEmojiCandidateIndex(item.globalIndex)", presentations)
            (presentations in 0 until shortCircuit) shouldBe true
        }
    })

private fun findRepoRoot(): File {
    var dir: File = File(System.getProperty("user.dir") ?: ".").absoluteFile
    repeat(4) {
        if (File(dir, "app/src/main").exists()) return dir
        if (File(dir, "src/main").exists()) return dir.parentFile ?: dir
        dir = dir.parentFile ?: return dir
    }
    return dir
}
