// [INPUT]: 接收同组候选和光标前后文。
// [OUTPUT]: 校验撤销序号，委托原生引擎更新和导出学习表。
// [POS]: 只使用 Mitsu 的排序接口，不从词典生成候选。
// [PROTOCOL]: Update this header on change, then check AGENTS.md
#include "context_order.h"
#include <atomic>

namespace kotomo::context {

std::vector<unsigned> ContextOrder::Rank(std::string_view raw, const std::vector<std::string>& words,
                                         std::string_view left, std::string_view right) {
  return engine_.rerank(raw, words, left, right, true);
}

std::uint64_t ContextOrder::Train(std::string_view raw, std::string_view chosen, std::string_view other,
                         std::string_view left, std::string_view right) {
  pending_ = 0;
  // 同一进程重开会话后也不能复用旧序号。
  static std::atomic<std::uint64_t> serial{0};
  if (engine_.trainSelection(raw, chosen, other, left, right))
    pending_ = serial.fetch_add(1, std::memory_order_relaxed) + 1;
  return pending_;
}

bool ContextOrder::Undo(std::uint64_t commit) {
  if (!commit || pending_ != commit) return false;
  pending_ = 0;
  return engine_.undoLastSelection();
}

std::string ContextOrder::WithoutWord(std::string_view word) {
  pending_ = 0;
  engine_.forgetSentence(word);
  return engine_.snapshot();
}

void ContextOrder::Restore(std::string_view data) {
  if (data.empty()) engine_.forget();
  else engine_.restore(data);
  pending_ = 0;
}

}  // namespace kotomo::context
