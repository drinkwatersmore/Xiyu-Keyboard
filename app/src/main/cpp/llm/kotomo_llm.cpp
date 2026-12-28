// See kotomo_llm.h.
#include "kotomo_llm.h"

#include <algorithm>
#include <cmath>
#include <vector>

#include "llama.h"

namespace kotomo {

namespace {

/** Prompt tokens fed to the model at a time. */
constexpr int kBatch = 512;
/** The kept scoring context: room for the prefix and the candidates. */
constexpr int kScoreCtx = 1024;

void add_tokens(llama_batch_ext * batch, const llama_token * tokens, int n, llama_pos pos0, bool logits_last) {
    llama_batch_ext_clear(batch);
    for (int i = 0; i < n; ++i) {
        const int32_t idx = llama_batch_ext_add_token(batch, 0, tokens[i]);
        const llama_pos pos = pos0 + i;
        llama_batch_ext_set_pos(batch, idx, &pos);
    }
    if (logits_last) llama_batch_ext_set_output_logits(batch, n - 1, true);
}

}  // namespace

size_t complete_utf8(const std::string & s) {
    size_t n = s.size();
    // Look back over at most 3 continuation bytes for a lead byte whose character is cut short.
    for (size_t back = 1; back <= 4 && back <= n; ++back) {
        const auto c = static_cast<unsigned char>(s[n - back]);
        if ((c & 0xC0) == 0x80) continue;  // a continuation byte
        size_t need = (c & 0x80) == 0 ? 1 : (c & 0xE0) == 0xC0 ? 2 : (c & 0xF0) == 0xE0 ? 3 : (c & 0xF8) == 0xF0 ? 4 : 1;
        return back < need ? n - back : n;
    }
    return n;
}

Llm * Llm::load(const std::string & path, int threads) {
    llama_model_params params = llama_model_default_params();
    params.n_gpu_layers = 0;
    llama_model * model = llama_model_load_from_file(path.c_str(), params);
    return model ? new Llm(model, std::max(1, threads)) : nullptr;
}

Llm::~Llm() {
    if (score_ctx_) llama_free(score_ctx_);
    llama_model_free(model_);
}

int Llm::generate(const std::string & prompt, int max_tokens, const Sampling & sampling,
                  const std::function<bool(const std::string &)> & on_text, std::string & out) {
    cancelled_ = false;
    out.clear();
    const llama_vocab * vocab = llama_model_get_vocab(model_);
    const int n_prompt = -llama_tokenize(vocab, prompt.c_str(), static_cast<int32_t>(prompt.size()), nullptr, 0, true, true);
    if (n_prompt <= 0) return -1;
    std::vector<llama_token> tokens(n_prompt);
    if (llama_tokenize(vocab, prompt.c_str(), static_cast<int32_t>(prompt.size()), tokens.data(), n_prompt, true, true) < 0) return -1;

    llama_context_params cp = llama_context_default_params();
    cp.n_ctx = static_cast<uint32_t>(n_prompt + max_tokens + 8);
    cp.n_batch = kBatch;
    cp.n_ubatch = kBatch;
    cp.n_threads = threads_;
    cp.n_threads_batch = threads_;
    cp.no_perf = true;
    cp.abort_callback = [](void * data) { return static_cast<Llm *>(data)->cancelled_.load(); };
    cp.abort_callback_data = this;
    llama_context * ctx = llama_init_from_model(model_, cp);
    if (!ctx) return -2;

    llama_sampler * smpl = llama_sampler_chain_init(llama_sampler_chain_default_params());
    if (sampling.temperature <= 0.0f) {
        llama_sampler_chain_add(smpl, llama_sampler_init_greedy());
    } else {
        llama_sampler_chain_add(smpl, llama_sampler_init_top_k(sampling.top_k));
        llama_sampler_chain_add(smpl, llama_sampler_init_top_p(sampling.top_p, 1));
        llama_sampler_chain_add(smpl, llama_sampler_init_temp(sampling.temperature));
        llama_sampler_chain_add(smpl, llama_sampler_init_dist(sampling.seed));
    }
    llama_batch_ext * batch = llama_batch_ext_init(ctx);

    int result = 0;
    llama_pos pos = 0;
    for (int at = 0; at < n_prompt && result == 0; at += kBatch) {
        const int n = std::min(kBatch, n_prompt - at);
        add_tokens(batch, tokens.data() + at, n, pos, at + n == n_prompt);
        if (llama_process(ctx, LLAMA_PROCESS_TYPE_DECODE, batch) != 0) result = cancelled_ ? 1 : -3;
        pos += n;
    }
    std::string text;
    for (int i = 0; i < max_tokens && result == 0; ++i) {
        if (cancelled_) { result = 1; break; }
        const llama_token token = llama_sampler_sample(smpl, ctx, -1);
        if (llama_vocab_is_eog(vocab, token)) break;
        char buf[256];
        const int n = llama_token_to_piece(vocab, token, buf, sizeof(buf), 0, false);
        if (n < 0) { result = -4; break; }
        text.append(buf, n);
        if (on_text && !on_text(text.substr(0, complete_utf8(text)))) { result = 1; break; }
        add_tokens(batch, &token, 1, pos, true);
        if (llama_process(ctx, LLAMA_PROCESS_TYPE_DECODE, batch) != 0) { result = cancelled_ ? 1 : -3; break; }
        pos += 1;
    }
    out = text.substr(0, complete_utf8(text));

    llama_batch_ext_free(batch);
    llama_sampler_free(smpl);
    llama_free(ctx);
    return result;
}

namespace {

std::vector<llama_token> tokenize(const llama_vocab * vocab, const std::string & text, bool special) {
    const int n = -llama_tokenize(vocab, text.c_str(), static_cast<int32_t>(text.size()), nullptr, 0, false, special);
    if (n <= 0) return {};
    std::vector<llama_token> tokens(n);
    if (llama_tokenize(vocab, text.c_str(), static_cast<int32_t>(text.size()), tokens.data(), n, false, special) < 0) return {};
    return tokens;
}

/** log p(token) under [logits] (one row of n_vocab), by a numerically stable log-softmax. */
float log_prob(const float * logits, int n_vocab, llama_token token) {
    float max = logits[0];
    for (int i = 1; i < n_vocab; ++i) max = std::max(max, logits[i]);
    double sum = 0;
    for (int i = 0; i < n_vocab; ++i) sum += std::exp(static_cast<double>(logits[i] - max));
    return logits[token] - max - static_cast<float>(std::log(sum));
}

}  // namespace

int Llm::score(const std::string & prefix, const std::vector<std::string> & candidates, std::vector<float> & out) {
    cancelled_ = false;
    out.assign(candidates.size(), -1e9f);
    if (candidates.empty()) return 0;
    const int seqs = static_cast<int>(candidates.size());
    if (seqs >= kScoreSeqs) return -1;
    const llama_vocab * vocab = llama_model_get_vocab(model_);
    const int n_vocab = llama_vocab_n_tokens(vocab);
    const std::vector<llama_token> head = tokenize(vocab, prefix, true);
    if (head.empty()) return -1;
    std::vector<std::vector<llama_token>> tails;
    size_t tail_total = 0;
    for (const std::string & c : candidates) {
        tails.push_back(tokenize(vocab, c, false));
        tail_total += tails.back().size();
    }
    if (head.size() + tail_total + 8 > static_cast<size_t>(kScoreCtx)) return -5;
    if (!score_ctx_) {
        llama_context_params cp = llama_context_default_params();
        cp.n_ctx = kScoreCtx;
        cp.n_batch = kBatch;
        cp.n_ubatch = kBatch;
        cp.n_seq_max = kScoreSeqs;
        cp.kv_unified = true;
        cp.n_threads = threads_;
        cp.n_threads_batch = threads_;
        cp.no_perf = true;
        cp.abort_callback = [](void * data) { return static_cast<Llm *>(data)->cancelled_.load(); };
        cp.abort_callback_data = this;
        score_ctx_ = llama_init_from_model(model_, cp);
        if (!score_ctx_) return -2;
        score_head_.clear();
    }
    llama_context * ctx = score_ctx_;
    llama_memory_t mem = llama_get_memory(ctx);
    for (int s = 1; s < kScoreSeqs; ++s) llama_memory_seq_rm(mem, s, -1, -1);
    // Keep what the last prefix shares with this one; its last token is always evaluated again,
    // since its logits (the first candidate token's distribution) are not kept.
    size_t common = 0;
    while (common < score_head_.size() && common < head.size() && score_head_[common] == head[common]) ++common;
    if (common >= head.size()) common = head.size() - 1;
    llama_memory_seq_rm(mem, 0, static_cast<llama_pos>(common), -1);
    score_head_.assign(head.begin(), head.begin() + common);

    llama_batch_ext * batch = llama_batch_ext_init(ctx);
    int result = 0;
    std::vector<float> first(seqs, -1e9f);
    for (size_t at = common; at < head.size() && result == 0; at += kBatch) {
        const size_t n = std::min<size_t>(kBatch, head.size() - at);
        const bool last = at + n == head.size();
        add_tokens(batch, head.data() + at, static_cast<int>(n), static_cast<llama_pos>(at), last);
        if (llama_process(ctx, LLAMA_PROCESS_TYPE_DECODE, batch) != 0) {
            result = cancelled_ ? 1 : -3;
            break;
        }
        score_head_.insert(score_head_.end(), head.begin() + at, head.begin() + at + n);
        if (last) {
            const float * row = llama_get_logits_ith(ctx, static_cast<int32_t>(n) - 1);
            if (!row) { result = -4; break; }
            for (int s = 0; s < seqs; ++s) if (!tails[s].empty()) first[s] = log_prob(row, n_vocab, tails[s][0]);
        }
    }
    if (result == 0) {
        for (int s = 0; s < seqs; ++s) llama_memory_seq_cp(mem, 0, s + 1, -1, -1);
        llama_batch_ext_clear(batch);
        std::vector<std::vector<int32_t>> rows(seqs);
        bool any = false;
        for (int s = 0; s < seqs; ++s) {
            for (size_t t = 0; t + 1 < tails[s].size(); ++t) {
                const int32_t idx = llama_batch_ext_add_token(batch, s + 1, tails[s][t]);
                const llama_pos pos = static_cast<llama_pos>(head.size() + t);
                llama_batch_ext_set_pos(batch, idx, &pos);
                llama_batch_ext_set_output_logits(batch, idx, true);
                rows[s].push_back(idx);
                any = true;
            }
        }
        if (any && llama_process(ctx, LLAMA_PROCESS_TYPE_DECODE, batch) != 0) result = cancelled_ ? 1 : -3;
        if (result == 0) {
            for (int s = 0; s < seqs; ++s) {
                if (tails[s].empty()) continue;
                float sum = first[s];
                for (size_t t = 1; t < tails[s].size(); ++t) {
                    const float * row = llama_get_logits_ith(ctx, rows[s][t - 1]);
                    if (!row) { sum = -1e9f; break; }
                    sum += log_prob(row, n_vocab, tails[s][t]);
                }
                out[s] = sum;
            }
        }
    }
    llama_batch_ext_free(batch);
    if (result != 0) {
        // A half-evaluated prefix is not trusted: the next call starts afresh.
        llama_memory_clear(mem, true);
        score_head_.clear();
    }
    return result;
}

}  // namespace kotomo
