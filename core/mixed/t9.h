// The 9-key decoder's first half (PLAN.md §10.9, Mixed 9-key): which letters a run of keypad keys
// was most likely meant as. Each key 2–9 stands for its three or four letters; the person's own
// letters (a syllable chosen on the pinyin column) and apostrophes stay as typed. A Viterbi
// search over the keys joins words and syllables of the three languages — pinyin sequences and
// their initials from the spelling model (t9_model.h), English words, and romaji whose kana are a
// word of Mozc's dictionary — and returns the likeliest whole spellings. The coordinator then
// converts each spelling as if it had been typed on the letter keys (session.cc), so the 9-key
// layout shares every dictionary, cost and learned choice of the letter layout.

#ifndef KOTOMO_CORE_MIXED_T9_H_
#define KOTOMO_CORE_MIXED_T9_H_

#include <cstdint>
#include <string>
#include <string_view>
#include <unordered_map>
#include <vector>

#include "engines.h"
#include "options.h"
#include "snapshot.h"
#include "t9_model.h"

namespace kotomo::mixed {

/// Holds one spelling of a run of keys.
struct T9Spelling {
  std::string letters;  // the keys with every digit replaced by a letter; delimiters kept
  int32_t cost = 0;     // model units (hundredths of a nat); lower is likelier
  Lang lang = Lang::kChinese;  // the language of its likeliest reading's first word
  bool completes = false;      // the last word is unfinished (`nih` for 你好)
};

/// Holds an English word that the keys begin (4355 → hello), offered as a completion.
struct T9Completion {
  std::string word;
  int32_t cost = 0;  // model units
};

/// Remembers what was asked of Mozc for a run of keys, across the keys of one composition.
class T9Cache {
 public:
  /// The romaji spellings of `keys` whose kana Mozc knows as a word, with Mozc's cost.
  const std::vector<std::pair<std::string, int32_t>>& Japanese(std::string_view keys, Engines& engines);
  void Clear() { japanese_.clear(); }

 private:
  std::unordered_map<std::string, std::vector<std::pair<std::string, int32_t>>> japanese_;
};

/// Whether `c` is a key of the keypad that stands for letters ('2'…'9').
inline bool IsT9Key(char c) { return c >= '2' && c <= '9'; }

/// Whether `composition` holds a keypad key, so it is decoded as 9-key input.
bool HasT9Keys(std::string_view composition);

/// Finds the likeliest spellings of `keys` (keypad digits, letters, spaces and apostrophes).
/// Inputs: `limit` the most spellings returned; `options` for the abbreviation switch and the
///   target languages.
/// Returns: distinct spellings, likeliest first; empty when `keys` is empty or too long.
/// Side effects: Engines::Known calls for romaji spans not in `cache`.
std::vector<T9Spelling> T9Spellings(std::string_view keys, const T9Model& model, Engines& engines,
                                    const Options& options, T9Cache& cache, size_t limit);

/// Lists English words that `keys` (digits only, no delimiter) begin, likeliest first.
std::vector<T9Completion> T9Completions(std::string_view keys, const T9Model& model, size_t limit);

/// The romaji spellings of `keys` (digits and letters) in kana, at most `limit`: each with its
/// letters and hiragana; readings made of fewer, fuller kana first.
std::vector<std::pair<std::string, std::string>> T9Romaji(std::string_view keys, size_t limit);

}  // namespace kotomo::mixed

#endif  // KOTOMO_CORE_MIXED_T9_H_
