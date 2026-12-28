# 设置格式

用户在设置应用中修改的设置保存在一个 Preferences DataStore 文件中：应用凭据加密存储区内的
`files/datastore/settings.preferences_pb`。设置应用和键盘运行在同一进程中，共用一个 `SettingsStore`
（`app/src/main/java/com/yuanzhe/kotomo/settings/SettingsStore.kt`）。

## 读取与写入

- `SettingsStore.flow` 是一个 `StateFlow<Settings>`，文件每次变化时发出新值；它从默认值开始，在
  `SettingsStore.get` 之后几毫秒内变为文件中的值。
- `SettingsStore.loaded` 是同一个流，但在文件第一次读完之前为 null；键盘的模糊音部署等待它，
  所以默认值永远不会触发部署。
- `SettingsStore.current` 不做 I/O 即返回最新值，键盘可以在主线程和按键路径上读取。
- `SettingsStore.set`（不等待，按调用顺序排队）和 `SettingsStore.update`（挂起直到写入完成）应用
  `Settings` 的一个 `copy`，只写入值发生变化的键。
- 损坏的文件被替换为空文件，读出的就是默认值。
- 界面语言（设置 → 界面语言，Android 13 及以上）不在这个文件里：它是 Android 的应用语言
  （`LocaleManager`，可选语言列在 `res/xml/locales_config.xml`），由 Android 保存，系统自己的应用
  语言设置也能修改它；Kotomo 的备份不包含它。键盘每次打开时读取它。

## 版本与兼容

| 键 | 类型 | 含义 |
|---|---|---|
| `format_version` | int | 最后写入该文件的格式版本；本版本写入 `1`，从不降低更新版本写入的值 |
| `updated_utc_ms` | long | 最后一次修改的时间，自纪元起的 UTC 毫秒数 |

- 文件或某个键不存在时读出默认值；第一次修改时才创建文件。因此从"没有文件"到版本 1 不需要迁移步骤。
- 本版本不认识的键从不删除。
- 本版本不理解的值（未知的枚举名、超出范围的数字）读作默认值，并保留在文件中，直到用户修改这一项设置；
  因此更新版本写入的值在运行旧版本后仍然保留。
- 枚举值以小写的常量名保存（`balanced`、`left`）；重命名常量即是格式变更。

## 键

键盘只有混合模式，每次按键时读取 `mixed.*`（混合输入协调层把它们作为选项接收，见 `engine-contract.md`）。
每个键对应设置应用里的一个选项，由 `SettingsFormat` 的一个 `Slot` 读写；没有选项的键不存在。
`mixed.cross.readings` 显示引擎提供的假名。
注音位于日文汉字候选下方。高度不足时改在词旁显示完整读音。
缺少读音或空间不足时省略注音。注音不参与上屏。

0.0.2 起不再读取的键（九键、单语言模式、PC 布局和没有用处的开关）留在文件里不动，读出时忽略：`default_mode`、
`modes.order`、`modes.hidden`、`mixed.nine_key`、`mixed.weight_chinese`、`mixed.weight_english`、`mixed.weight_japanese`、
`mixed.cross.pinyin_to_katakana`、`chinese.space`、`chinese.enter`、`chinese.nine_key`、`chinese.idioms`、`chinese.stroke_lookup`、
`japanese.space`、`japanese.enter`、`japanese.flick`、`japanese.cross.*`、`english.*`、`pc.*`、`gestures.space_language`。
工具栏的 `nine_key` 同样被忽略。

| 键 | 类型 | 含义 |
|---|---|---|
| `format_version` | int | 最后写入该文件的格式版本；本版本写入 `1`，从不降低更新版本写入的值 |
| `updated_utc_ms` | long | 最后一次修改的时间，自纪元起的 UTC 毫秒数 |

- 文件或某个键不存在时读出默认值；第一次修改时才创建文件。因此从"没有文件"到版本 1 不需要迁移步骤。
- 本版本不认识的键从不删除。
- 本版本不理解的值（未知的枚举名、超出范围的数字）读作默认值，并保留在文件中，直到用户修改这一项设置；
  因此更新版本写入的值在运行旧版本后仍然保留。
- 枚举值以小写的常量名保存（`balanced`、`left`）；重命名常量即是格式变更。

## 键

跨语言开关由谁读取见上文"版本与兼容"；下表列出全部的键。

| 键 | 类型 | 默认值 | 设置 |
|---|---|---|---|
| `modes.url_english` | boolean | `false` | 网址输入框（`TYPE_TEXT_VARIATION_URI`）直接以英文输入；关闭时与其他输入框一样转换，仍保留网址专用的底行，因为浏览器的地址栏同时也是搜索栏。邮箱、密码和代码类输入框不受影响 |
| `mixed.level` | string | `balanced` | 混合模式的智能程度：`conservative` 使跨语言词的代价加倍，`aggressive` 使其减半并允许跨语言候选排在首位；`balanced` 保持原语言优先 |
| `mixed.languages` | string | `chinese,japanese,english` | 提供哪几种语言的候选，以逗号连接，至少一种；一个都不认识时读作默认值 |
| `mixed.weight_emoji` | int 0–100 | 30 | Emoji 在候选里排多靠前：100 时排在最好的两个候选之后，每低 20 点后移一位，0 时不出现。`mixed.emoji_eager` 可以把完整的词最贴切的 Emoji 提前 |
| `mixed.space` | string | `commit_first` | 混合模式组合中的空格（ADR-010）：`separate` 在组合内标出一处边界、不提交任何内容，`commit_first` 提交首选候选，`next` 把首选候选显示在输入框里，再按一次换到下一个（此时回车提交当前显示的那个） |
| `mixed.enter` | string | `first` | 混合模式组合中的回车：`first` 提交首选候选，`shown` 提交输入框显示的字母 |
| `mixed.primary` | string：`chinese`、`japanese`、`english` | `chinese` | 主语言：只是混合模式估计当前语言时的起点。它相当于三次上屏，其他语言各相当于一次，随着用户的输入逐渐淡出 |
| `mixed.context_percent`、`mixed.habit_percent` | int 0–80、int 0–100 | 40、40 | 估计当前语言时，光标前文字占多大比重；余下的部分里长期习惯（相对最近几次上屏）占多大比重 |
| `mixed.emoji_eager` | boolean | `false` | 积极匹配 Emoji（反馈 C2）：打出的字母是一个完整的 Emoji 词（`cat`、`pingguo`）而不只是某个词的开头时，它最贴切的那个 Emoji 最晚排在最好的三个候选之后，与 Emoji 权重无关；这个词的其他 Emoji 仍在权重决定的位置。关闭：所有 Emoji 只按 `mixed.weight_emoji` 放置。两种状态下一个词的 Emoji 都是最贴切的在前 |
| `mixed.language_tags` | boolean | `true` | 在混合模式的候选栏与展开面板的每个候选词旁显示小小的目标语言标识（`中` / `EN` / `日`） |
| `mixed.context_order` | boolean | `true` | 在本机按前后文给中文、日文和混合候选换位，学习明确点选。隐私输入框停用（ADR-017）。 |
| `mixed.personal_training` | boolean | `false` | 仅在本机授权加密离线训练和排序。依赖前后文排序。 |
| `mixed.abbreviation` | boolean | `true` | 混合模式的简拼：音节可以只打声母（`tq` → 天气、`woxhni` → 我喜欢你）。关闭时只有完整音节按拼音读取，正在打的最后一个音节除外 |
| `mixed.predict` | boolean | `true` | 上屏后，候选栏显示接下来可能输入的内容：你以前在同样的文字后接着打过的（只存在手机上，不会在不留痕迹的输入框记录） |
| `mixed.predictions` | int 3–12 | 6 | 上屏后最多提供几个接下来的词 |
| `mixed.hot_words` | boolean | `false` | 开启后每六小时下载公开榜单。完整拼写在本地匹配候选。榜单不接收输入内容。 |
| `mixed.cross.*` | boolean | `true` | 跨语言转换开关：`pinyin_to_kanji`（按中文读音键入的日文汉字词）、`english_to_kanji`（英文词对应的同义日文词）、`english_to_katakana`（对应的外来语）、`whole_sentence`（关闭时跨语言词只在它就是整个组合时提供）、`readings`（日文汉字候选的假名注音）、`emoji` |
| `chinese.script` | string | `simplified` | 中文输出：`simplified`（大陆）、`traditional`（OpenCC 标准）、`taiwan`、`hong_kong`（带地区用词）；快捷面板还会在键盘的记忆（见下文）中按 App 记住选择 |
| `chinese.fuzzy.<rule>` | boolean | `false` | 每条模糊音规则一个开关（PLAN §9.6）：`z_zh`、`c_ch`、`s_sh`、`n_l`、`f_h`、`l_r`、`an_ang`、`en_eng`、`in_ing`、`ian_iang`、`uan_uang`；开关改动过一次后才写入该键。键盘把开启的规则写成 librime 的 `kotomo_fuzzy.yaml` 并部署（[upstream.md](upstream.md)） |
| `layout.split` | string | `auto` | 分离键盘：`auto`（按窗口宽度）、`always`、`never` |
| `layout.thumb_zone_dp` | int 200–340 | 268 | 分离键盘每半边的宽度（dp） |
| `layout.tabletop_lower_half` | boolean | `true` | 半折叠时把键盘移到铰链下方 |
| `layout.one_handed` | string | `off` | 2026-11-11 之前的版本保存的单手模式，对所有屏幕生效：`off`、`left`、`right`。现在只在键盘记忆中没有该屏幕与方向的 `one_handed` 条目时读取（见下文），从不写入 |
| `layout.height_percent` | int 70–140 | 100 | 竖屏时的键盘高度，相对设计高度的百分比 |
| `layout.landscape_height_percent` | int 70–140 | 同竖屏 | 横屏时的键盘高度；没有存过时跟随 `layout.height_percent` |
| `layout.bottom_pad_dp`、`layout.side_pad_dp` | int 0–60、int 0–28 | 8、4 | 最后一行下方与左右两侧的留白，单位 dp |
| `keys.long_press_symbols` | boolean | `true` | 长按按键输入符号 |
| `keys.shift_separator` | boolean | `false` | 正在组合拼音时，Shift 键输入音节分隔符 `'`（标为“分词”），组合结束后恢复为 Shift |
| `keys.backspace_restores_commit` | boolean | `false` | 混合模式上屏后紧接着按退格，恢复组合以及其中选过的片段（PLAN §5.6）；关闭时和别处一样只删一个字。与撤销自动替换的退格无关，这个开关不影响它 |
| `keys.corner_hints` | boolean | `true` | 在按键角上显示长按符号 |
| `keys.preedit` | boolean | `true` | 候选栏顶部的一小行，只在打字时出现（键盘高度不变）：正在输入的编码按音节分开（`ni'hao'shi`），已选定的部分用强调色；点按可移动光标。撇号只用于显示 |
| `bar.text_percent` | int 80–140 | 100 | 候选文字大小，为设计稿的百分比 |
| `keys.haptics` | boolean | `true` | 打字和弹窗滑选使用系统触感反馈。功能键加重反馈，连删按马达脉冲时长安排间隔。 |
| `keys.sound` | boolean | `true` | 按键声音（`KeySound` 合成的短促敲击声） |
| `feel.strength` | string | `system` | 按键震动的强弱：`system`（系统触感）、`light`、`medium`、`strong`（直接驱动马达） |
| `feel.volume`、`feel.pitch` | int 10–100、string | 60、`normal` | 按键声音的音量百分比与音调：`low`、`normal`、`high`；手机静音时不响 |
| `feel.flick` | boolean | `true` | 字母键上滑、下滑和往回滑时震动跟着手指：每走一格轻震一下，换字时重一点；潮汐玻璃在水滴缩回时也震。只在 `keys.haptics` 打开时有效 |
| `feel.cursor`、`feel.voice_chime` | boolean | `true` | 用空格移动光标时每过一个字震一下；语音输入开始聆听时的提示音 |
| `gestures.long_press_ms` | int 0、200–800 | 0 | 按住多久算长按，单位毫秒；0 跟随系统设置 |
| `gestures.swipe_up`、`gestures.swipe_down` | string | `hint`、`capital` | 在字母键上往上、往下划的动作：`none`、`hint`（角标符号）、`capital`（大写）、`undo`、`redo`、`copy`、`paste`、`select_all`、`line_start`、`line_end`、`hide`。没有存过 `gestures.swipe_up` 而 `keys.corner_hints` 关闭时，上划不起作用（旧版本就是这样） |
| `gestures.swipe_percent` | int 25–90 | 50 | 划多远才算，占按键高度的百分比 |
| `gestures.space_cursor`、`gestures.delete_swipe`、`gestures.double_space_period`、`gestures.smart_space` | boolean | `true` | 每个手势一个开关：沿空格键滑动移动光标、从删除键向左滑动按词删除、快速按两次空格输入句号、建议的英文单词后输入标点时的智能空格 |
| `gestures.cursor_speed`、`gestures.delete_speed` | int 50–200 | 100 | 滑动空格时光标跟手的快慢、按住删除键时连删的快慢，百分比 |
| `gestures.space_hold` | string | `cursor` | 长按空格：`cursor`（移动光标）、`voice`、`keyboards`（系统的输入法选择）、`none`。没有存过而 `gestures.space_cursor` 关闭时为 `none` |
| `gestures.emoji_hold`、`gestures.enter_hold` | string | `language`；`none` | 长按表情键：`language`（选择候选的语言：全部、中文、日文或英文）、`none`、`voice`、`clipboard`、`handwriting`、`translate`、`ai`、`keyboards`；长按回车：`none`、`newline`、`hide`、`voice` |
| `gestures.delete_reach` | string | `line` | 按住删除键加速后一次最多删多少：`letter`、`word`、`line` |
| `gestures.loupe` | boolean | `true` | 用空格移动光标时，键盘上方的放大镜放大光标附近的文字 |
| `punctuation.smart_quotes`、`punctuation.auto_pair` | boolean | `false` | 智能标点（PLAN §10.8）：`"` 与 `'` 键按光标前的字符输入弯引号与撇号；开括号或开引号同时输入对应的闭合符号，再输入这个闭合符号时跳过它，紧接着退格则删除这对空括号。代码、网址、邮箱与直接输入的输入框中都不生效 |
| `punctuation.half_width` | boolean | `false` | 逗号、句号和符号页默认半角；上划输入另一种宽度 |
| `privacy.incognito` | boolean | `false` | 无痕模式：不学习、不记录历史与剪贴板 |
| `privacy.learned_encrypted` | boolean | `false` | 把混合模式学到的读法保存在加密文件里（见下文，ADR-013） |
| `clipboard.history` | boolean | `true` | 把复制的文字保存在剪贴板历史中（[clipboard.md](clipboard.md)） |
| `clipboard.retention_days` | int 1–90 | 7 | 未固定的剪贴板条目保留的天数 |
| `clipboard.max_items` | int 20–1000 | 200 | 最多保留多少条未固定的内容 |
| `clipboard.quick_paste` | boolean | `true` | 在键盘上方提供刚复制的内容和其中的验证码 |
| `clipboard.quick_paste_seconds` | int 10–300 | 60 | 刚复制的内容在键盘上方停留多久，单位秒 |
| `clipboard.excluded_apps` | string | 空 | 在其输入框中什么都不记录、不提供的应用的包名，以逗号连接（[clipboard.md](clipboard.md)）；读取时丢弃不是包名的项 |
| `theme.choice` | string：`classic`、`tide` | `classic` | 键盘的玻璃。仅在主题文件存在之前读取。旧主题的名称按[主题文件](#主题文件)中的说明读取 |
| `theme.shade` | string：`system`、`light`、`dark` | `system` | 键盘和设置应用跟随系统明暗，还是固定一种；仅在主题文件存在之前读取。缺少时由旧主题名决定 |
| `theme.key_radius_dp` | int，0–24 | `10` | 按键圆角，单位 dp；仅在主题文件存在之前读取 |
| `ai.enabled` | boolean | `false` | 允许 AI 按钮使用写作助手（[ai.md](ai.md)） |
| `toolbar.order` | string | `clipboard,ai,translate,settings,edit,emoji,language,dictionaries,themes,floating,undo,redo,handwriting,voice` | “更多”之后的工具栏工具（PLAN §10.10），工具名以逗号连接；“更多”总在最前面，不列出。缺少的工具排到最后，本版本不认识的名称保留在已知名称之后 |
| `toolbar.inline_autofill` | boolean | `true` | 在空闲的工具栏上显示自动填充服务的内联建议（Android 11 起，PLAN §10.10）；关闭时 Kotomo 不请求 |
| `keys.gap_dp` | int 1–14 | `6` | 按键间距，单位 dp（PLAN §10.9） |
| `keys.row_gap_dp` | int 3–20 | 11 | 行距，单位 dp，按设计的按键高度计 |
| `keys.text_percent` | int 70–160 | `100` | 按键文字大小，为设计稿的百分比 |
| `keys.text_weight` | string | `regular` | 按键文字粗细：`light`、`regular`、`bold` |
| `keys.hint_percent` | int 70–160 | 100 | 角标大小，为设计稿的百分比 |
| `keys.balloon` | boolean | `true` | 按下字母时在上方弹出放大的字母 |
| `keys.long_press_custom` | string | 空 | 用户自定义的长按符号：每行 `字母=符号`（a–z）；不符合的行在读取时丢弃 |
| `layout.number_row` | boolean | `false` | 字母上方加一行数字 |
| `layout.space_percent` | int 60–140 | `100` | 空格键宽度，为设计稿的百分比 |
| `layout.space_label` | string，至多 16 个字符 | 空 | 空格键上显示的文字；为空时显示原来的 |
| `layout.comma_key`、`layout.emoji_key`、`layout.period_key` | boolean | `true` | 底行是否有逗号键、表情键、句号键；少掉的位置归空格键 |
| `layout.mirrored` | boolean | `false` | 功能键放到另一侧：底行与 ⇧ … ⌫ 一行左右翻转 |
| `layout.floating` | boolean | `false` | 键盘悬浮在 App 之上，可拖动；悬浮时不分离 |
| `layout.float_width_dp` | int 280–480 | 380 | 悬浮键盘的宽度，单位 dp |
| `chinese.quick_input` | boolean | `true` | 组合以 `v` 开头时进入快捷输入：数字、金额大写、日期、时间、Unicode、算式、自定义替换（PLAN §10.4） |
| `chinese.quick_custom` | string | 空 | 用户的快捷替换，每行 `缩写=文字`（小写字母与数字，至多 16 个）；其他行丢弃 |
| `chinese.key_correction` | boolean | `true` | 邻近键纠错：按到相邻的键也能找到词（`nohao` → 你好）。纠错读法列在精确读法之后。打开是预构建数据的状态，所以不需要部署；关掉时写入 librime 的 `kotomo_fuzzy.yaml` 并部署，与模糊音规则相同（ADR-016）。它作用于字母布局上的全拼，不作用于九宫格布局和双拼方案。混合模式按触摸位置纠错，不读取此键 |
| `chinese.double_pinyin` | string | `none` | 双拼方案：`none`（全拼）、`microsoft`、`sogou`、`xiaohe`、`ziranma`（PLAN §10.4）；不认识的值按全拼处理 |
| `emoji.favorites` | string | 空 | Emoji 面板的收藏，每行一个，按加入顺序（PLAN §10.6）；至多 64 个，超出时先去掉最早的；在 Emoji 的长按卡片中切换 |
| `emoji.combos` | string | 空 | 用户自己的 Emoji 组合，每行一个；面板在“组合”中把它们排在 Kotomo 自带的之后 |
| `emoji.mappings` | string | 空 | 用户为词语指定的 Emoji，每行 `词=Emoji`（词为按键入方式写的小写字母，至多 24 个）；输入正好这些字母时排在 Emoji 候选最前 |
| `japanese.fuzzy.<rule>` | boolean | `false` | 一条日语模糊音规则（反馈 B4）：`long_vowel`（长音省略或多打，`tokyo` → 東京）、`sokuon`（促音小っ，`zashi` → 雑誌）、`moraic_n`（元音、や行、な行之前的 ん，`konichiha` → こんにちは）、`voiced`（か/が、さ/ざ、た/だ、は/ば，`wadashi` → 私）、`semi_voiced`（は/ぱ、ば/ぱ）、`yoon`（大小 ゃ ゅ ょ，`kiyou` → 今日）、`yotsugana`（じ/ぢ、ず/づ）、`ra_na_da`（ら行与な行或だ で ど）、`hi_shi`（ひ/し）、`loanword`（ヴァ/バ、ティ/チ、ファ/ハ）、`l_as_r`（罗马字用 l 代替 r）、`cu`（罗马字用 `cu` 输入 つ；混合模式下 `cu` 同时仍按拼音读）。每条规则一个开关，互不连带；从未打开过的规则不写入。规则只增加日文词典里确实是词的读音，按原样输入的结果仍会列出 |
| `toolbar.hidden` | string | `edit,emoji,language,dictionaries,themes,floating,undo,redo,handwriting,voice` | 不放在工具栏上的工具，以逗号连接；它们和工具栏放不下的工具一起在“更多”里。与 `toolbar.order` 一起写入；已存的 `toolbar.order` 中缺少的工具（以后的版本新增的）按默认位置放置 |
| `learning.speed` | string | `normal` | 选过的词升得多快：`careful`（约四次到首位）、`normal`（约两次）、`fast`（约一次） |
| `learning.recent_percent`、`learning.lasting_days` | int 0–80、int 14–365 | 35、90 | 最近几天的使用在排序里占多大比重；多久不用，习惯淡忘一半 |
| `voice.silence_seconds`、`voice.max_minutes` | int 3–30、int 1–15 | 8、5 | 语音输入停顿多少秒后结束；一次最多听几分钟 |
| `voice.preload` | boolean | `false` | 默认按需加载，也可手动开启预加载。开启震动后，从准备转入聆听时短嗡一次。空闲 45 秒后回收。 |
| `handwriting.pause_ms` | int 300–2000 | 700 | 停笔多久后识别手写，单位毫秒 |
| `ai.remote.base_url`、`ai.remote.model` | string | 空 | 用户自己接入的在线模型的地址与名称（[ai.md](ai.md)）；API 密钥不在这个文件里，单独加密保存 |
| `ai.remote.writing`、`ai.remote.translate`、`ai.remote.voice` | boolean | `true` | 在线模型用在哪些地方：写作助手、翻译、修正语音识别的文字 |
| `app.glass` | string | `clear` | 设置应用的玻璃外观：`clear`（通透）、`frosted`（磨砂） |

## 主题文件

键盘主题存放在单独的 JSON 文件 `files/themes/current.json` 中（PLAN §8.6），每次主题变化都经临时文件
原子替换写入。在它存在之前（来自更早版本的安装），主题从上面的 `theme.*` 键读取；第一次修改会写出该
文件并保持这些键不变，因此旧版本仍能读到最后的值。

| 成员 | 类型 | 含义 |
|---|---|---|
| `format_version` | int | 格式版本；本版本写 4（第 2 版加入了从 `name` 起的成员；第 3 版只留两种基础并加入 `shade`；第 4 版加入 `classic_backdrop`；更早的文件按下文读取），且从不降低更新的值 |
| `updated_utc_ms` | int | 写入时间，UTC 毫秒 |
| `base` | string：`classic`、`tide` | 玻璃：经典玻璃或潮汐玻璃 |
| `shade` | string：`system`、`light`、`dark` | 浅色、深色或跟随系统；默认 `system` |
| `key_radius_dp` | int，0–24 | 按键圆角，单位 dp |
| `name` | string，至多 40 个字符 | 主题的名称（内置主题的名称，或保存时取的名称）；为空时省略 |
| `colors` | object | 用户在基础配色之上设定的颜色（PLAN §11.4），每个为 `#RRGGBB` 或 `#AARRGGBB`：`background`、`key`、`key_function`、`key_pressed`、`text`、`text_secondary`、`accent`、`on_accent`、`candidate`（选中的候选）、`candidate_text`；省略的颜色跟随基础配色 |
| `background_image` | string | 背景图片在 `files/themes/images/` 中的文件名（单纯的 `.png` 文件名，从不是路径） |
| `background_opacity` | int，0–100 | 图片的不透明度，百分比；默认 60 |
| `press_highlight` | boolean | 按下的按键是否变色；默认 `true` |
| `classic_backdrop` | string：`aurora`、`soft`、`frost`、`pearl` | 经典玻璃在没有背景图片时按键后面的底面：两种颜色的两团流动光；一种冷蓝灰里三团大而慢的明暗；静止的磨砂底色，带细颗粒和一道斜向冷光；或珍珠，暖白（深色下是暖石墨）上缓缓滑过的暖冷交替光泽带；默认 `aurora`，缺少这个成员时（第 4 版之前的文件）也是。潮汐玻璃忽略它 |

未知成员（更新的格式）在重写文件时保留；未知或超出范围的值按默认值读取，不是有效十六进制颜色的颜色、
不是单纯文件名的图片名会被省略。不是 JSON 对象的文件会被移到 `current.json.unreadable`，并使用默认值。

已经不存在的主题读作两种玻璃之一。凡是存有主题名的地方（本文件、`theme.choice`、主题库、备份和
分享的主题）都是这样，下一次修改时以新名称写回：

| 旧名称 | 玻璃 | `shade` |
|---|---|---|
| `system`、`dynamic` | `classic` | `system` |
| `light`、`kyoto`、`taipei`、`sapporo` | `classic` | `light` |
| `dark`、`tokyo_night`、`shanghai` | `classic` | `dark` |
| `mist` | `tide` | `system` |
| `white` | `tide` | `light` |

从未有过的名称读作经典玻璃。用户自己的颜色、图片、圆角和名称都保留。

**经典玻璃**偏硬、平整：各自独立的小圆角方块，划着发丝线的整板，选中的一格着色并加下划线。
按键用 50 毫秒下沉，用 190 毫秒回弹。预览是键上方的独立镜片。

**潮汐玻璃**是水。每格是一颗水滴，挨着的地方连在一起，选中的是一颗彩珠。字母键用 76 毫秒压扁，
同时拉出一滴带着字母的水。松手后先拉长 80 毫秒，变细，再缩回，整个过程 370 毫秒。空格只在手指
所在处凹下，水波向两边走。长按选单从按下的键里长出来。

两种玻璃按下的键、预览、选单和弹出层都保持通透：它们把底下的画面不带字母重画一遍，文字后面
没有别的字。有背景图片时透出的是图片，键帽加深底色以保持文字可读。图片取代会动的背景：经典玻璃
是选定的 `classic_backdrop`，潮汐玻璃是浅海里的水光。背景逐帧流动，最后一次触摸 8 秒后开始变慢，12 秒后停住。

关闭 `press_highlight` 后既不变色也不动。系统关闭动画时，形状都不变，按下只有明暗变化。
两种玻璃的热区、滑动阈值和上屏时机相同，从不等待动画。

设置应用和写作助手的页面与键盘一样听从 `shade`：浅色、深色或跟随系统。设置应用也使用当前主题的玻璃；分模式的主题只影响键盘。`app.glass`
改变设置应用各栏的通透程度。

### 主题库

内置主题是经典玻璃（`builtin.classic`）和潮汐玻璃（`builtin.tide`）。分给某个模式的内置主题沿用当前
主题的 `shade`。旧内置主题的标识（`builtin.kyoto`、`builtin.mist` 等）按上表读取。

保存的主题与每种输入模式使用的主题存放在 `files/themes/library.json`（`settings/ThemeLibrary.kt`），
写法相同；图片存放在 `files/themes/images/`，没有主题再使用时删除其文件。

| 成员 | 类型 | 含义 |
|---|---|---|
| `format_version` | int | 格式版本；本版本写 1，且从不降低更新的值 |
| `updated_utc_ms` | int | 写入时间，UTC 毫秒 |
| `themes` | array | 保存的主题（至多 100 个），每个是上述主题对象再加一个 `id`（`saved.<uuid>`）；没有有效 id 的项被省略 |
| `modes` | object | 按模式（`mixed`、`chinese`、`japanese`、`english`）：该模式使用的已保存或内置（`builtin.<名称>`）主题的 id；省略的模式或其主题已不存在时使用当前主题 |

分享用的主题文件（导出）是一个主题对象，图片以 `background_image_png`（base64 编码的 PNG）放在其中，
不带文件名。导入至多读取 12 MB，按上述规则检查每个值，把图片解码后重新编码为 PNG（长边至多 2048 像素），
并在使用前显示预览。

## Emoji 样式文件

Emoji 样式（PLAN §11.5）存放在 `files/emoji/style.json`（`ime/EmojiStyles.kt`），字体放在它旁边：
`noto-color-emoji.ttf`（下载，按锁定的大小与 SHA-256 核对）与 `custom.ttf`（导入：至多 40 MB、
Android 能加载的 TrueType 或 OpenType 文件）。

| 成员 | 类型 | 含义 |
|---|---|---|
| `format_version` | int | 格式版本；本版本写 1，且从不降低更新的值 |
| `updated_utc_ms` | int | 写入时间，UTC 毫秒 |
| `style` | string：`system`、`noto`、`custom` | 键盘的 Emoji 面板如何绘制 Emoji；字体缺失的样式按系统字体绘制 |
| `custom_name` | string，至多 60 个字符 | 导入字体显示的名称 |

## 键盘记忆文件

键盘自己记住的东西（而不是用户设置的东西）存放在 `files/keyboard/memory.json`（`ime/KeyboardMemory.kt`）：
上次使用的模式；按 App 记住的上次使用的模式、为它固定的模式（快捷面板的"在此固定这个模式"，PLAN §2.3）
和在其中选择的中文字形、用户为它做的设置（不学习、按代码输入；"更多"面板，PLAN §10.10）；Emoji 历史（最近使用与每个的发送次数），以及按屏幕与方向记住的单手模式。每次变化后在后台线程经临时文件原子替换整份写入；键盘在启动时
读取一次并保存在内存中。

| 成员 | 类型 | 含义 |
|---|---|---|
| `format_version` | int | 格式版本；本版本写 1，且从不降低更新的值 |
| `updated_utc_ms` | int | 写入时间，UTC 毫秒 |
| `last_mode` | string | 在任何地方最后选择的模式（`mixed`、`chinese`、`japanese`、`english`） |
| `apps` | object | 按包名：`mode`（上次在其中使用的）、`pinned_mode`（为它固定的）、`script`（`chinese.script` 的值）、`incognito`（`true`：在其中什么都不学习、不记录，即"在此 App 中不学习"）与 `code`（`true`：它的普通文本框按代码输入框处理，即"在此 App 中按代码输入"；PLAN §10.10）；每项都可以缺省，后两项只在为 `true` 时写入 |
| `emoji.recent` | 字符串数组 | 从面板或其搜索发送的 Emoji，最新的在前，最多 32 个 |
| `one_handed` | object | 按屏幕与方向（`sw<最小宽度 dp>-portrait` 或 `-landscape`，PLAN §8.10）：`side`（`off`、`left`、`right`）与 `width_percent`（66–92，默认 82） |
| `emoji.uses` | object | 每个 Emoji 发送的次数（Emoji → 次数 ≥ 1），最多 200 个，先去掉用得最少的；发送两次及以上的列为"常用" |

- 只保存包名，从不保存输入的内容。在敏感输入框、直接输入的输入框和无痕模式下，不按 App 记录任何东西，
  也不记录 Emoji 历史（PLAN §14）；那里只会写入全局的 `last_mode`。
- 未知成员和本版本无法读取的值（更新版本的模式）在重写文件时保留，按缺省读取。不是 JSON 对象的文件会被
  移到 `memory.json.unreadable`，键盘从什么都不记得开始。
- 格式 1 之前的版本把同样的值存放在 SharedPreferences 中（`shared_prefs/ime.xml`：`mode`、`mode.<app>`、
  `script.<app>`；`shared_prefs/emoji_recents.xml`：`items`）。`memory.json` 不存在时从那里读取；第一次
  变化写出该文件，旧文件保持原样，因此覆盖安装的旧版本仍能读到它们。
- 清单把所有文件排除在 Android 备份与设备迁移之外（`data_extraction_rules.xml`）。

词库有自己的带版本文件（`files/dictionaries/user.json`、`state.json`），见 [dictionaries.md](dictionaries.md)。

## 已学习读法文件

混合模式从用户选过的候选中学到的内容保存在 `files/keyboard/learned.json`（`ime/MixedLearning.kt`），与设置
文件一样带版本：保留不认识的成员，不降低更新的格式版本，损坏的文件移到 `learned.json.unreadable`。

| 键 | 类型 | 含义 |
|---|---|---|
| `format_version` | int | 本版本写入 `1` |
| `updated_utc_ms` | long | 最后一次修改的时间，UTC 毫秒 |
| `readings` | list | 每条学到的读法一个对象 |
| 读法：`input` | string | 输入的字母，小写，不含空格 |
| 读法：`text` | string | 它们提交成的文字 |
| 读法：`count` | int | 被选中的次数 |
| 读法：`used_utc_ms` | long | 最后一次选中的时间，UTC 毫秒 |
| 读法：`recent_uses`、`lasting_uses` | number | 截至 `used_utc_ms` 的加权使用次数，一个衰减快，一个衰减慢；缺少任何一个，或不是大于等于 0 的数字（旧文件）时，两者都由 `count` 推算 |
| 读法：`rank` | string | 缺省，或用户的决定：`demoted`、`blocked`、`pinned` |
| `language_use` | object | 缺省，或每种语言写了多少：`long` 与 `recent`，各为三个计数（中文、日文、英文） |

混合模式的一次提交记录整个输入的读法；候选有多个片段时，还记录每个片段的读法。一次选择算多少、怎样衰减、怎样移动候选见
[personal-learning.md](personal-learning.md)。降低排序的读法
代价增加 3000，不再提供的读法永不出现，固定首选的读法始终排在最前。最多保留 2000 条，最弱且未被用户排序的
先被去掉。敏感输入框、要求不做个性化学习或提示文字写明是机密的输入框、无痕模式与首次解锁前不记录，此时引擎也不使用已学到的
内容。用退格撤销一次提交时，它的学习一起撤回。隐私 → 已学习的读法列出它们，可降低排序、不再提供、固定首选、
恢复默认与删除；隐私 → 清除学习数据清空该文件。文件是应用私有存储中的普通 JSON，不离开设备。

`language_use` 是混合模式对用户所写语言的了解（`ime/LanguageUse.kt`）。每次提交加一，按各片段的字母数分给它们
的语言；用户跳过另一种语言的首选时加二点五。加之前，`long` 每 300 次提交减半，`recent` 每 4 次减半。每次组合把
两者按 40 比 60 混合，再加上光标前至多 48 个字符的语言（至多占总数的 40%：假名及其所在句子的汉字算日文，其他汉字
算中文，拉丁字母的词算英文，越近的越重要）。最可能的语言在引擎中的权重为 0，其他语言的可能性每低一个 nat 就低
16 步（640 个单位），至多 60 步，所以没有语言会消失。这些计数遵守上面的规则：不学习的地方不记录，随读法一起撤回、
清除、导出与加密；导入时保留见得更多的一方。

开启 `privacy.learned_encrypted`（默认关闭，ADR-013）后，同样的 JSON 文本改为加密保存在
`files/keyboard/learned.kenc`，`learned.json` 被删除：

```text
offset  size  content
0       4     magic "KLRN"
4       1     container version (1)
5       12    AES-GCM IV, fresh for every write
17      n     AES-256-GCM ciphertext of the JSON text, 128-bit tag; AAD = bytes 0..4
```

- 密钥是 Android Keystore 中的 `kotomo_learned`（AES-256、GCM、无填充）；它从不离开 Keystore，所以键盘读取
  该文件时不需要用户做任何事。
- 磁盘上的形式以进程第一次读取读法时找到的文件为准；开关（以及键盘每次读到的已保存设置）会改变它。无论哪个
  方向，都先经临时文件与原子替换写出新文件，写入成功后才删除另一个；两个文件都在时读取较新的那个。关闭开关
  会写回 `learned.json` 并删除 `learned.kenc`。
- 容器版本更新的加密文件保持原样：不读取其中内容，本次运行也不写入任何内容。无法解密或解析的加密文件（密钥
  丢失、损坏）移到 `learned.kenc.unreadable`，读法从空开始。需要写入时 Keystore 给不出密钥，则跳过这次写入，
  磁盘上的文件保持不变。

隐私 → 已学习的读法还提供导出与导入。导出的是上面的 JSON 文本，从不加密（密钥不能离开设备），写到用户选择的
文件里。导入读取这样的文件（最大 4 MB）并合并：本机没有的读法被加入，双方都有的保留较晚使用的那份，最多保留
2000 条；不是这种格式的文件不改变任何内容。

### 下一个词

`files/next_words.tsv` 保存用户在什么之后输入了什么：每对一行，前面的文字、后面的文字与次数，用制表符分隔，最多
4000 对。格式不对的行会跳过。`privacy.learned_encrypted` 开启时改为 `files/next_words.kenc`，使用上面的容器与
同一把密钥。

## Direct Boot

首次解锁之前，键盘无法读取这些文件（凭据保护存储），也不读写键盘记忆。此时使用默认值，保存在设备保护存储中的一次性
文件里，每次都会删除；设备解锁后切换到用户的设置（[platform-notes.md](platform-notes.md)）。

## 隐私

该文件只保存在设置应用中做出的选择：不含输入的文字、候选或剪贴板内容。清单关闭了 Android 备份
（`allowBackup="false"`），因此该文件只留在本机。
