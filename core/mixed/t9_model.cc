#include "t9_model.h"

#include <algorithm>
#include <cstring>
#include <unordered_map>

namespace kotomo::mixed {

std::string T9Key(std::string_view spelling, bool initials) {
  std::string out;
  bool start = true;
  for (char c : spelling) {
    if (c == '\'') {
      start = true;
      continue;
    }
    if (!initials || start) {
      if (const char d = T9Digit(c)) out.push_back(d);
    }
    start = false;
  }
  return out;
}

std::string BuildT9Model(std::vector<T9Source> chinese, std::vector<T9Source> abbreviations,
                         std::vector<T9Source> english) {
  std::vector<T9Source>* tables[3] = {&chinese, &abbreviations, &english};
  std::string blob, records;
  std::unordered_map<std::string, uint32_t> placed;
  for (int t = 0; t < 3; ++t) {
    const bool initials = t == 1;
    std::vector<std::pair<std::string, const T9Source*>> keyed;
    keyed.reserve(tables[t]->size());
    for (const T9Source& s : *tables[t]) keyed.emplace_back(T9Key(s.spelling, initials), &s);
    std::sort(keyed.begin(), keyed.end(), [](const auto& a, const auto& b) {
      return a.first != b.first ? a.first < b.first
             : a.second->cost != b.second->cost ? a.second->cost < b.second->cost
             : a.second->spelling < b.second->spelling;
    });
    for (const auto& [key, s] : keyed) {
      auto [it, fresh] = placed.try_emplace(s->spelling, static_cast<uint32_t>(blob.size()));
      if (fresh) blob += s->spelling;
      T9Record r{it->second, static_cast<uint16_t>(s->spelling.size()), s->cost};
      records.append(reinterpret_cast<const char*>(&r), sizeof r);
    }
  }
  T9Header header{};
  std::memcpy(header.magic, kT9Magic, 4);
  header.version = kT9Version;
  header.chinese = static_cast<uint32_t>(chinese.size());
  header.abbreviations = static_cast<uint32_t>(abbreviations.size());
  header.english = static_cast<uint32_t>(english.size());
  header.blob = static_cast<uint32_t>(blob.size());
  std::string out(reinterpret_cast<const char*>(&header), sizeof header);
  return out + records + blob;
}

std::unique_ptr<T9Model> T9Model::Load(std::string bytes) {
  if (bytes.size() < sizeof(T9Header)) return nullptr;
  T9Header header;
  std::memcpy(&header, bytes.data(), sizeof header);
  if (std::memcmp(header.magic, kT9Magic, 4) != 0 || header.version != kT9Version) return nullptr;
  const uint64_t records = uint64_t{header.chinese} + header.abbreviations + header.english;
  const uint64_t need = sizeof(T9Header) + records * sizeof(T9Record) + header.blob;
  if (need != bytes.size()) return nullptr;
  std::unique_ptr<T9Model> model(new T9Model());
  model->bytes_ = std::move(bytes);
  // The records follow the 24-byte header, so they are 4-byte aligned in the string's buffer.
  const char* at = model->bytes_.data() + sizeof(T9Header);
  const uint32_t counts[3] = {header.chinese, header.abbreviations, header.english};
  for (int t = 0; t < 3; ++t) {
    model->records_[t] = reinterpret_cast<const T9Record*>(at);
    model->count_[t] = counts[t];
    at += size_t{counts[t]} * sizeof(T9Record);
  }
  model->blob_ = at;
  model->blob_size_ = header.blob;
  // Every record must point inside the blob.
  for (int t = 0; t < 3; ++t) {
    for (size_t i = 0; i < model->count_[t]; ++i) {
      const T9Record& r = model->records_[t][i];
      if (uint64_t{r.value} + r.size > header.blob) return nullptr;
    }
  }
  for (size_t i = 0; i < model->count_[0]; ++i) {
    T9Entry e = model->At(Table::kChinese, i);
    if (e.spelling.find('\'') == std::string_view::npos) model->syllables_.push_back(e);
  }
  std::stable_sort(model->syllables_.begin(), model->syllables_.end(), [](const T9Entry& a, const T9Entry& b) { return a.cost < b.cost; });
  return model;
}

std::vector<T9Entry> T9Model::Unfinished(std::string_view digits, size_t limit) const {
  std::vector<T9Entry> out;
  for (const T9Entry& e : syllables_) {
    if (out.size() >= limit) break;
    if (e.digits.size() > digits.size() && e.digits.substr(0, digits.size()) == digits) out.push_back(e);
  }
  return out;
}

std::vector<T9Entry> T9Model::Syllables(std::string_view digits) const {
  std::vector<T9Entry> out;
  for (const T9Entry& e : syllables_) {
    if (e.digits == digits) out.push_back(e);
  }
  return out;
}

T9Entry T9Model::At(Table table, size_t i) const {
  const T9Record& r = records_[static_cast<int>(table)][i];
  const std::string_view spelling(blob_ + r.value, r.size);
  return {T9Key(spelling, table == Table::kAbbreviation), spelling, r.cost};
}

std::pair<size_t, size_t> T9Model::Range(Table table, std::string_view digits, bool prefix) const {
  const int t = static_cast<int>(table);
  const T9Record* first = records_[t];
  const T9Record* last = first + count_[t];
  const bool initials = table == Table::kAbbreviation;
  auto key = [this, initials](const T9Record& r) { return T9Key(std::string_view(blob_ + r.value, r.size), initials); };
  const T9Record* lo = std::lower_bound(first, last, digits, [&](const T9Record& r, std::string_view d) { return key(r) < d; });
  const T9Record* hi;
  if (prefix) {
    hi = std::partition_point(lo, last, [&](const T9Record& r) { return std::string_view(key(r)).substr(0, digits.size()) == digits; });
  } else {
    hi = std::partition_point(lo, last, [&](const T9Record& r) { return key(r) == digits; });
  }
  return {static_cast<size_t>(lo - first), static_cast<size_t>(hi - first)};
}

std::vector<T9Entry> T9Model::Exact(Table table, std::string_view digits, size_t limit) const {
  std::vector<T9Entry> out;
  if (digits.empty()) return out;
  const auto [lo, hi] = Range(table, digits, false);
  // Sorted by cost within one key, so the first ones are the likeliest.
  for (size_t i = lo; i < hi && out.size() < limit; ++i) out.push_back(At(table, i));
  return out;
}

std::vector<T9Entry> T9Model::Prefixed(Table table, std::string_view digits, size_t limit, size_t scan) const {
  std::vector<T9Entry> out;
  if (digits.empty()) return out;
  const auto [lo, hi] = Range(table, digits, true);
  for (size_t i = lo; i < hi && i - lo < scan; ++i) {
    T9Entry e = At(table, i);
    if (e.digits.size() > digits.size()) out.push_back(e);
  }
  std::stable_sort(out.begin(), out.end(), [](const T9Entry& a, const T9Entry& b) { return a.cost < b.cost; });
  if (out.size() > limit) out.resize(limit);
  return out;
}

}  // namespace kotomo::mixed
