<!--
SPDX-FileCopyrightText: 2015 - 2024 Rime community
SPDX-FileCopyrightText: 2026 KeyWords IME contributors

SPDX-License-Identifier: GPL-3.0-or-later
-->

<p align="center">
  <img src="website/assets/keyword-logo.png" alt="键词图标" width="88" />
</p>

# 键词（KeyWords IME）

**打中文的时候，也遇见一点英语。**

[![License: GPL v3](https://img.shields.io/badge/License-GPL%20v3-blue.svg)](LICENSE)

一款给中文用户的开源 Android 输入法：在中文候选旁看英文，把想学的词收进自己的词本，有空再复习。输入「你好」，顺便看见 **hello**；想记住的词再主动收藏、加入学习。

## 三张真机画面

<img src="design-demos/keywords-learning/screenshots/word-ui/v3-light-360-keyboard-LEFT.png" alt="中文候选你好下方显示 hello，键盘处于左手模式" width="216" /> <img src="design-demos/keywords-learning/screenshots/word-ui/v3-light-360-words.png" alt="我的单词页面展示收藏、正在学习的词和每日计划入口" width="216" /> <img src="design-demos/keywords-learning/screenshots/word-ui/v3-light-360-review-answer.png" alt="轻复习展示 learn 的释义和忘记了、有印象、记住了三个选项" width="216" />

*早期 Android 测试版实拍，当前界面持续更新。角色皮肤是同人网页预览，暂未内置 App，非官方联名。*

## 它怎么帮你

| 你想做的事 | 键词怎么帮你 |
| --- | --- |
| 顺手看看一个词的英文 | 中文候选旁显示释义，英语或 CC-CEDICT 任选一本，可开美式音标；点候选仍只上屏中文 |
| 留下对自己有用的词 | 主动收藏、加入学习，词本和复习进度都存本机 |
| 从一本词书开始 | 基础高频与四、六级参考词汇，支持 CSV／粘贴导入；学习趋势与打卡用本机真实记录 |
| 换一种方式记住 | 英译中、中译英、拼写与混合回忆，先想再揭晓；薄弱词独立加练，规则见[个人词本与复习规则](docs/business/personal-words.md) |
| 想知道一句话怎么说 | 自行配置并同意云翻译后，在键盘里看整句英文 |
| 把键盘调顺手 | 九键与 26 键、单手模式、键盘高度、滑动编辑、剪贴板和常用语 |

## 先试，再装

1. **不想装？** 先试网页版键盘（源码在 `website/`），点按键帽、切换皮肤，试试 `nihao` 后按空格。
2. **想装机？** 下载测试版安装包，按应用引导启用并选择键词。
3. **上手？** 输入「你好」「学习」看命中词的英文，再去「我的单词」收藏一个、复习一次。

- **离线** 默认本地输入，命中内置词典时可离线看释义；未收录的内容不会自动联网补全。
- **数据** 词本和进度只存本机，没有账号同步；卸载或清除应用数据会删除记录，升级前先在「我的学习 → 备份与恢复」导出 JSON。完整边界见[隐私说明](PRIVACY.md)。
- **整句翻译** 公开测试包不内置共享云凭据，需要自行配置并确认同意；联网发音尚未公开开放。
- **成熟度** 仍是 Android 测试版，输入手感、释义质量和机型兼容都在打磨；升级前不要直接卸载有词本的旧版。

## 帮它变好

不需要会写代码也能帮上忙：试一次说清哪里不顺手（附机型、系统版本、复现步骤）、指出一个不合适的英文（中文词 + 当前释义 + 你认为更贴切的说法）、带来一个真实场景（单手、横屏、碎片时间复习）。

[看看如何参与](CONTRIBUTING.md) · [项目路线图](ROADMAP.md)

<details>
<summary>English overview</summary>

KeyWords IME is an open-source Android keyboard for Chinese speakers who meet English while typing: supported candidates carry a translation, and words you keep become a wordbook stored on your own device. Local input and lookup work offline; sentence translation needs your own configuration and consent. It is an early Android test build.

[Contribute](CONTRIBUTING.md)

</details>

## 开发者与许可

```sh
# 克隆本仓库（需带子模块）后，在仓库根目录执行：
./gradlew :app:assembleDebug --no-daemon    # Windows 用 .\gradlew.bat
```

⚠️ Windows 先读[构建与开发环境](docs/operations/build-environment.md)：本仓库的 Rime 配置是符号链接，没开 `core.symlinks` 时会被检出成 42 字节纯文本，APK 照样能装，引擎却只报「输入引擎未就绪」。实现细节、质量与回归门、全部文档索引见 [docs/README.md](docs/README.md)。

键词基于 [Trime](https://github.com/osfans/trime) 和 [Rime](https://rime.im) 开发。上游同文输入法平台的中文说明存档在 [docs/upstream/README_sc.md](docs/upstream/README_sc.md)（其中的下载入口指向 `com.osfans.trime`，不是本应用），作者与贡献者见 [AUTHORS](AUTHORS)。需要合入上游改动时，从 `main` 开独立分支手工挑选再以 PR 合回，本项目没有跟踪上游分支的自动化同步。

本项目延续 [GPL-3.0-or-later](LICENSE)，代码中的原始版权和 SPDX 声明均予以保留。随 APK 分发的 CC-CEDICT（CC BY-SA 4.0）、万象拼音现代词库（CC BY 4.0）与美式音标数据（MIT）各有来源、版本与 SHA-256 记录，位置在 `app/dictionary/` 下对应目录，并在应用内「开源软件许可」页署名。
