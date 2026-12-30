# 汐语 0.0.2 构建说明

基于 Kotomo v0.1.8（GPL-3.0）修改。汐语 0.0.2 删除九键，只保留经典玻璃和潮汐玻璃，并重做键盘面板与设置应用；0.0.1 = mod18 + 个性化学习 + 新名字和图标；mod18 合并了 mod15 源码、玻璃键帽与按压回弹、重做的 mod16/mod17 修复和 mod18 的新改动，
改动列表见 `doc/zh-cn/version-history.md`。

## 恢复构建依赖

- 从 Git 克隆或解压 GitHub 自动生成的源码 ZIP 后，在项目根目录运行 `python3 scripts/setup-submodules.py`。Windows 可以用 `py -3 scripts/setup-submodules.py`，也可以在 Git Bash 中运行 `bash scripts/setup-submodules.sh`。需要 Git 和网络。完整构建建议使用 x86_64 Linux 或 WSL。
- 在 Git 克隆中可直接执行 `git submodule update --init --depth 1`。在没有 `.git` 的源码目录中，脚本会先在本目录执行 `git init`，只登记缺少的子模块。它不会提交、推送或删除已有源码。
- 如果分发包已经附带 11 个依赖的完整源码，跳过下载，直接准备构建数据。用 Linux 解压时若执行位丢失，先运行 `chmod +x gradlew scripts/*.sh tests/conversion/*.sh core/english/tests/run-host.sh`。

## 源码分发与私有文件
- `third_party/` 下的子模块（librime、heliboard、mozc、opencc 等）：版本见 `build-lock.json` 和 `.gitmodules`，克隆后运行
  `git submodule update --init --depth 1` 拉取。
- `third_party/mitsu` 不是子模块，没有公开仓库，要随源码一起保留。它取自 `Mitsu-0.7.0.zip` 的源码、声明和必要数据。构建时同步 `patches/mitsu`，排除 .mlex，SHA-256 见 `build-lock.json`。
  Mitsu 以 GPL-3.0 发布（Mitsu authors），全文在 `third_party/mitsu/LICENSE`。
- 本地签名使用根目录的 `key.properties` 和 `.signing/xiyu-release.p12`。
  `.signing/xiyu-public.pem` 用于核对签名证书。将配置和密钥加密备份到离线位置。
  发送源码前明确排除 `.signing/`、`key.properties` 和 `build/`。手动压缩不会自动遵守 Git 忽略规则。
- 外接 AI 的预设：用 `tool/SealPreset.java` 封装后放进 `build/private-assets/ai/`，密码、网址和密钥只从环境变量读。
- 语音模型 Fun-ASR-Nano（约 1 GB）和离线写作模型（约 2.5 GB）：App 首次使用时下载。

## 打包前要准备的数据（都在 `build/` 里）
1. `build/rime-prebuilt/`：`scripts/prebuild-rime.sh --out build/rime-prebuilt --work build/host/rime`（会下载 rime-ice、rime-frost）。
2. `build/lexicon/cross.klx`、`build/lexicon/english/main_en_us.dict`、`build/emoji/emoji.tsv`：可以直接取自官方 v0.1.8 的 APK；
   后两个没有时会按 `build-lock.json` 从原始数据生成。
3. `build/mozc-prebuilt/`：`scripts/build-mozc.sh`，或取自官方 v0.1.8 的 APK。
4. `scripts/fetch-voice.sh arm64-v8a`、`scripts/build-llm.sh arm64-v8a`、`scripts/build-ja-userdict.sh`。

然后运行 `./gradlew assembleRelease`。

## 本地 0.0.2 安装包的构建来源

最初的 0.0.2 源码压缩包缺少引擎子模块。当时使用独立构建目录，从当前源码编译应用、`core/mixed` 和 `core/context`（含 `third_party/mitsu`）。
中日英引擎、词库、语音及离线写作运行库取自本机的 `Xiyu-0.0.1.apk`。
该文件的 SHA-256 为 `31e93241e3389b0f2cbaec88e1d29ae0ccab1366de6fe83a944f5ba04581791c`。
Mitsu 0.7.0 的本地验证目录是 `build/mitsu070-app`。改完根目录的源码后，先把 `app/src`、`core/mixed`、`core/context`、`patches/mitsu` 和 `third_party/mitsu` 同步过去再编译，
保留那里的 `app/src/main/jniLibs`。
Windows 构建前，确保 `PATH` 中有 `git`（可安装 Git for Windows）。
`core/context/CMakeLists.txt` 通过 `find_package(Git REQUIRED)` 查找 Git，再用 `git apply` 应用 Mitsu 补丁。

Windows 上 Gradle 报“Unable to establish loopback connection”时，设置
`JAVA_TOOL_OPTIONS=-Djdk.net.unixdomain.tmpdir=<一个路径较短的空文件夹>` 再运行。
Rime 使用当前默认配置，去除旧九键方案。安装包不包含旧版在线 AI 私有预设。

## 和官方版的区别（构建配置）
- 此构建的显示名为 `xiyu`，包名为 `com.yuanzhe.kotomo.xiyu`。
  0.0.1 与 mod18 使用旧签名和 `com.yuanzhe.kotomo.mod2`，可与新版并存。
  需迁移数据时，从旧版导出备份，在新版中恢复。后续升级需保留本次签名与包名。
- versionCode 32 / versionName `0.0.2`，只打包 arm64-v8a。
