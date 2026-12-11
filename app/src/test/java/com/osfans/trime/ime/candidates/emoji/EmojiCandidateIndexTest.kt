/*
 * SPDX-FileCopyrightText: 2026 KeyWords IME contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.ime.candidates.emoji

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import java.io.File

/**
 * 查表层的三条不变量：
 *
 * 1. 同词多行按**文件出现顺序**保留（生成端已按优先级排好，读端不能重排）。
 * 2. 坏行跳过而不是整表作废——几十行坏不该让几千条 emoji 一起消失。
 * 3. 真实资产能被读出来。这一条同时守住「生成脚本改了但资产没重新生成」。
 */
class EmojiCandidateIndexTest :
    FunSpec({

        afterEach {
            EmojiCandidateIndex.resetForTest()
            EmojiCustomization.resetForTest()
        }

        test("自定义覆盖优先于内置表，并按用户顺序") {
            EmojiCandidateIndex.loadFromLines(listOf("哭\t😢", "哭\t😭"))
            EmojiCustomization.installForTest(mapOf("哭" to listOf("😭", "😿")))
            EmojiCandidateIndex.of("哭") shouldContainExactly listOf("😭", "😿")
            // 删掉覆盖后回到内置表（且不会被缓存冻住）。
            EmojiCustomization.resetForTest()
            EmojiCandidateIndex.of("哭") shouldContainExactly listOf("😢", "😭")
        }

        test("resolve 纯函数：自定义非空优先，否则内置") {
            EmojiCandidateIndex.resolve("哭", mapOf("哭" to listOf("a")), mapOf("哭" to listOf("b"))) shouldBe
                listOf("a")
            EmojiCandidateIndex.resolve("哭", emptyMap(), mapOf("哭" to listOf("b"))) shouldBe listOf("b")
            EmojiCandidateIndex.resolve("哭", mapOf("哭" to emptyList()), mapOf("哭" to listOf("b"))) shouldBe
                listOf("b")
        }

        test("同词多行按出现顺序保留") {
            EmojiCandidateIndex.loadFromLines(
                listOf(
                    "哭\t😢",
                    "哭\t😭",
                    "笑\t😂",
                ),
            )
            EmojiCandidateIndex.of("哭") shouldContainExactly listOf("😢", "😭")
            EmojiCandidateIndex.of("笑") shouldContainExactly listOf("😂")
            EmojiCandidateIndex.of("没有的词").shouldBeEmpty()
        }

        test("坏行跳过，不影响其它行") {
            EmojiCandidateIndex.loadFromLines(
                listOf(
                    "哭\t😢",
                    "", // 空行
                    "没有tab的行",
                    "\t😭", // 词为空
                    "笑\t", // emoji 为空
                    "笑\t😂",
                ),
            )
            EmojiCandidateIndex.of("哭") shouldContainExactly listOf("😢")
            EmojiCandidateIndex.of("笑") shouldContainExactly listOf("😂")
        }

        test("空表时查询恒为空，不崩") {
            EmojiCandidateIndex.loadFromLines(emptyList())
            EmojiCandidateIndex.of("哭").shouldBeEmpty()
        }

        test("查不到的词缓存后仍返回空（不是 null）") {
            EmojiCandidateIndex.loadFromLines(listOf("哭\t😢"))
            EmojiCandidateIndex.of("无关") shouldBe emptyList()
            EmojiCandidateIndex.of("无关") shouldBe emptyList()
        }

        test("换语言重新加载会清掉旧表与缓存") {
            EmojiCandidateIndex.loadFromLines(listOf("哭\t😢"), language = "zh")
            EmojiCandidateIndex.of("哭") shouldContainExactly listOf("😢")
            EmojiCandidateIndex.loadFromLines(listOf("cry\t😭"), language = "en")
            EmojiCandidateIndex.of("哭").shouldBeEmpty()
            EmojiCandidateIndex.of("cry") shouldContainExactly listOf("😭")
        }

        test("真实资产 emoji-zh.tsv 能加载，青简文档里的例子仍然成立") {
            val asset = findAsset("app/src/main/assets/keywords/emoji-zh.tsv")
            asset.exists() shouldBe true
            EmojiCandidateIndex.loadFromLines(asset.readLines(), language = "zh")
            // 青简文档：ku → 哭 😢 😭；本表照 CLDR 生成，😢 必须命中。
            EmojiCandidateIndex.of("哭").contains("😢") shouldBe true
            EmojiCandidateIndex.of("哭").contains("😭") shouldBe true
            EmojiCandidateIndex.of("玫瑰").contains("🌹") shouldBe true
            EmojiCandidateIndex.of("火").contains("🔥") shouldBe true
        }

        test("首条必须是贴题的：整条名字命中的 emoji 排在「从长描述里提取」的前面") {
            val asset = findAsset("app/src/main/assets/keywords/emoji-zh.tsv")
            EmojiCandidateIndex.loadFromLines(asset.readLines(), language = "zh")
            // 这条守的是生成器的排序口径（与青简文档一致）：
            // 😢 的 tts 就是「哭」，它必须第一；😭 的 tts 是「放声大哭」，第二。
            EmojiCandidateIndex.of("哭").first() shouldBe "😢"
            EmojiCandidateIndex.of("哭").take(2) shouldContainExactly listOf("😢", "😭")
            EmojiCandidateIndex.of("玫瑰").first() shouldBe "🌹"
            // 🔥 的 tts 是「火焰」而 default 首条是「火」，靠 canonical 排第一。
            EmojiCandidateIndex.of("火").first() shouldBe "🔥"
        }

        test("tts 口径：想睡的 😪 不能挂到「哭」上（用户报过的错配）") {
            val asset = findAsset("app/src/main/assets/keywords/emoji-zh.tsv")
            EmojiCandidateIndex.loadFromLines(asset.readLines(), language = "zh")
            // 😪 的 default 关键词里有「哭」，但它的 tts 是「困」——
            // 按「名字包含」匹配会让「哭」挂一个打瞌睡的脸。这条守住 tts 口径。
            EmojiCandidateIndex.of("哭").contains("😪") shouldBe false
            EmojiCandidateIndex.of("困").contains("😪") shouldBe true
        }

        test("青简文档举的非 emoji 类例子也要对（度/约等于/美元）") {
            val asset = findAsset("app/src/main/assets/keywords/emoji-zh.tsv")
            EmojiCandidateIndex.loadFromLines(asset.readLines(), language = "zh")
            EmojiCandidateIndex.of("度").first() shouldBe "°"
            EmojiCandidateIndex.of("约等于").first() shouldBe "≈"
            EmojiCandidateIndex.of("美元").first() shouldBe "💵"
        }

        test("口语词靠 default 关键词档救回（谢谢/再见/加油）") {
            val asset = findAsset("app/src/main/assets/keywords/emoji-zh.tsv")
            EmojiCandidateIndex.loadFromLines(asset.readLines(), language = "zh")
            // 这三个词的 emoji 都不是 tts 直接命中：
            // 🙏 的 tts 是「双手合十」、👋 是「挥手」、⛽ 是「油泵」。
            // 它们靠 default 关键词/首条匹配上，档位最低但必须存在。
            EmojiCandidateIndex.of("谢谢").first() shouldBe "🙏"
            EmojiCandidateIndex.of("再见").first() shouldBe "👋"
            EmojiCandidateIndex.of("加油").first() shouldBe "⛽"
        }

        test("「太棒了」这类被修饰尾巴挡住的核心词也能查到（棒 → 😃 或 👍）") {
            val asset = findAsset("app/src/main/assets/keywords/emoji-zh.tsv")
            EmojiCandidateIndex.loadFromLines(asset.readLines(), language = "zh")
            // 第一版只认整条名字，`棒` 完全查不到——而 CLDR 里 😃 就叫「太棒了」。
            val hits = EmojiCandidateIndex.of("棒")
            hits.isNotEmpty() shouldBe true
            (hits.contains("😃") || hits.contains("👍")) shouldBe true
        }

        test("单字提取不能把名词组合的字灌进无关词（帮 不该挂厨师 emoji）") {
            val asset = findAsset("app/src/main/assets/keywords/emoji-zh.tsv")
            EmojiCandidateIndex.loadFromLines(asset.readLines(), language = "zh")
            // 回归防线：单字提取一度对所有两字词的两个字都提，
            // 于是 `厨师`→`师`、`大厨`→`大`，打 bang 时「帮」后面挂了厨师 emoji。
            // 现在只取两字词的第二字（`太棒`→`棒` 成立、`厨师`→`师` 不再成立）。
            EmojiCandidateIndex.of("帮").shouldBeEmpty()
            // 但「棒」本身仍必须能查到——别为了去噪把这个功能一起砍掉。
            EmojiCandidateIndex.of("棒").isNotEmpty() shouldBe true
        }

        test("否定语义不能命中反义词（不高兴 不能给「高兴」挂 😒）") {
            val asset = findAsset("app/src/main/assets/keywords/emoji-zh.tsv")
            EmojiCandidateIndex.loadFromLines(asset.readLines(), language = "zh")
            // 😒 的 CLDR tts 是「不高兴」，按「结尾匹配」会让「高兴」挂上不高兴的脸。
            // 2026-12-08 加否定前缀拦截；「高兴」仍要能查到真正表达高兴的 emoji。
            EmojiCandidateIndex.of("高兴").contains("😒") shouldBe false
            EmojiCandidateIndex.of("高兴").isNotEmpty() shouldBe true
            // 数学符号同理：≯ 是「不大于」，不该出现在「大于」下面。
            EmojiCandidateIndex.of("大于").contains("≯") shouldBe false
            EmojiCandidateIndex.of("等于").contains("≠") shouldBe false
        }

        test("从复合词机械提取的单字不再误挂 emoji（吃/牛/大/小/中/贵/高/快/真）") {
            val asset = findAsset("app/src/main/assets/keywords/emoji-zh.tsv")
            EmojiCandidateIndex.loadFromLines(asset.readLines(), language = "zh")
            // 😮 tts「吃惊」→「吃」、👖「牛仔裤」→「牛」、⬛ default「大」→「大」。
            // 2026-12-09 追加：🐩「贵宾犬」→「贵」、👠「高跟鞋」/🚄「高铁」→「高」、
            // ⏪「快退」→「快」、😇「天真」→「真」。都是复合词首字的机械提取。
            for (word in listOf("吃", "牛", "大", "小", "中", "贵", "高", "快", "真")) {
                EmojiCandidateIndex.of(word).shouldBeEmpty()
            }
            // 合法的「火焰→火」不能被一起砍掉。
            EmojiCandidateIndex.of("火").contains("🔥") shouldBe true
        }

        test("CLDR 次要/反义标签的精准剔除（生气≠🥹 / 对≠👎 / 幸福≠🥲）") {
            val asset = findAsset("app/src/main/assets/keywords/emoji-zh.tsv")
            EmojiCandidateIndex.loadFromLines(asset.readLines(), language = "zh")
            // 2026-12-09 用户报「表情挂错词」：这些 emoji 的 CLDR default 里混进了
            // 次要或相反语义的标签（🥹 tts 其实是「忍住泪水」、👎 是「反对」），
            // 生成器用精准表逐条剔除，同词下的合法 emoji 全部保留。
            val wrong =
                mapOf(
                    "生气" to "🥹",
                    "害怕" to "🫦",
                    "担心" to "🫦",
                    "幸福" to "🥲",
                    "冷" to "😐",
                    "对" to "👎",
                    "漂亮" to "🦋",
                    "美丽" to "🦋",
                )
            for ((word, emoji) in wrong) {
                EmojiCandidateIndex.of(word).contains(emoji) shouldBe false
            }
            // 真正的语义不能被一起砍掉。
            EmojiCandidateIndex.of("生气").contains("😠") shouldBe true
            EmojiCandidateIndex.of("害怕").contains("😨") shouldBe true
            EmojiCandidateIndex.of("冷").contains("🥶") shouldBe true
        }

        test("真实资产 emoji-en.tsv 能加载") {
            val asset = findAsset("app/src/main/assets/keywords/emoji-en.tsv")
            asset.exists() shouldBe true
            EmojiCandidateIndex.loadFromLines(asset.readLines(), language = "en")
            EmojiCandidateIndex.of("cry").contains("😢") shouldBe true
        }
    })

/**
 * 单测跑在 `:app` 模块，工作目录是 `app/`，但 Gradle 也可能从仓库根跑，
 * 所以往上找仓库根而不是写相对路径（HANDOFF 踩坑 20 的同一条教训）。
 */
private fun findAsset(relative: String): File {
    var dir: File = File(System.getProperty("user.dir") ?: ".").absoluteFile
    repeat(4) {
        val candidate = File(dir, relative)
        if (candidate.exists()) return candidate
        val direct = File(dir, relative.removePrefix("app/"))
        if (direct.exists()) return direct
        dir = dir.parentFile ?: return@repeat
    }
    return File(relative)
}
