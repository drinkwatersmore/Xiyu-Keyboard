// [INPUT]: 依赖 Mitsu 的独立会话和四个模型。
// [OUTPUT]: 重排、训练、按提交序号撤销和原生删词。
// [POS]: 由 JNI 独占，原始上下文不落盘。
// [PROTOCOL]: Update this header on change, then check AGENTS.md
#pragma once

#include <cstdint>
#include "mitsu.hpp"

namespace kotomo::context {

/// 串行访问。提交序号属于当前会话，不导出到快照。
class ContextOrder {
 public:
  /// 打开模型。失败时由 JNI 隔离异常。
  explicit ContextOrder(const std::string& path) : engine_(path) {}

  /// 只返回输入序号的排列。
  std::vector<unsigned> Rank(std::string_view raw, const std::vector<std::string>& words,
                             std::string_view left, std::string_view right);
  /// 仅为有效点选返回非零提交序号。
  std::uint64_t Train(std::string_view raw, std::string_view chosen, std::string_view other,
             std::string_view left, std::string_view right);
  /// 过期请求不得消耗新提交的撤销点。
  bool Undo(std::uint64_t commit);
  /// 清除排序比较组和同词记忆，重新生成校验头。
  std::string WithoutWord(std::string_view word);
  /// 导出排序记录，由应用加密。
  std::string Snapshot() const { return engine_.snapshot(); }
  /// 导入解密后的记录。空串清除全部学习。
  void Restore(std::string_view data);
  /// 丢弃会话缓存和撤销记录。
  void Forget() { engine_.resetInput(); pending_ = 0; }

 private:
  mitsu::Engine engine_;
  std::uint64_t pending_ = 0;
};

}  // namespace kotomo::context
