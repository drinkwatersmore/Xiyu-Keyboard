// Builds the 9-key spelling model `t9.bin` (core/mixed/t9_model.h) from the compiled librime table
// of luna_pinyin and the English binary dictionary, on the host:
//
//   kotomo_t9_build <luna_pinyin.table.bin> <main_en_us.dict> <out t9.bin>
//
// Chinese: every syllable sequence of the table (one word or phrase, up to the table's longest),
// with the summed weight of the words spelled so, keyed by its keypad digits (nihao → 64426);
// multi-syllable sequences also by the digits of their initials (zhongguo → 94, the abbreviation).
// English: every word of the dictionary that is letters only, lower-cased, with its probability,
// keyed by its digits (hello → 43556). Possibly offensive words are left out.
//
// Notes: reads librime's table through its own classes, walking the index from the table's
// metadata (the mapped file's start); the output is build output, never committed.

#include <algorithm>
#include <cmath>
#include <cstdint>
#include <cstdio>
#include <filesystem>
#include <fstream>
#include <map>
#include <string>
#include <unordered_map>
#include <vector>

#include <rime/dict/table.h>

#include "defines.h"
#include "dictionary/property/word_attributes.h"
#include "dictionary/structure/dictionary_structure_with_buffer_policy_factory.h"
#include "t9_model.h"

namespace {


/// Adds `b` to `a` in log space.
double LogAdd(double a, double b) {
  if (a < b) std::swap(a, b);
  return a + std::log1p(std::exp(b - a));
}

struct Collected {
  std::unordered_map<std::string, double> zh;  // pinyin with apostrophes → log weight (summed)
};

/// Walks one entry list of the table.
template <typename Entries>
void AddEntries(const Entries& entries, const std::vector<std::string>& syllables,
                const std::vector<int>& code, Collected* out) {
  if (entries.size == 0) return;
  std::string spelling;
  for (size_t i = 0; i < code.size(); ++i) {
    if (code[i] < 0 || static_cast<size_t>(code[i]) >= syllables.size()) return;
    if (i) spelling.push_back('\'');
    spelling += syllables[code[i]];
  }
  for (size_t i = 0; i < entries.size; ++i) {
    const double w = entries.at[i].weight;
    auto [it, fresh] = out->zh.try_emplace(spelling, w);
    if (!fresh) it->second = LogAdd(it->second, w);
  }
}

void WalkTrunk(rime::table::TrunkIndex* trunk, int level, const std::vector<std::string>& syllables,
               std::vector<int>* code, Collected* out);

void WalkTail(rime::table::TailIndex* tail, const std::vector<std::string>& syllables,
              std::vector<int>* code, Collected* out) {
  for (size_t i = 0; i < tail->size; ++i) {
    const rime::table::LongEntry& long_entry = tail->at[i];
    std::vector<int> full = *code;
    for (size_t k = 0; k < long_entry.extra_code.size; ++k) full.push_back(long_entry.extra_code.at[k]);
    struct One {
      size_t size = 1;
      const rime::table::Entry* at;
    } one{1, &long_entry.entry};
    AddEntries(one, syllables, full, out);
  }
}

void WalkTrunk(rime::table::TrunkIndex* trunk, int level, const std::vector<std::string>& syllables,
               std::vector<int>* code, Collected* out) {
  for (size_t i = 0; i < trunk->size; ++i) {
    rime::table::TrunkIndexNode& node = trunk->at[i];
    code->push_back(node.key);
    AddEntries(node.entries, syllables, *code, out);
    if (node.next_level) {
      if (level == 2) {
        WalkTrunk(&node.next_level->trunk(), 3, syllables, code, out);
      } else {
        WalkTail(&node.next_level->tail(), syllables, code, out);
      }
    }
    code->pop_back();
  }
}

/// The table with its mapped bytes reachable, so the index can be walked from the metadata.
struct OpenTable : rime::Table {
  using rime::Table::Table;
  rime::table::Metadata* Metadata() const { return reinterpret_cast<rime::table::Metadata*>(address()); }
};

/// One record before it is written: digits, value and cost.
struct Record {
  std::string key, value;
  uint16_t cost;
};


}  // namespace

int main(int argc, char** argv) {
  if (argc != 4) {
    std::fprintf(stderr, "usage: kotomo_t9_build <luna_pinyin.table.bin> <main_en_us.dict> <out>\n");
    return 2;
  }
  // Chinese.
  OpenTable table{rime::path(argv[1])};
  if (!table.Load()) {
    std::fprintf(stderr, "cannot load %s\n", argv[1]);
    return 1;
  }
  rime::Syllabary syllabary;
  if (!table.GetSyllabary(&syllabary)) {
    std::fprintf(stderr, "no syllabary\n");
    return 1;
  }
  std::vector<std::string> syllables(syllabary.begin(), syllabary.end());
  Collected collected;
  rime::table::HeadIndex* head = table.Metadata()->index.get();
  for (size_t id = 0; id < head->size; ++id) {
    std::vector<int> code{static_cast<int>(id)};
    rime::table::HeadIndexNode& node = head->at[id];
    AddEntries(node.entries, syllables, code, &collected);
    if (node.next_level) WalkTrunk(&node.next_level->trunk(), 2, syllables, &code, &collected);
  }
  double best = -1e9;
  for (const auto& [spelling, w] : collected.zh) best = std::max(best, w);
  std::vector<Record> zh, abbr, en;
  // The weight most phrases without a frequency of their own have: the floor of the table.
  std::map<long, size_t> histogram;
  for (const auto& [spelling, w] : collected.zh) ++histogram[std::lround((best - w) * kotomo::mixed::kT9CostPerNat)];
  const long floor = std::max_element(histogram.begin(), histogram.end(),
                                      [](const auto& a, const auto& b) { return a.second < b.second; })->first;
  for (const auto& [spelling, w] : collected.zh) {
    // Only spellings of real pinyin letters (the syllabary also holds a few symbols).
    if (!std::all_of(spelling.begin(), spelling.end(), [](char c) { return (c >= 'a' && c <= 'z') || c == '\''; })) continue;
    const double nats = best - w;
    const auto cost = static_cast<uint16_t>(std::min(65535.0, std::round(nats * kotomo::mixed::kT9CostPerNat)));
    const int count = 1 + static_cast<int>(std::count(spelling.begin(), spelling.end(), '\''));
    // Long phrases without a frequency spell little that their parts do not: left out.
    if (count >= 4 && cost >= floor) continue;
    if (count > 6) continue;
    zh.push_back({kotomo::mixed::T9Key(spelling, false), spelling, cost});
    // The abbreviation (initials only) of the more common sequences of two to four syllables.
    if (count >= 2 && count <= 4 && cost < floor - 100) abbr.push_back({kotomo::mixed::T9Key(spelling, true), spelling, cost});
  }
  // English.
  auto policy = latinime::DictionaryStructureWithBufferPolicyFactory::newPolicyForExistingDictFile(
      argv[2], 0, static_cast<int>(std::filesystem::file_size(argv[2])), false);
  if (!policy) {
    std::fprintf(stderr, "cannot open %s\n", argv[2]);
    return 1;
  }
  std::map<std::string, int> words;
  int token = 0;
  int points[MAX_WORD_LENGTH];
  do {
    int length = 0;
    token = policy->getNextWordAndNextToken(token, points, &length);
    if (length <= 0 || length > 24) continue;
    std::string word;
    bool letters = true;
    for (int i = 0; i < length && letters; ++i) {
      int c = points[i];
      if (c >= 'A' && c <= 'Z') c += 'a' - 'A';
      if (c < 'a' || c > 'z') letters = false;
      word.push_back(static_cast<char>(c));
    }
    if (!letters) continue;
    std::vector<int> original(points, points + length);
    const int id = policy->getWordId(latinime::CodePointArrayView(original), false);
    if (id == NOT_A_WORD_ID) continue;
    const auto attributes = policy->getWordAttributesInContext(latinime::WordIdArrayView(), id, nullptr);
    if (attributes.isNotAWord() || attributes.isBlacklisted() || attributes.isPossiblyOffensive()) continue;
    int& p = words[word];
    p = std::max(p, attributes.getProbability());
  } while (token != 0);
  for (const auto& [word, probability] : words) {
    if (word.size() < 1) continue;
    const auto cost = static_cast<uint16_t>((255 - std::clamp(probability, 0, 255)) * kotomo::mixed::kT9EnglishCostPerStep);
    en.push_back({kotomo::mixed::T9Key(word, false), word, cost});
  }
  auto sources = [](const std::vector<Record>& records) {
    std::vector<kotomo::mixed::T9Source> out;
    out.reserve(records.size());
    for (const Record& r : records) out.push_back({r.value, r.cost});
    return out;
  };
  const std::string model = kotomo::mixed::BuildT9Model(sources(zh), sources(abbr), sources(en));
  std::ofstream out(argv[3], std::ios::binary);
  out.write(model.data(), static_cast<std::streamsize>(model.size()));
  if (!out) {
    std::fprintf(stderr, "cannot write %s\n", argv[3]);
    return 1;
  }
  std::printf("floor %ld; ", floor);
  std::printf("chinese %zu, abbreviations %zu, english %zu: %zu bytes\n", zh.size(), abbr.size(), en.size(),
              model.size());
  return 0;
}
