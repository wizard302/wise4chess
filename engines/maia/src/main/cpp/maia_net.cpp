// Maia-3 forward pass. Wise4Chess, GPL-3.0-or-later.
//
// The arithmetic follows the model definition in CSSLab/maia3 (maia3/models.py, MAIA3Model),
// written anew: post-norm transformer blocks with RMSNorm, GELU feed-forward, attention with
// a generated per-head bias (GAB), and a policy head that scores every from-to square pair.
#include "maia_net.h"

#include <algorithm>
#include <cmath>
#include <cstring>
#include <fcntl.h>
#include <stdexcept>
#include <sys/mman.h>
#include <sys/stat.h>
#include <thread>
#include <unistd.h>

namespace maia {
namespace {

typedef float f4 __attribute__((vector_size(16)));

inline f4 load(const float *p) {
    f4 v;
    std::memcpy(&v, p, sizeof v);
    return v;
}

inline float sum(f4 v) { return (v[0] + v[1]) + (v[2] + v[3]); }

inline float dot(const float *a, const float *b, int n) {
    f4 s0 = {0, 0, 0, 0}, s1 = {0, 0, 0, 0};
    int i = 0;
    for (; i + 8 <= n; i += 8) {
        s0 += load(a + i) * load(b + i);
        s1 += load(a + i + 4) * load(b + i + 4);
    }
    float s = sum(s0 + s1);
    for (; i < n; i++) s += a[i] * b[i];
    return s;
}

/** Runs body(begin, end) over [0, n) on up to [threads] threads. */
template <typename Body> void parallel(int n, int threads, Body body) {
    int parts = std::min(threads, n);
    if (parts <= 1) {
        body(0, n);
        return;
    }
    std::vector<std::thread> workers;
    workers.reserve(parts - 1);
    int step = (n + parts - 1) / parts;
    for (int p = 1; p < parts; p++) {
        int begin = p * step, end = std::min(n, begin + step);
        if (begin < end) workers.emplace_back(body, begin, end);
    }
    body(0, std::min(n, step));
    for (auto &w : workers) w.join();
}

inline float gelu(float x) { return 0.5f * x * (1.0f + std::erf(x * 0.70710678118654752f)); }

void layerNorm(float *x, int n, const float *w, const float *b) {
    float mean = 0;
    for (int i = 0; i < n; i++) mean += x[i];
    mean /= n;
    float var = 0;
    for (int i = 0; i < n; i++) var += (x[i] - mean) * (x[i] - mean);
    var /= n;
    float inv = 1.0f / std::sqrt(var + 1e-5f);
    for (int i = 0; i < n; i++) x[i] = (x[i] - mean) * inv * w[i] + b[i];
}

// torch.nn.RMSNorm without an explicit eps uses the float32 machine epsilon.
void rmsNorm(float *x, int n, const float *w) {
    float squares = 0;
    for (int i = 0; i < n; i++) squares += x[i] * x[i];
    float inv = 1.0f / std::sqrt(squares / n + 1.1920928955078125e-07f);
    for (int i = 0; i < n; i++) x[i] = x[i] * inv * w[i];
}

} // namespace

Network::Network(const std::string &path, const Config &config, const std::vector<TensorLocation> &tensors)
    : c_(config) {
    int fd = open(path.c_str(), O_RDONLY | O_CLOEXEC);
    if (fd < 0) throw std::runtime_error("cannot open " + path);
    struct stat st;
    if (fstat(fd, &st) != 0) {
        close(fd);
        throw std::runtime_error("cannot read " + path);
    }
    mapSize_ = static_cast<size_t>(st.st_size);
    map_ = mmap(nullptr, mapSize_, PROT_READ, MAP_PRIVATE, fd, 0);
    close(fd);
    if (map_ == MAP_FAILED) {
        map_ = nullptr;
        throw std::runtime_error("cannot map " + path);
    }

    const long long d = c_.dim, ff = 2LL * c_.dim, hh = c_.headHidden;
    const long long inputs = 1LL * kPlanes * c_.history + 2LL * c_.eloDim;
    const long long hg = 1LL * c_.heads * c_.gabGen;
    const long long gabIn = c_.gabSquare > 0 ? 64LL * c_.gabSquare : d;
    if (c_.dim <= 0 || c_.heads <= 0 || c_.dim % c_.heads != 0 || c_.history <= 0) {
        munmap(map_, mapSize_);
        map_ = nullptr;
        throw std::runtime_error("unsupported network shape");
    }
    try {
        // Older checkpoints call the attention-bias generator "smolgen"; the Kotlin side
        // passes the names as they are, so both spellings are tried.
        auto find = [&](const std::string &gab, long long count) {
            const float *p = tensor(tensors, gab, count, true);
            if (p != nullptr) return p;
            std::string old = gab;
            old.replace(old.find("gab"), 3, "smolgen");
            return tensor(tensors, old, count);
        };
        gab_ = find("gab_shared_weight", 4096LL * c_.gabGen);
        eloLow_ = tensor(tensors, "elo_embedding_low.weight", c_.eloDim);
        eloHigh_ = tensor(tensors, "elo_embedding_high.weight", c_.eloDim);
        tokenW_ = tensor(tensors, "token_projection.weight", d * inputs);
        tokenB_ = tensor(tensors, "token_projection.bias", d);
        encoderNormW_ = tensor(tensors, "transformer.norm.weight", d);
        encoderNormB_ = tensor(tensors, "transformer.norm.bias", d);
        lastLnW_ = tensor(tensors, "last_ln.weight", d);
        lastLnB_ = tensor(tensors, "last_ln.bias", d);
        valueHidW_ = tensor(tensors, "fc_value_hid.weight", hh * d);
        valueHidB_ = tensor(tensors, "fc_value_hid.bias", hh);
        valueW_ = tensor(tensors, "fc_value.weight", 3 * hh);
        valueB_ = tensor(tensors, "fc_value.bias", 3);
        fromW_ = tensor(tensors, "proj_sq_from.weight", hh * d);
        toW_ = tensor(tensors, "proj_sq_to.weight", hh * d);
        promoW_ = tensor(tensors, "promo_bias_proj.weight", 4 * hh);

        for (int i = 0; i < c_.blocks; i++) {
            std::string p = "transformer.layers." + std::to_string(i) + ".";
            Layer l{};
            l.inProj = tensor(tensors, p + "self_attn.mha.in_proj_weight", 3 * d * d);
            l.outProj = tensor(tensors, p + "self_attn.mha.out_proj.weight", d * d);
            if (c_.gabSquare > 0) {
                l.sm1w = tensor(tensors, p + "self_attn.sm1.weight", c_.gabSquare * d);
                l.sm1b = tensor(tensors, p + "self_attn.sm1.bias", c_.gabSquare);
            }
            l.sm2w = tensor(tensors, p + "self_attn.sm2.weight", c_.gabHidden * gabIn);
            l.sm2b = tensor(tensors, p + "self_attn.sm2.bias", c_.gabHidden);
            l.ln1w = tensor(tensors, p + "self_attn.ln1.weight", c_.gabHidden);
            l.ln1b = tensor(tensors, p + "self_attn.ln1.bias", c_.gabHidden);
            l.sm3w = tensor(tensors, p + "self_attn.sm3.weight", hg * c_.gabHidden);
            l.sm3b = tensor(tensors, p + "self_attn.sm3.bias", hg);
            l.ln2w = tensor(tensors, p + "self_attn.ln2.weight", hg);
            l.ln2b = tensor(tensors, p + "self_attn.ln2.bias", hg);
            l.lin1w = tensor(tensors, p + "linear1.weight", ff * d);
            l.lin1b = tensor(tensors, p + "linear1.bias", ff);
            l.lin2w = tensor(tensors, p + "linear2.weight", d * ff);
            l.lin2b = tensor(tensors, p + "linear2.bias", d);
            l.norm1 = tensor(tensors, p + "norm1.weight", d);
            l.norm2 = tensor(tensors, p + "norm2.weight", d);
            layers_.push_back(l);
        }
    } catch (...) {
        munmap(map_, mapSize_);
        map_ = nullptr;
        throw;
    }

    input_.resize(kSquares * inputs);
    x_.resize(kSquares * d);
    tmp_.resize(kSquares * d);
    qkv_.resize(kSquares * 3 * d);
    heads_.resize(kSquares * d);
    hidden_.resize(kSquares * ff);
    bias_.resize(static_cast<size_t>(c_.heads) * 4096);
    scores_.resize(static_cast<size_t>(c_.heads) * kSquares);
    small_.resize(std::max({gabIn, hg, static_cast<long long>(c_.gabHidden), d + hh}));
    from_.resize(kSquares * hh);
    to_.resize(kSquares * hh);
}

Network::~Network() {
    if (map_ != nullptr) munmap(map_, mapSize_);
}

const float *Network::tensor(const std::vector<TensorLocation> &tensors, const std::string &name, long long count,
                             bool optional) const {
    for (const auto &t : tensors) {
        if (t.name != name) continue;
        if (t.count != count) throw std::runtime_error(name + ": unexpected size");
        if (t.offset < 0 || t.offset % 4 != 0 || static_cast<unsigned long long>(t.offset + 4 * count) > mapSize_) {
            throw std::runtime_error(name + ": outside the file");
        }
        return reinterpret_cast<const float *>(static_cast<const char *>(map_) + t.offset);
    }
    if (optional) return nullptr;
    throw std::runtime_error(name + ": missing");
}

// y[rows × out] = x[rows × in] · wᵀ + b, with w stored out × in as in torch.nn.Linear.
void Network::linear(const float *x, int rows, int in, const float *w, const float *b, int out, float *y) {
    int threads = static_cast<long long>(rows) * in * out < 2'000'000 ? 1 : threads_;
    parallel(out, threads, [=](int begin, int end) {
        for (int o = begin; o < end; o++) {
            const float *wo = w + static_cast<size_t>(o) * in;
            float bias = b != nullptr ? b[o] : 0.0f;
            int r = 0;
            // Four rows at a time: each weight row is loaded once for all four.
            for (; r + 4 <= rows; r += 4) {
                const float *x0 = x + static_cast<size_t>(r) * in;
                const float *x1 = x0 + in, *x2 = x1 + in, *x3 = x2 + in;
                f4 a0 = {0, 0, 0, 0}, a1 = a0, a2 = a0, a3 = a0;
                int i = 0;
                for (; i + 4 <= in; i += 4) {
                    f4 wv = load(wo + i);
                    a0 += load(x0 + i) * wv;
                    a1 += load(x1 + i) * wv;
                    a2 += load(x2 + i) * wv;
                    a3 += load(x3 + i) * wv;
                }
                float s0 = sum(a0), s1 = sum(a1), s2 = sum(a2), s3 = sum(a3);
                for (; i < in; i++) {
                    s0 += x0[i] * wo[i];
                    s1 += x1[i] * wo[i];
                    s2 += x2[i] * wo[i];
                    s3 += x3[i] * wo[i];
                }
                y[static_cast<size_t>(r) * out + o] = s0 + bias;
                y[static_cast<size_t>(r + 1) * out + o] = s1 + bias;
                y[static_cast<size_t>(r + 2) * out + o] = s2 + bias;
                y[static_cast<size_t>(r + 3) * out + o] = s3 + bias;
            }
            for (; r < rows; r++) y[static_cast<size_t>(r) * out + o] = dot(x + static_cast<size_t>(r) * in, wo, in) + bias;
        }
    });
}

// The generated attention bias, heads × 64 × 64 (query square, key square).
void Network::attentionBias(const Layer &l, const float *x, float *bias) {
    const int d = c_.dim, hg = c_.heads * c_.gabGen;
    float *summary = small_.data();
    int summarySize;
    if (c_.gabSquare > 0) {
        // Every square projected, then all of them flattened square by square.
        linear(x, kSquares, d, l.sm1w, l.sm1b, c_.gabSquare, summary);
        summarySize = kSquares * c_.gabSquare;
    } else {
        std::fill(summary, summary + d, 0.0f);
        for (int s = 0; s < kSquares; s++)
            for (int i = 0; i < d; i++) summary[i] += x[s * d + i];
        for (int i = 0; i < d; i++) summary[i] /= kSquares;
        summarySize = d;
    }
    std::vector<float> hidden(c_.gabHidden), generator(hg);
    linear(summary, 1, summarySize, l.sm2w, l.sm2b, c_.gabHidden, hidden.data());
    for (float &v : hidden) v = gelu(v);
    layerNorm(hidden.data(), c_.gabHidden, l.ln1w, l.ln1b);
    linear(hidden.data(), 1, c_.gabHidden, l.sm3w, l.sm3b, hg, generator.data());
    for (float &v : generator) v = gelu(v);
    layerNorm(generator.data(), hg, l.ln2w, l.ln2b);
    // bias[h][pair] = generator[h] · basis[pair], the basis shared by all layers.
    linear(generator.data(), c_.heads, c_.gabGen, gab_, nullptr, 4096, bias);
}

void Network::attention(const Layer &l, const float *x, float *out) {
    const int d = c_.dim, heads = c_.heads, hd = d / heads;
    linear(x, kSquares, d, l.inProj, nullptr, 3 * d, qkv_.data());
    attentionBias(l, x, bias_.data());
    const float scale = 1.0f / std::sqrt(static_cast<float>(hd));
    const float *qkv = qkv_.data();
    float *result = heads_.data();
    const float *bias = bias_.data();
    parallel(heads, heads * kSquares * kSquares * hd < 1'000'000 ? 1 : threads_, [=](int begin, int end) {
        float scores[kSquares];
        for (int h = begin; h < end; h++) {
            for (int i = 0; i < kSquares; i++) {
                const float *q = qkv + i * 3 * d + h * hd;
                float top = -INFINITY;
                for (int j = 0; j < kSquares; j++) {
                    const float *k = qkv + j * 3 * d + d + h * hd;
                    scores[j] = dot(q, k, hd) * scale + bias[(h * kSquares + i) * kSquares + j];
                    top = std::max(top, scores[j]);
                }
                float total = 0;
                for (int j = 0; j < kSquares; j++) total += scores[j] = std::exp(scores[j] - top);
                float *o = result + i * d + h * hd;
                std::fill(o, o + hd, 0.0f);
                for (int j = 0; j < kSquares; j++) {
                    const float p = scores[j] / total;
                    const float *v = qkv + j * 3 * d + 2 * d + h * hd;
                    for (int e = 0; e < hd; e++) o[e] += p * v[e];
                }
            }
        }
    });
    linear(heads_.data(), kSquares, d, l.outProj, nullptr, d, out);
}

void Network::evaluate(const float *features, float selfElo, float oppoElo, float *policy, float *value) {
    const int d = c_.dim, hh = c_.headHidden, ff = 2 * c_.dim;
    const int board = kPlanes * c_.history, inputs = board + 2 * c_.eloDim;

    // Ratings blend two learned embeddings: high at 0, low at 5000.
    auto embed = [&](float elo, float *to) {
        float low = std::min(std::max(elo, 0.0f), 5000.0f) / 5000.0f, high = 1.0f - low;
        for (int i = 0; i < c_.eloDim; i++) to[i] = low * eloLow_[i] + high * eloHigh_[i];
    };
    float *input = input_.data();
    for (int s = 0; s < kSquares; s++) {
        float *row = input + s * inputs;
        std::memcpy(row, features + s * board, sizeof(float) * board);
        embed(selfElo, row + board);
        embed(oppoElo, row + board + c_.eloDim);
    }
    float *x = x_.data(), *tmp = tmp_.data();
    linear(input, kSquares, inputs, tokenW_, tokenB_, d, x);

    for (const Layer &l : layers_) {
        attention(l, x, tmp);
        for (int i = 0; i < kSquares * d; i++) x[i] += tmp[i];
        for (int s = 0; s < kSquares; s++) rmsNorm(x + s * d, d, l.norm1);
        linear(x, kSquares, d, l.lin1w, l.lin1b, ff, hidden_.data());
        for (float &v : hidden_) v = gelu(v);
        linear(hidden_.data(), kSquares, ff, l.lin2w, l.lin2b, d, tmp);
        for (int i = 0; i < kSquares * d; i++) x[i] += tmp[i];
        for (int s = 0; s < kSquares; s++) rmsNorm(x + s * d, d, l.norm2);
    }
    for (int s = 0; s < kSquares; s++) layerNorm(x + s * d, d, encoderNormW_, encoderNormB_);

    // Policy: every from-square against every to-square, then promotions on top of the
    // seventh-to-eighth-rank pairs.
    float *from = from_.data(), *to = to_.data();
    linear(x, kSquares, d, fromW_, nullptr, hh, from);
    linear(x, kSquares, d, toW_, nullptr, hh, to);
    const float norm = 1.0f / std::sqrt(static_cast<float>(hh));
    linear(from, kSquares, hh, to, nullptr, kSquares, policy);
    for (int i = 0; i < 4096; i++) policy[i] *= norm;
    float promo[8][4];
    for (int file = 0; file < 8; file++)
        for (int piece = 0; piece < 4; piece++)
            promo[file][piece] = dot(to + (56 + file) * hh, promoW_ + piece * hh, hh) * std::sqrt(static_cast<float>(hh));
    float *promotions = policy + 4096;
    for (int fromFile = 0; fromFile < 8; fromFile++)
        for (int toFile = 0; toFile < 8; toFile++)
            for (int piece = 0; piece < 4; piece++)
                promotions[(fromFile * 8 + toFile) * 4 + piece] =
                    policy[(48 + fromFile) * 64 + 56 + toFile] + promo[toFile][piece];

    // Value: the mean square, normalised, through a small two-layer head.
    float *mean = small_.data(), *valueHidden = small_.data() + d;
    std::fill(mean, mean + d, 0.0f);
    for (int s = 0; s < kSquares; s++)
        for (int i = 0; i < d; i++) mean[i] += x[s * d + i];
    for (int i = 0; i < d; i++) mean[i] /= kSquares;
    layerNorm(mean, d, lastLnW_, lastLnB_);
    linear(mean, 1, d, valueHidW_, valueHidB_, hh, valueHidden);
    for (int i = 0; i < hh; i++) valueHidden[i] = std::max(valueHidden[i], 0.0f);
    linear(valueHidden, 1, hh, valueW_, valueB_, 3, value);
}

} // namespace maia
