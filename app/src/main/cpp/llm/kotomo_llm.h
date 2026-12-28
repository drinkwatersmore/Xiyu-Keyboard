// The on-device writing model: loads a GGUF model with llama.cpp and generates text for a prompt
// (the writing assistant's proofreading and rewriting, LocalLlm.kt). Plain C++, so the same code
// runs in the app (through kotomo_llm_jni.cpp) and on a desktop for testing prompts (llm_cli.cpp).
#pragma once

#include <atomic>
#include <cstdint>
#include <functional>
#include <string>
#include <vector>

struct llama_model;
struct llama_context;

namespace kotomo {

/** The most sequences a score() call uses: the prefix's and one per candidate. */
constexpr int kScoreSeqs = 9;

/** A loaded model. Generation is one request at a time; cancel() may come from any thread. */
class Llm {
public:
    /** Loads [path] (GGUF, memory-mapped); null when it cannot be read. */
    static Llm * load(const std::string & path, int threads);
    ~Llm();

    /** How sampling picks each token: temperature 0 means greedy (always the likeliest). */
    struct Sampling {
        float temperature = 0.0f;
        float top_p = 0.8f;
        int top_k = 20;
        uint32_t seed = 0;
    };

    /**
     * Generates up to [max_tokens] tokens after [prompt] (already in the model's chat format, with
     * special tokens), stopping at the end-of-turn token or when cancelled.
     * Inputs: [on_text] receives the whole text so far, cut to complete UTF-8 characters, after
     * each token; returning false stops.
     * Returns: 0 when done, 1 when cancelled or stopped, a negative number on failure.
     */
    int generate(const std::string & prompt, int max_tokens, const Sampling & sampling,
                 const std::function<bool(const std::string &)> & on_text, std::string & out);

    /**
     * Scores how likely each of [candidates] (at most kScoreSeqs - 1) is as the text that follows
     * [prefix] (raw text, may hold special tokens): the sum of the log-probabilities of its tokens.
     * All candidates are evaluated in one batch, each in its own sequence over the shared prefix.
     * The prefix stays in a kept context: the next call evaluates only where its prefix differs
     * (the text before the cursor grows a little; the hot words and the person's words stay).
     * Returns: 0 and one score per candidate in [out]; 1 when cancelled; negative on failure.
     */
    int score(const std::string & prefix, const std::vector<std::string> & candidates, std::vector<float> & out);

    /** Asks a running generate() to stop soon. */
    void cancel() { cancelled_ = true; }

private:
    explicit Llm(llama_model * model, int threads) : model_(model), threads_(threads) {}
    llama_model * model_;
    int threads_;
    /** The kept scoring context and the prefix tokens its sequence 0 holds. */
    llama_context * score_ctx_ = nullptr;
    std::vector<int32_t> score_head_;
    std::atomic<bool> cancelled_{false};
};

/** The length of the longest prefix of [s] made of complete UTF-8 characters. */
size_t complete_utf8(const std::string & s);

}  // namespace kotomo
