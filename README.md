**简体中文** · [English](README.en.md) · [日本語](README.ja.md) · [官网](https://drinkwatersmore.github.io/Xiyu-Keyboard/)

# 汐语输入法 Xiyu Keyboard｜Android 中英日混合输入法

想输入「池袋に買いに行こう」，却只记得“池袋”的拼音？在汐语的混合模式下试试 `chidai ni kai ni ikou`。中文拼音、英文、日语罗马字可以在同一个键盘连续输入，日常打字支持离线转换。

[![下载安卓 APK](docs/assets/download-zh-Hans.svg)](https://github.com/drinkwatersmore/Xiyu-Keyboard/releases/download/v0.0.2/xiyu-0.0.2-arm64-v8a.apk)

**[xiyu-0.0.2-arm64-v8a.apk](https://github.com/drinkwatersmore/Xiyu-Keyboard/releases/download/v0.0.2/xiyu-0.0.2-arm64-v8a.apk)** · [v0.0.2](https://github.com/drinkwatersmore/Xiyu-Keyboard/releases/tag/v0.0.2) · 117.6 MiB · Android 8.0+ · arm64-v8a · [GPL-3.0](LICENSE)

下载上方 **APK**，GitHub 的 Source code (zip) 是源码包。汐语由 [YuanZhe-99 的 Kotomo v0.1.8](https://github.com/YuanZhe-99/Kotomo) 修改而来，独立维护。第三方词库与组件各自保留原许可。

## 如何在 Android 上启用汐语？

1. 确认手机系统支持 **arm64-v8a**，Android 8.0（API 26）或更高。安装 `xiyu-0.0.2-arm64-v8a.apk`，打开应用 `xiyu`。
2. 点**打开键盘设置**，在系统输入法列表中启用汐语。系统可能以 `xiyu` 显示应用名。阅读系统提示，确认信任后再启用。
3. 回到应用，点**选择键盘**，将汐语设为当前输入法。仅启用后，系统可能仍在使用原键盘。
4. 打开备忘录的普通文本框，选择**混合**模式，输入 `coffee`。查看候选栏中的英文与片假名，再试试下面的整句。

## 拼音、英文和罗马字怎么混打？

| 输入 | 候选示例 | 适用场景 |
| --- | --- | --- |
| `ai` | 爱、AI、愛 | 同一串字母的不同语言候选 |
| `coffee` | coffee、コーヒー | 英文单词与日语外来语 |
| `sakura` | 桜、さくら、サクラ | 汉字、平假名和片假名 |
| `wo xihuan ai` | 我喜欢爱、我喜欢AI | 中文句子里保留英文缩写 |
| `chidai ni kai ni ikou` | 池袋に買いに行こう | 地名用拼音，后半句用日语罗马字 |

例子来自仓库的[转换语料](tests/conversion/corpus.tsv)和[混合模式基线](tests/conversion/baseline-mixed.tsv)。实际候选和顺序会受语言开关、上下文与本机学习影响。可长按候选查看详情，滑动空格键移动光标。

## 两种玻璃主题

经典玻璃可选极光、柔光、磨砂、珍珠四种背景。潮汐玻璃在按下和松开按键时有水滴动效。两种主题都支持浅色和深色。

| 潮汐玻璃 · 浅色 | 柔光 · 深色 | 磨砂 · 深色 |
| --- | --- | --- |
| ![潮汐玻璃 · 浅色](docs/screenshots/theme-tidal-light.png) | ![柔光 · 深色](docs/screenshots/theme-soft-dark.png) | ![磨砂 · 深色](docs/screenshots/theme-frosted-dark.png) |

| 珍珠 · 深色 | 极光 · 浅色 | 潮汐玻璃 · 深色 |
| --- | --- | --- |
| ![珍珠 · 深色](docs/screenshots/theme-pearl-dark.png) | ![极光 · 浅色](docs/screenshots/theme-aurora-light.png) | ![潮汐玻璃 · 深色](docs/screenshots/theme-tidal-dark.png) |

## 和 Kotomo 有什么区别？

中英日混合输入继承自 Kotomo。汐语 v0.0.2 调整了键盘面板与设置页，保留经典玻璃和潮汐玻璃，使用 Mitsu 0.7.0 在设备端调整候选顺序。应用包名为 `com.yuanzhe.kotomo.xiyu`。完整变更见 [中文](doc/zh-cn/version-history.md) · [English](doc/en-us/version-history.md)。

## 常见问题

### 为什么安装后还是原来的输入法？

系统把“允许使用”和“当前使用”分成两步。回到汐语点“选择键盘”，再到普通文本框试打。密码框不适合测试学习和联想。

### 支持九键拼音或日语十二键吗？

v0.0.2 已移除九键和日语十二键布局。中文使用字母键盘输入拼音，日语可以使用罗马字。

### 打字需要联网吗？在线 AI 会收到什么？

普通打字和候选重排可在本机完成。词库与模型下载会联网。主动使用在线写作或翻译时，提交的内容会发给所配置的服务。使用前请确认服务和输入内容。参见[隐私说明](PRIVACY_POLICY.md)和[在线服务实现](app/src/main/java/com/yuanzhe/kotomo/ai/RemoteChat.kt)。

### 怎么删除学过的词？

在汐语设置里搜索“学习”，可以查看和删除学到的读法。需要全部重置时，先阅读“清除学习数据”的确认提示。密码框、要求不学习的输入框和无痕模式不参与学习。

### 从 0.0.1 升级，为什么出现两个应用？

0.0.1 和 mod18 使用旧包名 `com.yuanzhe.kotomo.mod2`。请先从旧版导出备份，在新版恢复并确认数据，再决定是否保留旧版。

## 校验与源码构建

v0.0.2 的 APK 为 123,321,306 字节，versionCode 为 32。可用 `sha256sum` 或 PowerShell 的 `Get-FileHash` 对照 SHA-256。

```text
ab8a9ff8ec2e5cb583d409cc64d0766be10d55bcb552190c2828b0ef080c9b15
```

开发环境需要 Git、Python 3、JDK 21 和 [build-lock.json](build-lock.json) 中的工具链。全新克隆按下方命令下载 11 个锁定的依赖。使用新版 GitHub 源码 ZIP 时，在解压后的根目录运行最后一行即可。脚本会在该目录初始化 Git 并登记子模块。Windows 可用 `py -3 scripts/setup-submodules.py`。

```bash
git clone https://github.com/drinkwatersmore/Xiyu-Keyboard.git
cd Xiyu-Keyboard
python3 scripts/setup-submodules.py
```

按 [MOD-BUILD.md](MOD-BUILD.md) 和[开发说明](doc/en-us/development.md)准备 Rime、Mozc、词库和原生依赖，再执行 `bash gradlew assembleRelease`。现有 APK 的部分预编译组件复用了 0.0.1 的构建产物，未验证可逐字节复现。

## 许可、开发说明与反馈

汐语与 Kotomo 使用 [GPL-3.0](LICENSE)。Mitsu © Mitsu authors，见 [Mitsu 许可](third_party/mitsu/LICENSE)。其他组件、数据和字体见 [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md) · [Third-party components](doc/en-us/third-party.md)。

交互设计参考 Gboard、玛嗒玛嗒、微软拼音、搜狗输入法、SwiftKey 和 Google 日本語入力。项目与这些产品无隶属关系，未取用其代码、词库或图片。产品名归各权利人所有，Android 是 Google LLC 的商标。

**作者的话**　汐语的修改由 Grok、ChatGPT、Claude 和 Gemini 协助完成，作者本人没有手写代码。有建议欢迎到 [汐语 Issues](https://github.com/drinkwatersmore/Xiyu-Keyboard/issues) 留言，附上 Android 版本、输入模式和脱敏后的复现步骤。请温柔一点，不要骂作者啦（鞠躬）。
