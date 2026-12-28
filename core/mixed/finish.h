// Finishing (PLAN.md §5.4): a decoded path becomes candidates in its target language. The
// engines convert the runs typed in their language; every candidate keeps its pieces, so a later
// edit can lock or change one piece without rewriting the others (PLAN.md §5.6).

#ifndef KOTOMO_CORE_MIXED_FINISH_H_
#define KOTOMO_CORE_MIXED_FINISH_H_

#include <span>
#include <vector>

#include "decode.h"
#include "engines.h"
#include "input.h"
#include "lattice.h"
#include "options.h"
#include "snapshot.h"

namespace kotomo::mixed {

/// Holds one reading of the whole input as pinyin syllables and what librime writes for it.
struct ChineseRun {
  int32_t cost = 0;       // the path's cost without Path::cut
  uint8_t flags = 0;      // PathFlags of the path
  size_t begin = 0;       // the letters it covers
  size_t end = 0;
  size_t syllables = 0;
  std::vector<ChineseWord> words;  // likeliest first; never empty
};

/// Finishes a Chinese path: each run of pinyin syllables goes to librime as one sentence, and
/// English words stay as written.
/// Side effects: a path that is one run of syllables from end to end is appended to `runs` with up
///   to `Options::alternatives` conversions of it, for MergeChineseRuns to place; any other path
///   appends its sentence to `out`, and a run in it that librime composes rather than finds pays
///   `Costs::chinese_composed`. Appends nothing when librime converts a run to nothing. One
///   Engines::Chinese call per run. Sets `*cut` when librime may hold more conversions of the
///   whole input than were asked for.
void FinishChinese(const Input& input, const Path& path, Engines& engines, const Options& options,
                   std::vector<Candidate>* out, std::vector<ChineseRun>* runs, bool* cut);

/// Places the conversions of every reading of the whole input (xian as xian and as xi'an, fangan as
/// fang'an and as fan'gan) in one list by how often each word is used, so a common word is found
/// whichever way its letters could also be cut.
/// Inputs: `runs`, from FinishChinese, cheapest path first.
/// Side effects: appends to `out` each text once: the likeliest at its path's own cost, and each
///   later one `Options::ChineseRank` of its place dearer; what librime composed rather than found
///   pays `Costs::chinese_composed` on top, and text that is unlikely Chinese pays for that
///   (`Costs::chinese_natural`). Costs never fall along the list.
/// Notes: within one run the words the person taught librime keep the place librime gave them. A
///   reading through a fuzzy rule, an unfinished syllable or a crossed delimiter still pays for it.
void MergeChineseRuns(const Input& input, std::vector<ChineseRun> runs, const Options& options,
                      std::vector<Candidate>* out);

/// Adds syllable-aligned Chinese prefix candidates (2–3 syllable non-composed phrases and
/// 1st-syllable characters strictly shorter than `input`) when Chinese is a target language.
/// Inputs: `paths`, the decoded Chinese paths (empty if no full Chinese path existed).
/// Side effects: appends non-sentence (`flags = 0`) candidates with one piece over `[0, prefix_end)`
///   to `out`, and sets `*cut` when librime reaches `Options::alternatives` on a queried prefix.
/// Notes: skipped on Stage 0 of long inputs (`paths == 1` with `>= 16` letters) so Stage 0 stays
///   bounded.
void FinishChinesePrefixes(const Input& input, const Lattice& lattice, std::span<const Path> paths,
                           Engines& engines, const Options& options, std::vector<Candidate>* out,
                           bool* cut);

/// Finishes a Japanese path: runs of kana go to Mozc as free spans, cross-language words and
/// particles as pinned spans of the same conversion, and English words and pending letters stay
/// as written between conversions.
/// Side effects: appends the sentence with one piece per Mozc segment; its cost is the path's
///   with Mozc's cost of the free segments in place of the decoder's kana estimate. When the
///   whole input is one free run that Mozc keeps as one segment, the segment's other words follow
///   as alternatives. Appends nothing when Mozc converts nothing. One Engines::Japanese call per
///   stretch between English words.
void FinishJapanese(const Input& input, const Path& path, Engines& engines, const Options& options,
                    std::vector<Candidate>* out);

/// Finishes an English path: the words as the dictionary writes them, separated by spaces.
/// Side effects: appends one candidate.
void FinishEnglish(const Input& input, const Path& path, std::vector<Candidate>* out);

/// Builds the piece for the letters [begin, end) of the input.
Piece MakePiece(const Input& input, size_t begin, size_t end, std::string text, Lang typed,
                Origin origin, bool pinned);

/// Returns: the candidate flags a path's edges imply (kSentence always; kCross, kFuzzy).
uint8_t PathFlags(const Path& path);

}  // namespace kotomo::mixed

#endif  // KOTOMO_CORE_MIXED_FINISH_H_
