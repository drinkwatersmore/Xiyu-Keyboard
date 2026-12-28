#include "coordinator.h"

#include <algorithm>
#include <string_view>
#include <unordered_map>
#include <unordered_set>

#include "decode.h"
#include "finish.h"
#include "input.h"
#include "lattice.h"
#include "personal.h"
#include "propose.h"
#include "request.h"

namespace kotomo::mixed {

namespace {

/// Applies "original language first" (AGENTS.md, behavior contract): a cross-language candidate
/// never stands before every whole-input candidate written in the language its cross-language
/// pieces were typed in. The best such candidate moves just in front of it, wherever in the list
/// that is: `change` read as a Japanese word does not outrank the English word itself, while a
/// partial prefix candidate does not hijack a cross-language whole sentence (`chidai ni kai...`).
/// Notes: a cross-language candidate with no reading in the typed language stays where it is:
///   there is no original-language candidate to prefer. So does one the person's history moved
///   up (kLearned). The level decides how far cross-language goes; this runs below aggressive.
void OriginalLanguageFirst(std::vector<Candidate>* candidates) {
  // One pass per typed language: its best own candidate moves in front of the first
  // cross-language candidate typed in it.
  for (int lang = 0; lang < 3; ++lang) {
    const auto crossed = std::find_if(candidates->begin(), candidates->end(), [lang](const Candidate& c) {
      if (!(c.flags & kCross) || (c.flags & kLearned)) return false;
      return std::any_of(c.pieces.begin(), c.pieces.end(), [lang](const Piece& piece) {
        return (piece.origin == Origin::kPinyinJa || piece.origin == Origin::kEnJa) &&
               static_cast<int>(piece.typed) == lang;
      });
    });
    if (crossed == candidates->end()) continue;
    const auto original = std::find_if(crossed, candidates->end(), [lang](const Candidate& c) {
      return (c.flags & kSentence) && !(c.flags & kCross) && static_cast<int>(c.target) == lang;
    });
    const bool before = std::any_of(candidates->begin(), crossed, [lang](const Candidate& c) {
      return (c.flags & kSentence) && !(c.flags & kCross) && static_cast<int>(c.target) == lang;
    });
    if (!before && original != candidates->end()) std::rotate(crossed, original, original + 1);
  }
}

/// Applies "whole input first": a candidate for only the first letters (a prefix: 我是 for
/// `woshiwangguoqiang`) never stands before every candidate for all of them, however much the
/// person's history favors it, so the first candidate (the one Space takes) always converts
/// everything typed. The best whole-input candidate moves to the front; the rest keep their order,
/// so a favored prefix comes right after it.
void WholeFirst(std::vector<Candidate>* candidates) {
  if (candidates->empty() || (candidates->front().flags & kSentence)) return;
  const auto whole = std::find_if(candidates->begin(), candidates->end(),
                                  [](const Candidate& c) { return (c.flags & kSentence) != 0; });
  if (whole != candidates->end()) std::rotate(candidates->begin(), whole, whole + 1);
}

}  // namespace

Snapshot Coordinator::Convert(std::string_view composition, uint64_t generation,
                              std::span<const Piece> locks) {
  Snapshot snapshot{.generation = generation, .stage = 0, .input = {}, .cursor = 0,
                    .candidates = {}};
  const auto input = ParseInput(composition);
  if (!input) {
    // Still the app's composition, cut to what the snapshot can address.
    snapshot.input = std::string(composition.substr(0, kMaxInput));
    snapshot.cursor = static_cast<uint16_t>(snapshot.input.size());
    return snapshot;
  }
  snapshot.input = input->raw;
  snapshot.cursor = static_cast<uint16_t>(input->raw.size());

  Lattice lattice(input->size());
  for (const Piece& lock : locks) {
    // Byte offsets back to letter positions; the proposers then add nothing over the span.
    const auto begin = std::find(input->offset.begin(), input->offset.end() - 1, lock.begin);
    const auto last = std::find(input->offset.begin(), input->offset.end() - 1, lock.end - 1);
    if (lock.begin >= lock.end || begin == input->offset.end() - 1 || last == input->offset.end() - 1) continue;
    lattice.Lock(begin - input->offset.begin(), last - input->offset.begin() + 1, lock);
  }
  ProposePinyin(*input, engines_, options_, &lattice);
  ProposeJapanese(*input, engines_, options_, &lattice);
  ProposeEnglish(*input, engines_, options_, &lattice);
  ProposeCross(*input, lexicon_, options_, &lattice);

  std::vector<Candidate> found;
  bool cut = false;  // whether a fuller conversion (Options::Full) would list more
  const auto wanted = [this](Lang lang) { return options_.targets[static_cast<int>(lang)]; };
  std::vector<Path> chinese_paths;
  if (wanted(Lang::kChinese)) {
    chinese_paths = Decode(lattice, Lang::kChinese, options_);
    std::vector<ChineseRun> runs;
    for (const Path& path : chinese_paths) {
      FinishChinese(*input, path, engines_, options_, &found, &runs, &cut);
    }
    MergeChineseRuns(*input, std::move(runs), options_, &found);
  }
  if (wanted(Lang::kJapanese)) {
    for (const Path& path : Decode(lattice, Lang::kJapanese, options_)) {
      FinishJapanese(*input, path, engines_, options_, &found);
    }
  }
  if (wanted(Lang::kEnglish)) {
    for (const Path& path : Decode(lattice, Lang::kEnglish, options_)) {
      FinishEnglish(*input, path, &found);
    }
  }
  if (wanted(Lang::kChinese) && locks.empty()) {
    FinishChinesePrefixes(*input, lattice, chinese_paths, engines_, options_, &found, &cut);
  }

  for (Candidate& candidate : found) candidate.cost += options_.bias[static_cast<int>(candidate.target)];
  if (learned_ != nullptr && !learned_->empty()) {
    // What the person said about one reading: Request::adjust, 0 when nothing.
    const auto said = [this](std::string_view typed, std::string_view text) -> int32_t {
      std::string key;
      for (const char c : typed) {
        if (c >= 'A' && c <= 'Z') key.push_back(static_cast<char>(c - 'A' + 'a'));
        else if (c >= 'a' && c <= 'z') key.push_back(c);
      }
      key.push_back('\t');
      key.append(text);
      const auto it = learned_->find(key);
      return it == learned_->end() ? 0 : it->second;
    };
    const auto uses = [](int32_t adjust) {
      return adjust < 0 && adjust != kPinned ? -adjust / static_cast<double>(kUsesScale) : 0.0;
    };
    std::unordered_set<std::string> pinned;  // whole readings that lead whatever was used
    // First what is known of the parts: the pieces chosen elsewhere, and what the person demoted.
    // Both belong to every reading that shares them.
    std::erase_if(found, [&](Candidate& candidate) {
      const std::string_view whole_key =
          !(candidate.flags & kSentence) && !candidate.pieces.empty()
              ? std::string_view(input->raw).substr(0, candidate.pieces.back().end)
              : std::string_view(input->raw);
      const int32_t whole = said(whole_key, candidate.text);
      if (whole == kBlocked) return true;
      int32_t pieces = 0;   // taken off for pieces chosen before
      int32_t demoted = std::max(whole, 0);
      if (candidate.pieces.size() > 1) {
        for (const Piece& piece : candidate.pieces) {
          if (piece.locked) continue;  // the person chose it here; history has no say
          const int32_t one = said(std::string_view(input->raw).substr(piece.begin, piece.end - piece.begin), piece.text);
          if (one == kBlocked) return true;
          if (one > 0) demoted += one;
          pieces += one == kPinned ? kPiecesMost : PieceBonus(uses(one));
        }
      }
      candidate.cost += demoted - std::min(pieces, kPiecesMost);
      if (whole == kPinned) pinned.insert(candidate.text);
      candidate.uses = uses(whole);
      if (whole == kPinned || candidate.uses >= kLearnedUses || pieces >= PieceBonus(kLearnedUses)) {
        candidate.flags |= kLearned;
      }
      return false;
    });
    // Then the uses of the whole readings, weighed against how likely each is by now: the surer a
    // reading already is, its pieces included, the less they add, so no choice counts twice.
    std::unordered_map<std::string_view, int32_t> cheapest;
    for (const Candidate& candidate : found) {
      const auto [it, fresh] = cheapest.try_emplace(candidate.text, candidate.cost);
      if (!fresh) it->second = std::min(it->second, candidate.cost);
    }
    std::vector<int32_t> costs;
    costs.reserve(cheapest.size());
    for (const auto& [text, cost] : cheapest) costs.push_back(cost);
    const Field field = WeighField(costs);
    for (Candidate& candidate : found) {
      if (!pinned.empty() && pinned.count(candidate.text)) candidate.cost -= kPinnedLead;
      if (candidate.uses <= 0) continue;
      candidate.personal = -UseBonus(candidate.uses, candidate.cost, field);
      candidate.cost += candidate.personal;
    }
  }
  std::stable_sort(found.begin(), found.end(),
                   [](const Candidate& a, const Candidate& b) { return a.cost < b.cost; });
  std::unordered_map<std::string, size_t> seen;
  for (Candidate& candidate : found) {
    const auto existing = seen.find(candidate.text);
    if (existing != seen.end()) {
      Candidate& kept = snapshot.candidates[existing->second];
      if ((kept.flags & kSentence) && (candidate.flags & kSentence) &&
          ((kept.target == Lang::kChinese && candidate.target == Lang::kJapanese) ||
           (kept.target == Lang::kJapanese && candidate.target == Lang::kChinese))) {
        kept.flags |= kSharedZhJa;
      }
      continue;
    }
    if (snapshot.candidates.size() == options_.candidates) {
      cut = true;
      continue;
    }
    seen.emplace(candidate.text, snapshot.candidates.size());
    snapshot.candidates.push_back(std::move(candidate));
  }
  WholeFirst(&snapshot.candidates);
  if (options_.level != Level::kAggressive) OriginalLanguageFirst(&snapshot.candidates);
  snapshot.more = cut;
  return snapshot;
}

}  // namespace kotomo::mixed
