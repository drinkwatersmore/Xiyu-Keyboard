# core/context/
> L2 | Parent: ../../AGENTS.md

- CMakeLists.txt 在构建目录给 Mitsu 0.7.0 应用 patches/mitsu 的补丁。只编译排序库。
- context_order.h 声明单线程会话。调用方负责读写加密文件。
- context_order.cc 用 rerank 重排外部候选。用 trainSelection 学习已上屏的点选，按提交序号撤销，原生删词并导出。
- context_order_test.cc 独立验证姓名学习、撤销、LRU、重启和清除。
- jni/context_jni.cc 传递 UTF-8 字节、序号和快照。异常返回空结果。
- jni/exports.map 只导出 JNI 入口。

[PROTOCOL]: Update this header on change, then check AGENTS.md
