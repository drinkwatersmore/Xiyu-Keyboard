# settings/
> L2 | Parent: ../../../../../../../../AGENTS.md

- `About.kt` 版本与许可证页面
- `BackupPage.kt` 备份与恢复界面
- `ClipboardPage.kt` 剪贴板历史与不保留的应用
- `DictionariesPage.kt` 词典配置与导入
- `EmojiPage.kt` 用户自己的表情
- `EmojiStyleSection.kt` 表情样式包选择。示例只占一行，放不下时少放几个、缩小
- `HandwritingModels.kt` 手写模型下载与删除
- `Glass.kt` 透出并折射后面画面的玻璃。GlassScene 保存后面的画面，按系统版本依次用折射、模糊和加实的面色。潮汐的底色、反光和阴影也在折射着色器里画，边上没有白线。底栏用清水：几乎不染色，只压低后面特别亮的地方，外轮廓可随 Membrane 起伏并带一道膜壁
- `GlassChrome.kt` 每个设置页的外框：底色、标题、返回、固定的预览和页面推入。键盘弹出时滚动区变短。滚动后标题背后几乎遮住，只在标题行下淡出。标签栏在 TabBar
- `GlassScroll.kt` 处理列表惯性滚动、边界阻尼和回弹
- `GlassControls.kt` 开关、滑杆、分段、多选、按钮和输入框的手势与进度，形状由 ime 的 GlassParts 画
- `GlassDialog.kt` 全部对话框 GlassAlert。手机允许窗口模糊时半透明，否则加实
- `GlassMenu.kt` 从行尾当前值长出的菜单。由 Options 的 MenuRow 打开
- `KeyboardPreview.kt` 用真正的 KeyboardView 和 CandidateBar 做能按的预览，以及某个主题的静态缩略图
- `MainActivity.kt` 四个标签页的外壳与页面栈。KotomoTheme 按玻璃和明暗选 Material 3 配色，不改键盘的调色板
- `OptionPages.kt` 设置页的目录：每个标签页和子页有哪些选项。加一个选项只改这里
- `Options.kt` 选项的各种写法、它们的画法和全部选项的搜索。Cards 先摆首屏的卡片，其余每帧补一张
- `Pages.kt` 不能写成一条选项的内容：诊断、界面语言、学习记录、清除按钮、个人模型状态、回滚和隐私说明。清除学习数据失败时提示并可再试
- `Rows.kt` 卡片、分行、入口网格和排序列表。经典是划发丝线的整板，潮汐是一行一颗、互相粘连的水滴
- `RemoteAiSection.kt` 在线服务的地址、模型和密钥，以及哪些功能使用它。失败原因用界面语言说明
- `Settings.kt` 设置的数据模型、默认值与取值范围
- `SettingsFormat.kt` 偏好文件编解码。旧主题名字在这里换成两种玻璃和明暗
- `SettingsStore.kt` 偏好存储与主题同步。本机训练授权不参与备份。启动时清掉已删除的 AI 排序留下的模型
- `SyncSection.kt` 同步配置
- `TabBar.kt` 浮在页面上的标签栏和搜索，只管画和手势。滚动时缩小，按住可拖着选中滴换标签。潮汐的外轮廓是一张跟着选中滴起伏的膜（ime 的 Membrane）
- `TabTrack.kt` 选中的水珠怎么走：粘住、拉长、弹过去，被途经的格子挡一下，在哪漏下小水滴。只有潮汐有这些阻力。键盘的 ToolbarGlass 也用它
- `ThemeEditor.kt` 两个真键盘缩略图选玻璃，经典另有四个缩略图选背景样式，另选颜色和背景图，保存与导入导出主题。明暗是 OptionPages 里的普通选项
- `ThemeLibrary.kt` 两种内置玻璃、保存的主题和各输入模式的主题。旧标识落在两种玻璃之一
- `Themes.kt` 两种玻璃、明暗、经典背景样式、旧主题名字的换算，以及主题文件编解码与原子写入
- `TranslationModels.kt` 本地翻译模型下载与删除

[PROTOCOL]: Update this header on change, then check AGENTS.md
