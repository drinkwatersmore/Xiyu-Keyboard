// [INPUT]: 读取主机测试构造的候选和学习样本。
// [OUTPUT]: 按 ID 输出完整排列、耗时、学习命中与峰值工作集。
// [POS]: 只用产品 ContextOrder，不链接 JNI 或 Android。
// [PROTOCOL]: Update this header on change, then check AGENTS.md
#include "context_order.h"
#include <algorithm>
#include <chrono>
#include <fstream>
#include <iostream>
#include <sstream>
#include <stdexcept>
#include <windows.h>
#include <psapi.h>

using namespace std;
using kotomo::context::ContextOrder;
using Row = vector<string>;

/// 保留空的右文列。
vector<Row> Read(const char* path) {
  ifstream file(path);
  vector<Row> rows;
  for (string line; getline(file, line);) {
    istringstream in(line);
    rows.emplace_back();
    for (string cell; getline(in, cell, '\t');) rows.back().push_back(cell);
  }
  if (rows.empty()) throw runtime_error(path);
  return rows;
}

/// 首次预热记录排列，后续只计原生调用并核对一致性。
void Replay(ContextOrder& order, const Row& row) {
  Row words(row.begin() + 4, row.end());
  vector<unsigned> expected;
  cout << row[0];
  for (int i = 0; i <= 20; ++i) {
    auto start = chrono::steady_clock::now();
    auto result = order.Rank(row[1], words, row[2], row[3]);
    auto ns = chrono::duration_cast<chrono::nanoseconds>(chrono::steady_clock::now() - start);
    if (i == 0) {
      expected = result;
      cout << '\t';
      for (auto index : result) cout << index << ',';
    } else {
      if (result != expected) throw runtime_error(row[0]);
      cout << '\t' << ns.count();
    }
  }
  cout << '\n';
}

/// 交替学习两个同音姓名，重载快照后测原句和改写。
void Learn(ContextOrder& order, const vector<Row>& rows) {
  for (const auto& r : rows)
    for (int i = 0; i < 5; ++i)
      for (int j : {0, 1}) order.Train(r[1], r[2+j], r[3-j], r[4+j*2], "");
  auto profile = order.Snapshot();
  order.Restore("");
  order.Restore(profile);
  for (const auto& r : rows)
    for (int j : {0, 1})
      for (int k : {0, 1}) {
        auto result = order.Rank(r[1], {r[2], r[3]}, r[4+j*2+k], "");
        cout << r[0] << '-' << j << '-' << k << '\t' << result.at(0) << '\n';
      }
}

/// 在学习前采集进程峰值，排除训练快照的影响。
int main(int argc, char** argv) {
  if (argc != 4) return 2;
  ContextOrder order(argv[1]);
  for (const auto& row : Read(argv[2])) Replay(order, row);
  PROCESS_MEMORY_COUNTERS counters{};
  if (!GetProcessMemoryInfo(GetCurrentProcess(), &counters, sizeof counters)) return 3;
  cout << "peak\t" << counters.PeakWorkingSetSize << '\n';
  Learn(order, Read(argv[3]));
}
