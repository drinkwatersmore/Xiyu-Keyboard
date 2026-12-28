# Settings format

The settings the person changes in the settings app live in one Preferences DataStore file,
`files/datastore/settings.preferences_pb` in the app's credential-protected storage. The settings
app and the keyboard run in the same process and share one `SettingsStore`
(`app/src/main/java/com/yuanzhe/kotomo/settings/SettingsStore.kt`).

## Reading and writing

- `SettingsStore.flow` is a `StateFlow<Settings>` that emits whenever the file changes; it starts
  with the defaults and holds the file's values a few milliseconds after `SettingsStore.get`.
- `SettingsStore.loaded` is the same flow but null until the file's first read; the keyboard's
  fuzzy-pinyin deploy waits for it, so the defaults never trigger a deploy.
- `SettingsStore.current` returns the latest value without I/O, so the keyboard may read it on the
  main thread and on the key path.
- `SettingsStore.set` (fire and forget, kept in call order) and `SettingsStore.update` (suspends
  until durable) apply a `copy` of `Settings` and write only the keys whose value changed.
- A corrupt file is replaced by an empty one, which reads as the defaults.
- The interface language (Settings → Interface language, Android 13 and later) is not in this
  file: it is Android's per-app language (`LocaleManager`, the languages listed in
  `res/xml/locales_config.xml`), which Android keeps and which the system's own app-language
  setting changes too; Kotomo's backups do not carry it. The keyboard reads it each time it opens.

## Versioning and compatibility

| Key | Type | Meaning |
|---|---|---|
| `format_version` | int | Format version that last wrote the file; this build writes `1` and never lowers a newer value |
| `updated_utc_ms` | long | Time of the last change, UTC milliseconds since the epoch |

- A missing file, or a missing key, reads as the default; the file is created on the first change.
  Moving from "no file" to version 1 therefore needs no migration step.
- Keys this version does not know are never removed.
- A value this version does not understand (an unknown enum name, a number out of range) reads as
  the default and stays in the file until the person changes that setting, so a newer version's
  value survives a run of an older version.
- Enum values are stored as the lowercase constant name (`balanced`, `left`); renaming a constant
  is a format change.

## Keys

The keyboard has Mixed mode only, which reads `mixed.*` on every key typed (the mixed-input
coordinator gets them as options, `engine-contract.md`). Each key is one option of the settings app
and one `Slot` of `SettingsFormat`; there are no keys without an option.
`mixed.cross.readings` shows the engine's kana under Japanese kanji candidates.
If the row is too short, a complete reading can sit beside the word. Missing or oversized
readings are omitted. The annotation never changes the committed text.

Keys not read since 0.0.2 (the 9-key layout, the single-language modes, the PC layout and switches
that did nothing) stay in the file and are ignored: `default_mode`, `modes.order`, `modes.hidden`,
`mixed.nine_key`, `mixed.weight_chinese`, `mixed.weight_english`, `mixed.weight_japanese`,
`mixed.cross.pinyin_to_katakana`, `chinese.space`, `chinese.enter`, `chinese.nine_key`,
`chinese.idioms`, `chinese.stroke_lookup`, `japanese.space`, `japanese.enter`, `japanese.flick`,
`japanese.cross.*`, `english.*`, `pc.*`, `gestures.space_language`. The toolbar's `nine_key` is
ignored too.

| Key | Type | Meaning |
|---|---|---|
| `format_version` | int | Format version that last wrote the file; this build writes `1` and never lowers a newer value |
| `updated_utc_ms` | long | Time of the last change, UTC milliseconds since the epoch |

- A missing file, or a missing key, reads as the default; the file is created on the first change.
  Moving from "no file" to version 1 therefore needs no migration step.
- Keys this version does not know are never removed.
- A value this version does not understand (an unknown enum name, a number out of range) reads as
  the default and stays in the file until the person changes that setting, so a newer version's
  value survives a run of an older version.
- Enum values are stored as the lowercase constant name (`balanced`, `left`); renaming a constant
  is a format change.

## Keys

What reads the cross-language switches is described under "Versioning and compatibility" above;
the table lists every key.

| Key | Type | Default | Setting |
|---|---|---|---|
| `modes.url_english` | boolean | `false` | Web-address fields (`TYPE_TEXT_VARIATION_URI`) type directly in English; off, they convert like other fields and keep the web-address bottom row, since a browser's address bar also searches. E-mail, password and code fields are not affected |
| `mixed.level` | string | `balanced` | Mixed-mode level: `conservative` doubles the cost of a cross-language word, `aggressive` halves it and lets a cross-language candidate come first; `balanced` keeps the original language first |
| `mixed.languages` | string | `chinese,japanese,english` | The languages candidates are offered in, joined by commas, at least one; with none known it reads as the default |
| `mixed.weight_emoji` | int 0–100 | 30 | How early emoji come among the candidates: at 100 after the two best, one place later for every 20 less, none at 0. `mixed.emoji_eager` can bring the best emoji of a whole word forward |
| `mixed.space` | string | `commit_first` | Space while composing in Mixed mode (ADR-010): `separate` marks a boundary inside the composition and commits nothing, `commit_first` commits the first candidate, `next` shows the first candidate in the field and, pressed again, the next one (Enter then commits the one shown) |
| `mixed.enter` | string | `first` | Enter while composing in Mixed mode: `first` commits the first candidate, `shown` the letters as the field shows them |
| `mixed.primary` | string: `chinese`, `japanese`, `english` | `chinese` | The main language: only where Mixed mode's estimate of the language being written starts. It counts as three commits against one for each other language and fades behind what the person writes |
| `mixed.context_percent`, `mixed.habit_percent` | int 0–80, int 0–100 | 40, 40 | How much the text before the cursor counts in telling the language being written; of the rest, how much the long habit counts against the last few commits |
| `mixed.emoji_eager` | boolean | `false` | Shows a word's emoji early (feedback C2): when the letters typed are a whole emoji word (`cat`, `pingguo`), not the start of one, its best emoji comes after the three best candidates at the latest, whatever the emoji weight; the word's other emoji stay where the weight puts them. Off: every emoji is placed by `mixed.weight_emoji` alone. Either way a word's emoji are listed best first |
| `mixed.language_tags` | boolean | `true` | Shows a small target-language badge (`中` / `EN` / `日`) next to each candidate in Mixed mode (bar and expanded panels) |
| `mixed.context_order` | boolean | `true` | Reorder Chinese, Japanese and Mixed candidates on device and learn explicit choices in context (ADR-017). Off in private fields. |
| `mixed.personal_training` | boolean | `false` | Device-only consent for encrypted offline training and ranking. Requires context order. |
| `mixed.abbreviation` | boolean | `true` | Abbreviated pinyin in Mixed mode: a syllable may be typed by its initial alone (`tq` → 天气, `woxhni` → 我喜欢你). Off: only whole syllables are read as pinyin, apart from the one still being typed. |
| `mixed.predict` | boolean | `true` | After a commit the bar shows what may come next: what the person typed after the same text before (kept on the phone, never in a field that may leave no trace) |
| `mixed.predictions` | int 3–12 | 6 | The most next words offered after a commit |
| `mixed.hot_words` | boolean | `false` | Opt in to downloading public lists every six hours. Exact full spellings add local candidates. No typed text goes to the feeds. |
| `mixed.cross.*` | boolean | `true` | Cross-language switches: `pinyin_to_kanji` (a Japanese kanji word typed by its Chinese reading), `english_to_kanji` (an English word as the Japanese word that means it), `english_to_katakana` (as its loanword), `whole_sentence` (off: a cross-language word only when it is the whole composition), `readings` (the kana of Japanese kanji candidates), `emoji` |
| `chinese.script` | string | `simplified` | Chinese output: `simplified` (Mainland), `traditional` (OpenCC standard), `taiwan`, `hong_kong` (with regional phrases); the quick panel also remembers a choice per app in the keyboard's memory (below) |
| `chinese.fuzzy.<rule>` | boolean | `false` | One switch per fuzzy-pinyin rule (PLAN §9.6): `z_zh`, `c_ch`, `s_sh`, `n_l`, `f_h`, `l_r`, `an_ang`, `en_eng`, `in_ing`, `ian_iang`, `uan_uang`; a key is written once its switch has been changed. The keyboard turns the rules that are on into librime's `kotomo_fuzzy.yaml` and deploys it ([upstream.md](upstream.md)) |
| `layout.split` | string | `auto` | Split keyboard: `auto` (by window width), `always`, `never` |
| `layout.thumb_zone_dp` | int 200–340 | 268 | Width of one split half in dp |
| `layout.tabletop_lower_half` | boolean | `true` | Move the keyboard below the hinge when half-folded |
| `layout.one_handed` | string | `off` | One-handed mode as builds before 2026-11-11 kept it, for every screen: `off`, `left`, `right`. Now read only for a screen and orientation that has no `one_handed` entry in the keyboard memory (below), never written |
| `layout.height_percent` | int 70–140 | 100 | Keyboard height on an upright screen, in percent of the designed height |
| `layout.landscape_height_percent` | int 70–140 | as upright | The keyboard height on a sideways screen; follows `layout.height_percent` until it is stored |
| `layout.bottom_pad_dp`, `layout.side_pad_dp` | int 0–60, int 0–28 | 8, 4 | The empty strip under the last row and at both sides, in dp |
| `keys.long_press_symbols` | boolean | `true` | Long-press a key for its symbol |
| `keys.shift_separator` | boolean | `false` | While pinyin is composed, the Shift key types the syllable separator `'` (labeled 分词) and is Shift again once the composition ends |
| `keys.backspace_restores_commit` | boolean | `false` | Backspace right after a Mixed-mode commit brings the composition back, with the pieces chosen in it (PLAN §5.6); off, it deletes one character as anywhere else. Not the undo of an automatic replacement, which this switch does not touch |
| `keys.corner_hints` | boolean | `true` | Show the long-press symbol in the key's corner |
| `keys.preedit` | boolean | `true` | A small line at the top of the candidate bar, there only while something is typed (the keyboard's height never changes): the code being typed split into syllables (`ni'hao'shi`), the pieces already chosen in the accent color; a tap moves the cursor. The apostrophes are shown only |
| `bar.text_percent` | int 80–140 | 100 | The size of the candidates' text, in percent of the design's |
| `keys.haptics` | boolean | `true` | Use system touch feedback for typing, stronger action keys and popup selection. Held deletion spaces its pulses to suit the motor. |
| `keys.sound` | boolean | `true` | A short synthesized click on key press (`KeySound`) |
| `feel.strength` | string | `system` | How strong a key press feels: `system` (the phone's touch feedback), `light`, `medium`, `strong` (the motor driven directly) |
| `feel.volume`, `feel.pitch` | int 10–100, string | 60, `normal` | The key clicks' loudness in percent, and their pitch: `low`, `normal`, `high`; silent while the ringer is |
| `feel.flick` | boolean | `true` | Vibration that follows the finger as a letter key is flicked up or down and slid back: a light tick per step, a firmer one as the letter changes; on Tidal Glass also as the drop returns. Only with `keys.haptics` on |
| `feel.cursor`, `feel.voice_chime` | boolean | `true` | A tick for each character the space bar moves the cursor over; the tone when voice typing starts listening |
| `gestures.long_press_ms` | int 0, 200–800 | 0 | How long a key is held before it counts as a long press, in ms; 0 follows the phone |
| `gestures.swipe_up`, `gestures.swipe_down` | string | `hint`, `capital` | What a flick up or down on a letter key does: `none`, `hint` (the corner symbol), `capital`, `undo`, `redo`, `copy`, `paste`, `select_all`, `line_start`, `line_end`, `hide`. While `gestures.swipe_up` was never stored and `keys.corner_hints` is off, a flick up does nothing, as in older versions |
| `gestures.swipe_percent` | int 25–90 | 50 | How far a flick goes before it counts, in percent of the key height |
| `gestures.space_cursor`, `gestures.delete_swipe`, `gestures.double_space_period`, `gestures.smart_space` | boolean | `true` | One switch per gesture: slide on the space bar to move the cursor, slide left from delete to delete words, two quick spaces type a full stop, and the space after a picked English word gives way to punctuation |
| `gestures.cursor_speed`, `gestures.delete_speed` | int 50–200 | 100 | How fast the cursor follows the finger on the space bar, and how fast a held delete key repeats, in percent |
| `gestures.space_hold` | string | `cursor` | Holding the space bar: `cursor` (moves the cursor), `voice`, `keyboards` (the system's input method picker), `none`. Never stored while `gestures.space_cursor` is off, it reads as `none` |
| `gestures.emoji_hold`, `gestures.enter_hold` | string | `language`; `none` | Holding the emoji key: `language` (choose the candidates' languages: all, Chinese, Japanese or English), `none`, `voice`, `clipboard`, `handwriting`, `translate`, `ai`, `keyboards`; holding Enter: `none`, `newline`, `hide`, `voice` |
| `gestures.delete_reach` | string | `line` | The most a held delete key takes at a time once it speeds up: `letter`, `word`, `line` |
| `gestures.loupe` | boolean | `true` | While the space bar moves the cursor, a lens above the keys magnifies the text around it |
| `punctuation.smart_quotes`, `punctuation.auto_pair` | boolean | `false` | Smart punctuation (PLAN §10.8): the `"` and `'` keys type curly quotes and apostrophes from the character before the cursor; an opening bracket or quote types its closing one too, typing that closing mark steps over it and backspace right away deletes the empty pair. Neither applies in code, URL, e-mail or direct-input fields |
| `punctuation.half_width` | boolean | `false` | The comma, full stop and symbol page type half-width marks; a flick up types the other width |
| `privacy.incognito` | boolean | `false` | Incognito mode: no learning, history or clipboard recording |
| `privacy.learned_encrypted` | boolean | `false` | Keeps Mixed mode's learned readings in an encrypted file (below, ADR-013) |
| `clipboard.history` | boolean | `true` | Keep copied text in the clipboard history ([clipboard.md](clipboard.md)) |
| `clipboard.retention_days` | int 1–90 | 7 | Days unpinned clipboard items are kept |
| `clipboard.max_items` | int 20–1000 | 200 | The most unpinned items kept |
| `clipboard.quick_paste` | boolean | `true` | Offer what was just copied, and codes in it, above the keys |
| `clipboard.quick_paste_seconds` | int 10–300 | 60 | How long the strip offers what was just copied, in seconds |
| `clipboard.excluded_apps` | string | empty | Package names, joined by commas, of the apps in whose fields nothing is recorded or offered ([clipboard.md](clipboard.md)); entries that are not package names are dropped when read |
| `theme.choice` | string: `classic`, `tide` | `classic` | The keyboard's glass. Read until the theme file exists. The names of older themes are read as in [Theme file](#theme-file) |
| `theme.shade` | string: `system`, `light`, `dark` | `system` | Whether the keyboard and the settings app follow the system's light and dark mode or keep one; read until the theme file exists. When it is missing, the old theme name decides |
| `theme.key_radius_dp` | int, 0–24 | `10` | Key corner radius in dp; read only until the theme file exists |
| `ai.enabled` | boolean | `false` | Let the AI button use writing help ([ai.md](ai.md)) |
| `toolbar.order` | string | `clipboard,ai,translate,settings,edit,emoji,language,dictionaries,themes,floating,undo,redo,handwriting,voice` | The toolbar's tools after More (PLAN §10.10), tool names joined by commas; More is always first and never listed. A missing tool joins at the end, names this version does not know are kept after the known ones |
| `toolbar.inline_autofill` | boolean | `true` | Show an autofill service's inline suggestions over the idle toolbar (Android 11 and later, PLAN §10.10); off: Kotomo asks for none |
| `keys.gap_dp` | int 1–14 | `6` | The gap between keys, in dp (PLAN §10.9) |
| `keys.row_gap_dp` | int 3–20 | 11 | The gap between rows, in dp at the designed key height |
| `keys.text_percent` | int 70–160 | `100` | Key label size, in percent of the design's |
| `keys.text_weight` | string | `regular` | How bold the key labels are: `light`, `regular`, `bold` |
| `keys.hint_percent` | int 70–160 | 100 | The size of the corner hints, in percent of the design's |
| `keys.balloon` | boolean | `true` | A balloon over the pressed letter shows what it types |
| `keys.long_press_custom` | string | empty | The person's long-press symbols: lines `letter=symbols` (a–z); lines that are not one are dropped when read |
| `layout.number_row` | boolean | `false` | A row of digits above the letters |
| `layout.space_percent` | int 60–140 | `100` | The space bar's width, in percent of the design's |
| `layout.space_label` | string, at most 16 characters | empty | The words on the space bar; empty for the designed ones |
| `layout.comma_key`, `layout.emoji_key`, `layout.period_key` | boolean | `true` | Whether the bottom row has the comma, emoji and full stop keys; the space bar takes a missing one's room |
| `layout.mirrored` | boolean | `false` | The function keys on the other side: the bottom row and the ⇧ … ⌫ row mirrored |
| `layout.floating` | boolean | `false` | The keyboard floats over the app and can be dragged; never split |
| `layout.float_width_dp` | int 280–480 | 380 | The floating keyboard's width, in dp |
| `chinese.quick_input` | boolean | `true` | `v` at the start of a composition opens the quick input: numbers, capital money, dates, times, Unicode, sums, the person's replacements (PLAN §10.4) |
| `chinese.quick_custom` | string | empty | The person's quick-input replacements, `abbreviation=text` per line (lowercase letters and digits, at most 16); other lines are dropped |
| `chinese.key_correction` | boolean | `true` | Neighbouring-key correction: a key hit next to the one meant still finds the word (`nohao` → 你好). Corrected readings are listed after the exact ones. On is the state of the prebuilt data, so nothing deploys for it; turning it off writes librime's `kotomo_fuzzy.yaml` and deploys, as a fuzzy rule does (ADR-016). It applies to full pinyin on the letter layout, not to the 9-key layout or a double pinyin scheme. Mixed mode corrects by touch position instead and does not read this key |
| `chinese.double_pinyin` | string | `none` | The double-pinyin scheme: `none` (full pinyin), `microsoft`, `sogou`, `xiaohe`, `ziranma` (PLAN §10.4); an unknown value reads as full pinyin |
| `emoji.favorites` | string | empty | The emoji panel's favorites, one per line in the order added (PLAN §10.6); at most 64, the oldest dropped first; switched from an emoji's long-press card |
| `emoji.combos` | string | empty | The person's own emoji combinations, one per line; the panel shows them after Kotomo's under Combinations |
| `emoji.mappings` | string | empty | The person's emoji for words, `word=emoji` per line (the word in lowercase letters as typed, at most 24); they come first among the emoji suggestions for exactly those letters |
| `japanese.fuzzy.<rule>` | boolean | `false` | One Japanese fuzzy rule (feedback B4): `long_vowel` (a long vowel left out or typed too much, `tokyo` → 東京), `sokuon` (the small っ, `zashi` → 雑誌), `moraic_n` (ん before a vowel, や行 or な行, `konichiha` → こんにちは), `voiced` (か/が, さ/ざ, た/だ, は/ば, `wadashi` → 私), `semi_voiced` (は/ぱ, ば/ぱ), `yoon` (a small or a full ゃ ゅ ょ, `kiyou` → 今日), `yotsugana` (じ/ぢ, ず/づ), `ra_na_da` (ら行 for な行 or だ で ど), `hi_shi` (ひ/し), `loanword` (ヴァ/バ, ティ/チ, ファ/ハ), `l_as_r` (romaji l for r), `cu` (romaji `cu` for つ; in Mixed mode `cu` is read as pinyin as well). Each rule is its own switch and none turns another on; a rule that was never switched on is not written. A rule only adds readings that are words of the Japanese dictionary, and what was typed is still offered |
| `toolbar.hidden` | string | `edit,emoji,language,dictionaries,themes,floating,undo,redo,handwriting,voice` | Tools kept off the bar, joined by commas; they wait under More with the tools the bar has no room for. Written together with `toolbar.order`; a tool missing from a stored `toolbar.order` (one a later version adds) takes its default place |
| `learning.speed` | string | `normal` | How quickly a chosen word moves up: `careful` (first after about four choices), `normal` (about two), `fast` (about one) |
| `learning.recent_percent`, `learning.lasting_days` | int 0–80, int 14–365 | 35, 90 | How much the last few days count in a word's rank; after how many days without use a habit is half forgotten |
| `voice.silence_seconds`, `voice.max_minutes` | int 3–30, int 1–15 | 8, 5 | Voice typing ends after this many seconds of silence; one session listens this many minutes at most |
| `voice.preload` | boolean | `false` | Loads on voice input by default. Opt-in permits preloading. Listening after preparation uses a short buzz when haptics are on. Idle release after 45 seconds. |
| `handwriting.pause_ms` | int 300–2000 | 700 | How long the pen rests before handwriting is read, in ms |
| `ai.remote.base_url`, `ai.remote.model` | string | empty | The address and model of the online service the person connected ([ai.md](ai.md)); the API key is not in this file, it is kept apart, encrypted |
| `ai.remote.writing`, `ai.remote.translate`, `ai.remote.voice` | boolean | `true` | What the online model does: writing help, translation, fixing what voice typing heard |
| `app.glass` | string | `clear` | How the settings app's glass looks: `clear` or `frosted` |

## Theme file

The keyboard theme lives in its own JSON file, `files/themes/current.json` (PLAN §8.6), written
through a temporary file and an atomic replace on every theme change. Until it exists (an install
from before it), the theme is read from the `theme.*` keys above; the first change writes the file
and leaves those keys untouched, so an older build still reads its last value.

| Member | Type | Meaning |
|---|---|---|
| `format_version` | int | The format; this build writes 4 (version 2 added the members from `name` on; version 3 left two bases and added `shade`; version 4 added `classic_backdrop`; older files read as described below) and never lowers a newer value |
| `updated_utc_ms` | int | When it was written, UTC milliseconds |
| `base` | string: `classic`, `tide` | The glass: Classic Glass or Tidal Glass |
| `shade` | string: `system`, `light`, `dark` | Light, dark, or following the system; default `system` |
| `key_radius_dp` | int, 0–24 | Key corner radius in dp |
| `name` | string, at most 40 characters | The theme's name (a built-in theme's, or the one it was saved under); left out when empty |
| `colors` | object | The person's own colors over the base (PLAN §11.4), each `#RRGGBB` or `#AARRGGBB`: `background`, `key`, `key_function`, `key_pressed`, `text`, `text_secondary`, `accent`, `on_accent`, `candidate` (the highlighted candidate), `candidate_text`; a color left out follows the base |
| `background_image` | string | The background picture's file name in `files/themes/images/` (a plain `.png` name, never a path) |
| `background_opacity` | int, 0–100 | The picture's opacity in percent; default 60 |
| `press_highlight` | boolean | Whether pressed keys change color; default `true` |
| `classic_backdrop` | string: `aurora`, `soft`, `frost`, `pearl` | What lies behind the keys in Classic Glass without a picture: two moving lights in two colors; three large, slow lights and shadows in one cool blue-gray; a still frosted color with fine grain and one cool diagonal light; or pearl, bands of warm and cool sheen gliding over warm white (warm graphite when dark); default `aurora`, also when the member is missing (files before version 4). Tidal Glass ignores it |

Unknown members (a newer format) are kept when the file is rewritten; unknown or out-of-range
values read as the defaults, and a color that is not a valid hex color or a picture name that is not
a plain file name is left out. A file that is not a JSON object is moved aside to
`current.json.unreadable` and the defaults apply.

Themes that no longer exist read as one of the two glasses, wherever a theme name is stored (this
file, `theme.choice`, the theme library, backups and shared themes), and are written under the new
name at the next change:

| Old name | Glass | `shade` |
|---|---|---|
| `system`, `dynamic` | `classic` | `system` |
| `light`, `kyoto`, `taipei`, `sapporo` | `classic` | `light` |
| `dark`, `tokyo_night`, `shanghai` | `classic` | `dark` |
| `mist` | `tide` | `system` |
| `white` | `tide` | `light` |

A name never known reads as Classic Glass. The person's own colors, picture, corners and name are kept.

**Classic Glass** is firm and flat: separate tiles with small corners, plates split by hairlines, a
tinted cell with an underline for the selection. A key sinks in 50 ms and rebounds in 190 ms. The
preview is a separate lens above the key.

**Tidal Glass** is water. Cells are drops that join where they touch, and the selection is a colored
bead. A letter key flattens in 76 ms while a drop with the letter is pulled out of it. On release the
body stretches for 80 ms, thins and returns; the whole return takes 370 ms. The space bar dents only
where the finger is, and waves run to both sides. Long-press choices grow out of the pressed key.

Pressed glass, previews, choices and popups stay clear in both glasses: they draw what lies below
them again without letters, so nothing shows through the text. Over a background picture they show
the picture, and the keys use a denser fill to keep labels legible. A picture replaces the moving
background: in Classic Glass the chosen `classic_backdrop`, in Tidal Glass light on shallow water. It moves on
every frame, begins to slow down 8 seconds after the last touch and is still after 12.

Turning off `press_highlight` removes the color change and the motion. When Android's animations are
off, nothing changes shape and a press only gets lighter or darker. Hit areas, flick thresholds and the
moment a key types are the same in both glasses and never wait for an animation.

The settings app and the writing-help screen take `shade` like the keyboard: light, dark or following
the system. The settings app also takes the glass of the current theme; per-mode themes affect only
the keyboard. `app.glass` changes how clear its bars are.

### Theme library

The built-in themes are Classic Glass (`builtin.classic`) and Tidal Glass (`builtin.tide`). A
built-in theme given to a mode uses the `shade` of the current theme. The ids of older built-in
themes (`builtin.kyoto`, `builtin.mist` and so on) are read by the table above.

The saved themes and the theme each input mode uses live in `files/themes/library.json`
(`settings/ThemeLibrary.kt`), written the same way; the pictures in `files/themes/images/`, which
lose their file once no theme uses them.

| Member | Type | Meaning |
|---|---|---|
| `format_version` | int | The format; this build writes 1 and never lowers a newer value |
| `updated_utc_ms` | int | When it was written, UTC milliseconds |
| `themes` | array | The saved themes (at most 100), each a theme object as above with an `id` (`saved.<uuid>`); an entry without a valid id is left out |
| `modes` | object | By mode (`mixed`, `chinese`, `japanese`, `english`): the id of the saved or built-in (`builtin.<name>`) theme that mode uses; a mode left out, or whose theme is gone, uses the current theme |

A shared theme file (Export) is one theme object with the picture inside as `background_image_png`
(base64 PNG) and no file name. Import reads at most 12 MB, checks every value as above, decodes and
re-encodes the picture as PNG (at most 2048 pixels on its long side), and shows a preview before the
theme is used.

## Emoji style file

The emoji style (PLAN §11.5) lives in `files/emoji/style.json` (`ime/EmojiStyles.kt`), with the
fonts beside it: `noto-color-emoji.ttf` (downloaded, checked against the pinned size and SHA-256)
and `custom.ttf` (imported: at most 40 MB, a TrueType or OpenType file that Android loads).

| Member | Type | Meaning |
|---|---|---|
| `format_version` | int | The format; this build writes 1 and never lowers a newer value |
| `updated_utc_ms` | int | When it was written, UTC milliseconds |
| `style` | string: `system`, `noto`, `custom` | How the keyboard's emoji panel draws emoji; a style whose font is missing draws the system's |
| `custom_name` | string, at most 60 characters | The imported font's name, as shown |

## Keyboard memory file

What the keyboard remembers by itself, rather than what the person sets, lives in
`files/keyboard/memory.json` (`ime/KeyboardMemory.kt`): the mode last used, per app the mode last
used there, the mode fixed for it ("Fix this mode here" in the quick panel, PLAN §2.3) and the
Chinese script chosen there, the person's own settings for it (no learning, code; the More panel,
PLAN §10.10), the emoji history (recent and how often each was sent), and
one-handed mode per screen and orientation. It is written whole through a temporary file
and an atomic replace on a background thread after each change; the keyboard reads it once when
it starts and keeps it in memory.

| Member | Type | Meaning |
|---|---|---|
| `format_version` | int | The format; this build writes 1 and never lowers a newer value |
| `updated_utc_ms` | int | When it was written, UTC milliseconds |
| `last_mode` | string | The mode last chosen anywhere (`mixed`, `chinese`, `japanese`, `english`) |
| `apps` | object | Per package name: `mode` (last used there), `pinned_mode` (fixed for it), `script` (a `chinese.script` value), `incognito` (`true`: nothing is learned or recorded there, "Don't learn in this app") and `code` (`true`: its ordinary text fields behave as code fields, "Code in this app"; PLAN §10.10); each may be missing, the last two are written only when `true` |
| `emoji.recent` | array of strings | Emoji sent from the panel or its search, newest first, at most 32 |
| `one_handed` | object | Per screen and orientation (`sw<smallest width in dp>-portrait` or `-landscape`, PLAN §8.10): `side` (`off`, `left`, `right`) and `width_percent` (66–92, default 82) |
| `emoji.uses` | object | How often each emoji was sent (emoji → count ≥ 1), at most 200, the least used dropped first; those sent twice or more are "Frequently used" |

- Only package names are stored, never anything typed. Nothing is recorded per app, and no emoji
  history, in sensitive and direct fields or in incognito mode (PLAN §14); the global `last_mode`
  is the only value written there.
- Unknown members, and values this version cannot read (a newer mode), are kept when the file is
  rewritten; they read as absent. A file that is not a JSON object is moved aside to
  `memory.json.unreadable` and the keyboard starts with nothing remembered.
- Builds before format 1 kept the same values in SharedPreferences (`shared_prefs/ime.xml`:
  `mode`, `mode.<app>`, `script.<app>`; `shared_prefs/emoji_recents.xml`: `items`). While
  `memory.json` does not exist they are read from there; the first change writes the file, and the
  old files are left as they are, so an older build installed over this one still reads them.
- The manifest excludes every file from Android backup and device transfer (`data_extraction_rules.xml`).

The dictionaries keep their own versioned files (`files/dictionaries/user.json`, `state.json`), described in [dictionaries.md](dictionaries.md).

## Learned readings file

What Mixed mode learned from the candidates the person chose lives in
`files/keyboard/learned.json` (`ime/MixedLearning.kt`), versioned like the settings file: unknown
members are kept, a newer format version is never lowered, a damaged file is moved aside to
`learned.json.unreadable`.

| Key | Type | Meaning |
|---|---|---|
| `format_version` | int | this build writes `1` |
| `updated_utc_ms` | long | time of the last change, UTC milliseconds |
| `readings` | list | one object per learned reading |
| reading: `input` | string | the letters typed, lower case, without spaces |
| reading: `text` | string | what they were committed as |
| reading: `count` | int | how often it was chosen |
| reading: `used_utc_ms` | long | when it was last chosen, UTC milliseconds |
| reading: `recent_uses`, `lasting_uses` | number | its weighted uses as they stood at `used_utc_ms`, fading fast and slowly; either one missing or not a number of 0 or more (a file from before them): both are worked out from `count` |
| reading: `rank` | string | absent, or what the person decided: `demoted`, `blocked`, `pinned` |
| `language_use` | object | absent, or how much each language was written: `long` and `recent`, each a list of three counts (Chinese, Japanese, English) |

A commit in Mixed mode records the whole input's reading and, when the candidate has several
pieces, each piece's. How much a choice counts, how it fades and what it moves is described in
[personal-learning.md](personal-learning.md). A demoted reading costs 3000 more, a blocked one is
never offered, a pinned one always leads. At most 2000 readings are kept; the weakest unranked ones
go first. Nothing is recorded in a sensitive field, a field that asks for no personalized learning
or whose hint names a secret, incognito mode or before the first unlock, and there the engine
ignores what was learned. Undoing a commit with Backspace takes its learning back. Privacy → Learned readings lists them with Rank lower, Never offer,
Keep first, Reset and Delete; Privacy → Clear learning data empties the file. The file is plain
JSON in the app's private storage and never leaves the device.

`language_use` is what Mixed mode knows about the languages the person writes (`ime/LanguageUse.kt`).
Every commit adds one, shared between the languages of its pieces by their letters, and two and a
half when the person went past a first candidate in another language; before that `long` keeps half
of its counts over 300 commits and `recent` half over 4. For each composition the two are mixed 40
to 60, and with the languages of up to 48 characters before the cursor (up to 40% of the whole: kana
and the ideographs of their sentence are Japanese, other ideographs Chinese, Latin words English,
the nearest counting most). The likeliest language gets the engine weight 0 and each other one 16
steps (640 units) less for every nat it is less likely, at most 60 steps, so no language ever
disappears. The counts follow the rules above: not learned where nothing is learned, taken back,
cleared, exported and encrypted with the readings; an import keeps the side that saw more.

With `privacy.learned_encrypted` on (off by default, ADR-013) the same JSON text is kept sealed in
`files/keyboard/learned.kenc` instead, and `learned.json` is deleted:

```text
offset  size  content
0       4     magic "KLRN"
4       1     container version (1)
5       12    AES-GCM IV, fresh for every write
17      n     AES-256-GCM ciphertext of the JSON text, 128-bit tag; AAD = bytes 0..4
```

- The key is the Android Keystore key `kotomo_learned` (AES-256, GCM, no padding); it never
  leaves the Keystore, so the keyboard reads the file without asking for anything.
- The form on disk is the one found when the process first reads the readings; the switch (and
  the stored setting, whenever the keyboard reads it) changes it. Either way the new file is
  written first, through a temporary file and an atomic replace, and the other one is deleted
  only after that write succeeded; if both are found, the newer one is read. Turning the switch
  off writes `learned.json` back and deletes `learned.kenc`.
- A sealed file with a newer container version is left untouched: nothing is read from it and
  nothing is written for that run. A sealed file that cannot be decrypted or parsed (a lost key,
  damage) is moved aside to `learned.kenc.unreadable` and the readings start empty. If the
  Keystore gives no key when a write is due, that write is skipped and the file on disk stays.

Privacy → Learned readings also exports and imports. An export is the JSON text above, never
sealed (the key cannot leave the device), in a file the person chooses. An import reads such a
file (at most 4 MB) and merges it: a reading this device does not have is added, one both have
keeps the copy used later, and at most 2000 stay; a file that is not this format changes
nothing.

### Next words

`files/next_words.tsv` holds what the person typed after what: one line per pair, the text before,
the text after and how often, separated by tabs, at most 4000 pairs. Lines that are not one are
skipped. With `privacy.learned_encrypted` on it is `files/next_words.kenc`, in the container above
and with the same key.

## Direct Boot

Before the first unlock the keyboard cannot read these files (credential-protected storage) and
neither reads nor writes the keyboard memory. It then uses the defaults, kept in a throwaway file
in device-protected storage that is deleted each
time, and switches to the person's settings once the device is unlocked
([platform-notes.md](platform-notes.md)).

## Privacy

The file holds only choices made in the settings app: no typed text, candidates or clipboard
content. The manifest disables Android backup (`allowBackup="false"`), so the file stays on the
device.
