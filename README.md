# 汐语 Xiyu

**一个键盘，中文、English、日本語 —— 一句话里混着打也行。**
**One Android keyboard for Chinese, English and Japanese — even in one sentence.**

汐语是 [Kotomo](https://github.com/YuanZhe-99/Kotomo)（作者 YuanZhe-99）的修改版，基于 Kotomo v0.1.8，
同样以 GPL-3.0 发布。它不是 Kotomo 原版，问题请在本仓库反馈。

Xiyu is a modified version of [Kotomo](https://github.com/YuanZhe-99/Kotomo) v0.1.8 by YuanZhe-99,
released under the same GPL-3.0. It is not the original app; please report issues here.

## 主题展示 · Themes

### 潮汐玻璃 · 浅色 · Tidal Glass · Light
![Tidal Glass Light](docs/screenshots/theme-tidal-light.png)

### 柔光 · 深色 · Soft Light · Dark
![Soft Light Dark](docs/screenshots/theme-soft-dark.png)

### 磨砂 · 深色 · Frosted · Dark
![Frosted Dark](docs/screenshots/theme-frosted-dark.png)

### 珍珠 · 深色 · Pearl · Dark
![Pearl Dark](docs/screenshots/theme-pearl-dark.png)

### 极光 · 浅色 · Aurora · Light
![Aurora Light](docs/screenshots/theme-aurora-light.png)

### 潮汐玻璃 · 深色 · Tidal Glass · Dark
![Tidal Glass Dark](docs/screenshots/theme-tidal-dark.png)

## 关于开发 · About Development

**本项目完全由 Grok、ChatGPT、Claude 和 Gemini 一起开发完成。**  
作者本人在此项目中**没有动过任何代码**，全程基于 AI（vibe coding）完成，未进行任何人工代码修改。  
如果对项目有任何不满或问题，请理性反馈，**请不要辱骂作者**。

**This project was completely developed by Grok, ChatGPT, Claude, and Gemini together.**  
The author **did not touch any code** in this project; it was entirely based on AI (vibe coding) with no manual code changes.  
If you have any dissatisfaction or issues, please provide feedback rationally. **Please do not insult the author.**

## 特点 · Features

- **三语混打，整句转换**：拼音、英文和日语罗马字在同一个键盘上直接打，不用切换。`chidai ni kai ni ikou`
  整句转成 池袋に買いに行こう；`ai` 同时给出 爱 / AI / 愛 / あい。
  Pinyin, English and romaji on one keyboard, converted as a whole sentence.
- **两种玻璃主题**：经典玻璃（极光、柔光、磨砂、珍珠四种背景可选）和潮汐玻璃（液态玻璃，按下也透，按键预览是从键上拉出的水滴）。
  Two glass themes that differ in structure, not just colour: Classic (four backdrops) and Tidal (liquid glass).
- **本机自学习**：候选重排和自学习由 Mitsu 在手机上完成，学到的内容可以查看、删除和清空。
  On-device ranking and learning (Mitsu); everything learned can be reviewed, deleted or cleared.
- **离线优先**：打字不需要网络，打的字不离开手机，没有统计和遥测。
  Typing works offline; nothing you type leaves the device.

完整的改动记录 · Full change log: [doc/zh-cn/version-history.md](doc/zh-cn/version-history.md) ·
[doc/en-us/version-history.md](doc/en-us/version-history.md)

## 安装 · Install

在 [Releases](../../releases) 下载 `xiyu-0.0.2-arm64-v8a.apk`（只支持 arm64 手机），安装后在系统设置里启用“汐语”。
Download the APK from Releases (arm64 only) and enable Xiyu in the system keyboard settings.

## 从源码构建 · Build from source

1. 克隆本仓库后，初始化子模块（版本锁定在 `build-lock.json`）：
   ```bash
   git submodule update --init --recursive
   ```
   如果你是从源码压缩包新建的仓库（没有子模块记录），先运行一次
   `bash scripts/setup-submodules.sh`，它会登记 11 个子模块并检出到锁定的提交。
2. 准备预编译数据并打包：照 [MOD-BUILD.md](MOD-BUILD.md)（Rime 预编译、词库、Mozc 数据，以及 Windows 上 PATH 里需要 git）。
3. `./gradlew assembleRelease`

Details for the toolchain: [doc/en-us/development.md](doc/en-us/development.md).

## 隐私 · Privacy

打字在本机完成，网络只用于你自己发起的下载（词库、语音模型、离线写作模型）和你主动开启的在线功能。
见 [PRIVACY_POLICY.md](PRIVACY_POLICY.md)。

## 许可证与致谢 · License and credits

- 汐语与 Kotomo 一样以 [GPL-3.0](LICENSE) 发布。
- Mitsu（`third_party/mitsu`，候选重排与自学习）以 GPL-3.0 发布，Copyright © Mitsu authors。
- Kotomo 由 YuanZhe-99 开发；汐语在其 v0.1.8 的基础上修改，改动见版本记录。
- 第三方代码、词库数据和字体的许可证见 [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md) 与
  [doc/en-us/third-party.md](doc/en-us/third-party.md)。
- 交互设计参考了 Gboard、玛嗒玛嗒、微软拼音、搜狗输入法、SwiftKey 和 Google 日本語入力；汐语与它们没有任何关联，
  也没有使用它们的代码、词库或图片。

Product names are trademarks of their owners; Android is a trademark of Google LLC.
