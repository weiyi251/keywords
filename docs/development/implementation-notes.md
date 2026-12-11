# 实现细节与验收约定

> 从 README 迁出的维护者资料。这里只记「系统怎么实现、为什么这样定、用什么命令验」；
> 用户可感知的行为定义以 [个人词本与复习规则](../business/personal-words.md)、
> [整句翻译说明](sentence-first-translation.md) 和代码为准，本文与它们冲突时以那两处为准。
> 构建环境、Windows 符号链接与签名问题见 [构建与开发环境](../operations/build-environment.md)。

## 词典与数据来源

| 数据 | 固定版本 | 规模 | 许可与记录位置 |
| --- | --- | --- | --- |
| 英语释义表（青简） | release 标签 `qingjian-<日期>-en` | 约 23.2 万条 | 源 TSV 在 `app/dictionary/qingjian-glossary/glossary-en.tsv`，由 `tools/glossary_to_hhdict.py` 生成 `.hhdict` |
| CC-CEDICT | `2026-08-24` | 124,925 条 | CC BY-SA 4.0，`app/dictionary/cc-cedict/source.properties` |
| 美式 IPA | 提交 `43c3570eb3553bdd19fccd2bd0091534889af023` | `en_US` 125,927 行 | MIT，`app/dictionary/ipa-dict/` |
| 万象拼音现代词库 | `v17.7.1` 完整 `jichu.dict.yaml` | 1,418,352 条带权词条 | CC BY 4.0，`app/dictionary/wanxiang/` |

- 译词机制与引擎解耦：Rime 候选在渲染时才查 `.hhdict`（mmap + UTF-8 字节序二分），因此换词典=换一份容器，不碰 librime、不碰 Rime patch、不碰候选栏布局。`.hhdict` 是自描述容器，读写唯一耦合点是 24 字节索引记录布局。
- 「键词拼音」保留 `luna_pinyin_simp` 的方案 ID、原有用户词典和学习数据，在其上组合键词热词、万象现代词库与原版 Luna 词典。
- 读端会校验词典 release 字段：只接受 CC-CEDICT 的纯日期，或多语言词表的 `qingjian-<日期>-<语言>`。不匹配时 `load()` 吞掉异常降级成空字典，表现是「译词全没了」但构建日志干净。写端 `tools/glossary_to_hhdict.py` 与读端 `QINGJIAN_RELEASE_PATTERN` 必须同步改。

## 候选栏的英文显示

- 来源共两本：青简英语释义表，加原版 CC-CEDICT；默认青简英语那本（`BilingualCandidateSource`）。设置页用两个等宽分段按钮，短标签 英／12.5万。
- 生成端把单条译文字符上限从旧版的 18 码点放宽到 42，因为词表里约 69% 是动词短语；18 码点只容一个英文单词，会丢掉大部分可用释义。
- 能否内嵌在候选格子里由 `isSingleLatinWord` 决定：单词（允许词内连字符与撇号）内嵌，短语走独立译文条。紧凑栏英文可读宽度上限 `CANDIDATE_TRANSLATION_MAX_WIDTH_DP`，竖屏以 4 个候选、横屏以 6 个为目标自动分配；展开页仍从首选词开始展示完整 3×3 网格。
- 释义可带词性前缀（`n.`／`v.`／`phr.`），词典按原文保留，渲染时由 `splitTranslationPos` 拆出并用较小较淡的 span 放在译词左侧；长按朗读和存词本使用去词性的文本。
- 「显示美式英语音标」默认关闭，开启后能完整匹配英文释义的候选增加第三行 IPA，与英文共用防抖时间。默认在候选稳定 300ms 后显示；等待或未命中时保留统一的英文行位置，避免候选栏跳动。
- 翻译只加在应用展示层，不修改 Rime 候选的数据、顺序、索引或提交行为；离线词典按完整中文候选查词，不拆分或拼接整句，查询过程不产生网络请求。文件损坏或加载失败时自动隐藏英文，不影响中文输入。

## 预编译词库与首启

- 发布维护时离线校验固定 gzip，确定性移除拼音声调，并用与 Android 端一致的 librime 版本生成固态词典。普通 Gradle 构建只校验并打包固定的预编译产物，不展开 40.3MB 万象 YAML，也不在用户首次打开键盘时现场编译 142 万词。
- App 与首次引导尽早启动同一个 Rime 后台准备过程；首次安装或升级只在复制预编译文件时流式计算一次 SHA-256，完成后最后更新 `checksums.json`。后续启动在清单版本一致时只检查存在性与大小，不得再次读取整份约 50MB 固态词典算哈希。
- 预编译清单必须覆盖默认方案的传递依赖：除 `haohao_pinyin` 与 `luna_pinyin_simp` 外，还要携带 `stroke` 的 schema、table、reverse 和 prism。真机清数据首启的 Logcat 出现 `building table`，即视为预编译集合不完整。
- 预编译文件缺失或损坏时从 APK 自动恢复；版本不匹配进入明确的引擎故障状态，而不是静默重编。
- 词库升级仍随新版 APK 发布，不增加网络权限、后台下载或热词上报。

## 云翻译（可选）

- 三档来源固定为「关闭＝仅本地、开启＝仅云端、混合＝本地缺失才上云」，旧「在线补全」的开启值迁移为「混合」；首次选择需要网络的档位时提示「仅待翻译文字会发送至所选服务」。
- 只有显式启用内置双云的内部 Debug 包才用 `-PembedInternalCloudSecrets=true`；Release 与 `regression` 包始终使用空共享凭据。详见[内部测试与签名说明](internal-test-202609.md)。
- 「翻译输入」固定中译英并使用独立中文草稿，停顿 800ms 后异步翻译，回车立即触发，整次请求最多等待 6s。原文或译文只有用户明确点击上屏才写入当前 App，整句内容不保存历史。
- 云候选每次最多处理五个顶部可见项并保持原候选顺序；结果允许不超过 4 个英文词、32 个 code point 的短词组。全局服务故障进入 30s 冷却，不得对具体候选做负缓存；只有成功响应但无法展示的译文本身可以短期缓存。
- 密钥、原文和译文不得进入默认偏好、备份、诊断、日志、异常文本或缓存键；密码框与带 `IME_FLAG_NO_PERSONALIZED_LEARNING` 的输入框完全禁用云请求；网络失败和过期异步结果不得改变中文候选或阻塞提交。
- 内置双云不依赖 Android Keystore；旧个人密钥和自定义接口继续由 API 23 以上的 Keystore 与 AES-GCM 保护。
- 仓库保留历史公共网关代码 `service/translation-gateway/`，本地优先方案不部署或接入它；用户主动配置的第三方翻译由手机直连服务商。异步防抖、取消过期结果与失败不阻塞输入的职责划分参考了[水杉输入法](https://github.com/metasequoiaime/MetasequoiaImeTsf)的公开设计，Android 实现为本项目独立代码。

## 质量与回归门

| 检查 | 入口 | 内容 | 当前基线 |
| --- | --- | --- | --- |
| 中文输入回归 | `:app:connectedRegressionAndroidTest` | `app/dictionary/regression/haohao_pinyin.tsv` 固定 100 条，覆盖日常词、生活短语、品牌应用、科技 AI 与网络常用语；一半要求首选，一半要求进顶部 4 项 | 连续启动两次 Rime，验证排名稳定且第二次不重复编译组合词典 |
| 翻译质量 | `:app:verifyTranslationQuality` | `app/dictionary/cc-cedict/translation_quality_zh_en.tsv` 200 条人工标准答案：50 单字、70 常用词、35 生活短语、25 现代词、20 高风险多义词；`-` 表示该候选不应展示英文 | 从固定万象词库取权重最高的 5000 个唯一词头，覆盖不少于 2725 项、硬错误 0（记录在 `translation_quality_baseline.properties`） |
| 单元测试 | `:app:testRegressionUnitTest` | 全量 JVM 用例，约 340+ | 必须全绿；失败时修根因，不得删除或跳过用例 |

- 质量基线针对 CC-CEDICT 那一本词表，随其固定版本一起 pin；覆盖率下降、硬错误增加、标准答案漂移或人工覆盖不可追溯都会让检查失败。缺少翻译只写进 `app/build/reports/translation-quality/missing.tsv`，不会编造英文，也不阻断构建。
- 长尾释义继续由固定 CC-CEDICT 自动生成，每个版本只从高频待处理报告和用户 Issue 中校准少量真实问题，逐步扩展人工基线，不一次人工审核全部词条。
- `regression` 构建使用 `.regression` 包名与应用专属 `regression-rime` 数据目录：仅设置 `applicationIdSuffix` 不能隔离 Rime 默认的 `/sdcard/rime`，设备测试必须在启动 Rime 前显式设置独立用户数据目录。设备测试逐字输入拼音，读取前 16 个原始候选，再经过正式紧凑栏的词组优选逻辑检查默认 4 项；它不选择或提交候选，不产生用户学习数据。
- 热词补丁只接受能够追溯到回归集的明确失败项。首选目标使用权重 `1000000`，顶部 4 项目标使用 `300000`，避免用大量强制词频掩盖真实候选质量。

## 键盘、手势与首页

- 全新安装只启用 `luna_pinyin_simp`，首次输入无需选择方案即可得到简体候选；默认值只应用于全新安装，不强制覆盖已有用户选择。原版 Trime 主题与其他 Rime 方案文件继续保留，便于兼容和开发对照。
- 「键词」主题提供四排 26 键主键盘及独立的数字页、常用符号页；主键盘不显示方案切换、复杂长按提示或技术型入口。滑动步长必须按屏幕密度把设置中的 `dp` 换算成像素，且不改变其他 Trime 主题沿用的手势计算方式。
- 好字工具箱提供输入足迹、文本编辑、剪贴板、表情符号、语音输入和常用设置六个入口；文本编辑面板复用 `InputConnection`，不保存选区或输入框正文。空格滑动移动光标、退格滑动删除默认开启；退格反向滑动只恢复同一次未结束手势删除的内容，松手、切换输入框或关闭键盘后立即清空临时缓冲；正在组合拼音时两种手势都不修改正文，密码框禁用可恢复滑动删除，已有选区交给普通退格。
- 键盘高度提供紧凑、标准、宽松三档。单手模式仅在竖屏生效，固定保留 `52dp` 侧栏用于切换左右或恢复全宽；横屏临时恢复全宽但保留用户选择。
- 常用首页直接复用原有 `AppPrefs` 键和值，不建立第二套配置：升级安装保留翻译延迟、IPA、候选数量、主题和敲击反馈等已有选择；新增常用设置入口时必须复用现有 Preference 键并保留通往完整设置页的兼容入口。关闭「显示英文翻译」只禁用延迟与 IPA 控件，不清除保存值。

## 输入足迹与词本（实现边界）

行为规则见 [个人词本与复习规则](../business/personal-words.md)，这里只记不能违反的实现约束。

- 足迹只能从 Rime 候选提交事件写入，必须继续执行敏感 `EditorInfo` 过滤；英文、IPA、剪贴板、应用名和整句内容不得持久化到足迹数据库。
- 足迹使用独立的 `haohao_vocabulary.db`（Room 版本 8，保留完整升级路径），存放在 Android 排除自动备份和设备迁移的 `noBackupFilesDir`；最近输入最多保留 100 个去重词。
- 密码类输入框和带 `IME_FLAG_NO_PERSONALIZED_LEARNING` 标记的输入框始终不记录；用户关闭「记录输入足迹」后保留已有数据。

## 视图与引擎时序

- 输入法视图可能早于 Rime 部署完成被系统请求：任何主题读取都必须先确认 `RimeRuntimeState.READY` 且 `ThemeManager.isInitialized`。准备或失败期间只显示不依赖 Rime/主题的轻量状态页，禁止直接读取 `ThemeManager.activeTheme`。
- 懒加载输入法视图构造期间，不得同步收集会立即发射的 `StateFlow` 并回入同一视图；状态订阅必须等根视图完成挂载后再启动，避免重复创建容器或重复挂载子视图。
- `PreferenceFragmentCompat` 里任何依赖 `listView` 的操作必须放在 `onViewCreated`，放 `onCreatePreferences` 会因视图未创建而 NPE。

## 验收约定

- 每项功能需通过 Debug APK 构建、安装、Rime 部署、输入交互和 Logcat 检查；键盘与双语候选至少在 360dp、411dp 两种宽度回归，检查按键、候选和点击区域是否重叠或错位。
- 交互验证覆盖 Android 模拟器与 arm64 真机；厂商兼容性仍需持续验证。模拟器镜像与设备连接状态属于本机情况，接手时先用 `adb devices` 确认。
- CI 同时构建 `arm64-v8a` 与 `x86_64`，覆盖真机和模拟器所需架构。
- 自动测试和单一真机通过不代表长期稳定性或所有设备均已验收；稳定版本发布前仍需扩大真机覆盖。
