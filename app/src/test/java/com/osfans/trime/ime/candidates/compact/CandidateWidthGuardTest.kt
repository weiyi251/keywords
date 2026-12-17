/*
 * SPDX-FileCopyrightText: 2026 KeyWords IME contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.ime.candidates.compact

import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.string.shouldContain
import java.io.File

/**
 * 候选末字偶发被裁的守卫（2026-12-12）。
 *
 * `measureText()` 是 float、格子宽是 Int。原来用 `roundToInt()`，.5 以下会被舍小；
 * TextLayout 排字按字形 float 宽度进位，于是「我希望」这种刚好占满一行的词，
 * 末字右边缘会越过格子被 HorizontalScrollView 裁掉。修法是向上取整 + 2px 余量。
 *
 * 纯测量逻辑在 Paint 上，JVM 单测跑不了，所以守源码字面量。
 */
class CandidateWidthGuardTest :
    StringSpec({
        "候选字宽度必须向上取整并带 2px 安全余量" {
            val source =
                File("src/main/java/com/osfans/trime/ime/candidates/compact/CompactCandidateDelegate.kt")
                    .readText()
            source shouldContain "CANDIDATE_TEXT_WIDTH_SAFETY_PX = 2"
            source shouldContain "ceil(candidateTextPaint.measureText(candidate.text))"
            source shouldContain "+ CANDIDATE_TEXT_WIDTH_SAFETY_PX"
        }

        "候选文字视图的宽度必须显式钉成自然宽，不能只靠父链约束" {
            // 2026-12-17 真机偶发：宽格子里 TextView 被父链量成约一个字宽，裁切线穿过首字。
            val ui =
                File("src/main/java/com/osfans/trime/ime/candidates/CandidateItemUi.kt")
                    .readText()
            ui shouldContain "sizeSourceToContent(item)"
            ui shouldContain "lp.width = desired"
            ui shouldContain "ceil(text.paint.measureText(item.text)).toInt() + CANDIDATE_TEXT_FIT_SAFETY_PX"
        }
    })
