// [INPUT]: 四个只读模型。只使用合成测试输入。
// [OUTPUT]: 确认同音词排序、旧版导入、删词重开、按序号撤销、快照、LRU 和清除。
// [POS]: 独立原生测试程序，不链接到输入法。
// [PROTOCOL]: Update this header on change, then check AGENTS.md
#include "context_order.h"
#include <cassert>
#include <chrono>
#include <iostream>

/// 生成唯一的字母拼写。
std::string Key(int i) {
  return std::string("k") + char('a' + i / 26) + char('a' + i % 26);
}

using kotomo::context::ContextOrder;

/// 验证删除覆盖不同拼写、对照组和历史版本留下的第二张表。
void deletion(const char* assets) {
  mitsu::Engine legacy(assets);
  legacy.learn("abc", "删除词");
  legacy.learn("def", "删除词");
  legacy.learn("xyz", "保留词");
  ContextOrder order(assets);
  order.Restore(legacy.snapshot());
  assert(order.Train("abc", "删除词", "对照甲", "左", ""));
  assert(order.Train("def", "对照乙", "删除词", "右", ""));
  auto id = order.Train("xyz", "保留词", "另一词", "左", "");
  auto kept = order.WithoutWord("删除词");
  assert(!order.Undo(id) && kept.starts_with("@mitsu7\t"));
  assert(kept.find("删除词") == std::string::npos && kept.find("对照") == std::string::npos);
  assert(kept.find("保留词") != std::string::npos && kept.find("@rank1\txyz\t") != std::string::npos);
  ContextOrder reboot(assets);
  reboot.Restore(kept);
  assert(reboot.Snapshot() == kept);
  assert(reboot.WithoutWord("保留词").empty());
  order.Restore(reboot.Snapshot());
  assert(order.Snapshot().empty());
}

/// 旧序号不能消费新撤销点；切换输入框和拒绝训练必须失效。
void tokens(const char* assets) {
  ContextOrder a(assets);
  auto first = a.Train("aaa", "B", "A", "", "");
  auto before = a.Snapshot();
  auto second = a.Train("bbb", "D", "C", "", "");
  assert(first && second && first != second && !a.Undo(first) && !a.Undo(0));
  assert(a.Undo(second) && a.Snapshot() == before && !a.Undo(second));
  auto third = a.Train("ccc", "F", "E", "", "");
  a.Forget();
  assert(!a.Undo(third));
  auto fourth = a.Train("ddd", "H", "G", "", "");
  assert(!a.Train("abc", "123", "A", "", "") && !a.Undo(fourth));
  ContextOrder b(assets);
  auto fresh = b.Train("zzz", "B", "A", "", "");
  assert(!b.Undo(first) && b.Undo(fresh));
  auto last = a.Train("ddd", "H", "G", "", "");
  a.Restore(before);
  assert(!a.Undo(last));
}

/// 从参数指定的目录加载模型，不读写用户文件。
int main(int argc, char** argv) {
  assert(argc == 2);
  kotomo::context::ContextOrder order(argv[1]);
  const std::vector<std::string> names{"林栩澄", "林许橙"};
  assert(order.Rank("hua", {"花", "话"}, "他说的", "").front() == 1);
  assert(order.Rank("linxucheng", names, "联系人", "").front() == 0);
  auto id = order.Train("linxucheng", names[1], names[0], "联系人", "");
  assert(order.Rank("linxucheng", names, "联系人", "").front() == 1);
  auto data = order.Snapshot();
  assert(data.find("联系人") == std::string::npos);
  assert(order.Undo(id));
  assert(order.Snapshot().empty());
  deletion(argv[1]);
  tokens(argv[1]);
  order.Restore(R"legacy(@rank1	linxucheng	林栩澄	0 -0.214499995 441294052 -0.487499982 
@rank1	linxucheng	林许橙	0 0.214499995 441294052 0.487499982 
)legacy");
  assert(order.Snapshot().starts_with("@mitsu7\t"));
  assert(order.Rank("linxucheng", names, "联系人", "").front() == 1);
  order.Restore(data);
  assert(order.Rank("linxucheng", names, "联系人", "").front() == 1);
  order.Restore("");
  for (int i = 0; i < 224; ++i) order.Train(Key(i), names[1], names[0], "联系人", "");
  order.Rank(Key(0), names, "联系人", "");
  order.Restore(order.Snapshot());
  order.Train("aaa", names[1], names[0], "联系人", "");
  order.Train("zzz", names[1], names[0], "联系人", "");
  assert(order.Rank(Key(0), names, "联系人", "").front() == 1);
  assert(order.Rank(Key(1), names, "联系人", "").front() == 0);
  assert(order.Rank("aaa", names, "联系人", "").front() == 1);
  order.Restore("");
  assert(order.Snapshot().empty());
  using Clock = std::chrono::steady_clock;
  long long worst = 0;
  for (int i = 0; i < 2000; ++i) {
    auto begin = Clock::now();
    auto result = order.Rank("hua", {"花","华","画","话","化","滑","划","桦","哗","猾","骅","嬅"}, "他说的", "");
    assert(result.size() == 12);
    worst = std::max<long long>(worst, std::chrono::duration_cast<std::chrono::microseconds>(Clock::now() - begin).count());
  }
  std::cout << "PASS native context; 2000 calls max_us=" << worst << std::endl;
}
