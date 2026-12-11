# 自动联想（下一词预测）实现方案

> 状态：**只做方案，未动代码**（2026-10-15 用户要求「先告诉我可以怎么实现，先不做这个」）。
> 本文所有结论都有代码/资产证据，动手前请按「验证方式」一节先复现现状。

## 一、需求

打完一个词、上屏之后，候选栏自动给出「下一个词」的建议。例如打「明天」上屏后提示「天气」；
打「https://」后提示常用网址。用户点一下就接着上屏。

## 二、现状盘点：能用的零件比想象的多

### 2.1 语言模型引擎已经编进包里，但没启用

| 组件 | 状态 | 证据 |
| --- | --- | --- |
| `librime-octagram`（n-gram 语言模型） | **已编译进 native** | `app/src/main/jni/librime_jni/rime_jni.cc:448,455` 的 `rime_require_module_octagram()` |
| `librime-predict`（Rime 官方联想插件） | **已编译进 native** | 同文件 `:449,456` 的 `rime_require_module_predict()` |
| 上述两者真的在产物里 | ✅ **已用符号验证** | 构建出的 `librime_jni.so` 含 `rime::PredictEngine::Predict`、`rime::OctagramComponent::Create`、`rime_require_module_grammar` |
| 语法模型数据（`*.gram`） | ❌ **不存在** | `app/src/main/assets` 下无任何 `gram`/`octagram` 文件 |
| 方案里的 `predictor` / `grammar` 挂载 | ❌ **未挂** | `git grep grammar\|predictor -- app/src/main/assets/shared/` → 零命中 |

> ⚠️ 别被 `luna_pinyin_simp.schema.yaml:6` 的 `grammar: 0` 误导——那是 `__build_info.timestamps`
> 下的**编译时间戳**（表示「该输入文件未参与编译」），不是方案配置项。

**结论**：引擎侧零改造成本（不用重编 native，省 5 分钟级构建），缺的只是**数据**与**方案配置**。
这是本项目做联想最省力的一条路。

### 2.2 候选栏已经有「常驻内容」的成熟机制

`InputBarDelegate.contentView` 是 `ViewAnimator`，页面由 `QuickBarStateMachine.State` 的序号决定。
2026-10-11 加「释义条」时踩过的坑（见 AGENTS.md 踩坑 25）：**往候选栏加常驻内容，必须同时给状态机
一条迁移**，否则英文模式下栏停在 `Always`（闲置工具栏）页，新内容整页被切走、且不报错。

联想要显示的东西属于同一类，所以这条坑直接适用：需要一个新的 `State` + 迁移，
而不是只加一个 View。

### 2.3 已有两种「建议」实现可以直接借鉴

| 现有实现 | 位置 | 可借鉴之处 |
| --- | --- | --- |
| 剪贴板建议（复制后自动提示粘贴） | `InputBarDelegate.kt:123-156`、`ClipboardSuggestionUi.kt` | 已经是「栏上出一个可点建议条 + 超时自动收起」的完整形态 |
| 系统 InlineSuggestions（自动填充） | `InputBarDelegate.kt:483-533`、`InlineSuggestions.kt` | 平台级建议的 inflate 与展示链路 |

**结论**：UI 形态不用从零设计——把 `ClipboardSuggestionUi` 那条形态泛化成「联想条」即可。

### 2.4 联想的数据来源：三类，成本递增

| 来源 | 数据是否已在包里 | 成本 | 效果 |
| --- | --- | --- | --- |
| **A. 用户自己的常用语 + 本人词频** | ✅ 已有（`collection.db`、`luna_pinyin.userdb`） | 低 | 个性化强、隐私零外泄；但只覆盖用户存过的句子 |
| **B. 本地 n-gram 语言模型** | ❌ 需生成 `*.gram` | 中 | 通用性好；但模型文件大（中文常见 50–300 MB），**APK 已经 90 MB** |
| **C. 云端补全** | 已有云翻译链路 | 高 | 效果最好，但要联网、延迟、隐私与费用问题 |

## 三、推荐路线：先 A，再看要不要 B

### 为什么先做 A

1. **零新增资产**：`collection.db` 与 Rime 的 `userdb` 都已在设备上，不增加 APK 体积
   （本包 `haohao_pinyin.table.bin` 已经 47.76 MB，再塞语言模型会让安装包失控）。
2. **符合产品定位**：`PRODUCT.md` 的「离线优先」——A 完全不联网。
3. **可增量交付**：A 做完就是一个能用的功能；B 是在同一个「联想条」UI 上换数据源，
   不用重做 UI。

### A 的三种触发时机（建议按此顺序落地）

| 时机 | 触发条件 | 例 |
| --- | --- | --- |
| A1 上屏后联想 | 一次候选上屏、编辑器为空或光标在句读处 | 打「明天」→ 提示「天气」 |
| A2 剪贴板/网址联想 | 上屏内容匹配 `https?://` 或已存常用语前缀 | 打「pan.」→ 提示存过的网盘链接 |
| A3 常用语快插 | 光标处前缀匹配常用语开头 | 打「我的地」→ 提示存过的地址 |

## 四、A 方案的落地设计（改动点清单）

以下按「一个提交一件事」拆，每步都能独立验证。

### 第 1 步：数据源（纯 Kotlin，可单测）

新增 `ime/keywords/association/AssociationSource.kt`：

```kotlin
internal interface AssociationSource {
    /** 依据已上屏的上下文给出建议；空列表 = 不显示联想条。 */
    suspend fun suggest(context: String, limit: Int): List<AssociationSuggestion>
}

internal data class AssociationSuggestion(
    val text: String,
    val source: Source,   // PHRASE / HISTORY / URL
)
```

两个实现：
- `PhraseAssociationSource`：查 `CollectionHelper` 的常用语（已有 `observeBeans()`），
  按「前缀匹配 + 使用频率」排序。**需要新增一个使用计数**（见第 4 步）。
- `HistoryAssociationSource`：查 Rime 的 `userdb` 里该词的后继词。
  ⚠️ 这条要经 `Rime` 的 JNI 接口，属于第 3 步。

### 第 2 步：状态机（必须做，否则看不见）

- `QuickBarStateMachine` 加 `AssociationVisible` 布尔量 + `AssociationUpdated` 迁移，
  与 `GlossActive`/`GlossUpdated`（2026-10-11 加的）同构。
- **这是本方案最容易漏的一步**，漏了就是「代码全对、装机看不见」（AGENTS.md 踩坑 25）。

### 第 3 步：接线

- `InputBarDelegate` 里挂 `AssociationSource`，沿用 `clipboardSuggestion` 那套超时收起逻辑
  （`AppPrefs.Clipboard.clipboardSuggestionTimeout` 已有现成偏好键可复用思路）。
- 触发点：**上屏回调**，不是按键回调。理由见踩坑 27——`sendKeyEvent` 是异步投递，
  按键后立刻读编辑器文本必然慢一拍；`onUpdateSelection` 才是可靠时机。

### 第 4 步：排序与个性化（可后置）

- 给常用语加 `usedCount` / `lastUsedAt` 两列（`DatabaseBean` + 一次迁移，
  照 `MIGRATION_5_6` 的写法；注意两库共用 `Database` 类）。
- 排序：前缀命中 > 使用次数 > 最近使用。

### 第 5 步：开关与文案

- 新增偏好开关（照 `clipboardSuggestion` 的 `switch(...)` 写法）。
- 三语字符串：`values/`、`values-zh-rCN/`、`values-zh-rTW/` 三处都要加，
  否则 `LocalizedStringsTest` 会红（它校验 rTW 键集覆盖 rCN ∪ zh）。

## 五、B 方案（本地 n-gram）的额外工作

若 A 的效果不够，再考虑 B：

1. **训练/获取模型**：Rime 的 `*.gram` 由 `rime-octagram` 的 `grammar` 工具从词库生成，
   需要额外工具链与语料；万象词库（141.8 万条）可作为语料来源。
2. **体积决策**：模型动辄几十到几百 MB。可选方案是**首次启动时按需下载**，
   但这会引入网络依赖，与「离线优先」冲突，需要产品决策。
3. **方案配置**：`librime-predict` 需要在方案的 `engine/translators` 里挂 `predictor`，
   并给它配 `dictionary` 与 `db_class`；若要 n-gram 重排则再挂 `grammar`（指向 `*.gram`）。
   本项目对应位置是 `SIMPLIFIED_SCHEMA_CUSTOM_PATCH`（`DataManager.kt:50-76`，
   受管补丁，已含 `engine/translators` 列表）。
   ⚠️ 改这个受管补丁要**同时更新受管哈希标记**（补丁头部的 `haohao-managed-exact-pinyin-v3`
   与其版本判定 `isManagedPinyinCorrectionConfig`），否则老用户设备上的补丁不会升级——
   这一点在 `DataManager.kt:78-85` 的 `upgradeSimplifiedSchemaCustomPatch` 有现成判据可参考。

## 六、验证方式（动手前先复现现状）

1. **确认引擎已带联想能力**（两条都要看）：
   - 源码层：`git grep -n "rime_require_module_predict" -- app/src/main/jni/librime_jni/rime_jni.cc`
   - **产物层**（更硬的证据）：对构建出的 `librime_jni.so` 跑 `llvm-nm -D --defined-only`，
     应能看到 `rime_require_module_predict`、`rime::PredictEngine::Predict`、
     `rime::OctagramComponent::Create`
2. **确认模型数据确实缺失**：
   `git ls-files 'app/src/main/assets/*' | Select-String -Pattern 'gram'` → 空
3. **确认方案没挂 predictor/grammar**：
   `git grep -n "grammar\|predictor" -- app/src/main/assets/shared/` → 零命中。
   ⚠️ 别把 `*.schema.yaml` 里 `__build_info.timestamps` 的 `grammar: 0` 当成配置项
4. **UI 形态参考**：装机后复制一段文字，看剪贴板建议条怎么出现与收起
   （`out/shots/` 下有历史截图）
5. **状态机坑的实证**：AGENTS.md 踩坑 25 与 2026-10-11 那条交接记录

## 七、风险与待决

| 项 | 说明 |
| --- | --- |
| **APK 体积** | 已 90 MB，B 方案会显著变大；需先定体积上限 |
| **状态机迁移** | 漏做就静默不显示（踩坑 25），必须有测试守卫 |
| **触发时机** | 放按键回调会慢一拍（踩坑 27）；必须放 `onUpdateSelection` |
| **userdb 后继词** | 需经 JNI；`RimeInputPipeline` 已有相关测试，改动要走同一套 |
| **隐私** | A 方案全离线，符合 `PRODUCT.md`；C 方案需用户显式开启（照云翻译的做法） |
| **日语/西语** | 联想对 CJK 之外的语种意义有限，建议先只做中文 |
