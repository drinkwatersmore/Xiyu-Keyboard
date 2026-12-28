#include "personal.h"

#include <algorithm>
#include <cmath>

namespace kotomo::mixed {
namespace {

/// Cost units per nat, as everywhere in the coordinator (options.h).
constexpr double kPerNat = 500;

/// The likelihood a learned piece is taken to have: that of a word one place down librime's list.
constexpr double kPieceLikelihood = 0.02;

/// The most one piece takes off, about one place of librime's list (Costs::chinese_rank).
constexpr int32_t kPieceMost = 2500;

}  // namespace

Field WeighField(std::span<const int32_t> costs) {
  Field field;
  if (costs.empty()) return field;
  field.lowest = *std::min_element(costs.begin(), costs.end());
  field.total = 0;
  for (const int32_t cost : costs) field.total += std::exp((field.lowest - cost) / kPerNat);
  return field;
}

int32_t UseBonus(double uses, int32_t cost, const Field& field) {
  if (uses <= 0) return 0;
  // −ln P, kept as a logarithm: a far-fetched reading's P is too small to divide by.
  const double unlikely = std::max(0.0, (cost - field.lowest) / kPerNat + std::log(field.total));
  const double ratio = std::log(uses / kPersonalPrior) + unlikely;
  // ln(1 + e^ratio), without overflow for a large ratio.
  const double gain = ratio > 0 ? ratio + std::log1p(std::exp(-ratio)) : std::log1p(std::exp(ratio));
  return static_cast<int32_t>(std::lround(kPerNat * gain));
}

int32_t PieceBonus(double uses) {
  if (uses <= 0) return 0;
  const double gain = std::log1p(uses / (kPersonalPrior * kPieceLikelihood));
  return std::min(kPieceMost, static_cast<int32_t>(std::lround(kPerNat * gain)));
}

}  // namespace kotomo::mixed
