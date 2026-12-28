# tests/context/
> L2 | Parent: ../../AGENTS.md

- README.md 说明样本来源、运行命令和测量边界。
- prompts.tsv 给转换基线的显示列表补充左右文和唯一目标。
- run.py 校验冻结题，编译主机程序，按 ID 对照名次。
- replay.cc 调用产品 ContextOrder，测量排序与学习。
- sys/mman.h 在 Windows 上模拟只读模型映射。
- baseline.tsv 保存 0.7.0 逐题名次与排列。
- summary.tsv 保存 0.7.0 首位、前三、耗时和峰值工作集。

[PROTOCOL]: Update this header on change, then check AGENTS.md
