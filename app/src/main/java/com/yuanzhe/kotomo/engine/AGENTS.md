# engine/
> L2 | Parent: ../../../../../../../../AGENTS.md

各原生库的 Kotlin 外观。每个库只由一个类调用，都不是线程安全的。

- `ContextOrder.kt` libkotomo_context.so：仅在打开会话时加载。按提交序号撤销学习，原生删词后导出快照，重排主引擎候选，不产生候选。ime/ContextSense 的线程独占
- `Core.kt` libkotomo_core.so：混合输入协调层，每键跨一次 JNI。它从另外三个引擎的库取函数表
- `English.kt` libkotomo_english.so：英文纠错、补全与下一个词
- `Mozc.kt` libkotomo_mozc.so：日文转换与固定片段的整句转换，不学习
- `Rime.kt` libkotomo_rime.so：中文转换。全进程一个会话，Core 与中文模式共用
- `Snapshot.kt` 解码 Core 返回的快照，并判断哪次更新较新

除 ContextOrder 外都只在引擎线程上调用。

[PROTOCOL]: Update this header on change, then check AGENTS.md
