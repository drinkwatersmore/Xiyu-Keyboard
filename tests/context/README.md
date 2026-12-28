# Windows x64 原生重排回放

在仓库根目录用 PowerShell 运行。需要 Python 3.12、Git 和 Zig 0.14.1。
本机有 Codex 随附的 Git 和 Python。未找到 Git Bash，WSL 未安装发行版。
Android SDK 有 CMake 3.22.1 和 Ninja。产品 CMake 目标使用 Android JNI 和 ELF 链接参数。
此处用 Zig 的 Clang/MinGW 编译 C++20 `-O2`，不依赖 Gradle、手机或 APK。

```powershell
$py = "$HOME/.cache/codex-runtimes/codex-primary-runtime/dependencies/python/python.exe"
& $py -m pip install --target build/context-host/tools ziglang==0.14.1
& $py -B tests/context/run.py
```

首条安装命令只执行一次。另需本机提供的 `Mitsu070/Mitsu/tests/{blind,transfer}.tsv`。
运行器校验两份冻结文件的 SHA-256。它不把外部题库放进发行包。
`build/context-host/070/` 保存生成的输入、可执行文件、`results.tsv`、`summary.tsv`、`changes.tsv`。
只在构建目录应用 0.7 的仅排序训练 补丁。另运行产品 `context_order_test.cc`，保留断言。
原生测试导入 0.6 合成记录。测试删词重开、提交序号、拒绝训练和输入重置。
`baseline.tsv` 冻结 0.7.0 无搭配表修正版的 484 条结果。`summary.tsv` 记录主机测量。

- T：按 ID 从 `tests/conversion/baseline.tsv` 读取显示顺序，从 `corpus.tsv` 取模式和拼写。
  `prompts.tsv` 为每种模式选六个样本，加上人工左右文和一个目标。
  回放原显示列表，含原文与表情。快照不含语言和跨度，不能复原应用分组。
- B001–B300：`blind.tsv` 行号。Z 中文，J 日文。候选由 Mitsu 词频代理提供，非汐语引擎。
  题库参与过新版评估，非独立盲测。不得与 T 合并推算准确率。
- L01–L40：`transfer.tsv` 行号。后缀依次是目标下标、原句 0 或换说法 1。
  每组交替训练两种点选各五次，清空再导入快照。二选一只看首位。
  未找到此前手机的 154 句、28 条学习题或评估脚本。此处不复现该成绩。

名次从 1 开始。T/B 的 `indices` 是从 0 开始的完整排列，L 只保存首项下标。
`changes.tsv` 对照此处的 `baseline.tsv`。正差表示名次回退，零表示只改其他项。
每题先预热一次，连续计时 20 次，验证排列一致。耗时只含 `ContextOrder::Rank`。
按模式取最近秩 p50、p99 和最大值。工作集是同一进程学习前的峰值，不按模式相加。
Windows 用堆副本模拟只读映射。耗时和内存不能外推到手机。
不测 JNI、Kotlin 分组、排队、个人模型叠加和候选绘制。
