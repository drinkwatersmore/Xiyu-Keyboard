#include "finish.h"

#include <algorithm>
#include <limits>
#include <map>
#include <string_view>
#include <unordered_set>
#include <vector>

namespace kotomo::mixed {

namespace {

/// The most ways of writing a run in parts offered as alternatives.
constexpr size_t kSplitAlternatives = 4;

/// What librime takes off a sentence's weight for each word in it (Grammar::Evaluate without a
/// language model), in milli-units.
constexpr int32_t kSentenceWord = 13816;

/// One way to write a run of syllables: its text, and how much of it librime made up.
struct Written {
  std::string text;
  int composed = 0;  // parts librime composed rather than found in its dictionary
  int parts = 0;
  int found = 0;     // syllables written by dictionary words
  int32_t weight_milli = 0;  // the weights of its dictionary words together
  int words = 1;             // how many those are
};

/// How rare the dictionary says `word` is, in Mozc's cost units (500 × −ln p); a sentence pays
/// kSentenceWord for each word after its first.
int32_t UsageCost(const ChineseWord& word, const Costs& costs) {
  if (!word.has_weight) return costs.chinese_uncounted;
  return std::max<int32_t>(0, (kSentenceWord * (word.words - 1) - word.weight_milli) / 2);
}

/// What `word` costs for being unlikely Chinese: the part of its weight beyond what ordinary text of
/// `syllables` syllables, or a word people know, has. 0 for ordinary text and for a word without a
/// weight. It decides between languages, never between Chinese candidates (UsageCost does that).
int32_t Strain(const ChineseWord& word, size_t syllables, const Costs& costs) {
  if (!word.has_weight || word.source == ChineseSource::kUserPhrase || word.source == ChineseSource::kUserTable) return 0;
  const int64_t allowed = word.composed ? static_cast<int64_t>(syllables) * costs.chinese_natural : costs.chinese_familiar;
  const int64_t weighs = static_cast<int64_t>(costs.chinese_joint) * (word.words - 1) - word.weight_milli;
  return static_cast<int32_t>(std::clamp<int64_t>((weighs - allowed) / 2, 0, costs.chinese_strain_max));
}

/// Writes the syllables [begin, end) of `syllables` (each without delimiters): librime's best
/// for the whole stretch when it has one that keeps one character per syllable; otherwise the
/// best split into two stretches written the same way (fewest made-up parts, then the most
/// syllables in dictionary words, then fewest parts, then the earliest split), remembered in
/// `memo`. librime's own sentence can read a
/// syllable as two (`guo` as gu + o, 我是亡故哦强 for wo shi wang guo qiang), which the
/// coordinator cannot use; the split keeps the syllables the lattice chose (我是 + 王国强).
std::optional<Written> WriteRun(const std::vector<std::string_view>& syllables, size_t begin, size_t end,
                                Engines& engines, std::map<std::pair<size_t, size_t>, std::optional<Written>>* memo) {
  const auto key = std::make_pair(begin, end);
  if (const auto found = memo->find(key); found != memo->end()) return found->second;
  std::string run;
  for (size_t i = begin; i < end; ++i) {
    if (!run.empty()) run += '\'';
    run += syllables[i];
  }
  std::optional<Written> best;
  if (const auto words = engines.Chinese(run, 1); !words.empty()) {
    const bool made = words.front().composed;
    best = Written{.text = words.front().text, .composed = made ? 1 : 0, .parts = 1,
                   .found = made ? 0 : static_cast<int>(end - begin),
                   .weight_milli = words.front().has_weight ? words.front().weight_milli
                                                            : -2 * Costs().chinese_uncounted,
                   .words = words.front().words};
  }
  if (!best && end - begin >= 2) {
    for (size_t split = begin + 1; split < end; ++split) {
      const auto left = WriteRun(syllables, begin, split, engines, memo);
      if (!left) continue;
      const auto right = WriteRun(syllables, split, end, engines, memo);
      if (!right) continue;
      Written both{.text = left->text + right->text, .composed = left->composed + right->composed,
                   .parts = left->parts + right->parts, .found = left->found + right->found,
                   .weight_milli = left->weight_milli + right->weight_milli,
                   .words = left->words + right->words};
      const bool better =
          !best || both.composed < best->composed ||
          (both.composed == best->composed &&
           (both.found > best->found || (both.found == best->found && both.parts < best->parts)));
      if (better) best = both;
    }
  }
  memo->emplace(key, best);
  return best;
}

}  // namespace

Piece MakePiece(const Input& input, size_t begin, size_t end, std::string text, Lang typed,
                Origin origin, bool pinned) {
  const auto [raw_begin, raw_end] = input.Range(begin, end);
  return {.begin = raw_begin,
          .end = raw_end,
          .text = std::move(text),
          .reading = input.letters.substr(begin, end - begin),
          .typed = typed,
          .origin = origin,
          .pinned = pinned};
}

uint8_t PathFlags(const Path& path) {
  uint8_t flags = kSentence;
  for (const Edge* edge : path.edges) {
    if (edge->fuzzy) flags |= kFuzzy;
    if (edge->kind == EdgeKind::kPinyinJa || edge->kind == EdgeKind::kEnJa) flags |= kCross;
  }
  return flags;
}

void FinishChinese(const Input& input, const Path& path, Engines& engines, const Options& options,
                   std::vector<Candidate>* out, std::vector<ChineseRun>* runs, bool* cut) {
  Candidate sentence{.text = {}, .target = Lang::kChinese, .cost = path.cost,
                     .flags = PathFlags(path), .pieces = {}};
  for (size_t i = 0; i < path.edges.size();) {
    const Edge& first = *path.edges[i];
    if (first.locked != nullptr) {
      sentence.pieces.push_back(*first.locked);
      sentence.text += first.text;
      ++i;
      continue;
    }
    if (first.kind != EdgeKind::kPinyin) {
      sentence.pieces.push_back(MakePiece(input, first.begin, first.end, first.text,
                                          Lang::kEnglish, Origin::kEnglish, false));
      sentence.text += first.text;
      ++i;
      continue;
    }
    std::string syllables;
    size_t end = i;
    for (; end < path.edges.size() && path.edges[end]->kind == EdgeKind::kPinyin; ++end) {
      if (!syllables.empty()) syllables += '\'';
      syllables += path.edges[end]->text;
    }
    const bool whole_run = (i == 0 && end == path.edges.size());
    std::vector<ChineseWord> conversions =
        engines.Chinese(syllables, whole_run ? options.alternatives : 1);
    if (conversions.empty() && end - i >= 2) {
      // librime has no whole reading that keeps these syllables: write the run in parts, the
      // other splits following as alternatives (the language model ranks them, CandidateRanker).
      std::vector<std::string_view> parts;
      for (size_t e = i; e < end; ++e) parts.push_back(path.edges[e]->text);
      std::map<std::pair<size_t, size_t>, std::optional<Written>> memo;
      if (const auto best = WriteRun(parts, 0, parts.size(), engines, &memo)) {
        conversions.push_back({.text = best->text, .composed = true,
                               .weight_milli = best->weight_milli, .words = best->words,
                               .has_weight = true});
        if (whole_run) {
          for (size_t split = 1; split < parts.size() && conversions.size() < kSplitAlternatives; ++split) {
            const auto left = WriteRun(parts, 0, split, engines, &memo);
            const auto right = left ? WriteRun(parts, split, parts.size(), engines, &memo) : std::nullopt;
            if (!right) continue;
            const std::string text = left->text + right->text;
            if (std::none_of(conversions.begin(), conversions.end(),
                             [&](const ChineseWord& w) { return w.text == text; })) {
              conversions.push_back({.text = text, .composed = true,
                                     .weight_milli = left->weight_milli + right->weight_milli,
                                     .words = left->words + right->words, .has_weight = true});
            }
          }
        }
      }
    }
    if (conversions.empty()) return;
    if (whole_run) {
      if (conversions.size() >= options.alternatives) *cut = true;
      runs->push_back({.cost = path.cost - path.cut, .flags = sentence.flags, .begin = first.begin,
                       .end = path.edges[end - 1]->end, .syllables = end - i,
                       .words = std::move(conversions)});
      return;
    }
    sentence.pieces.push_back(MakePiece(input, first.begin, path.edges[end - 1]->end,
                                        conversions.front().text, Lang::kChinese, Origin::kRime,
                                        false));
    sentence.text += conversions.front().text;
    if (conversions.front().composed) sentence.cost += options.costs.chinese_composed;
    sentence.cost += Strain(conversions.front(), end - i, options.costs);
    i = end;
  }
  out->push_back(std::move(sentence));
}

void MergeChineseRuns(const Input& input, std::vector<ChineseRun> runs, const Options& options,
                      std::vector<Candidate>* out) {
  const Costs& costs = options.costs;
  struct Entry {
    int64_t usage = 0;  // what orders the list
    const ChineseRun* run = nullptr;
    ChineseWord* word = nullptr;
  };
  std::vector<Entry> entries;
  for (ChineseRun& run : runs) {
    // What the reading itself costs beyond its syllables: a fuzzy rule, an unfinished syllable.
    const int64_t reading = run.cost - static_cast<int64_t>(run.syllables) * costs.pinyin_syllable;
    int64_t taught = std::numeric_limits<int64_t>::max();
    for (const ChineseWord& word : run.words) taught = std::min<int64_t>(taught, UsageCost(word, costs));
    for (ChineseWord& word : run.words) {
      const bool user = word.source == ChineseSource::kUserPhrase || word.source == ChineseSource::kUserTable;
      int64_t usage = reading + (user ? taught : UsageCost(word, costs));
      if (!word.composed && run.syllables >= 2) usage -= costs.chinese_word;
      entries.push_back({.usage = usage, .run = &run, .word = &word});
    }
  }
  std::stable_sort(entries.begin(), entries.end(),
                   [](const Entry& a, const Entry& b) { return a.usage < b.usage; });
  std::unordered_set<std::string_view> seen;
  int32_t first_cost = 0, last_cost = 0;
  size_t rank = 0;
  out->reserve(out->size() + entries.size());
  for (const Entry& entry : entries) {
    if (!seen.insert(entry.word->text).second) continue;
    const int32_t composed = entry.word->composed ? costs.chinese_composed : 0;
    int32_t cost = entry.run->cost + composed + Strain(*entry.word, entry.run->syllables, costs);
    if (rank == 0) {
      first_cost = entry.run->cost;
    } else {
      cost = std::max({cost, first_cost + options.ChineseRank(rank) + composed, last_cost + 1});
    }
    last_cost = cost;
    ++rank;
    out->push_back(Candidate{.text = entry.word->text, .target = Lang::kChinese, .cost = cost,
                             .flags = entry.run->flags,
                             .pieces = {MakePiece(input, entry.run->begin, entry.run->end,
                                                  entry.word->text, Lang::kChinese, Origin::kRime,
                                                  false)}});
  }
}

void FinishChinesePrefixes(const Input& input, const Lattice& lattice, std::span<const Path> paths,
                           Engines& engines, const Options& options, std::vector<Candidate>* out,
                           bool* cut) {
  if (options.paths == 1 && input.size() >= 16) return;
  constexpr size_t kMaxPrefixSyllables = 3;
  std::vector<const Edge*> leading;
  if (!paths.empty()) {
    for (const Edge* edge : paths.front().edges) {
      if (edge->kind != EdgeKind::kPinyin || edge->fuzzy || edge->partial) break;
      leading.push_back(edge);
      if (leading.size() == kMaxPrefixSyllables) break;
    }
  } else {
    size_t pos = 0;
    while (pos < input.size() && leading.size() < kMaxPrefixSyllables) {
      const Edge* best = nullptr;
      for (const Edge& edge : lattice.From(pos)) {
        if (edge.kind != EdgeKind::kPinyin || edge.fuzzy || edge.partial) continue;
        if (best == nullptr || edge.cost < best->cost ||
            (edge.cost == best->cost && edge.end > best->end)) {
          best = &edge;
        }
      }
      if (best == nullptr) break;
      leading.push_back(best);
      pos = best->end;
    }
  }
  if (leading.empty()) return;

  int32_t zh_best = std::numeric_limits<int32_t>::max();
  int32_t any_best = std::numeric_limits<int32_t>::max();
  std::vector<std::pair<int32_t, std::string_view>> whole_sentences;
  for (const Candidate& c : *out) {
    if (!(c.flags & kSentence)) continue;
    any_best = std::min(any_best, c.cost);
    if (c.target == Lang::kChinese) zh_best = std::min(zh_best, c.cost);
    whole_sentences.emplace_back(c.cost, c.text);
  }
  int32_t shield = 0;
  if (any_best != std::numeric_limits<int32_t>::max()) {
    std::stable_sort(whole_sentences.begin(), whole_sentences.end(),
                     [](const auto& a, const auto& b) { return a.first < b.first; });
    size_t kept = 0;
    std::string_view prev[3];
    for (const auto& [cost, text] : whole_sentences) {
      if (cost > any_best + 5500) break;
      bool dup = false;
      for (size_t k = 0; k < kept; ++k) dup = dup || prev[k] == text;
      if (dup) continue;
      shield = cost;
      prev[kept++] = text;
      if (kept == 3) break;
    }
  }
  if (zh_best == std::numeric_limits<int32_t>::max()) {
    if (any_best != std::numeric_limits<int32_t>::max()) {
      zh_best = any_best;
    } else if (!paths.empty()) {
      zh_best = paths.front().cost + options.costs.chinese_composed;
    } else {
      zh_best = static_cast<int32_t>(leading.size()) * options.costs.pinyin_syllable +
                options.costs.chinese_composed;
    }
  }
  const int32_t base = std::max(
      {shield > 0 ? shield + 200 : 0, zh_best + options.costs.chinese_prefix_margin,
       options.costs.chinese_prefix});

  for (size_t count = leading.size(); count >= 1; --count) {
    const size_t end = leading[count - 1]->end;
    if (end >= input.size()) continue;
    std::string syllables;
    for (size_t i = 0; i < count; ++i) {
      if (!syllables.empty()) syllables += '\'';
      syllables += leading[i]->text;
    }
    const size_t limit =
        count == 1 ? std::min<size_t>(options.alternatives, 60) : std::min<size_t>(options.alternatives, 6);
    if (limit == 0) continue;
    std::vector<ChineseWord> conversions = engines.Chinese(syllables, limit);
    if (conversions.size() >= options.alternatives) *cut = true;
    const int32_t length_step = static_cast<int32_t>(kMaxPrefixSyllables - count) * 400;
    for (size_t rank = 0; rank < conversions.size(); ++rank) {
      if (count >= 2 && conversions[rank].composed) continue;
      const int32_t cost = base + length_step + static_cast<int32_t>(rank) * 1200 +
                           (conversions[rank].composed ? options.costs.chinese_composed : 0);
      std::string text = std::move(conversions[rank].text);
      Candidate candidate{.text = text,
                          .target = Lang::kChinese,
                          .cost = cost,
                          .flags = 0,
                          .pieces = {MakePiece(input, 0, end, text, Lang::kChinese, Origin::kRime,
                                               false)}};
      out->push_back(std::move(candidate));
    }
  }
}

void FinishEnglish(const Input& input, const Path& path, std::vector<Candidate>* out) {
  Candidate sentence{.text = {}, .target = Lang::kEnglish, .cost = path.cost,
                     .flags = PathFlags(path), .pieces = {}};
  for (const Edge* edge : path.edges) {
    if (!sentence.text.empty()) sentence.text += ' ';
    sentence.text += edge->text;
    sentence.pieces.push_back(edge->locked != nullptr
                                  ? *edge->locked
                                  : MakePiece(input, edge->begin, edge->end, edge->text,
                                              Lang::kEnglish, Origin::kEnglish, false));
  }
  out->push_back(std::move(sentence));
}

}  // namespace kotomo::mixed
