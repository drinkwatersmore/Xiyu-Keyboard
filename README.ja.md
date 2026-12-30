[简体中文](README.md) · [English](README.en.md) · **日本語** · [公式サイト](https://drinkwatersmore.github.io/Xiyu-Keyboard/ja/)

# Xiyu Keyboard（汐语输入法）｜中国語・英語・日本語を混ぜて打てる Android キーボード

「池袋」の日本語の読みが分からなくても、ピンインが分かれば `chidai ni kai ni ikou` で「池袋に買いに行こう」と入力できます。汐语は、中国語のピンイン、英語、日本語のローマ字を同じキーボードで続けて打てる Android 向けの多言語 IME です。通常の入力はオフラインで行えます。

[![APK を入手](docs/assets/download-ja.svg)](https://github.com/drinkwatersmore/Xiyu-Keyboard/releases/download/v0.0.2/xiyu-0.0.2-arm64-v8a.apk)

**[xiyu-0.0.2-arm64-v8a.apk](https://github.com/drinkwatersmore/Xiyu-Keyboard/releases/download/v0.0.2/xiyu-0.0.2-arm64-v8a.apk)** · [v0.0.2](https://github.com/drinkwatersmore/Xiyu-Keyboard/releases/tag/v0.0.2) · 117.6 MiB · Android 8.0+ · arm64-v8a · [GPL-3.0](LICENSE)

上の **APK** をインストールしてください。Source code (zip) はソースコードです。汐语は [YuanZhe-99 氏の Kotomo v0.1.8](https://github.com/YuanZhe-99/Kotomo) を改変した独立プロジェクトです。外部の辞書や部品にはそれぞれのライセンスが適用されます。

## Android で汐语を有効にする

1. Android 8.0（API 26）以上で **arm64-v8a** 対応の端末を用意します。`xiyu-0.0.2-arm64-v8a.apk` をインストールし、`xiyu` を開きます。
2. **キーボードの設定を開く** をタップし、端末の一覧から汐语を有効にします。`xiyu` と表示されることもあります。システムの注意事項を読んでから有効にしてください。
3. アプリに戻って **キーボードを選ぶ** をタップし、汐语を現在の入力方法にします。
4. メモアプリなどで **ミックス** を選び、`coffee` と入力します。英語とカタカナの候補を確認したら、文の入力も試してみましょう。

## ピンインとローマ字の混在入力

| 入力 | 候補の例 | 使い方 |
| --- | --- | --- |
| `ai` | 爱、AI、愛 | 同じつづりを複数の言語に変換 |
| `coffee` | coffee、コーヒー | 英単語とカタカナ語 |
| `sakura` | 桜、さくら、サクラ | 漢字・ひらがな・カタカナ |
| `wo xihuan ai` | 我喜欢爱、我喜欢AI | 中国語の文中に英語の略語を入れる |
| `chidai ni kai ni ikou` | 池袋に買いに行こう | 地名はピンイン、続きはローマ字 |

例は[変換コーパス](tests/conversion/corpus.tsv)と[ミックスモードの基準結果](tests/conversion/baseline-mixed.tsv)から抜粋しました。言語設定や文脈、端末での学習によって候補と順序は変わります。候補の長押しで詳細を表示し、スペースキーをなぞるとカーソルを動かせます。

## 2 種類のガラステーマ

クラシックガラスには 4 種類の背景があります。潮汐ガラスはキーを押すと水滴のように動きます。どちらもライトとダークに対応しています。

| 潮汐ガラス・ライト | ソフトライト・ダーク | フロスト・ダーク |
| --- | --- | --- |
| ![潮汐ガラス・ライト](docs/screenshots/theme-tidal-light.png) | ![ソフトライト・ダーク](docs/screenshots/theme-soft-dark.png) | ![フロスト・ダーク](docs/screenshots/theme-frosted-dark.png) |

| パール・ダーク | オーロラ・ライト | 潮汐ガラス・ダーク |
| --- | --- | --- |
| ![パール・ダーク](docs/screenshots/theme-pearl-dark.png) | ![オーロラ・ライト](docs/screenshots/theme-aurora-light.png) | ![潮汐ガラス・ダーク](docs/screenshots/theme-tidal-dark.png) |

## Kotomo との違い

多言語の混在入力は Kotomo から引き継いだ機能です。汐语 v0.0.2 ではキーボードのパネルと設定画面を作り直し、テーマを 2 種類に絞りました。端末上での候補の並べ替えには Mitsu 0.7.0 を使用します。パッケージ名は `com.yuanzhe.kotomo.xiyu` です。変更履歴 · [中文](doc/zh-cn/version-history.md) · [English](doc/en-us/version-history.md)。

## よくある質問

### 有効にしたのに前のキーボードが表示されるのはなぜですか？

有効化と選択は別の操作です。汐语に戻り「キーボードを選ぶ」で切り替えます。予測変換は通常のテキスト欄で試してください。

### 9 キーのピンイン入力や日本語の 12 キー入力に対応していますか？

v0.0.2 では両方の配列が廃止されました。英字キーボードでピンインやローマ字を入力してください。

### 入力に通信は必要ですか？ オンライン AI には何が送られますか？

通常の入力と候補の並べ替えは端末内で行えます。辞書やモデルのダウンロードには通信が必要です。オンラインの文章作成や翻訳を選ぶと、指定したサービスに対象の文章が送られます。送信先を確認してください。[プライバシーの説明](PRIVACY_POLICY.md)と[通信部分の実装](app/src/main/java/com/yuanzhe/kotomo/ai/RemoteChat.kt)を参照してください。

### 学習した単語は削除できますか？

設定で「学習」を検索し、覚えた読みを確認・削除できます。一括削除の前に確認画面をお読みください。パスワード欄、学習を許可しない入力欄、シークレットモードでは学習しません。

### 0.0.1 から更新するとアプリが 2 つになるのはなぜですか？

0.0.1 と mod18 のパッケージ名は `com.yuanzhe.kotomo.mod2` です。旧版からバックアップを書き出し、新版で復元します。データを確認してから旧版を残すかどうか決めてください。

## APK の確認とビルド

v0.0.2 の APK は 123,321,306 バイト、versionCode は 32 です。`sha256sum` または PowerShell の `Get-FileHash` で SHA-256 を照合できます。

```text
ab8a9ff8ec2e5cb583d409cc64d0766be10d55bcb552190c2828b0ef080c9b15
```

Git、Python 3、JDK 21 と [build-lock.json](build-lock.json) に記載のツールを用意します。次の手順で指定のサブモジュール 11 件を取得できます。スクリプトを含む GitHub のソース ZIP では、展開先のルートで最後の行だけを実行します。そこで Git を初期化し、サブモジュールを登録します。Windows では `py -3 scripts/setup-submodules.py` を使えます。

```bash
git clone https://github.com/drinkwatersmore/Xiyu-Keyboard.git
cd Xiyu-Keyboard
python3 scripts/setup-submodules.py
```

[ビルド手順](MOD-BUILD.md)と[開発ガイド](doc/en-us/development.md)に従い、Rime、Mozc、辞書データ、ネイティブライブラリを用意して `bash gradlew assembleRelease` を実行します。配布 APK は一部に 0.0.1 のビルド済み部品を使用しており、バイト単位での再現性は未確認です。

## ライセンス・開発・フィードバック

汐语と Kotomo は [GPL-3.0](LICENSE) です。Mitsu © Mitsu authors、[ライセンス](third_party/mitsu/LICENSE)。その他のコード、データ、フォントは [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md) · [Third-party components](doc/en-us/third-party.md) を参照してください。

操作設計では Gboard、玛嗒玛嗒、Microsoft Pinyin、搜狗输入法、SwiftKey、Google 日本語入力を参考にしました。これらの製品との提携はなく、コード、辞書、画像も使用していません。各製品名は各権利者に帰属します。Android は Google LLC の商標です。

**作者より**　汐语の変更部分は Grok、ChatGPT、Claude、Gemini が実装し、私はコードを手書きしていません。ご意見はお手柔らかに。問題があれば個人情報を除き、Android のバージョン、入力モード、再現手順を [汐语の Issues](https://github.com/drinkwatersmore/Xiyu-Keyboard/issues) にお寄せください。
