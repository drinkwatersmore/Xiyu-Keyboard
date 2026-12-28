// Host test of the 9-key decoder (t9.h, t9_model.h) and its use by the session, against a small
// model built here and the fake engines.

#include "check.h"
#include "fake_engines.h"
#include "session.h"
#include "t9.h"
#include "t9_model.h"

using namespace kotomo::mixed;
using kotomo::mixed::test::Check;

namespace {

std::unique_ptr<T9Model> Model() {
  return T9Model::Load(BuildT9Model(
      {{"ni'hao", 500}, {"mi'gao", 800}, {"ni", 150}, {"mi", 430}, {"hao", 230}, {"gao", 400},
       {"shu", 300}, {"tu'shu'guan", 700}, {"ai", 300}, {"hua", 360}, {"gua", 480}, {"yu", 300}},
      {{"tu'shu'guan", 700}, {"ni'hao", 500}},
      {{"book", 500}, {"hello", 800}, {"help", 900}, {"helpful", 1200}, {"the", 100}, {"good", 500}, {"home", 520}}));
}

uint64_t generation = 0;

Snapshot Key(Session* session, char c) {
  return session->Handle({.generation = ++generation, .command = Command::kKey, .code_point = static_cast<uint32_t>(c)});
}

int Place(const Snapshot& snapshot, const std::string& text) {
  for (size_t i = 0; i < snapshot.candidates.size(); ++i) {
    if (snapshot.candidates[i].text == text) return static_cast<int>(i);
  }
  return -1;
}

}  // namespace

int main() {
  const auto model = Model();
  Check(model != nullptr, "t9-model-loads");
  Check(T9Model::Load("KT9M") == nullptr, "t9-model-refuses-a-cut-file");
  Check(T9Key("ni'hao", false) == "64426" && T9Key("zhong'guo", true) == "94", "t9-keys");
  Check(model->Exact(T9Model::Table::kChinese, "64426", 4).size() == 2, "t9-exact-both-spellings");
  Check(model->Exact(T9Model::Table::kChinese, "64426", 4).front().spelling == "ni'hao", "t9-exact-likeliest-first");
  Check(model->Exact(T9Model::Table::kAbbreviation, "64", 4).front().spelling == "ni'hao", "t9-abbreviation-by-initials");
  Check(!model->Unfinished("4", 6).empty() && model->Unfinished("4", 6).front().spelling == "hao",
        "t9-unfinished-syllable");

  test::FakeEngines engines;
  T9Cache cache;
  Options options;
  {
    const auto s = T9Spellings("64426", *model, engines, options, cache, 4);
    Check(!s.empty() && s.front().letters == "nihao", "t9-64426-reads-nihao");
    bool migao = false;
    for (const T9Spelling& one : s) migao = migao || one.letters == "migao";
    Check(migao, "t9-64426-also-migao");
  }
  {
    const auto s = T9Spellings("43556", *model, engines, options, cache, 4);
    Check(!s.empty() && s.front().letters == "hello" && s.front().lang == Lang::kEnglish, "t9-43556-reads-hello");
  }
  {
    // Negative: letters the person fixed are never read otherwise.
    const auto s = T9Spellings("mi'426", *model, engines, options, cache, 4);
    bool migao = false;
    for (const T9Spelling& one : s) migao = migao || one.letters == "mi'gao";
    Check(migao, "t9-fixed-letters-stay");
    for (const T9Spelling& one : s) Check(one.letters.substr(0, 3) == "mi'", "t9-fixed-letters-never-change");
  }
  {
    // The last syllable still being typed.
    const auto s = T9Spellings("644", *model, engines, options, cache, 4);
    Check(!s.empty() && s.front().letters == "nih" && s.front().completes, "t9-644-unfinished-hao");
  }
  {
    // Every key sequence has some reading, however unlikely.
    const auto s = T9Spellings("99999", *model, engines, options, cache, 2);
    Check(!s.empty() && s.front().letters.size() == 5, "t9-anything-has-a-reading");
  }
  {
    // Romaji: every reading of 6458 in kana, niku among them.
    bool niku = false;
    for (const auto& [letters, kana] : T9Romaji("6458", 64)) niku = niku || (letters == "niku" && kana == "にく");
    Check(niku, "t9-romaji-6458-niku");
    bool kitte = false;
    for (const auto& [letters, kana] : T9Romaji("54883", 64)) kitte = kitte || kana == "きって";
    Check(kitte, "t9-romaji-small-tsu");
    // Negative: n before a vowel is な…, never ん + a vowel.
    bool wrong = false;
    for (const auto& [letters, kana] : T9Romaji("62", 64)) wrong = wrong || kana == "んあ";
    Check(!wrong, "t9-romaji-no-n-before-vowel");
  }
  {
    // Completions: words the keys only begin.
    const auto c = T9Completions("4357", *model, 3);
    Check(!c.empty() && c.front().word == "helpful", "t9-completion-longer-words-only");
    Check(T9Completions("43", *model, 3).empty(), "t9-no-completion-for-two-keys");
  }
  {
    // The session: 9-key input converts through its spellings; each candidate says its spelling.
    const auto lexicon = test::FakeLexicon();
    Session session(engines, *lexicon);
    session.SetT9(model.get());
    Request o{.generation = ++generation, .command = Command::kOptions};
    o.switches = kSwitchAll & ~kSwitchIncognito;
    session.Handle(o);
    Snapshot s;
    for (char c : std::string("64426")) s = Key(&session, c);
    Check(s.input == "64426" && !s.candidates.empty(), "t9-session-keeps-the-keys");
    Check(Place(s, "你好") == 0 && s.candidates.front().spelling == "nihao", "t9-session-nihao-first");
    // Negative: without the switch digits are not part of a composition.
    Session plain(engines, *lexicon);
    Request off{.generation = ++generation, .command = Command::kOptions};
    off.switches = kSwitchAll & ~kSwitchIncognito & ~kSwitchT9;
    plain.Handle(off);
    const Snapshot p = Key(&plain, '6');
    Check(p.input.empty(), "t9-off-ignores-digits");
    // A reading chosen on either layout is weighed against every spelling of the keys: one choice
    // moves it up, three put it first.
    const auto learn = [&](int16_t adjust) {
      return session.Handle({.generation = ++generation, .command = Command::kLearn, .text = "nihao",
                             .chosen = "拟好", .adjust = adjust});
    };
    Check(Place(learn(-300), "拟好") == 0, "t9-session-learned-first");
    s = learn(0);
    Check(Place(s, "你好") == 0, "t9-session-forgotten");
    // Selecting commits and clears.
    const Snapshot done = session.Handle({.generation = ++generation, .command = Command::kSelect, .shown = s.generation, .index = 0});
    Check(done.commit == "你好" && done.input.empty(), "t9-session-select");
  }
  return kotomo::mixed::test::Result();
}
