// The coordinator's questions to librime, answered over the bridge; see kotomo_rime_api.h.

#include "kotomo_rime_api.h"

#include <algorithm>
#include <cmath>
#include <string>
#include <string_view>
#include <unordered_set>
#include <vector>

#include "rime_bridge.h"
#include "rime_spellings.h"

namespace {

namespace rb = kotomo::rime_bridge;

/// Maps librime's genuine candidate type string to the ABI-stable `KotomoRimeSource` enum.
uint8_t ClassifySource(std::string_view type) {
  if (type == "user_phrase") return KOTOMO_RIME_SOURCE_USER_PHRASE;
  if (type == "user_table") return KOTOMO_RIME_SOURCE_USER_TABLE;
  if (type == "phrase" || type == "table") return KOTOMO_RIME_SOURCE_PHRASE;
  if (type == "sentence") return KOTOMO_RIME_SOURCE_SENTENCE;
  if (type == "completion") return KOTOMO_RIME_SOURCE_COMPLETION;
  return KOTOMO_RIME_SOURCE_UNKNOWN;
}

/// Quantizes `rime::Phrase::weight()` (log probability) into milli-units for the C ABI.
int32_t QuantizeWeight(const rb::Candidate& candidate) {
  if (!candidate.has_weight || !std::isfinite(candidate.weight)) {
    return KOTOMO_RIME_WEIGHT_UNKNOWN;
  }
  const double scaled = std::clamp(candidate.weight * 1000.0, -100000000.0, 100000000.0);
  return static_cast<int32_t>(std::llround(scaled));
}

/// Counts the code points of UTF-8 text.
size_t CodePoints(std::string_view text) {
  size_t n = 0;
  for (const char c : text) n += (static_cast<unsigned char>(c) & 0xc0) != 0x80 ? 1 : 0;
  return n;
}

size_t Spellings(const char* letters, size_t size, KotomoRimeSpelling* out, size_t capacity) {
  static std::vector<rb::SpellingMatch> matches;  // engine thread only; reused across keys
  rb::Spellings(std::string_view(letters, size), &matches);
  const size_t count = std::min(matches.size(), capacity);
  for (size_t i = 0; i < count; ++i) {
    out[i] = {.length = static_cast<uint8_t>(matches[i].length),
              .fuzzy = static_cast<uint8_t>(matches[i].fuzzy ? 1 : 0),
              .partial = static_cast<uint8_t>(matches[i].partial ? 1 : 0)};
  }
  return count;
}

/// Notes: librime places all whole-input candidates before shorter prefix candidates, so scanning
///   stops at the first prefix candidate via `rb::WholeCandidates` instead of pulling thousands of
///   prefixes through OpenCC and `Uniquifier`.
///   Kotomo's run-time user_table dictionaries (custom_phrase, kotomo_packs, kotomo_low) index
///   keys without interior apostrophes, so when `run` contains `'` and `rb::HasUserTableKey`
///   matches the stripped key, we also query the stripped key for matching whole-run `user_table`
///   entries and merge them in librime's trust order.
void Convert(const char* syllables, size_t size, size_t limit, void* context,
             KotomoRimeWordSink sink) {
  if (limit == 0) return;
  const std::string run(syllables, size);
  const size_t count = 1 + static_cast<size_t>(std::count(run.begin(), run.end(), '\''));
  rb::Clear();
  if (!rb::SetInput(run)) return;
  std::vector<rb::Candidate> run_candidates = rb::WholeCandidates(limit * 8, limit, count);
  rb::Clear();

  std::vector<rb::Candidate> top_user;
  std::vector<rb::Candidate> rest_user;
  if (run.find('\'') != std::string::npos) {
    std::string stripped;
    stripped.reserve(run.size());
    for (const char c : run) {
      if (c != '\'') stripped += c;
    }
    if (rb::HasUserTableKey(stripped) && rb::SetInput(stripped)) {
      bool seen_dict = false;
      for (rb::Candidate& candidate :
           rb::WholeCandidates(std::max<std::size_t>(limit * 8, 2048))) {
        if (!candidate.whole || candidate.corrected || CodePoints(candidate.text) != count) {
          continue;
        }
        if (candidate.type == "user_table") {
          (seen_dict ? rest_user : top_user).push_back(std::move(candidate));
        } else if (candidate.type != "sentence") {
          seen_dict = true;
        }
      }
      rb::Clear();
    }
  }

  std::unordered_set<std::string> seen;
  size_t passed = 0;
  const auto emit = [&](const rb::Candidate& candidate, bool composed) {
    if (passed == limit || !seen.insert(candidate.text).second) return;
    sink(context, candidate.text.data(), candidate.text.size(), composed ? 1 : 0,
         QuantizeWeight(candidate), ClassifySource(candidate.type), candidate.words);
    ++passed;
  };
  for (const rb::Candidate& candidate : top_user) emit(candidate, false);
  for (const rb::Candidate& candidate : run_candidates) {
    // Corrected readings stay out: the coordinator has its own key correction, placed by cost.
    if (!candidate.whole || candidate.corrected || CodePoints(candidate.text) != count) continue;
    if (candidate.type != "sentence") emit(candidate, false);
  }
  for (const rb::Candidate& candidate : rest_user) emit(candidate, false);
  for (const rb::Candidate& candidate : run_candidates) {
    if (!candidate.whole || candidate.corrected || CodePoints(candidate.text) != count) continue;
    if (candidate.type == "sentence") emit(candidate, true);
  }
}

const KotomoRimeApi kApi = {
    .version = KOTOMO_RIME_API_VERSION,
    .spellings = Spellings,
    .convert = Convert,
};

}  // namespace

extern "C" const KotomoRimeApi* KotomoRimeGetApi(void) { return &kApi; }
