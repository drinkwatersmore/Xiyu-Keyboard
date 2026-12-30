# 汐语 0.0.3 构建说明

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

## 从源码构建 arm64-v8a

下面的命令用于 x86_64 Linux。请先按[开发环境说明](doc/zh-cn/development.md)准备 JDK 21、Android SDK、NDK、CMake、Ninja、Git、Python 3 和编译器，设置 `ANDROID_HOME` 和 `JAVA_HOME`。第一次构建需要联网。先按上节准备子模块。

```bash
scripts/fetch-boost.sh
scripts/prebuild-rime.sh
java tool/BuildEnglishDict.java
java lexicon/EmojiData.java
java -Xmx4g lexicon/CrossLexicon.java
java lexicon/CheckSamples.java
cmake -S core/mixed -B build/host/mixed -G Ninja -DCMAKE_BUILD_TYPE=Release
cmake --build build/host/mixed --target kotomo_lexicon_compile
build/host/mixed/kotomo_lexicon_compile build/lexicon/pinyin-ja.tsv build/lexicon/en-ja.tsv build/lexicon/cross.klx
mkdir -p .deps
curl -fL --retry 3 https://github.com/drinkwatersmore/Xiyu-Keyboard/releases/download/v0.0.2/xiyu-0.0.2-arm64-v8a.apk -o .deps/xiyu-0.0.2.apk
python3 scripts/prepare-runtime.py .deps/xiyu-0.0.2.apk --with-mozc
export KOTOMO_REQUIRE_MOZC=1 KOTOMO_REQUIRE_RIME_PREBUILT=1 KOTOMO_REQUIRE_LEXICON=1
./gradlew testDebugUnitTest assembleRelease
```

- `prepare-runtime.py` 先校验整个 APK 的 SHA-256，再提取预期的语音和离线写作运行库、日语用户词典及可选的手机端 Mozc。它会拒绝替换不同的本地构建，不读取用户设置或私有预设。
- CI 从源码构建 Mozc，调用上述脚本时省略 `--with-mozc`。本地也可改用 `scripts/build-mozc.sh --abi arm64-v8a`。语料测试需要另行构建主机版 Mozc。
- 正式包的应用 ID 为 `com.yuanzhe.kotomo.xiyu`。缺少原签名时只生成未签名 APK，不能直接安装。签名证书必须与 v0.0.2 匹配才可覆盖安装。
- 共存预览版使用 `./gradlew -PxiyuPreview=true assembleRelease`，应用 ID 为 `com.yuanzhe.kotomo.xiyu.preview`，显示名称为“汐语 Preview”。该命令不读取正式签名，产物须用独立测试密钥签名。预览版要单独启用，不会自动继承正式版的词库和设置。

## 自行构建运行库和数据
采用自行构建的组件时，跳过上面下载 APK 和提取运行库的两行，改用以下脚本。运行前阅读各脚本的依赖和下载说明。

1. `scripts/build-mozc.sh --abi arm64-v8a` 构建日语引擎。
2. `scripts/fetch-voice.sh arm64-v8a` 和 `scripts/build-llm.sh arm64-v8a` 准备语音与离线写作运行库。
3. `scripts/build-ja-userdict.sh` 生成日语用户词典。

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
