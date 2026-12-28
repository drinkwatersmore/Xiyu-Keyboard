#include "t9.h"

#include <algorithm>
#include <unordered_set>

namespace kotomo::mixed {
namespace {

/// The costs of the search, in model units (hundredths of a nat; t9_model.h).
constexpr int32_t kChineseWord = 60;       // on top of each pinyin word or phrase
constexpr int32_t kAbbreviated = 260;      // on top, each syllable typed by its initial alone
constexpr int32_t kEnglishWord = 260;      // on top of each English word
constexpr int32_t kJapaneseWord = 200;     // on top of each Japanese word (Mozc's cost / 5)
constexpr int32_t kUnfinished = 320;       // on top, the last syllable or word still being typed
constexpr int32_t kLetter = 2600;          // one key read as its first letter, nothing else fits
constexpr int32_t kSwitch = 320;           // between words of different languages
constexpr size_t kBeam = 16;               // paths kept per position
constexpr size_t kLongestSpan = 24;        // keys one word may take
constexpr size_t kLongestKana = 12;        // keys one romaji word may take
constexpr size_t kLongestInput = 96;       // keys decoded at all

/// One kana and its romaji, Hepburn and the common alternatives (si, ti, tu, hu, zi).
struct Kana {
  const char* romaji;
  const char* kana;
};
constexpr Kana kKana[] = {
    {"a", "あ"}, {"i", "い"}, {"u", "う"}, {"e", "え"}, {"o", "お"},
    {"ka", "か"}, {"ki", "き"}, {"ku", "く"}, {"ke", "け"}, {"ko", "こ"},
    {"ga", "が"}, {"gi", "ぎ"}, {"gu", "ぐ"}, {"ge", "げ"}, {"go", "ご"},
    {"sa", "さ"}, {"shi", "し"}, {"si", "し"}, {"su", "す"}, {"se", "せ"}, {"so", "そ"},
    {"za", "ざ"}, {"ji", "じ"}, {"zi", "じ"}, {"zu", "ず"}, {"ze", "ぜ"}, {"zo", "ぞ"},
    {"ta", "た"}, {"chi", "ち"}, {"ti", "ち"}, {"tsu", "つ"}, {"tu", "つ"}, {"te", "て"}, {"to", "と"},
    {"da", "だ"}, {"di", "ぢ"}, {"du", "づ"}, {"de", "で"}, {"do", "ど"},
    {"na", "な"}, {"ni", "に"}, {"nu", "ぬ"}, {"ne", "ね"}, {"no", "の"},
    {"ha", "は"}, {"hi", "ひ"}, {"fu", "ふ"}, {"hu", "ふ"}, {"he", "へ"}, {"ho", "ほ"},
    {"ba", "ば"}, {"bi", "び"}, {"bu", "ぶ"}, {"be", "べ"}, {"bo", "ぼ"},
    {"pa", "ぱ"}, {"pi", "ぴ"}, {"pu", "ぷ"}, {"pe", "ぺ"}, {"po", "ぽ"},
    {"ma", "ま"}, {"mi", "み"}, {"mu", "む"}, {"me", "め"}, {"mo", "も"},
    {"ya", "や"}, {"yu", "ゆ"}, {"yo", "よ"},
    {"ra", "ら"}, {"ri", "り"}, {"ru", "る"}, {"re", "れ"}, {"ro", "ろ"},
    {"wa", "わ"}, {"wo", "を"}, {"nn", "ん"}, {"n", "ん"},
    {"kya", "きゃ"}, {"kyu", "きゅ"}, {"kyo", "きょ"}, {"gya", "ぎゃ"}, {"gyu", "ぎゅ"}, {"gyo", "ぎょ"},
    {"sha", "しゃ"}, {"shu", "しゅ"}, {"sho", "しょ"}, {"she", "しぇ"}, {"sya", "しゃ"}, {"syu", "しゅ"}, {"syo", "しょ"},
    {"ja", "じゃ"}, {"ju", "じゅ"}, {"jo", "じょ"}, {"je", "じぇ"},
    {"cha", "ちゃ"}, {"chu", "ちゅ"}, {"cho", "ちょ"}, {"che", "ちぇ"}, {"tya", "ちゃ"}, {"tyu", "ちゅ"}, {"tyo", "ちょ"},
    {"nya", "にゃ"}, {"nyu", "にゅ"}, {"nyo", "にょ"}, {"hya", "ひゃ"}, {"hyu", "ひゅ"}, {"hyo", "ひょ"},
    {"bya", "びゃ"}, {"byu", "びゅ"}, {"byo", "びょ"}, {"pya", "ぴゃ"}, {"pyu", "ぴゅ"}, {"pyo", "ぴょ"},
    {"mya", "みゃ"}, {"myu", "みゅ"}, {"myo", "みょ"}, {"rya", "りゃ"}, {"ryu", "りゅ"}, {"ryo", "りょ"},
    {"fa", "ふぁ"}, {"fi", "ふぃ"}, {"fe", "ふぇ"}, {"fo", "ふぉ"},
};

/// Whether the letter `letter` may stand where `key` was typed (its digit, or the letter itself).
bool Fits(char key, char letter) {
  return IsT9Key(key) ? T9Digit(letter) == key : key == letter;
}

/// Whether `letters` may stand for `keys` letter by letter.
bool FitsAll(std::string_view keys, std::string_view letters) {
  if (keys.size() != letters.size()) return false;
  for (size_t i = 0; i < keys.size(); ++i) {
    if (!Fits(keys[i], letters[i])) return false;
  }
  return true;
}

/// The digits of `keys` (a letter typed as itself counts as its digit).
std::string DigitsOf(std::string_view keys) {
  std::string out(keys);
  for (char& c : out) {
    if (!IsT9Key(c)) c = T9Digit(c);
  }
  return out;
}

/// A spelling with apostrophes, without them, and where its syllables start (`ni'hao` → nihao, {0, 2}).
std::string Flat(std::string_view spelling, std::vector<size_t>* starts) {
  std::string out;
  if (starts) starts->assign(1, 0);
  for (char c : spelling) {
    if (c == '\'') {
      if (starts) starts->push_back(out.size());
    } else {
      out.push_back(c);
    }
  }
  return out;
}

/// The initials of a pinyin spelling (`zhong'guo` → zg).
std::string Initials(std::string_view spelling) {
  std::string out;
  bool start = true;
  for (char c : spelling) {
    if (c == '\'') {
      start = true;
    } else if (start) {
      out.push_back(c);
      start = false;
    }
  }
  return out;
}

/// One word the search may put between two positions.
struct Edge {
  size_t end;
  std::string letters;
  int32_t cost;
  Lang lang;
  bool completes = false;
};

/// A partial path of the search.
struct Path {
  int32_t cost = 0;
  std::string letters;
  Lang first = Lang::kChinese;
  Lang last = Lang::kChinese;
  bool started = false;
  bool completes = false;
};

}  // namespace

bool HasT9Keys(std::string_view composition) {
  return std::any_of(composition.begin(), composition.end(), IsT9Key);
}

std::vector<std::pair<std::string, std::string>> T9Romaji(std::string_view keys, size_t limit) {
  struct Partial {
    std::string letters, kana;
    int count = 0;
    bool n = false;  // ends in ん typed as a single n: a vowel, y or n may not follow
  };
  const size_t m = keys.size();
  std::vector<std::vector<Partial>> at(m + 1);
  at[0].push_back({});
  constexpr size_t kKept = 96;
  for (size_t i = 0; i < m; ++i) {
    if (at[i].empty()) continue;
    for (const Kana& k : kKana) {
      const std::string_view r = k.romaji;
      // っ: a doubled consonant before this kana (kitte, matcha).
      for (int doubled = 0; doubled < 2; ++doubled) {
        const size_t extra = doubled;
        if (doubled) {
          const char c = r[0];
          if (r.size() < 2 || std::string_view("kstpgzdbhfcjmr").find(c) == std::string_view::npos) continue;
          if (i + 1 > m || !Fits(keys[i], c == 'c' ? 't' : c)) continue;
        }
        if (i + extra + r.size() > m) continue;
        bool ok = true;
        for (size_t x = 0; x < r.size() && ok; ++x) ok = Fits(keys[i + extra + x], r[x]);
        if (!ok) continue;
        for (const Partial& p : at[i]) {
          if (at[i + extra + r.size()].size() >= kKept) break;
          // n + a vowel is な…, never ん + あ.
          if (p.n && !doubled && std::string_view("aiueoyn").find(r[0]) != std::string_view::npos) continue;
          Partial next = p;
          next.n = !doubled && r == "n";
          if (doubled) {
            next.letters.push_back(r[0] == 'c' ? 't' : r[0]);
            next.kana += "っ";
          }
          next.letters += r;
          next.kana += k.kana;
          next.count += 1;
          at[i + extra + r.size()].push_back(std::move(next));
        }
      }
    }
  }
  std::vector<Partial> done = std::move(at[m]);
  std::stable_sort(done.begin(), done.end(), [](const Partial& a, const Partial& b) { return a.count < b.count; });
  std::vector<std::pair<std::string, std::string>> out;
  std::unordered_set<std::string> seen;
  for (Partial& p : done) {
    if (out.size() >= limit) break;
    if (!seen.insert(p.kana).second) continue;
    out.emplace_back(std::move(p.letters), std::move(p.kana));
  }
  return out;
}

const std::vector<std::pair<std::string, int32_t>>& T9Cache::Japanese(std::string_view keys, Engines& engines) {
  auto it = japanese_.find(std::string(keys));
  if (it != japanese_.end()) return it->second;
  if (japanese_.size() > 50000) japanese_.clear();
  std::vector<std::pair<std::string, int32_t>> found;
  for (auto& [letters, kana] : T9Romaji(keys, 24)) {
    const int32_t known = engines.Known(kana);
    if (known >= 0) found.emplace_back(std::move(letters), known);
  }
  std::stable_sort(found.begin(), found.end(), [](const auto& a, const auto& b) { return a.second < b.second; });
  if (found.size() > 4) found.resize(4);
  return japanese_.emplace(std::string(keys), std::move(found)).first->second;
}

std::vector<T9Spelling> T9Spellings(std::string_view keys, const T9Model& model, Engines& engines,
                                    const Options& options, T9Cache& cache, size_t limit) {
  // The keys without delimiters, where each delimiter was, and whether it was an apostrophe.
  std::string k;
  std::vector<size_t> offset;
  std::vector<bool> hard;
  bool pending_hard = false;
  for (size_t i = 0; i < keys.size(); ++i) {
    const char c = keys[i];
    if (c == '\'' || c == ' ') {
      pending_hard = true;
      continue;
    }
    const char lower = c >= 'A' && c <= 'Z' ? static_cast<char>(c - 'A' + 'a') : c;
    if (!IsT9Key(lower) && !(lower >= 'a' && lower <= 'z')) return {};
    hard.push_back(pending_hard && !k.empty());
    pending_hard = false;
    k.push_back(lower);
    offset.push_back(i);
  }
  const size_t n = k.size();
  if (n == 0 || n > kLongestInput) return {};
  const bool chinese = options.targets[static_cast<int>(Lang::kChinese)] || options.pinyin_to_japanese;
  const bool english = true;  // English words also spell Chinese and Japanese ones (cross-language)
  const bool japanese = options.targets[static_cast<int>(Lang::kJapanese)];

  // Whether a word over [i, j) crosses a boundary the person typed, other than at `starts`.
  auto crosses = [&hard](size_t i, size_t j, const std::vector<size_t>* starts) {
    for (size_t h = i + 1; h < j; ++h) {
      if (!hard[h]) continue;
      if (!starts || std::find(starts->begin(), starts->end(), h - i) == starts->end()) return true;
    }
    return false;
  };

  std::vector<std::vector<Path>> best(n + 1);
  best[0].push_back({});
  std::vector<Edge> edges;
  for (size_t i = 0; i < n; ++i) {
    if (best[i].empty()) continue;
    edges.clear();
    for (size_t j = i + 1; j <= n && j - i <= kLongestSpan; ++j) {
      const std::string_view span(k.data() + i, j - i);
      const std::string digits = DigitsOf(span);
      if (chinese) {
        for (const T9Entry& e : model.Exact(T9Model::Table::kChinese, digits, 12)) {
          std::vector<size_t> starts;
          std::string letters = Flat(e.spelling, &starts);
          if (!FitsAll(span, letters) || crosses(i, j, &starts)) continue;
          edges.push_back({j, std::move(letters), e.cost + kChineseWord, Lang::kChinese});
        }
        if (options.abbreviation && j - i >= 2 && !crosses(i, j, nullptr) && hard.size() >= j) {
          for (const T9Entry& e : model.Exact(T9Model::Table::kAbbreviation, digits, 4)) {
            std::string letters = Initials(e.spelling);
            if (!FitsAll(span, letters)) continue;
            edges.push_back({j, std::move(letters), e.cost + kAbbreviated * static_cast<int32_t>(j - i), Lang::kChinese});
          }
        }
        if (j == n && digits.size() <= 5 && !crosses(i, j, nullptr)) {
          // The last syllable, still being typed (4 → h of hao).
          for (const T9Entry& e : model.Unfinished(digits, 6)) {
            std::string letters(e.spelling.substr(0, j - i));
            if (!FitsAll(span, letters)) continue;
            edges.push_back({j, std::move(letters), e.cost + kChineseWord + kUnfinished, Lang::kChinese, true});
          }
        }
      }
      if (english && !crosses(i, j, nullptr)) {
        for (const T9Entry& e : model.Exact(T9Model::Table::kEnglish, digits, 4)) {
          if (!FitsAll(span, e.spelling)) continue;
          edges.push_back({j, std::string(e.spelling), e.cost + kEnglishWord, Lang::kEnglish});
        }
        if (j == n && digits.size() >= 3) {
          for (const T9Entry& e : model.Prefixed(T9Model::Table::kEnglish, digits, 2, 2048)) {
            std::string letters(e.spelling.substr(0, j - i));
            if (!FitsAll(span, letters)) continue;
            edges.push_back({j, std::move(letters), e.cost + kEnglishWord + kUnfinished, Lang::kEnglish, true});
          }
        }
      }
      if (japanese && j - i >= 2 && j - i <= kLongestKana && !crosses(i, j, nullptr)) {
        for (const auto& [letters, known] : cache.Japanese(span, engines)) {
          edges.push_back({j, letters, known / 5 + kJapaneseWord, Lang::kJapanese});
        }
      }
    }
    // Nothing else fits: one key as its first letter, so some path always reaches the end.
    {
      const char c = k[i];
      const char letter = IsT9Key(c) ? "adgjmptw"[c - '2'] : c;
      edges.push_back({i + 1, std::string(1, letter), kLetter, Lang::kEnglish});
    }
    for (const Path& p : best[i]) {
      for (const Edge& e : edges) {
        Path next = p;
        next.cost += e.cost + (p.started && p.last != e.lang ? kSwitch : 0);
        next.letters += e.letters;
        if (!p.started) next.first = e.lang;
        next.last = e.lang;
        next.started = true;
        next.completes = e.completes;
        std::vector<Path>& there = best[e.end];
        auto same = std::find_if(there.begin(), there.end(), [&next](const Path& q) { return q.letters == next.letters; });
        if (same != there.end()) {
          if (same->cost <= next.cost) continue;
          *same = std::move(next);
        } else if (there.size() < kBeam) {
          there.push_back(std::move(next));
        } else {
          auto worst = std::max_element(there.begin(), there.end(), [](const Path& a, const Path& b) { return a.cost < b.cost; });
          if (worst->cost <= next.cost) continue;
          *worst = std::move(next);
        }
      }
    }
  }
  std::vector<Path>& ends = best[n];
  std::stable_sort(ends.begin(), ends.end(), [](const Path& a, const Path& b) { return a.cost < b.cost; });
  std::vector<T9Spelling> out;
  for (const Path& p : ends) {
    if (out.size() >= limit) break;
    // The letters put back between the delimiters the person typed.
    std::string letters(keys);
    for (size_t x = 0; x < n; ++x) letters[offset[x]] = p.letters[x];
    out.push_back({std::move(letters), p.cost, p.first, p.completes});
  }
  return out;
}

std::vector<T9Completion> T9Completions(std::string_view keys, const T9Model& model, size_t limit) {
  std::vector<T9Completion> out;
  if (keys.size() < 3 || !std::all_of(keys.begin(), keys.end(), IsT9Key)) return out;
  for (const T9Entry& e : model.Prefixed(T9Model::Table::kEnglish, keys, limit, 4096)) {
    out.push_back({std::string(e.spelling), e.cost});
  }
  return out;
}

}  // namespace kotomo::mixed
