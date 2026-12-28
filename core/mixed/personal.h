// How the person's own choices move candidates (doc/en-us/personal-learning.md): their uses of a
// reading are weighed against how likely the engines find it, never added up as fixed bonuses.

#ifndef KOTOMO_CORE_MIXED_PERSONAL_H_
#define KOTOMO_CORE_MIXED_PERSONAL_H_

#include <cstdint>
#include <span>

namespace kotomo::mixed {

/// How many uses the engines' own judgement is worth: with K = 1.9 two deliberate choices put a
/// reading before one the engines are sure of, and a single slip does not.
inline constexpr double kPersonalPrior = 1.9;

/// From how many uses on a candidate counts as learned (kLearned): below it (a few candidates
/// taken as they came) the order rules and the language model treat it as any other.
inline constexpr double kLearnedUses = 0.5;

/// The likelihoods of one list of competing candidates, from their costs (500 units per nat).
struct Field {
  double lowest = 0;  // the cheapest cost
  double total = 1;   // the sum of exp((lowest − cost) / 500) over the list
};

/// Returns: the field of `costs`, one cost per text that competes; the default field when empty.
Field WeighField(std::span<const int32_t> costs);

/// Returns: what `uses` of a reading take off its `cost` in `field`: 500·ln(1 + uses / (K·P)),
///   P being the reading's likelihood in the field; 0 without uses.
/// Notes: ordering by the reduced cost is ordering by the smoothed probability
///   (uses + K·P) / (all uses + K), so nothing needs a cap: however unlikely the engines find a
///   reading, about K uses more than its rival's put it first.
int32_t UseBonus(double uses, int32_t cost, const Field& field);

/// Returns: what `uses` of one piece take off a longer candidate that was itself never chosen.
/// Notes: a piece has no list of its own to be weighed in, so a fixed likelihood stands in; the
///   caller caps the sum over the pieces (kPiecesMost), so more pieces never mean more reward.
int32_t PieceBonus(double uses);
inline constexpr int32_t kPiecesMost = 3000;

/// What a reading the person pinned takes off: more than any reading's cost.
inline constexpr int32_t kPinnedLead = 20000;

}  // namespace kotomo::mixed

#endif  // KOTOMO_CORE_MIXED_PERSONAL_H_
