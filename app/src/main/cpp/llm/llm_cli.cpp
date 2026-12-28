// A desktop check of the writing model (not part of the app): reads a prompt in the model's chat
// format from a file and prints what kotomo::Llm generates, with the time taken.
//   llm_cli model.gguf prompt.txt [temperature] [max_tokens]
//   llm_cli model.gguf --score prefix candidate...   (log-probability of each candidate)
#include <chrono>
#include <cstdio>
#include <cstdlib>
#include <fstream>
#include <sstream>
#include <string>
#include <vector>

#include "kotomo_llm.h"
#include "llama.h"

int main(int argc, char ** argv) {
    if (argc < 3) {
        std::fprintf(stderr, "usage: %s model.gguf prompt.txt [temperature] [max_tokens]\n", argv[0]);
        return 2;
    }
    llama_log_set([](ggml_log_level, const char *, void *) {}, nullptr);
    ggml_backend_load_all();
    if (std::string(argv[2]) == "--score") {
        kotomo::Llm * llm = kotomo::Llm::load(argv[1], 2);
        if (!llm || argc < 5) return 1;
        std::vector<std::string> cands(argv + 4, argv + argc);
        std::vector<float> scores;
        int r = 0;
        // Twice, then once more after a longer prefix: the kept prefix must give the same scores.
        const std::string more = std::string(argv[3]) + "\u3002";
        for (const std::string & p : {std::string(argv[3]), std::string(argv[3]), more, std::string(argv[3])}) {
            const auto t0 = std::chrono::steady_clock::now();
            r = llm->score(p, cands, scores);
            const auto t1 = std::chrono::steady_clock::now();
            for (size_t i = 0; i < cands.size(); ++i) std::printf("%8.2f  %s\n", scores[i], cands[i].c_str());
            std::fprintf(stderr, "[result %d, %.0f ms]\n", r, std::chrono::duration<double, std::milli>(t1 - t0).count());
        }
        delete llm;
        return r < 0 ? 1 : 0;
    }
    std::ifstream in(argv[2]);
    std::stringstream ss;
    ss << in.rdbuf();
    kotomo::Llm::Sampling s;
    s.temperature = argc > 3 ? std::strtof(argv[3], nullptr) : 0.0f;
    const int max_tokens = argc > 4 ? std::atoi(argv[4]) : 400;
    const auto t0 = std::chrono::steady_clock::now();
    kotomo::Llm * llm = kotomo::Llm::load(argv[1], 2);
    if (!llm) return 1;
    const auto t1 = std::chrono::steady_clock::now();
    std::string out;
    const int r = llm->generate(ss.str(), max_tokens, s, nullptr, out);
    const auto t2 = std::chrono::steady_clock::now();
    std::printf("%s\n", out.c_str());
    std::fprintf(stderr, "[result %d, load %.1fs, generate %.1fs]\n", r,
                 std::chrono::duration<double>(t1 - t0).count(), std::chrono::duration<double>(t2 - t1).count());
    delete llm;
    return r < 0 ? 1 : 0;
}
