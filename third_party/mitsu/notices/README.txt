Mitsu data attribution and modifications

Unihan 15.1.0, © 2023 Unicode®, Inc. Data files downloaded by Debian's
unicode-data package, not an endorsement by Unicode. Modified extract of
kHanyuPinlu, kMandarin, kFrequency and kJapanese, filtered and converted to
normalized readings, with heuristic priors. See Unihan.txt for the notice.
https://www.unicode.org/Public/15.1.0/ucd/Unihan.zip

English spelling list from Debian hunspell-en-us (SCOWL and contributors).
This is a modified version. Affix flags, non-lowercase and some long or short
entries removed. No inflection expansion. See SCOWL.txt for the notices.

These derivatives are stored in data/base.tsv.gz and indexed in assets/lex.bin.
Keep this notice and the two data notices with redistributed copies.
The small phrase sets, training prompts and evaluation prompts were written
for this project. No personal typing logs were collected.

Additional terms for Mitsu 0.2 (see ICU-CJK.txt):
The data/cjk.tsv.gz subset and its keys in assets/lex.bin were generated from
the Chinese/Japanese word break dictionary of ICU 76.1 on Debian (cjdict).
Data have been modified: filtered for script, length and cost, mapped to readings
with Unihan 15.1 and local overrides, then reweighted for candidate generation.
The lexicon is not an official ICU or Unicode product.
ICU source: https://github.com/unicode-org/icu/tree/release-76-1/icu4c/source/data/brkitr/dictionaries
Unicode and third-party notices (including Google, Libtabe and IPADIC) are
reproduced in ICU-CJK.txt from the ICU section of the Node.js notices.

Mitsu 0.6.0 optional-data formats and included dictionaries

assets/ja.mlex derives from the ten dictionary00.txt to dictionary09.txt tables of
https://github.com/google/mozc/tree/83e3c2bc7dd937cdfaeefc12dffce68a1e4a58bb/src/data/dictionary_oss
Filtered, normalized readings, merged identical reading/surface pairs, assigned
Mitsu scores and compiled to MLX2. The same tables provide reverse-readings
for the J rows in assets/readings.tsv. See Mozc-LICENSE.txt and Mozc-README.txt
for upstream copyright and license notices, including the IPAdic and Okinawa
credits. This distribution uses Mitsu's own decoder.

assets/zh.mlex derives from jieba 0.42.1 jieba/dict.txt, Sun Junyi,
https://github.com/fxsjy/jieba (see Jieba.txt). Filtered multi-character
Chinese forms with readings compiled from pypinyin 0.55.0,
https://github.com/mozillazg/python-pinyin (Pypinyin.txt).
The Z rows in assets/readings.tsv are normalized character readings.
Reading resources include data from https://github.com/mozillazg/pinyin-data
and https://github.com/mozillazg/phrase-pinyin-data. See Pinyin-Data.txt and
Phrase-Pinyin-Data.txt. MLX2 and reading tables contain derived representations.
The separate Rime extension and mutable public traffic results are not embedded
in these assets. Source locations and reproducible commands in DICTIONARIES.md.
