/*
 * SPDX-FileCopyrightText: 2026 KeyWords IME contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.data.theme

import com.osfans.trime.data.theme.CustomAppearance.Framing
import com.osfans.trime.util.stackBlur
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.ints.shouldBeLessThan
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldNotContain
import java.io.File
import kotlin.math.abs

private const val BLACK = 0xFF000000.toInt()
private const val WHITE = 0xFFFFFFFF.toInt()
private const val SOURCE_FILE = "src/main/java/com/osfans/trime/data/theme/CustomAppearance.kt"

/** 取景算法全是归一化坐标的浮点除法，比到千分之一就够看出算错了。 */
private fun Float.approx(other: Float): Boolean = abs(this - other) < 0.001f

// 归一化行尾：仓库 blob 是 LF，但 Windows 检出（core.autocrlf=true）是 CRLF，
// 下面那条跨行字面量守卫必须与检出平台无关，否则本机必红、CI 却绿。
private fun recipe(): String = File(SOURCE_FILE).readText().replace("\r\n", "\n")

/** 4px 周期的黑白竖条纹：模拟照片里的高频细节（发丝、文字、噪点）。 */
private fun stripes(
    width: Int,
    height: Int,
): IntArray = IntArray(width * height) { if ((it % width / 4) % 2 == 0) BLACK else WHITE }

class CustomAppearanceTest :
    StringSpec({
        "withAlpha appends alpha to rgb colors" {
            CustomAppearance.withAlpha("0xE3E3E5", 80) shouldBe "0xCCE3E3E5"
            CustomAppearance.withAlpha("0xFFFFFF", 100) shouldBe "0xFFFFFFFF"
            CustomAppearance.withAlpha("0xFFDCECE2", 20) shouldBe "0x33DCECE2"
        }

        "withAlpha keeps unknown formats untouched" {
            CustomAppearance.withAlpha("0x12345", 50) shouldBe "0x12345"
            CustomAppearance.withAlpha("#FF0000", 50) shouldBe "#FF0000"
        }

        "配方强度：默认半径 8 全分辨率轻糊，细纹理抹平但背景还在" {
            // 复刻 frostLayer 的实际尺寸：长边 720、默认半径 8 落在轻纱档，缩小倍数 = 1
            val width = 720
            val pixels = stripes(width, 144)
            stackBlur(pixels, width, 144, 8)
            val row = IntArray(width) { pixels[72 * width + it] and 0xFF }
            var jump = 0
            for (x in 200 until 520) jump = maxOf(jump, abs(row[x] - row[x - 1]))
            // 相邻灰阶原本差 255，4px 周期的细纹理糊完只剩 6% 上下的残纹（轻纱档的量级）
            (jump shouldBeLessThan 20)
        }

        "配方强度：轻纱档不能糊成一片死灰，大块明暗要保得住" {
            val width = 720
            val pixels = IntArray(width * 144) { if (it % width < width / 2) BLACK else WHITE }
            stackBlur(pixels, width, 144, 8)
            val row = IntArray(width) { pixels[72 * width + it] and 0xFF }
            // 两头仍是纯色（边缘按重复最外像素处理），中间只剩一条过渡带
            row[10] shouldBe 0
            row[width - 11] shouldBe 255
            (row.count { it in 1..254 } shouldBeLessThan 120)
        }

        "缩小倍数随强度走：轻纱档全分辨率，重磨砂档才压到 1/4" {
            // 低强度若还压着 4 倍缩，背景再轻的糊也透不出轮廓——范围不够的根因
            CustomAppearance.blurShrink(1) shouldBe 1
            CustomAppearance.blurShrink(8) shouldBe 1
            CustomAppearance.blurShrink(9) shouldBe 2
            CustomAppearance.blurShrink(16) shouldBe 2
            CustomAppearance.blurShrink(17) shouldBe 3
            CustomAppearance.blurShrink(25) shouldBe 4
            CustomAppearance.blurShrink(40) shouldBe 4
            // 成品要真是磨砂：25 在 1/4 尺寸上等价于原图 100px 的糊
            val width = 180
            val pixels = stripes(width, 36)
            stackBlur(pixels, width, 36, 25)
            val row = IntArray(width) { pixels[18 * width + it] and 0xFF }
            var jump = 0
            for (x in 40 until 140) jump = maxOf(jump, abs(row[x] - row[x - 1]))
            (jump shouldBeLessThan 6)
        }

        "磨砂层走真模糊并按档位补色，不再只靠降采样" {
            val source = recipe()
            source shouldContain "stackBlur(pixels, smallWidth, smallHeight, blurRadius())"
            source shouldNotContain "blurRadius() * 3"
            // 放大必须由这里带 filter 做，留给绘制时最近邻展开就是色块马赛克
            source shouldContain "Bitmap.createScaledBitmap(boosted, source.width, source.height, true)"
            source shouldContain "colorBoost(small, vibrancyStrength(shrink))"
            // 饱和度按强度缩放：固定全额会把超出色域的分量钳位压暗（粉色壁纸整张偏黑）
            source shouldContain "setSaturation(1f + (SATURATION - 1f) * strength)"
            // 不糊就没有洗色，原样输出
            source shouldContain "framed\n            }"
        }

        "补色强度跟缩小倍数走：轻纱档原色，1/4 档全额" {
            CustomAppearance.vibrancyStrength(1) shouldBe 0f
            CustomAppearance.vibrancyStrength(2) shouldBe 1f / 3f
            CustomAppearance.vibrancyStrength(3) shouldBe 2f / 3f
            CustomAppearance.vibrancyStrength(4) shouldBe 1f
        }

        "默认配方让背景图透得出来" {
            val source = recipe()
            source shouldContain "prefs.getInt(KEY_DIM, 15)"
            source shouldContain "prefs.getInt(KEY_BLUR_RADIUS, 8)"
            source shouldContain "prefs.getInt(KEY_OPACITY, 55)"
            // 按键底色曾经夹了 maxOf(70, …)，会把新的低默认值整个顶掉
            source shouldNotContain "maxOf(70, keyOpacity())"
            // 缩小倍数必须随强度走，压着 4 倍缩则轻纱档名存实亡
            source shouldContain "fun blurShrink(radius: Int)"
            source shouldNotContain "BLUR_SHRINK = 4"
        }

        "历史名单新在前、去重、裁到 HISTORY_MAX 张" {
            val paths = listOf("a", "b", "a", "c", "d", "e")
            CustomAppearance.trimHistory(paths, CustomAppearance.HISTORY_MAX) shouldBe
                listOf("a", "b", "c", "d")
            CustomAppearance.trimHistory(paths, 0) shouldBe emptyList()
        }

        "降采样取最大的 2 的幂，把长边压进 target 到两倍 target 之间" {
            // 4000/4=1000、3000/4=750 都落在 [720,1440)；再翻一倍就低于 720 了
            CustomAppearance.sampleSizeFor(4000, 3000, 720) shouldBe 4
            CustomAppearance.sampleSizeFor(3000, 2000, 720) shouldBe 4
            CustomAppearance.sampleSizeFor(1280, 720, 720) shouldBe 1
            CustomAppearance.sampleSizeFor(600, 400, 720) shouldBe 1
            CustomAppearance.sampleSizeFor(0, 0, 720) shouldBe 1
        }

        "偏暗判据按感知亮度走，认不出的颜色串不当它是暗的" {
            CustomAppearance.isDarkColor("0xFFFFFFFF") shouldBe false
            CustomAppearance.isDarkColor("0xFFDCECE2") shouldBe false
            CustomAppearance.isDarkColor("0x1D1D1F") shouldBe true
            CustomAppearance.isDarkColor("0xFF000000") shouldBe true
            // 纯绿感知亮度 149，没过 140 这条线；纯蓝只有 29
            CustomAppearance.isDarkColor("0xFF00FF00") shouldBe false
            CustomAppearance.isDarkColor("0xFF0000FF") shouldBe true
            CustomAppearance.isDarkColor("#GGG") shouldBe false
        }

        "深色色调下毛玻璃换成浅墨，不再深字压深底" {
            val body = recipe()
            // 夜间变体 keywords_frost_dark 也会被激活，只认 keywords_frost 会让整套叠加失效
            body shouldContain "if (schemeId !in FROST_SCHEME_IDS) return null"
            body shouldContain "FROST_DARK_SCHEME_ID = \"keywords_frost_dark\""
            // 正文、次要信息、选中态底、长按预览气泡全部跟着色调明暗翻面
            body shouldContain "key in FROST_INK_KEYS -> if (darkTint) INK_DARK else INK_LIGHT"
            body shouldContain "key in FROST_SOFT_INK_KEYS -> if (darkTint) INK_DARK_SOFT else INK_LIGHT_SOFT"
            body shouldContain "key == \"preview_text_color\" -> if (darkTint) INK_LIGHT else INK_DARK"
        }

        "取景框 zoom=1 取的是能容进这张图的最大框" {
            val wide = CustomAppearance.framingRect(2f, 1.2f, Framing())
            // 1024x512 的横图要出 1.2:1：宽用满、上下各让掉 20%
            wide.width.approx(0.6f) shouldBe true
            wide.height.approx(1f) shouldBe true
            wide.left.approx(0.2f) shouldBe true
            wide.right.approx(0.8f) shouldBe true
            // 900x1200 的竖图反过来：高用不满，裁的是上下
            val tall = CustomAppearance.framingRect(0.75f, 1.2f, Framing())
            tall.width.approx(1f) shouldBe true
            tall.height.approx(0.625f) shouldBe true
            // 裁出来的这块按键盘比例放大，不该再被 InputView 的 CENTER_CROP 二次裁切
            (wide.width * 1024f / (wide.height * 512f)).approx(1.2f) shouldBe true
        }

        "放大就是取景框变小，中心跟着走" {
            val base = CustomAppearance.framingRect(2f, 1.2f, Framing())
            val zoomed = CustomAppearance.framingRect(2f, 1.2f, Framing(zoom = 2f))
            zoomed.width.approx(base.width / 2) shouldBe true
            zoomed.height.approx(base.height / 2) shouldBe true
            zoomed.centerX.approx(0.5f) shouldBe true
            // 拖到右下角再放大，框中心仍停在拖到的位置
            val corner = CustomAppearance.framingRect(2f, 1.2f, Framing(centerX = 0.7f, centerY = 0.5f, zoom = 2f))
            corner.centerX.approx(0.7f) shouldBe true
        }

        "取景框不许跑出图外，跑出去就是键盘上一条纯色边" {
            val off = CustomAppearance.framingRect(2f, 1.2f, Framing(centerX = 5f, centerY = -3f))
            off.right.approx(1f) shouldBe true
            off.top.approx(0f) shouldBe true
            off.left.approx(0.4f) shouldBe true
            off.bottom.approx(1f) shouldBe true
        }

        "夹边收拾的是传进来的那一帧，改动不会被旧值顶掉" {
            // 预览赋值走这里：中心往右下拖了一段，只要还在图内就必须原样保留
            val moved = CustomAppearance.clampFraming(0.75f, Framing(centerX = 0.4f, centerY = 0.62f, zoom = 2f))
            moved.centerX.approx(0.4f) shouldBe true
            moved.centerY.approx(0.62f) shouldBe true
            moved.zoom.approx(2f) shouldBe true
            // 竖图在 zoom=1 时横向本来就占满，中心只能上下动；贴到图外才真被夹
            val pushed = CustomAppearance.clampFraming(0.75f, Framing(centerX = 0.9f, centerY = 0.99f))
            pushed.centerX.approx(0.5f) shouldBe true
            pushed.centerY.approx(1f - 0.625f / 2) shouldBe true
            CustomAppearance.clampFraming(0.75f, Framing(zoom = 9f)).zoom.approx(CustomAppearance.FRAMING_MAX_ZOOM) shouldBe true
        }

        "倍数夹在 1 到 FRAMING_MAX_ZOOM，越界不报错也不放大成马赛克" {
            val tiny = CustomAppearance.framingRect(2f, 1.2f, Framing(zoom = 0.2f))
            val max = CustomAppearance.framingRect(2f, 1.2f, Framing(zoom = 99f))
            tiny.width.approx(0.6f) shouldBe true
            max.width.approx(0.6f / CustomAppearance.FRAMING_MAX_ZOOM) shouldBe true
        }

        "颜色串换成画布能用的 ARGB 整数" {
            CustomAppearance.colorInt("0x33DCECE2") shouldBe 0x33DCECE2.toInt()
            // 不带 alpha 的六位串按不透明处理，预览上的按键色就是这么来的
            CustomAppearance.colorInt("0xE3E3E5") shouldBe 0xFFE3E3E5.toInt()
            CustomAppearance.colorInt("#GGG") shouldBe 0xFFFFFFFF.toInt()
        }

        "启动时该烤就烤：版本变了、或有图却丢了成品图" {
            // 版本不匹配一律重烤（升级后旧产物是旧配方烤的）
            shouldReprocessOnStartup(recipeMatches = false, hasSource = true, hasProcessed = true) shouldBe true
            shouldReprocessOnStartup(recipeMatches = false, hasSource = false, hasProcessed = false) shouldBe true
            // 版本没变但有原图却没了产物（恢复数据、清缓存、上次烤失败）→ 自己补回来，
            // 否则键盘静默退回纯色底，用户只能靠动一下滑杆才恢复
            shouldReprocessOnStartup(recipeMatches = true, hasSource = true, hasProcessed = false) shouldBe true
            // 版本没变且产物在位：正常启动不该重复跑这条几百毫秒的链
            shouldReprocessOnStartup(recipeMatches = true, hasSource = true, hasProcessed = true) shouldBe false
            // 没图就永远不烤：那时走纯色底，不需要产物
            shouldReprocessOnStartup(recipeMatches = true, hasSource = false, hasProcessed = false) shouldBe false
            shouldReprocessOnStartup(recipeMatches = true, hasSource = false, hasProcessed = true) shouldBe false
        }

        "重烤挂在启动同步里，不在 InputView 里跑" {
            val source = recipe()
            source shouldContain "RECIPE_VERSION = 4"
            source shouldContain "fun reprocessOnStartup(): Boolean"
            source shouldContain "runBlocking { reprocess() }"
            // 挂在启动同步里：那时 InputView 还没建，不会有旧图缓存
            val dataManager = File("src/main/java/com/osfans/trime/data/base/DataManager.kt").readText()
            dataManager shouldContain "CustomAppearance.reprocessOnStartup()"
        }

        "取景先裁再糊，模糊半径覆盖的才是键盘上那一块" {
            val source = recipe()
            source shouldContain "val framed = cropToFraming(decoded)"
            source shouldContain "Bitmap.createBitmap(source, left, top, width, height)"
            // 比例必须与预览画的是同一个常量，两处各写一个数就会所见非所得
            source shouldContain "framingRect(imageWidth.toFloat() / imageHeight, FRAMING_ASPECT, framing())"
        }
    })
