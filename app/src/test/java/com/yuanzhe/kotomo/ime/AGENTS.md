# ime/ 主机测试
> L2 | Parent: ../../../../../../../../AGENTS.md

- `CandidatesTest.kt` 候选映射、日文注音与表情插入后的对齐
- `ContextOrderTest.kt` 按前后文换位：哪些词能动、动到哪里，假名、学过的词和序号保持不变
- `ContextSenseTest.kt` 验证过期、超时、损坏排列、密文迁移、认证失败保护、删词和清空时移除旧副本
- `ConversionCorpusTest.kt` 转换语料
- `CorrectionsTest.kt` 整词改选、词对撤销和普通删除的识别边界
- `DeleteBuzzPlanTest.kt` 功能键触感、连打和长脉冲间隔
- `EmojiExtrasTest.kt` 表情收藏与组合
- `EmojiIndexTest.kt` 表情索引
- `EmojiStyleTest.kt` 样式包校验
- `FieldEditsTest.kt` 用拒绝写入的假连接验证整句、前缀和恢复三种编辑报告的结果
- `FieldsTest.kt` 输入字段分类
- `FuzzyRimeTest.kt` 模糊拼音引擎集成
- `FuzzyTest.kt` 模糊拼音规则
- `GlassLayoutTest.kt` 格子的邻居、候选分行、瀑布流的上下关系、工具栏水滴的尾巴和一组水滴的外框；哪些背景要排帧、更多工具首屏的行高、“提交到第几段”
- `HardKeysTest.kt` 物理键
- `HotWordsTest.kt` 验证榜单解析、全拼反查和候选去重
- `IdiomsTest.kt` 成语补全
- `InflectionTest.kt` 日语活用
- `InkLangTest.kt` 手写语言
- `KanjiScriptTest.kt` 汉字转换
- `IconSwayTest.kt` 工具栏图标被手指下的水滴吸住、放大，水滴走后弹回停稳
- `MeltTest.kt` 工具栏手指水滴何时化进膜里、何时冒出来
- `MembraneTest.kt` 膜包得住水珠、弹回后停稳、卡顿后不弹飞，以及水尾连成一条
- `KeyMotionTest.kt` 水光漂移、停手后背景变慢、经典回弹、潮汐压扁拉长与缩回、空格水波、长按选单和候选栏中途折返
- `KeySoundTest.kt` 按键音
- `LanguageUseTest.kt` 中日英权重估计
- `LatencyStatsTest.kt` 延迟分位数
- `LayoutTest.kt` 键位布局与命中区域
- `LearningDataTest.kt` 学习数据清理，以及删不掉、读不出目录、写不进时如实报告，重试强制落盘
- `MemoryFormatTest.kt` 应用偏好格式
- `MixedLearningTest.kt` 混合输入学习
- `PreeditTest.kt` 候选栏上方的拼写行
- `PcTest.kt` 远程键盘
- `PopupPlaceTest.kt` 弹出层依次试上下、旁边，最后留在面板里，不盖住原来的格子
- `PostureTest.kt` 折叠屏与窗口尺寸，底部空间在高度预算里只扣一次
- `PredictionsTest.kt` 跨输入框联想隔离、延迟回调与词对记忆，删不掉时报告失败，退格恢复只撤这一次的词对
- `PunctuationTest.kt` 标点
- `QuickInputTest.kt` 快捷输入
- `RegionalTest.kt` 地区用词
- `RomajiTest.kt` 罗马字
- `ShiftStateTest.kt` 大写切换
- `SpeechModelTest.kt` 语音文本清理
- `TextWordsTest.kt` 光标移动
- `VoiceLangTest.kt` 语音语言
- `WindowFitTest.kt` 键盘下方留白与重新上报高度

- `PersonalRankTest.kt` 验证本机训练、按提交序号撤回样本、隔离、模型回滚和清除。

[PROTOCOL]: Update this header on change, then check AGENTS.md
