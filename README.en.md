[简体中文](README.md) · **English** · [日本語](README.ja.md) · [Website](https://drinkwatersmore.github.io/Xiyu-Keyboard/en/)

# Xiyu Keyboard (汐语输入法) · Chinese, English and Japanese on Android

Know the Pinyin for 池袋 but not its Japanese reading? Try `chidai ni kai ni ikou` for 池袋に買いに行こう. Xiyu is an Android input method (IME) that combines Pinyin, English and Japanese romaji on one keyboard. Everyday typing works offline.

[![Download APK](docs/assets/download-en.svg)](https://github.com/drinkwatersmore/Xiyu-Keyboard/releases/download/v0.0.2/xiyu-0.0.2-arm64-v8a.apk)

**[xiyu-0.0.2-arm64-v8a.apk](https://github.com/drinkwatersmore/Xiyu-Keyboard/releases/download/v0.0.2/xiyu-0.0.2-arm64-v8a.apk)** · [v0.0.2](https://github.com/drinkwatersmore/Xiyu-Keyboard/releases/tag/v0.0.2) · 117.6 MiB · Android 8.0+ · arm64-v8a · [GPL-3.0](LICENSE)

Install the **APK** above. Source code (zip) contains the project files. Xiyu is an independently maintained modification of [Kotomo v0.1.8 by YuanZhe-99](https://github.com/YuanZhe-99/Kotomo). Third-party data and components retain their own licenses.

## Enable Xiyu on Android

1. Check for Android 8.0 (API 26) or later and a system supporting **arm64-v8a**. Install `xiyu-0.0.2-arm64-v8a.apk` and open `xiyu`.
2. Tap **Open keyboard settings**. Enable 汐语 in the system list. It may appear as `xiyu`. Read the system prompt before trusting a keyboard.
3. Return to the app, tap **Choose keyboard** and select Xiyu as the current input method.
4. In a plain text field, choose **Mixed** and type `coffee`. Look for both English and katakana, then try a sentence.

## Try mixed-language input

| Type | Example candidates | What to look for |
| --- | --- | --- |
| `ai` | 爱, AI, 愛 | One spelling across languages |
| `coffee` | coffee, コーヒー | English and a katakana loanword |
| `sakura` | 桜, さくら, サクラ | Kanji and both kana scripts |
| `wo xihuan ai` | 我喜欢爱, 我喜欢AI | An acronym in a Chinese sentence |
| `chidai ni kai ni ikou` | 池袋に買いに行こう | A place name in Pinyin followed by romaji |

Examples are drawn from the [conversion corpus](tests/conversion/corpus.tsv) and [Mixed baseline](tests/conversion/baseline-mixed.tsv). Enabled languages, context and local learning can change the results and their order. Long-press a candidate for details or slide on the space bar to move the cursor.

## Glass themes

Classic Glass comes with Aurora, Soft Light, Frosted and Pearl backgrounds. Tidal Glass animates key presses like drops of water. Both support light and dark modes.

| Tidal Glass · Light | Soft Light · Dark | Frosted · Dark |
| --- | --- | --- |
| ![Tidal Glass · Light](docs/screenshots/theme-tidal-light.png) | ![Soft Light · Dark](docs/screenshots/theme-soft-dark.png) | ![Frosted · Dark](docs/screenshots/theme-frosted-dark.png) |

| Pearl · Dark | Aurora · Light | Tidal Glass · Dark |
| --- | --- | --- |
| ![Pearl · Dark](docs/screenshots/theme-pearl-dark.png) | ![Aurora · Light](docs/screenshots/theme-aurora-light.png) | ![Tidal Glass · Dark](docs/screenshots/theme-tidal-dark.png) |

## How Xiyu differs from Kotomo

Mixed-language input comes from Kotomo. Xiyu v0.0.2 reworks the keyboard panels and settings, retains two glass themes and uses Mitsu 0.7.0 for on-device candidate ranking. Its package ID is `com.yuanzhe.kotomo.xiyu`. Version history · [中文](doc/zh-cn/version-history.md) · [English](doc/en-us/version-history.md).

## FAQ

### Why is Android still showing my old keyboard?

Enabling the keyboard makes it available. Return to Xiyu and tap Choose keyboard to select it. Use a regular text field to try predictions.

### Does it support nine-key Pinyin or a Japanese twelve-key layout?

Both layouts were removed in v0.0.2. Use the alphabet keyboard for Pinyin and romaji.

### Is typing offline? What gets sent to online AI?

Ordinary typing and candidate ranking work on the device. Downloading dictionaries or models uses the network. If you choose online writing or translation, the configured service receives the text you submit. Check the provider before sending. See the [privacy notes](PRIVACY_POLICY.md) and [online client](app/src/main/java/com/yuanzhe/kotomo/ai/RemoteChat.kt).

### How do I remove learned words?

Search settings for learning. Review or remove a learned reading, or read the confirmation before clearing all learning data. Password fields, fields requesting no learning and incognito mode are excluded from learning.

### Why did upgrading from 0.0.1 leave two apps?

0.0.1 and mod18 use `com.yuanzhe.kotomo.mod2`. Export a backup in the old app and restore it in the new one. Check your data before deciding whether to remove the old app.

## Verify the APK and build from source

The v0.0.2 APK is 123,321,306 bytes, versionCode 32. Compare its SHA-256 with `sha256sum` or PowerShell’s `Get-FileHash`.

```text
ab8a9ff8ec2e5cb583d409cc64d0766be10d55bcb552190c2828b0ef080c9b15
```

Install Git, Python 3, JDK 21 and the tools in [build-lock.json](build-lock.json). The commands below fetch the 11 pinned dependencies. For a GitHub source ZIP that includes this script, run just the last line from the extracted root. It initializes Git there and registers the submodules. On Windows use `py -3 scripts/setup-submodules.py`.

```bash
git clone https://github.com/drinkwatersmore/Xiyu-Keyboard.git
cd Xiyu-Keyboard
python3 scripts/setup-submodules.py
```

Prepare Rime, Mozc, lexicons and native libraries as described in [the build notes](MOD-BUILD.md) and [development guide](doc/en-us/development.md), then run `bash gradlew assembleRelease`. The published build reuses some prebuilt components from 0.0.1. A byte-identical rebuild has not been verified.

## License, development and feedback

Xiyu and Kotomo use [GPL-3.0](LICENSE). Mitsu © Mitsu authors, [license](third_party/mitsu/LICENSE). For other code, data and fonts see [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md) · [Third-party components](doc/en-us/third-party.md).

Design references include Gboard, 玛嗒玛嗒, Microsoft Pinyin, Sogou Pinyin, SwiftKey and Google Japanese Input. Xiyu has no affiliation with these products and uses none of their code, dictionaries or images. Product names belong to their owners. Android is a trademark of Google LLC.

**Author’s note**　Grok, ChatGPT, Claude and Gemini wrote the Xiyu modifications. I did not write code by hand. Please be kind when sharing feedback in [Xiyu Issues](https://github.com/drinkwatersmore/Xiyu-Keyboard/issues). Include the Android version, mode and steps with private text removed.
