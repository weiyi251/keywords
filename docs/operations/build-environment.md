# 构建与开发环境

把本仓库第一次跑起来需要知道的坑。系统怎么实现、怎么验收见
[实现细节与验收约定](../development/implementation-notes.md)。

## 环境要求

- JDK 17
- Android Platform 36、Build Tools 36.0.0
- Android NDK 28.0.13004108、CMake 3.31.6
- Python 3（词典与 OpenCC 相关生成步骤）
- Git 子模块与**符号链接**支持

## ⚠️ Windows：先解决符号链接，否则引擎起不来

`app/src/main/assets/shared/` 下约 14 个 Rime 配置（`default.yaml`、`essay.txt`、各类
`*.schema.yaml` / `*.dict.yaml`）在仓库里是指向上游数据 submodule 的符号链接。Windows 上若
Git 没开启符号链接支持，检出后它们会变成「文件内容就是那行相对路径」的 42 字节纯文本，被正常
打进 APK：构建不报错、APK 能装、键盘能弹出，但 librime 部署时 YAML 解析失败，界面只显示
「输入引擎未就绪」，**不给具体原因**。

开启开发人员模式后，只为本仓库启用：

```powershell
git config --local core.symlinks true
git checkout -- force -- app/src/main/assets/shared
```

自检：`Get-Content app\src\main\assets\shared\default.yaml -TotalCount 3` 应当看到 YAML 字段，
而不是一行 `../../data/rime/...` 路径。

## 获取源码与构建

```sh
git clone --filter=blob:none --recurse-submodules <仓库地址>
cd <仓库目录>
git submodule update --init --recursive --filter=blob:none
```

Linux / macOS：

```sh
./gradlew :app:assembleDebug --no-daemon
```

Windows（POSIX 脚本不能被 `subprocess` 直接执行，用 `.bat`）：

```powershell
.\gradlew.bat :app:assembleDebug --no-daemon
```

APK 默认生成在 `app/build/outputs/apk/debug/`。CI 与本地最省事的等价命令是 `make debug`
（同时产 `arm64-v8a` 与 `x86_64`）。

本机 Windows 构建实测要额外带两个参数，否则要么卡到超时、要么白编三个 ABI：

```powershell
.\gradlew.bat :app:assembleDebug --no-daemon -Ptrime.withLua=false -PbuildABI=arm64-v8a
```

- `-Ptrime.withLua=false`：librime 的 `common.h` 直接 include `boost/signals2`，boost 头文件是必需
  依赖，但 `add_subdirectory(boost)` 的展平要烧 1000+ 秒 CPU 且零产出；关掉 Lua 后改用 include
  路径直挂。
- `-PbuildABI=arm64-v8a`：默认三个 ABI 要 5 分钟以上且容易触发 Gradle 超时；单 ABI 约 1 分钟。
  模拟器需要 x86_64 时换 `-PbuildABI=x86_64`。

## 仓库路径含中文时

AGP/CMake 可能在 `android_gradle_build.json` 报 `Invalid escape sequence`。可把仓库临时映射到一个
空闲的纯 ASCII 盘符后构建，完成后删除映射；文件仍在原目录，不复制源码、不改全局环境：

```powershell
subst H: "D:\键词"
H:
.\gradlew.bat :app:assembleDebug --no-daemon
subst H: /d
```

## 测试

- JVM 单测：`./gradlew :app:testRegressionUnitTest --no-daemon`。**是 `testRegressionUnitTest`
  而不是 `testDebugUnitTest`**（本项目用 `regression` 变体）；`--tests` 过滤器在本项目无效，只能全量。
- 词典与 APK 内容自检：`:app:verifyTranslationQuality`；构建产物完整性用
  `python tools/glossary_to_hhdict.py` 重新生成后核对 `app/dictionary/` 下各 `source.properties`。
- 设备回归：`:app:connectedRegressionAndroidTest`（会连续启动两次 Rime）。
- 跨盘符注意：`buildDir` 挪到别的盘能绕开部分权限问题，但 Room 的 KSP 会报
  `this and base files have different roots`（跨盘符算不出相对路径）。

## 安装、签名与数据保护

- debug 构建的 `applicationId` 带 `.debug` 后缀（实际是 `com.osfans.trime.debug`）。脚本里硬编码
  `com.osfans.trime` 会让 `ime set` / `am start` 报「Unknown input method」「Activity class does not
  exist」而不提包名；用 `apkanalyzer manifest application-id` 动态读取。
- MIUI / HyperOS 会拦 `ime set`（报「cannot be selected for user #0」），需要退回直接写
  `settings put secure default_input_method`，且 `enabled_input_methods` 必须**追加**而非覆盖，
  否则会禁掉用户原有输入法。
- 需要长期覆盖安装同一 Debug 包时应固定 `ANDROID_USER_HOME`；Android Debug 证书默认在该目录的
  `debug.keystore`，换目录会生成新证书，模拟器以 `INSTALL_FAILED_UPDATE_INCOMPATIBLE` 拒绝覆盖。
  遇到此错误先比较 APK 证书并恢复原 Android 用户目录，**不要直接卸载**——会丢设置、词频和足迹数据。
- 只有内部 Debug 调试包需要 `-PinternalTestDistribution=true -PembedInternalCloudSecrets=true`
  内置内测凭据；固定签名、配置文件与有效期见[内部测试与签名说明](../development/internal-test-202609.md)。
- 验证候选与译词不能用 `adb shell input text`：它绕过输入法，候选栏不会有反应。必须逐字符
  `keyevent`。
