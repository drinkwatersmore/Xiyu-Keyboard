# Version history

## Xiyu 0.0.3 (unreleased)

- Fixed a call to an Android 9 font API on the settings sliders on Android 8.0 and 8.1. Keyboard and candidate previews now borrow colors only while creating views, keeping the active input method’s palette intact.
- Pass the vibration constants directly when querying durations for held deletion. Letter, word and line order, timing and fallback values remain unchanged.
- Restored the 11 pinned gitlinks and executable scripts. Git clones and GitHub source archives can prepare the same dependencies. Engine revisions are unchanged.
- Included MDBG’s unmodified 2026-12-29T05:38:59Z CC-CEDICT archive. Both the emoji and cross-language lexicon generators verify its hash.
- Fixed the read-only directory test on Linux. CI packages only arm64-v8a and checks the release signer. An opt-in preview installs alongside the stable keyboard.

## 汐语 (Xiyu) 0.0.2 (2026-12-28)

- The 9-key layout and the 12-key kana layout are gone: the pages, the tool, the settings, the Mixed 9-key decoder (`core/mixed/t9*`), librime's 9-key schemas and `t9.klx`. The old settings for them are ignored and the letter keys come back; learned readings are kept. Contract version 13.
- Every setting is written anew ([settings-format.md](settings-format.md)): each option is data (`OptionPages.kt`), only those that do something are left, and there are new ones for gestures, the keys' look, vibration and sound, learning and voice typing; old values that still have a counterpart are read as before.
- The settings app is liquid glass: a floating bar with four tabs and a lens that follows the finger, a search over every option, a live preview of the keyboard, "back to defaults" on each page.
- Two themes are left, Classic Glass and Tidal Glass, each light, dark or following the system. Light or dark is chosen on the Keyboard tab and now holds for the settings app and the writing-help screen too, not only for the keyboard. A theme of the past is read as one of the two ([settings-format.md](settings-format.md)); nothing has to be chosen again.
- The two glasses now differ in structure, not only in color, on the toolbar, in every panel and in the settings app: Classic Glass is a flat plate split by hairlines, Tidal Glass drops of water that join. Every tool has its own look while open and its own short animation when chosen.
- Tidal Glass: a pressed letter flattens and pulls out a drop, stretches on release and returns slowly; the space bar dents only under the finger. Classic Glass keeps its press. Pressed keys, previews, choices and popups are clear glass in both.
- Tidal Glass keys have no white outline: their edge is light bent through water, and the shine sits inside the face. Shift, delete, ?123 and Return are clear sea-colored glass with a thin water ring inside instead of a solid deep teal, and a pressed key grows clearer the deeper it goes.
- A candidate cut off by the end of the row fades out before the arrow instead of ending sharply (both glasses).
- The drops of Tidal Glass elsewhere (key previews, choices, panels, the toolbar, a tool's moment when chosen and the settings app) are edged with water-colored light instead of a white line too.
- Classic Glass has a choice of background on the Themes page, each shown as a small keyboard: Aurora (the two moving lights as before, the default), Soft light (three large, slow lights and shadows in one cool blue-gray), Frosted (still, with fine grain and a cool diagonal light) and Pearl (bands of warm and cool sheen over warm white, or warm graphite when dark). They differ in structure, so each is told apart at a glance in light and dark. It is stored in the theme file as `classic_backdrop` (format version 4, [settings-format.md](settings-format.md)); a theme without it keeps Aurora. The keyboard changes at once.
- The keyboard runs under the navigation bar to the bottom of the screen: Classic Glass's lights and Tidal Glass's water fill the strip that used to be light gray, and the bar's handle follows the keyboard's light or dark. Every panel in place of the keys (More, symbols, emoji, editing, the floating keyboard) does the same, with its buttons above the bar.
- The settings pages keep the rows that scroll up behind the small title out of the way, so the title always reads.
- The emoji style sample on the Themes page stays on one line: at large font sizes fewer emoji are shown, and smaller.
- The diagnostics page no longer counts a press whose key was drawn more than a second later (the view was hidden in between) as press-to-draw time.
- Clearing the learning data says so when a file could not be deleted, and offers to try again; it no longer reports success regardless.
- Half-folded and in short windows, the keys' height budget counts the space at the bottom once, from what the keyboard actually takes there, and is counted again when that changes.
- A panel opened while a physical keyboard hides the keys at once gets the keys' height instead of none.
- The still Frosted background no longer asks for new frames; key presses and the other backgrounds move as before.
- The More panel's first screen shows whole rows of tools, stretched to fit, instead of the top of a third row; when more follows, the end of the list fades a little. No button gets smaller.
- Commit up to here in the segment panel names the segment it commits through.
- An online model address that is not an address (no host, spaces) is reported as such in the settings instead of stopping them.
- With English or pinyin alone turned on in Mixed mode, letters that read as romaji no longer bring kana before the word as typed (`nihongo` stays first); kana come only while Japanese is on.
- Clearing the learning data reports success only when every store confirmed it: the keyboard memory, the learned readings, the next words, the context profile, the personal samples and the engines' files. A file that cannot be deleted or written, or a folder that cannot be read, is a failure; trying again writes every store again.
- Deleting one learned reading, or Forget in a candidate's details, reports whether the reading, the context profile and the samples all went. If one did not, the row stays on the Learned readings page, marked, with Try again; the keyboard says so in a notice.
- When the app being typed in refuses a Mixed commit, nothing is learned and the letters stay composed; a commit that went in only partly is followed as the field shows it. A backspace that brings a commit back now also takes back the next-word pair that commit added (once) and the word before it.
- When the online model fails, the settings say why in the interface language (stopped, the address is not HTTPS, the service can't be reached) instead of an internal name; a message from the service itself is still shown as it came.
- The moving background of Tidal Glass is light on shallow water in one sea color instead of a blue and purple aurora, and moves on every frame instead of four to ten times a second. Eight seconds after the last touch it slows down, after twelve it is still.
- Flicking a letter key up, and sliding back, can be felt: the phone ticks along with the finger while the other letter comes out (`feel.flick`, on by default; not for a long press).
- The settings app scrolls and opens its pages more smoothly: cell pictures are painted off the main thread, a page lays out its first cards at once and one more per frame, and a baseline profile is part of the app.
- The tab bar of Tidal Glass is nearly clear and has no white outline. Its drop clings to the tab it leaves, stretches and springs over; the tabs on the way hold it for a moment, and it leaves small droplets lying on the path. The outline of the bar is an elastic membrane around it: the drop pushes it out wherever it goes, and behind the drop it springs back and quivers.
- The keyboard's toolbar moves the same way in Tidal Glass: the colored drop of the open tool travels to the next tool inside the same membrane, and the finger's drop pushes that membrane too. Sliding a finger along the toolbar now moves the icons: each is drawn into the drop, grows, takes its own color and springs back, with a light tick. When the finger rests or lifts, the drop melts into the membrane, which swells once and settles; it no longer shrinks.
- Tidal Glass in light mode has a deeper sea, light lines that can be seen, tinted function keys and clearer shadows, on the keyboard and in the settings app.
- Holding the emoji key chooses the candidates' languages by default (`gestures.emoji_hold` = `language`). Handwriting candidates moved to the candidate bar. Favorites, combinations and kaomoji are behind the clock tab of the emoji panel.
- Fixed: the clipboard's long-press menu covered the card it belongs to when the panel is low; the animation of a chosen tool did not start from its icon; searching the settings pushed the search bar far above the keyboard; a slider in the settings lost its new value when the finger rested before letting go. The keyboard height is set in one place now, Size and position.
- Optional personal model training while charging and idle, with encrypted examples, validation and rollback.
- Mitsu is released under GPL-3.0 by the Mitsu authors: its license text ships in `third_party/mitsu/LICENSE`, and About, the notices and the third-party list name it.
- Mitsu 0.7.0 omits the pair table, matches undo by commit ID and preserves the old encrypted file until a word is forgotten or learning is cleared. After either action, downgrading starts with an empty ranking profile. Mitsu ranks actual candidates, learns explicit choices locally and seals its 224-spelling profile. Optional hot lists add full-spelling candidates offline.
- AI ranking and continuation are gone: the switch, its strength, the Smart ranking page, the 1.1 GB model (a copy already downloaded is deleted at the first start) and ranking by the online model. Candidates are ordered as before by the engines, personal learning, the text around the cursor and, if enabled, the personal model; the next words offered are the person's own. Fixing voice typing online no longer sends frequent words. The keys `mixed.llm_*` and `ai.remote.ranking` are no longer read.
- Verified: unit tests (489, 0 failed, 8 skipped for missing host libraries), and on a Samsung SM-S937U (Android 15, release build) the Tidal tab bar, toolbar, settings search and light mode, and the Smart tab without AI ranking; the measurements are in [platform-notes.md](platform-notes.md). Not verified: how the vibrations feel, the personal model trained and used by the installed keyboard, Classic Glass on a phone, and the conversion corpus (NOT_RUN); the device tests were compiled, not run.

## 汐语 (Xiyu) 0.0.1 (2026-12-26)

- The app is renamed 汐语 and gets a new icon (a tide rising in a speech bubble) with a monochrome themed version; the About page says it is a modified Kotomo. It keeps the id and key of mod18 (`com.yuanzhe.kotomo.mod2`, `versionCode` 31), so it updates mod18 in place. The version name starts again at 0.0.1.
- Holds everything in mod18.
- Personal learning reworked ([personal-learning.md](personal-learning.md)): uses add up however far apart they are (before, a gap of a minute already set the count back to one), a recent and a lasting memory, choices weighed by how they were made, uses weighed against the engines' own likelihood instead of fixed bonuses; two deliberate choices put a candidate first, also in long sentences. Contract version 12.
- Kana and letters kept as typed are learned; deleting a wrong choice and choosing another takes back what it taught.
- Incognito for one app, and fields whose hint names a secret, no longer learn in Mixed mode; clearing learning data also deletes the next words and the backup kept to undo a restore; next words follow the encryption switch.
- Next words are learned only for words that stand together, and are read and written off the main thread. The first answer to a long input shows at once instead of waiting up to 160 ms, and the full list keeps the order already shown.
- Verified on the development host only (unit tests, C++ tests, conversion corpus with and without learned readings); not run on a phone.

## 0.1.8-mod18 (2026-12-26)

- Kotomo Mod, a private build beside the official app (`com.yuanzhe.kotomo.mod2`, `versionCode` 30), signed with a new key: the key of mod1 to mod17 is lost, so it installs as a new app and takes its data over through a backup.
- Pinyin: every reading of the whole input competes by word frequency (`MergeChineseRuns`), so 西安 comes third for `xian` and 图案, 方案, 档案 and 延安 first; unnatural Chinese pays (`Strain`); the bundled dictionary is weighted with rime-frost's modern counts; everyday English (`app`, `WiFi`, `PPT`) is proposed inside Chinese.
- The language being written is estimated from use, recent commits and the text before the cursor (`LanguageUse`); the fixed weights are gone and the main language is only the starting point.
- Glass keycaps with press and rebound (`GlassKeys`, `KeyMotion`).
- The preedit line lies in the candidate bar and only while typing; the space under the keys is only what the system's bar really covers; an app that left its text behind the keyboard gets the keyboard's height reported again (`WindowFit`).
- Voice typing's model loads when the keyboard opens; Backspace right after a commit only deletes (`keys.backspace_restores_commit` is off by default); Chinese and Japanese punctuation is full-width on every page, half-width on a flick up.
- Verified on the development host only (unit tests, C++ tests, conversion corpus); not run on a phone.

## 0.1.8 (2026-11-23)

- Eliminated typing-time keyboard height jumping and redesigned the quick-paste strip (`QuickPaste`, `QuickPasteStrip`, `KotomoService`, `CandidateBar`, `EmojiPanel`):
  - Removed the auto-shown top `SegmentStrip` (`SegmentStrip.kt`) during typing and consolidated sentence segmentation into `SegmentPanel`, keeping the keyboard bar fixed during composition while updating `CandidateBar`'s right arrow between expand (`v`) and collapse (`^`) when `CandidatesPanel` or `SegmentPanel` is open.
  - Replaced the two-row `~110dp` `QuickPasteStrip` with a single-row `bar_height` (`52dp`) strip sharing `barContainer` with `CandidateBar` and `InlineAutofill` (zero keyboard height change, hiding top-ordered inline autofill surfaces while shown), retaining a leading `More` button (`toggleQuickPanel`, exposing the full toolbar above `QuickPanel`), theme-aware `40dp` pill chips (`CodeChip`, `TextChip`, `ImageChip`) using `kbColor(...)`, and a trailing `Close` button.
  - Added smart per-field typing suppression (`QuickPaste.suppressIn` / `current(nowUtcMs, fieldKey)`): once typing or text insertion begins in a field (`onKey`, emoji, handwriting, or voice commits), the active clip stays quiet in that field so word commits never bounce it back, while newly copied clips still offer in non-empty fields and unsuppressed clips remain available in other fields within the 60 s window; gating on `settings.clipboard.quickPaste` also immediately clears/hides active offers when quick paste is turned off.
- Upstreams: same as 0.1.7 (librime 1.17.0, Mozc 3.35.6354, OpenCC 1.4.2, HeliBoard 4.2 checked on 2026-11-23, unchanged; newer HeliBoard tags remain beta pre-releases).
- Tagged on 2026-11-23 (`versionCode` 9). Verified on the development host: `java tool/CheckDocs.java`, `./gradlew check assembleDebug assembleRelease assembleDebugAndroidTest` (`QuickPasteTest` `8/8`, unit tests `312/320` passed, `8` host-skipped), `./gradlew assembleDebug assembleRelease` after the version bump, and on the emulator (`Medium_Phone_API_37.0`, Android 17, x86_64, debug): `MixedTypingTest` `35/35`, `FieldTypingTest` `35/35`, `ClipboardAppTest` `5/5` (including `quickPasteKeepsConstantHeightMoreButtonAndSuppressesOnTyping`), `CandidateBarTest` `3/3`, and `InlineAutofillTest` `4/4`, plus light, dark (`zh-CN`), and `1.5x` font-scale screenshots showing `0px` bar/keyboard height shift. Not verified on a physical device in this release cycle.

## 0.1.7 (2026-11-22)

- Full symbol-page audit and fix across Mixed, Chinese, Japanese, English, and PC modes (`Layout.symbols`, `Layout.symbolMore`): added `/` and `*` alongside `_` on Page 0 across Mixed, Chinese, and Japanese modes (previously `/` and `*` were missing or unreachable in Mixed/Chinese, and `/` was only a long-press variant in Japanese); removed duplicate `^`, `=`, and `\` keys on Page 1; added direct `[`, `]`, `` ` ``, `%` keys and Japanese `"` / `'` keys on Page 1 so every mode exposes all 32 printable ASCII symbols across both pages with zero duplicate keys; kept all bracket/quote pairs (`（）`, `「」`, `『』`, `【】`, `《》`, `〈〉`, `“”`, `‘’`, `[]`, `{}`, `<>`) unbroken across split-layout halves; fixed `Mode.PC` Page 1 top row to match `Mode.ENGLISH`; and added symmetric `symbolMore` long-press variants (`\` → `/`, `*` → `×`, `|` → `｜`, `:`, `;`, `[`, `]`, `~`, `` ` ``, `°`, and `-` → `ー`).
- Upstreams: same as 0.1.6 (librime 1.17.0, Mozc 3.35.6354, OpenCC 1.4.2, HeliBoard 4.2 checked on 2026-11-22, unchanged).
- Tagged on 2026-11-22 (`versionCode` 8). Verified on the development host: `java tool/CheckDocs.java`, `./gradlew check assembleDebug assembleRelease assembleDebugAndroidTest` (`LayoutTest` `24/24`, `PcTest` `11/11`, unit tests `310/318` passed, `8` host-skipped), `./gradlew assembleDebug assembleRelease` after the version bump, and on the emulator (`Medium_Phone_API_37.0`, Android 17, x86_64, debug): `FieldTypingTest` `35/35` (including `symbolPagesTypeSlashAsteriskAndBracketsAcrossModes`), plus light/dark Mixed, `1.5x` font-scale Mixed, and light Japanese symbol-page screenshots. Not verified on a physical device in this release cycle.

## 0.1.6 (2026-11-22)

- Gboard-style Shift double-tap Caps Lock: extracted `ShiftState` in `KeyboardView.kt` (`DOUBLE_TAP_MS = 400L`) and wired it in `KotomoService.kt` so a single tap toggles `Shift.OFF` ↔ `Shift.ONCE`, two Shift taps within 400 ms with no intervening key enter `Shift.LOCKED` (including starting from English auto-capitalization `Shift.ONCE`, where the first tap turns Shift off and the quick second tap locks), and tapping `Shift.LOCKED` turns Shift off without arming a re-lock; added `ic_key_caps_lock.xml` (filled arrow with underline) for `Shift.LOCKED`, invalidated `KeyboardView`'s accessibility tree on `shift` changes so TalkBack/UiAutomator switch between `Shift` and `Caps lock`, and kept the Caps Lock key visible instead of replacing it with `分词` (`separatorOnShift`) while composing capitals in Mixed mode.
- Upstreams: same as 0.1.5 (librime 1.17.0, Mozc 3.35.6354, OpenCC 1.4.2, HeliBoard 4.2 checked on 2026-11-22, unchanged).
- Tagged on 2026-11-22 (`versionCode` 7). Verified on the development host: `java tool/CheckDocs.java`, `./gradlew check assembleDebug assembleRelease assembleDebugAndroidTest` (`ShiftStateTest` `8/8`, unit tests `306/314` passed, `8` host-skipped), `./gradlew assembleDebug assembleRelease` after the version bump, and on the emulator (`Medium_Phone_API_37.0`, Android 17, x86_64, debug): `FieldTypingTest` `34/34` (including `shiftDoubleTapEntersCapsLock`, B1, and A10) plus light and dark Caps Lock screenshots. Not verified on a physical device in this release cycle.

## 0.1.5 (2026-11-21)

- Japanese and Mixed-mode conjugation, keigo registers, and whole-sentence forms (Stage 2): `core/mozc` shares `FindStemToken` between `LookupPosIds` and `Describe` so multi-morpheme conjugated predicates (such as `行きます`) retain verb POS in `PinnedConvert`; `Inflection` covers four politeness registers (`Plain`, `Polite`, `Honorific`, `Humble`), generic `五段動詞` row inference, normalization of Mozc pre-inflected `未然ウ接続` entries (`行こう`, `飲もう`, `食べよう`, `来よう`, `しよう`), na-adjectives, lexical keigo items, whole-sentence predicate extraction (`extractTarget`) preserving prefixes and particles, and hiragana/katakana/half-width katakana script variants.
- Forms panel and three entry points: `FormsPanel` offers four register tabs with horizontal swipe switching, a live whole-sentence highlight preview, and a responsive three-column / two-column (`fontScale >= 1.4f`) card grid across `en-US`, `zh-CN`, `zh-TW` and `ja-JP`; `SegmentStrip` pins a trailing `Forms` pill on the right edge while preserving `scrollX = 0`, `SegmentPanel` adds a `Forms` action that locks the focused segment (`lockText` / `Candidates.pick`) and continues converting remaining unlocked segments, and `CandidateDetailsBar` opens `Forms` across Japanese and Mixed modes (with Stage-2 `mixed.refine()` convergence for `>= 16`-letter inputs).
- Upstreams: same as 0.1.4 (checked on 2026-11-21, unchanged); Android Mozc libraries (`arm64-v8a`, `x86_64`) rebuilt for the `LookupPosIds` / `Describe` stem lookup change and recorded in `build-lock.json`.
- Tagged on 2026-11-21 (`versionCode` 6). Verified on the development host: `java tool/CheckDocs.java`, `//kotomo:kotomo_mozc_test` (`19/19`), `ctest build/host/mixed` (`11/11`), `ctest build/host/rime` (`2/2`), conversion corpus (`312/313`, 0 regressed, Mixed lines `138/138` through the coordinator), `./gradlew check assembleDebug assembleRelease assembleDebugAndroidTest` (`InflectionTest` `10/10`, unit tests `298/306` passed, `8` host-skipped), `./gradlew assembleDebug assembleRelease` after the version bump, and on the emulator (`Medium_Phone_API_37.0`, Android 17, x86_64, debug): `FieldTypingTest` `33/33`, `MixedTypingTest` `35/35`, plus light/dark, four-language and `1.0x`/`1.5x` font-scale screenshots. Not verified on a physical device in this release cycle.

## 0.1.4 (2026-11-20)

- Fixed keyboard vertical jumping while typing: `updateSegmentStrip` now keeps the previous snapshot's chips visible while the engine thread processes a new keystroke (matching the candidate bar) instead of clearing `SegmentStrip` to `GONE` on key down and restoring it to `VISIBLE` when the snapshot arrives, and `SegmentStrip.show` skips redundant layout updates when the shown items have not changed.
- Upstreams: same as 0.1.3 (checked on 2026-11-20, unchanged).
- Tagged on 2026-11-20 (`versionCode` 5). Verified on the development host: `java tool/CheckDocs.java` and `./gradlew assembleDebug assembleRelease`.

## 0.1.3 (2026-11-20)

- Live segment strip and grouped segment panel: Mixed and Japanese modes display a live segment strip (`SegmentStrip`) above the candidate bar; tapping a segment opens the segment panel with source-marked chips, two-column language/reading-grouped candidate cards, and a three-column kana & original row (`CandidateDetailsBar` and strip buttons fit at 1.5x font scale).
- Chinese/Japanese kanji script switching (Mixed engine contract version 10, command `14` lock text, candidate flag bit `5` `sharedZhJa`): shared Chinese/Japanese kanji carry a `中日` mark; the two-row `CandidateDetailsBar` switches candidates between Chinese and Japanese kanji forms via bundled OpenCC tables alongside Forget and Forms without overlapping.
- Symbol-page punctuation and autofill popup fix: Mixed, Chinese and Japanese letter pages keep full-width comma and period while both symbol pages' bottom row types half-width `,` and `.` (with full-width first on long press); top-row long-press popups and key previews are no longer covered by pinned inline autofill chips, and `KeyboardView` pointer tracking follows `pointerId`.
- Upstreams: Android Gradle Plugin bumped from 9.5.1 to 9.5.2 (PR #1); other upstreams same as the 0.1.2 baseline (`0.1.1` check on 2026-11-19).
- Tagged on 2026-11-20 (`versionCode` 4). Verified on `1a22596` (before merging PR #1) on the development host: `ctest core/mixed` (11/11), conversion corpus (`312/313`, 0 regressed, Mixed lines `138/138` through the coordinator), `./gradlew check assembleDebug assembleRelease assembleDebugAndroidTest`, and on the emulator (Android 17, API 37, debug): `InlineAutofillTest`, `FieldTypingTest`, `MixedTypingTest` and `CandidateBarTest` (73/73). Not re-run after merging PR #1 (AGP 9.5.2) per user instruction; not verified on a physical device in this release cycle.

## 0.1.2 (2026-11-19)

- Ordinary text fields no longer switch to code mode: multi-line, no-suggestion and code-hinted fields keep the current input mode and full-width symbols; English with half-width symbols applies only where the person turned on code mode for the app, and URL fields follow the current mode while `modes.url_english` is off.
- Long-press: the popup opens anchored over the pressed key, so the corner hint (`o` → `9`, `i` → `8`) is selected without sliding even on edge keys; on the letter page's bottom row and both symbol pages, long-pressing a full-width symbol selects its half-width form first.
- Modern Chinese vocabulary: rime-ice 2026.06.30 (`8105`, `base`, `ext`) is merged into the bundled pinyin dictionary at build time; the user dictionary and dictionary packs also apply in Mixed mode; the downloadable `zh-ice-base` and `zh-ice-ext` packs are compiled in the background.
- Clipboard images: copied PNG, JPEG, WebP and GIF images are recorded under the same rules as text (never in sensitive fields, incognito mode or excluded apps), stored encrypted on the device, shown as thumbnails in the clipboard panel, the clipboard settings page and the quick-paste strip, and pasted into fields that accept images.
- Mixed-mode refinement stops reading prefix candidates from librime and stale refinements are cancelled (`zhongguo` 2,475 ms → 65 ms on the host); the keyboard stays bottom-anchored when the quick-paste strip collapses.
- Upstreams: same as the 2026-11-19 check of 0.1.1, unchanged; rime-ice 2026.06.30 newly bundled.
- Released on 2026-11-19 (`versionCode` 3). Verified on the development host: `java tool/CheckDocs.java`, `java lexicon/CheckSamples.java` (40/40), host engine tests (English, rime `2/2`, Mixed `11/11`), the whole conversion corpus (`312/313`, 0 regressed, Mixed lines `138/138` through the coordinator), `./gradlew check assembleDebug assembleRelease assembleDebugAndroidTest`, and on the emulator (Android 17, x86_64, debug): `FieldTypingTest` 31/31, `MixedTypingTest` 31/31, `ClipboardAppTest` 4/4, `DictionaryKeyboardTest` 3/3, `FuzzySettingsTest` 4/4, plus light/dark, four-language and font-scale 1.5 screenshots. Not verified on a physical device in this release cycle.

## 0.1.1 (2026-11-19)

- Mixed mode and English → Japanese matching: JMdict glosses with parenthesized qualifiers whose remaining word is a single token now index into `cross.klx` (`power` → `パワー`), dependent POS senses (`suf`, `pref`, `ctr`, `aux*`, `prt`, `conj`, `int`) are down-weighted below nouns and loanwords (`system` → `システム`), English inflections (`-s`, `-es`, `-ed`, `-ing`) query their stems, unknown echoed kana and trailing Latin characters carry penalties so loanwords outrank kana echoes, and typed uppercase is preserved on English proposals in Mixed mode (S5 samples 40/40, counter-examples 0/8).
- Mixed-mode Pinyin prefix matching and partial commit (engine contract version 9): multi-syllable pinyin inputs offer syllable-aligned phrase prefixes (2–3 syllables) and first-syllable single-character candidates below the top whole-input sentences without cutting inside a syllable; picking a prefix candidate commits the prefix and keeps the remaining composition active (keeping expanded panels open and refreshing for the remainder).
- Expanded candidate panels: long-pressing a candidate in `CandidatesPanel` or `SegmentPanel` displays its reading, dictionary source, and Mozc part of speech / base form / inflections in the candidate bar above the panel.
- Mixed-mode candidate language badges: candidates in `CandidateBar`, `CandidatesPanel`, and `SegmentPanel` display a small `中` / `EN` / `日` badge controlled by the `mixed.language_tags` setting (default `true`, configurable under Settings → Mixed mode).
- Upstreams checked on 2026-11-19, unchanged: librime 1.17.0, Mozc 3.35.6354, OpenCC 1.4.2, HeliBoard 4.2, Gradle 9.9.1, Android Gradle Plugin 9.5.1, Kotlin 2.4.21, Compose BOM 2026.09.00, ML Kit GenAI 1.0.0-beta1, ML Kit translate 17.0.3, NDK r30, platform 37.2, build tools 37.0.0, CC-CEDICT 2026-11-14T02:25:17Z, jmdict-simplified 3.6.2+20261109214828, Unicode 18.0 and cldr-json 49.0.0.
- Released on 2026-11-19 (`versionCode` 2). Verified on the development host: `java tool/CheckDocs.java`, `java lexicon/CheckSamples.java` (40/40), host C++ Mixed tests (`11/11`), the whole conversion corpus (`301/302`, 0 regressed, Mixed lines `133/133` through the coordinator), `./gradlew check assembleDebug assembleRelease`, and on the emulator (Android 17, x86_64, 16 KB pages, debug): `CandidateBarTest` 3/3, `MixedTypingTest` 31/31, `FieldTypingTest` 29/29, plus light/dark, four-language and font-scale 2.0 screenshots. Not verified on a physical device in this release cycle.

## 0.1.0 (2026-11-14)

- Repository scaffold: working conventions (`AGENTS.md`), the plan (`PLAN.md`, from the user's
  draft 2.0), mirrored documentation and the documentation check (`tool/CheckDocs.java`).
- Upstreams read on 2026-11-04, nothing built yet: librime 1.17.0, Mozc 3.35.6354, OpenCC 1.4.2;
  Android API 37, Android Gradle Plugin 9.5.0, Kotlin 2.4.21, NDK r30.
- Emoji data (P1), checked 2026-11-04: Unicode Emoji 18.0 and CLDR 49.0.0 annotations, the latest
  releases; pinyin and kana readings from the Unihan, CC-CEDICT and Mozc pins above.
- Upstreams checked 2026-11-10 when development resumed on an x86_64 Linux host: Gradle 9.8.2 →
  9.9.1 and Android Gradle Plugin 9.5.0 → 9.5.1; CC-CEDICT moved to the 2026-11-10T08:36:22Z file
  and jmdict-simplified to 3.6.2+20261109214828 (JMdict 2026-11-09). Checked, unchanged: librime
  1.17.0, Mozc 3.35.6354, OpenCC 1.4.2, HeliBoard 4.2, Kotlin 2.4.21, Compose BOM 2026.09.00, the
  AndroidX libraries, ML Kit GenAI 1.0.0-beta1, NDK r30, Unicode 18.0, CLDR 49.0.0, the rime data
  repositories and Bazelisk 1.30.0.
- Dictionary-pack sources pinned 2026-11-11 at their latest releases (`build-lock.json`; nothing
  generated or shipped yet): rime-ice 2026.06.30, rime-frost 1.0.4, fcitx5-pinyin-zhwiki 0.3.1
  (dump 20261018), THUOCL `a30ce79d`, SudachiDict 20261015, mecab-ipadic-neologd seed 20200910,
  mozcdic-ut 2026-11-03, SCOWLv2 rel-2026.02.25.
- Upstreams checked 2026-11-11: CC-CEDICT moved to the 2026-11-11T02:50:39Z file (S5 samples 34/34,
  counter-examples 0/8). Checked, unchanged: librime 1.17.0, Mozc 3.35.6354, OpenCC 1.4.2, HeliBoard
  4.2, Gradle 9.9.1, Android Gradle Plugin 9.5.1, Kotlin 2.4.21, Compose BOM 2026.09.00, the AndroidX
  libraries, ML Kit GenAI 1.0.0-beta1, NDK r30, platform 37.2, build tools 37.0.0, jmdict-simplified
  3.6.2+20261109214828, Unicode 18.0, CLDR 49.0.0, the rime data repositories and Bazelisk 1.30.0.
- Dictionary sources checked again 2026-11-11 for Q6, unchanged: rime-ice 2026.06.30, rime-frost
  1.0.4, fcitx5-pinyin-zhwiki 0.3.1, THUOCL `a30ce79d`, SudachiDict 20261015, mozcdic-ut 2026-11-03,
  SCOWLv2 rel-2026.02.25. From now on the app downloads the offered ones (THUOCL, rime-ice
  `en_dicts.zip` and `8105`, the zhwiki web slang) from their sources at their current version;
  the pins only fix what the host tests convert.
- Upstreams checked again on 2026-11-11 for the coordinator's device integration (Q7), unchanged:
  librime 1.17.0, Mozc 3.35.6354, OpenCC 1.4.2 and HeliBoard 4.2 by their tags (HeliBoard's only
  newer tag is the pre-release 4.3-beta1); the toolchain and data sources as in the line above.
  Kotomo's Mozc glue gained the coordinator's function table, so both Android libraries were
  rebuilt and their hashes recorded in `build-lock.json`; `mozc.data` is unchanged.
- Source audit (S8) on 2026-11-12, `third-party.md`: latest releases read from the feeds: SudachiDict v20261015, Noto Emoji v2026-09-24-unicode18_0, Twemoji v17.0.3, OpenMoji 17.0.0, jmdict-simplified 3.6.2+20261109214828, cldr-json 49.0.0 (all unchanged or newly recorded); THUOCL unchanged.
- Upstreams checked on 2026-11-13 for translation (Q9): ML Kit `translate` 17.0.3 added at its latest release; ML Kit GenAI proofreading and rewriting 1.0.0-beta1, librime 1.17.0, Mozc 3.35.6354, OpenCC 1.4.2, HeliBoard 4.2 (newer only 4.3-beta1), AGP 9.5.1 and Kotlin 2.4.21 (2.5.0 is a release candidate) unchanged.
- Upstreams checked on 2026-11-14: CC-CEDICT moved to the 2026-11-14T02:25:17Z file, because MDBG replaced the current file and the earlier pin can no longer be downloaded (S5 samples 34/34, counter-examples 0/8; three rows of the pinyin → Japanese table changed, `emoji.tsv` is unchanged; the conversion corpus has no regression). Checked, unchanged: librime 1.17.0, Mozc 3.35.6354, OpenCC 1.4.2, HeliBoard 4.2 (newer only 4.3-beta1), Gradle 9.9.1, Android Gradle Plugin 9.5.1, Kotlin 2.4.21 (2.5.0 is a release candidate), Compose BOM 2026.09.00, jmdict-simplified 3.6.2+20261109214828 and cldr-json 49.0.0.
- Released on 2026-11-14 (`versionCode` 1), the first release. The upstreams are those of the
  2026-11-14 check above. Verified on the development host: the documentation check, the Gradle
  checks, the host engine tests, the whole conversion corpus with no regression (Mixed lines 115
  of 115 through the coordinator) and the instrumentation suite on the emulator (Android 17,
  x86_64, 16 KB pages; 107 tests on `e3871fe`: 105 pass, 1 skipped, and 1 failed once and passed
  three times alone, cause not confirmed);
  the signed `arm64-v8a` release build (R8 on) was installed and used on the user's phone over four
  rounds of `tests/device/checklist.md`, the last on the build of `4e60561`; the release differs
  from that build only in documentation and the CI workflow. Not verified: 115 checklist lines are
  not recorded, the last round's retest lines among them; gates G0–G5 are not judged; latency and
  memory were never measured on a device; on-device AI (Gemini Nano) was never run; the five
  `MixedTypingTest` failures of the CI emulator run (`platform-notes.md`) are not explained.
