// The 9-key spelling model (`t9.bin`, built by tools/build_t9.cc): which letter spellings a run
// of keypad digits may stand for, and how likely each is. Chinese pinyin sequences (words and
// phrases of librime's dictionary), their abbreviations by initials, and English words, each
// keyed by its digits (abc 2, def 3, ghi 4, jkl 5, mno 6, pqrs 7, tuv 8, wxyz 9).
//
// Layout (little-endian): a T9Header, then the Chinese, abbreviation and English T9Records, each
// array sorted by key and then cost, then one blob that holds the spellings. A record's key is not
// stored: it is the digits of its spelling's letters (Chinese, English) or of its syllables'
// initials (abbreviations).

#ifndef KOTOMO_CORE_MIXED_T9_MODEL_H_
#define KOTOMO_CORE_MIXED_T9_MODEL_H_

#include <cstdint>
#include <cstring>
#include <memory>
#include <string>
#include <string_view>
#include <vector>

namespace kotomo::mixed {

inline constexpr char kT9Magic[4] = {'K', 'T', '9', 'M'};
inline constexpr uint32_t kT9Version = 2;
/// The model's costs are hundredths of a natural log unit of probability.
inline constexpr double kT9CostPerNat = 100.0;
/// One step of the English dictionary's 0–255 probability, in model cost units.
inline constexpr int kT9EnglishCostPerStep = 6;

struct T9Header {
  char magic[4];
  uint32_t version;
  uint32_t chinese;        // records of pinyin sequences
  uint32_t abbreviations;  // records of the same sequences keyed by their initials
  uint32_t english;        // records of English words
  uint32_t blob;           // bytes of the blob after the records
};

struct T9Record {
  uint32_t value;     // offset of the spelling in the blob (pinyin with apostrophes, or a word)
  uint16_t size;      // its bytes
  uint16_t cost;      // lower is likelier; 0 is the most likely entry of its table
};
static_assert(sizeof(T9Record) == 8);

/// The digits a record is keyed by: of every letter of `spelling`, or with `initials` of the
/// first letter of each syllable only.
std::string T9Key(std::string_view spelling, bool initials);

/// The keypad digit of a lower-case letter ('2'…'9'), or 0 for anything else.
constexpr char T9Digit(char c) {
  constexpr const char* kKeys = "22233344455566677778889999";
  return c >= 'a' && c <= 'z' ? kKeys[c - 'a'] : 0;
}

/// Holds one entry given to BuildT9Model.
struct T9Source {
  std::string spelling;  // pinyin with apostrophes, or an English word
  uint16_t cost = 0;
};

/// Writes a model: each table sorted by key, then cost, every spelling stored once.
/// Inputs: `abbreviations` hold full pinyin spellings; they are keyed by their initials.
std::string BuildT9Model(std::vector<T9Source> chinese, std::vector<T9Source> abbreviations,
                         std::vector<T9Source> english);

/// Holds one entry found in the model.
struct T9Entry {
  std::string digits;
  std::string_view spelling;  // pinyin with apostrophes between syllables, or an English word
  int cost = 0;
};

/// The loaded model; read-only after Load, so one instance serves the engine thread.
class T9Model {
 public:
  /// Reads the model from `bytes` (the whole file).
  /// Returns: nullptr when it is not a model of this version or is cut short.
  static std::unique_ptr<T9Model> Load(std::string bytes);

  enum class Table { kChinese = 0, kAbbreviation = 1, kEnglish = 2 };

  /// The entries of `table` whose digits are exactly `digits`, likeliest first, at most `limit`.
  std::vector<T9Entry> Exact(Table table, std::string_view digits, size_t limit) const;

  /// The entries of `table` whose digits begin with `digits` and are longer, likeliest first,
  /// at most `limit`; scans at most `scan` entries of the range.
  std::vector<T9Entry> Prefixed(Table table, std::string_view digits, size_t limit, size_t scan = 4096) const;

  size_t Size(Table table) const { return count_[static_cast<int>(table)]; }

  /// The single pinyin syllables whose digits begin with `digits` and are longer (an unfinished
  /// syllable at the end of the input: 4 → ha, hai, gao…), likeliest first, at most `limit`.
  std::vector<T9Entry> Unfinished(std::string_view digits, size_t limit) const;

  /// The single pinyin syllables spelled exactly by `digits`, likeliest first.
  std::vector<T9Entry> Syllables(std::string_view digits) const;

 private:
  T9Model() = default;
  T9Entry At(Table table, size_t i) const;
  std::pair<size_t, size_t> Range(Table table, std::string_view digits, bool prefix) const;

  std::string bytes_;
  std::vector<T9Entry> syllables_;  // the one-syllable Chinese entries, likeliest first
  const T9Record* records_[3] = {nullptr, nullptr, nullptr};
  size_t count_[3] = {0, 0, 0};
  const char* blob_ = nullptr;
  size_t blob_size_ = 0;
};

}  // namespace kotomo::mixed

#endif  // KOTOMO_CORE_MIXED_T9_MODEL_H_
