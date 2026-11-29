// Maia-3 forward pass: the network of https://github.com/CSSLab/maia3 written out in plain C++
// for inference only. Wise4Chess, GPL-3.0-or-later.
#pragma once

#include <cstddef>
#include <string>
#include <vector>

namespace maia {

/** Sizes of one Maia-3 network; read from its weights by the Kotlin side. */
struct Config {
    int dim;        // width of the transformer
    int heads;      // attention heads
    int headHidden; // width of the policy and value heads
    int eloDim;     // width of the rating embeddings
    int gabGen;     // size of the attention-bias basis per head
    int gabSquare;  // per-square projection before the bias generator, 0 = mean of squares
    int gabHidden;  // width of the bias generator
    int blocks;     // transformer blocks
    int history;    // positions in the input
};

constexpr int kSquares = 64;
constexpr int kPlanes = 12;
constexpr int kPolicySize = 64 * 64 + 8 * 8 * 4;
constexpr int kValueSize = 3;

/** Where one tensor's float32 data starts in the weights file, and how many values it has. */
struct TensorLocation {
    std::string name;
    long long offset;
    long long count;
};

class Network {
  public:
    /** Maps [path] into memory. Throws std::runtime_error if a tensor is missing or misplaced. */
    Network(const std::string &path, const Config &config, const std::vector<TensorLocation> &tensors);
    ~Network();
    Network(const Network &) = delete;
    Network &operator=(const Network &) = delete;

    void setThreads(int threads) { threads_ = threads < 1 ? 1 : threads; }

    /**
     * One forward pass. [features] holds 64 squares × history × 12 planes, square-major;
     * [policy] receives 4352 move logits and [value] the loss, draw and win logits.
     * Not reentrant: callers serialise.
     */
    void evaluate(const float *features, float selfElo, float oppoElo, float *policy, float *value);

  private:
    struct Layer {
        const float *inProj, *outProj;
        const float *sm1w, *sm1b, *sm2w, *sm2b, *ln1w, *ln1b, *sm3w, *sm3b, *ln2w, *ln2b;
        const float *lin1w, *lin1b, *lin2w, *lin2b, *norm1, *norm2;
    };

    const float *tensor(const std::vector<TensorLocation> &tensors, const std::string &name, long long count,
                        bool optional = false) const;
    void linear(const float *x, int rows, int in, const float *w, const float *b, int out, float *y);
    void attention(const Layer &layer, const float *x, float *out);
    void attentionBias(const Layer &layer, const float *x, float *bias);

    Config c_;
    int threads_ = 1;
    void *map_ = nullptr;
    size_t mapSize_ = 0;

    const float *gab_, *eloLow_, *eloHigh_, *tokenW_, *tokenB_;
    const float *encoderNormW_, *encoderNormB_, *lastLnW_, *lastLnB_;
    const float *valueHidW_, *valueHidB_, *valueW_, *valueB_;
    const float *fromW_, *toW_, *promoW_;
    std::vector<Layer> layers_;

    // Scratch space, sized once.
    std::vector<float> input_, x_, tmp_, qkv_, heads_, hidden_, bias_, scores_, small_, from_, to_;
};

} // namespace maia
