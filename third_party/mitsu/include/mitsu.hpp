/**
 * [INPUT]: 宿主候选与已确认的选择。
 * [OUTPUT]: Engine、RankScore 和输入会话。
 * [POS]: 宿主调用的 C++20 公共接口。
 * [PROTOCOL]: Update this header on change, then check AGENTS.md
 */
#pragma once
#include <memory>
#include <string>
#include <string_view>
#include <vector>

namespace mitsu {
/** 原始下标和两个独立分量，均非概率。 */
struct RankScore {unsigned index;float context,personal;};
enum class Mode { Auto, Chinese, Japanese, English };
struct Options {
    Mode mode=Mode::Auto;
    unsigned limit=10;
    bool neural=true, complete=true, correct=true, personal=true, sentence=true, segments=false, context=true, nearby=true;
};
struct Candidate {
    std::string text, language, kind;
    float score; // decode logit, not a probability
    unsigned consumedCodePoints=0; // Nonzero only for a partial conversion.
};
// One session per input stream. Calls on the same session are serialized internally.
class Engine {
    struct Impl;
    std::unique_ptr<Impl> p;
public:
    explicit Engine(const std::string& assets);
    ~Engine();
    unsigned replaceTrends(std::string_view snapshot);
    void loadDictionary(const std::string& path);
    std::vector<Candidate> suggest(std::string_view raw,std::string_view left={},Options options={},std::string_view right={});
    // Call only after explicit selection in a non-sensitive field. Never stores left context.
    // Pass only confirmed explicit choices. The competitor must cover the same span.
    void trainSelection(std::string_view raw,std::string_view chosen,std::string_view competitor,
            std::string_view left={},std::string_view right={},bool prediction=false);
    // Permutation of caller-owned indices, retaining ties, duplicates and unknown words.
    std::vector<unsigned> rerank(std::string_view raw,const std::vector<std::string>& words,
            std::string_view left={},std::string_view right={},bool personal=false);
    /** 依默认顺序返回证据，宿主可按 index 自行设置门槛。 */
    std::vector<RankScore> rerankScored(std::string_view raw,const std::vector<std::string>& words,
            std::string_view left={},std::string_view right={},bool personal=false);
    /** 回滚一次有效点选；无可撤销记录时返回 false。 */
    bool undoLastSelection();
    void learn(std::string_view raw,std::string_view chosen);
    // Opt-in. Only pass confirmed text produced by this user, never an editor dump.
    void rememberSentence(std::string_view text,std::string_view keys={});
    std::vector<Candidate> predict(std::string_view left,std::string_view keys={},
            std::string_view right={},unsigned limit=3,Mode mode=Mode::Auto,bool context=true) const;
    // Drop transient composition buffers and context, retaining selection counts.
    void resetInput();
    void forget();
    bool forgetSentence(std::string_view text);
    std::string snapshot() const;
    void restore(std::string_view snapshot);
    std::vector<float> logits(std::string_view left) const;
};
}
