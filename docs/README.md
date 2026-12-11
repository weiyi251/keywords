# 键词项目文档

按「先定行为，再看实现，最后跑验证」的顺序读。

## 行为定义（用户能感知什么）

- [个人词本与复习规则](business/personal-words.md)：四种回忆模式、薄弱词专项、拼写反馈、完整学习备份、统计与额度、字号适配及迁移规则。
- [整句翻译说明](development/sentence-first-translation.md)：默认整句候选模式的行为、请求生命周期与缓存边界。
- [产品约束](../PRODUCT.md)：用户、能力与输入优先原则。
- [原生设计规范](../DESIGN.md)：当前 Android 界面的颜色、文字、布局和组件。
- [隐私说明](../PRIVACY.md)：本地数据、云请求、备份与清理范围。

## 实现与验收

- [实现细节与验收约定](development/implementation-notes.md)：词典与数据来源版本、候选栏英文显示规则、预编译词库与首启、云翻译约束、质量与回归门、键盘手势与视图时序。
- [构建与开发环境](operations/build-environment.md)：环境要求、Windows 符号链接坑、构建与测试命令、包名后缀、签名与覆盖安装。
- [新版首页与键盘快捷入口回归](development/product-ui-20260922.md)：经典/立体按键样式、设置与弹窗整理、导航测试入口、语言资源和真机验证。
- [本地优先实现与测试报告](operations/local-first-validation.md)：模拟器实测、输入队列与选区编辑回归、性能方法、实际截图、安装包与待真机验证的边界。
- [手写交互对齐搜狗／讯飞（参考与取舍）](development/handwriting-sogou-reference.md)：第一候选自动上屏的三档时机与默认值、画板高度档位与全屏书写、模型下载入口为什么不占键盘；含证据分级与「刻意没照抄」的部分。
- `development/` 下按日期命名的文档是各轮变更的留档（如 `learning-v4-20260925.md`、`held-delete-20261003.md`），只作历史依据，规则以本索引前四条为准。

## 上游存档

- [docs/upstream/](upstream/)：上游同文（Trime）的中文 README、键盘配置说明 `Keyboard.md` 与 `trime-schema.json`。这些文件不属于本项目的行为定义，其中的包名、下载与捐赠入口都指向上游 `com.osfans.trime`。

详细规则以对应实现与测试为依据；产品的下载、试用与参与方式写在根目录 [README.md](../README.md)。
