/*
 * SPDX-FileCopyrightText: 2026 KeyWords IME contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.ime.keywords.association

/**
 * 内置常用搭配词库：让新装用户在没有任何上屏历史时也能看到联想。
 *
 * ## 为什么需要它
 *
 * 联想原本只从用户自己的上屏历史里学（见 [AssociationStore]）。新装用户历史为空，
 * 即使把开关打开也看不到任何建议——这正是「打完一个字不会联想」的直接原因。
 * 内置一份高频搭配表后，冷启动也有内容可显示。
 *
 * ## 定位：补空位，不抢用户习惯
 *
 * 用户自己的搭配永远优先（见 [mergeAssociations]）；内置词只在用户历史不足
 * [ASSOCIATION_SUGGESTION_LIMIT] 条时按顺序补空。用户一旦自己打过某个前词的后继，
 * 内置Suggestion 就自动让位，不需要「学习覆盖」逻辑。
 *
 * ## 数据来源与口径
 *
 * 全是汉语里高频、无歧义的二字搭配（如「明天→天气」「谢谢→你」），手工整理，
 * 不采集任何真实用户数据。每条都必须是 [isAssociatableToken] 认可的合法词，
 * 由 `BuiltinAssociationsTest` 逐条守卫。
 *
 * 刻意不引入语言模型或大词表：一是 APK 已经 65 MB，二是联想只是锦上添花，
 * 几十条高质量搭配比几千条噪声搭配更有用。
 */
internal val BUILTIN_ASSOCIATIONS: Map<String, List<String>> =
    linkedMapOf(
        "明天" to listOf("天气", "见", "早上", "再说", "下午"),
        "今天" to listOf("天气", "晚上", "早上", "下午"),
        "昨天" to listOf("晚上", "下午", "早上"),
        "天气" to listOf("不错", "预报", "怎么样", "冷", "热"),
        "谢谢" to listOf("你", "大家", "关心", "支持"),
        "你好" to listOf("吗", "呀", "啊"),
        "再见" to listOf("吧", "下次", "拜拜"),
        "对不起" to listOf("没关系", "道歉", "抱歉"),
        "没关系" to listOf("的", "啦", "没事"),
        "请问" to listOf("一下", "你", "谁"),
        "怎么办" to listOf("呢", "啊", "好"),
        "为什么" to listOf("呢", "是", "这么"),
        "怎么样" to listOf("呀", "呢", "不错"),
        "是不是" to listOf("啊", "呢", "吧"),
        "有没有" to listOf("人", "时间", "办法"),
        "我们" to listOf("一起", "的", "去", "可以"),
        "你们" to listOf("好", "的", "去"),
        "他们" to listOf("的", "在", "去"),
        "自己" to listOf("的", "来", "去"),
        "大家" to listOf("好", "一起", "的"),
        "时间" to listOf("不够", "很长", "过得", "就是"),
        "事情" to listOf("是这样", "很多", "一件"),
        "问题" to listOf("不大", "很多", "解决", "是"),
        "办法" to listOf("有", "没有", "想"),
        "地方" to listOf("不错", "很远", "在"),
        "东西" to listOf("不错", "很多", "我的"),
        "手机" to listOf("没电", "响了", "号码"),
        "电话" to listOf("号码", "打", "接"),
        "信息" to listOf("发了", "收到", "一条"),
        "消息" to listOf("发了", "收到", "回复"),
        "工作" to listOf("忙", "顺利", "单位", "找到"),
        "上班" to listOf("了", "去", "迟到"),
        "下班" to listOf("了", "去", "一起"),
        "周末" to listOf("去", "休息", "加班", "玩"),
        "吃饭" to listOf("了", "吗", "一起", "去"),
        "喝水" to listOf("了", "吗", "去"),
        "睡觉" to listOf("了", "吧", "去"),
        "起床" to listOf("了", "早", "去"),
        "出门" to listOf("了", "吧", "去"),
        "回家" to listOf("了", "吧", "去"),
        "开始" to listOf("了", "吧", "准备"),
        "结束" to listOf("了", "吧", "以后"),
        "现在" to listOf("几点", "就", "可以", "开始"),
        "刚才" to listOf("那个", "的事", "不是"),
        "马上" to listOf("就", "来", "去", "到"),
        "已经" to listOf("完成", "开始", "结束", "做了"),
        "可能" to listOf("是", "不", "会", "要"),
        "应该" to listOf("是", "可以", "去", "没问题"),
        "也许" to listOf("是", "吧", "可以"),
        "当然" to listOf("可以", "是", "没问题"),
        "一定" to listOf("要", "会", "是"),
        "如果" to listOf("你", "我", "可以", "明天"),
        "因为" to listOf("这个", "那个", "是"),
        "所以" to listOf("就", "呢", "吧"),
        "但是" to listOf("我", "他", "这个"),
        "然后" to listOf("呢", "就", "我们"),
        "还有" to listOf("什么", "谁", "这个"),
        "就是" to listOf("这样", "那个", "因为"),
        "不是" to listOf("我", "他", "这个"),
        "可以" to listOf("吗", "了", "的", "一起"),
        "不行" to listOf("的", "吧", "啊"),
        "没有" to listOf("问题", "时间", "钱"),
        "很多" to listOf("人", "东西", "事情"),
        "一些" to listOf("人", "东西", "事情"),
        "一起" to listOf("去", "吧", "工作", "吃饭"),
        "非常" to listOf("好", "不错", "重要", "高兴"),
        "特别" to listOf("好", "喜欢", "重要"),
        "真的" to listOf("是", "不错", "很好"),
        "确定" to listOf("吗", "了", "可以"),
        "发现" to listOf("了", "一个", "问题"),
        "觉得" to listOf("不错", "可以", "是"),
        "喜欢" to listOf("的", "这个", "一个"),
        "看到" to listOf("了", "你", "这个"),
        "听到" to listOf("了", "这个", "一个"),
        "知道" to listOf("了", "吗", "这个"),
        "记得" to listOf("了", "吗", "清"),
        "忘记" to listOf("了", "吧", "带"),
        "认识" to listOf("了", "一下", "他"),
        "朋友" to listOf("一起", "的", "去"),
        "家人" to listOf("一起", "的", "在"),
        "妈妈" to listOf("说", "在", "的"),
        "爸爸" to listOf("说", "在", "的"),
        // ── 单字前词（2026-12-09 追加）──
        // 用户明确要求「打过一个字之后就该冒出下一个词」。二字词在前，
        // 这里补高频单字：都是能独立上屏、语义完整、后继搭配明确的字。
        // 注意后继不能等于前词（自映射），全部由 BuiltinAssociationsTest 守卫。
        "你" to listOf("好", "们", "的", "说", "在"),
        "我" to listOf("们", "的", "是", "想", "说"),
        "他" to listOf("们", "的", "说", "在"),
        "她" to listOf("们", "的", "说", "在"),
        "它" to listOf("的", "们"),
        "天" to listOf("气", "空", "下", "上"),
        "气" to listOf("候", "球", "息", "象"),
        "吃" to listOf("饭", "了", "吗", "饱", "完"),
        "喝" to listOf("水", "了", "酒", "茶", "完"),
        "看" to listOf("到", "见", "了", "书", "法"),
        "说" to listOf("话", "了", "完", "吧", "明"),
        "听" to listOf("到", "见", "了", "话", "说"),
        "走" to listOf("了", "吧", "路", "开", "到"),
        "来" to listOf("了", "吧", "到", "着"),
        "去" to listOf("了", "吧", "过", "到"),
        "做" to listOf("了", "完", "好", "事", "法"),
        "买" to listOf("了", "到", "东西", "不起"),
        "卖" to listOf("了", "掉", "完", "出"),
        "开" to listOf("了", "始", "关", "车", "门"),
        "关" to listOf("了", "门", "系", "掉", "心"),
        "打" to listOf("了", "电话", "开", "球", "工"),
        "找" to listOf("到", "了", "人", "东西"),
        "用" to listOf("了", "完", "法", "心"),
        "学" to listOf("习", "了", "生", "校", "会"),
        "写" to listOf("了", "完", "字", "作", "下"),
        "读" to listOf("了", "完", "书", "者"),
        "叫" to listOf("了", "声", "人", "醒"),
        "问" to listOf("了", "题", "候", "过"),
        "等" to listOf("了", "于", "到", "级", "人"),
        "让" to listOf("了", "步", "开", "座"),
        "给" to listOf("了", "他", "我", "你", "钱"),
        "拿" to listOf("了", "到", "着", "走", "下"),
        "放" to listOf("了", "下", "开", "心", "假"),
        "坐" to listOf("了", "下", "车", "着", "位"),
        "站" to listOf("了", "着", "起来", "台", "岗"),
        "睡" to listOf("了", "觉", "着", "吧", "眠"),
        "玩" to listOf("了", "吧", "耍", "具", "家"),
        "笑" to listOf("了", "话", "容", "脸", "声"),
        "哭" to listOf("了", "声", "泣", "着"),
        "爱" to listOf("你", "的", "情", "人", "好"),
        "想" to listOf("了", "到", "法", "念", "象"),
        "怕" to listOf("了", "人", "黑", "事"),
        "冷" to listOf("了", "静", "气", "风", "汗"),
        "热" to listOf("了", "情", "闹", "水", "心"),
        "饿" to listOf("了", "死", "肚", "饭"),
        "渴" to listOf("了", "死", "望"),
        "累" to listOf("了", "死", "人", "计"),
        "病" to listOf("了", "人", "情", "房", "假"),
        "钱" to listOf("了", "包", "财", "币", "数"),
        "人" to listOf("们", "的", "家", "生", "群"),
        "家" to listOf("的", "人", "里", "乡", "常"),
        "事" to listOf("的", "情", "件", "儿", "实"),
        "东" to listOf("西", "方", "边", "北"),
        "西" to listOf("东", "方", "边", "北"),
        "南" to listOf("方", "边", "北", "京"),
        "北" to listOf("方", "边", "京", "上"),
        "上" to listOf("了", "面", "去", "班", "午"),
        "下" to listOf("了", "面", "来", "班", "午"),
        "中" to listOf("间", "国", "文", "午", "毒"),
        "大" to listOf("的", "小", "家", "人", "事"),
        "小" to listOf("的", "大", "时", "孩", "说"),
        "多" to listOf("了", "少", "数", "人", "年"),
        "少" to listOf("了", "多", "数", "年", "女"),
        "新" to listOf("的", "年", "书", "人", "鲜"),
        "旧" to listOf("的", "书", "人", "年"),
        "好" to listOf("的", "吗", "了", "吧", "看"),
        "真" to listOf("的", "是", "好", "假", "心"),
        "假" to listOf("的", "真", "期", "日", "话"),
        "对" to listOf("了", "的", "不起", "面", "象"),
        "错" to listOf("了", "误", "过", "字"),
        "难" to listOf("的", "过", "受", "看", "听"),
        "易" to listOf("的", "于", "学", "懂"),
    )

/** 取某个前词的内置后继；没有收录就返回空表。 */
internal fun builtinSuccessorsOf(prefix: String): List<String> = BUILTIN_ASSOCIATIONS[prefix] ?: emptyList()

/**
 * 合并用户历史与内置词库。
 *
 * 用户历史全部排在前面且保持原顺序（[AssociationSuggestion.Kind.HISTORY]），
 * 内置词按顺序补空位（[AssociationSuggestion.Kind.BUILTIN]）。两处都去重，
 * 内置词同样要过 [isAssociatableToken]——表是手工维护的，多一道防线防止手滑写进标点。
 */
internal fun mergeAssociations(
    history: List<AssociationSuggestion>,
    builtin: List<String>,
    limit: Int,
): List<AssociationSuggestion> {
    if (limit <= 0) return emptyList()
    val result = ArrayList<AssociationSuggestion>(limit)
    val seen = HashSet<String>()
    for (suggestion in history) {
        if (result.size >= limit) break
        if (seen.add(suggestion.text)) result += suggestion
    }
    for (text in builtin) {
        if (result.size >= limit) break
        if (!isAssociatableToken(text)) continue
        if (seen.add(text)) {
            result += AssociationSuggestion(text = text, kind = AssociationSuggestion.Kind.BUILTIN)
        }
    }
    return result
}
