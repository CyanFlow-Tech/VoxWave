// Android arm64. Compile the transformer and the worker as one translation unit.
#include "tts_transformer.cpp"
#include "text_tokenizer.h"
#include "audio_tokenizer_decoder.h"

#include <arm_neon.h>
#if defined(RB_CPU_ONLY) && !defined(__ARM_FEATURE_DOTPROD)
#include <asm/hwcap.h>
#include <sys/auxv.h>
#endif
#include <array>
#include <cerrno>
#include <condition_variable>
#include <deque>
#include <iostream>
#include <mutex>
#include <sstream>
#include <thread>
#include <unistd.h>

namespace {
using namespace qwen3_tts;
using Tensor = ggml_tensor;
using Vec = std::vector<float>;
using Codes = std::array<int32_t, 16>;
constexpr int THREADS = 4, CONTEXT = 768, MAX_FRAMES = 640;
constexpr int CHUNK = 16, SAMPLES = 1920, VOCAB = 2048;

[[noreturn]] void fail(int line, const char *what, const char *detail = "") {
    fprintf(stderr, "RB worker failed at %d: %s %s\n", line, what, detail);
    fflush(stderr);
    std::_Exit(2); // fatal even on the decoder thread; don't unwind live backends
}
#define REQUIRE(x) do { if (!(x)) fail(__LINE__, #x); } while (0)
#define MODEL(obj, x) do { if (!(obj.x)) fail(__LINE__, #x, obj.get_error().c_str()); } while (0)

// Match this build's ggml_vdotq_s32 lane grouping, not just its final sum:
// FP32 rounding in each lane matters when comparing with the serial predictor.
#ifdef __ARM_FEATURE_DOTPROD
constexpr auto KERNEL = "SDOT";
inline int32x4_t dot16(int32x4_t acc, int8x16_t a, int8x16_t b) {
    return vdotq_s32(acc, a, b);
}
#else
constexpr auto KERNEL = "NEON";
inline int32x4_t dot16(int32x4_t acc, int8x16_t a, int8x16_t b) {
    auto lo = vmull_s8(vget_low_s8(a), vget_low_s8(b));
    auto hi = vmull_high_s8(a, b);
    return vaddq_s32(acc, vaddq_s32(vpaddlq_s16(lo), vpaddlq_s16(hi)));
}
#endif

// Two activations share each Q8_0 weight load. Keep the two partial
// sums and reduction order, including the GGML activation quantizer.
struct Q8 { __fp16 d; int8_t q[32]; };
static_assert(sizeof(Q8) == 34);
constexpr int MAX_WIDTH = 3072;
template<int B> void q8_batch(Tensor *out, int ith, int nth, void *) {
    auto w = out->src[0], x = out->src[1];
    const int n = w->ne[0], m = w->ne[1], blocks = n / 32;
    const auto quant = ggml_get_type_traits_cpu(GGML_TYPE_Q8_0)->from_float;
    alignas(64) Q8 a[B][MAX_WIDTH / 32];
    for (int j = 0; j < B; ++j) quant(static_cast<float *>(x->data) + j*n, a[j], n);
    for (int r = m*ith/nth; r < m*(ith+1)/nth; ++r) {
        const Q8 *row = static_cast<const Q8 *>(w->data) + r*blocks;
        float32x4_t sum[2][B] = {};
        for (int p = 0; p < blocks; p += 2) {
            #pragma unroll
            for (int u = 0; u < 2; ++u) {
                const auto &b = row[p+u];
                auto lo = vld1q_s8(b.q), hi = vld1q_s8(b.q+16);
                const float d = b.d;
                #pragma unroll
                for (int j = 0; j < B; ++j) {
                    const auto &z = a[j][p+u];
                    auto dot = dot16(vdupq_n_s32(0), lo, vld1q_s8(z.q));
                    dot = dot16(dot, hi, vld1q_s8(z.q+16));
                    sum[u][j] = vfmaq_n_f32(sum[u][j], vcvtq_f32_s32(dot), d*float(z.d));
                }
            }
        }
        for (int j = 0; j < B; ++j)
            static_cast<float *>(out->data)[j*m+r] = vaddvq_f32(sum[0][j]) + vaddvq_f32(sum[1][j]);
    }
}

// Persistent graph for one of the 15 residual codebooks. The fourth dimension
// of attention and KV is the sentence, never part of the sequence length.
struct PairPlan {
    ggml_context *ctx = nullptr;
    ggml_backend_sched_t sched = nullptr;
    ggml_cgraph *graph = nullptr;
    Tensor *input = nullptr, *logits = nullptr, *pos = nullptr;

    ~PairPlan() {
        if (sched) ggml_backend_sched_free(sched);
        if (ctx) ggml_free(ctx);
    }

    void init(TTSTransformer &tr, int step) {
        auto &model = tr.model_;
        auto &kv = tr.state_.code_pred_cache;
        const auto &cfg = model.config;
        const int d = cfg.head_dim, heads = cfg.n_attention_heads, keys = cfg.n_key_value_heads;
        const int width = cfg.code_pred_hidden_size;
        const int nt = step ? 1 : 2, rows = 2*nt, past = step ? step+1 : 0;
        const float scale = 1.f / sqrtf(float(d));
        ctx = ggml_init({ggml_graph_overhead_custom(1024, false) + 1024*ggml_tensor_overhead(), nullptr, true});
        REQUIRE(ctx);
        graph = ggml_new_graph_custom(ctx, 1024, false);
        input = ggml_new_tensor_2d(ctx, GGML_TYPE_F32, cfg.hidden_size, rows);
        pos = ggml_new_tensor_1d(ctx, GGML_TYPE_I32, nt);
        ggml_set_input(input);
        ggml_set_input(pos);
        auto mm = [&](Tensor *w, Tensor *x) {
            REQUIRE(w && w->type == GGML_TYPE_Q8_0 && x->ne[0] == w->ne[0]);
            if (!step && w != model.code_pred_proj) return ggml_mul_mat(ctx, w, x);
            REQUIRE(ggml_is_contiguous(w) && ggml_is_contiguous(x) && x->type == GGML_TYPE_F32 &&
                    x->ne[0] <= MAX_WIDTH && x->ne[0] % 64 == 0 && x->ne[1] == rows);
            Tensor *args[] = {w, x};
            return ggml_custom_4d(ctx, GGML_TYPE_F32, w->ne[1], rows, 1, 1, args, 2,
                                  step ? q8_batch<2> : q8_batch<4>, THREADS, nullptr);
        };
        auto norm = [&](Tensor *x, Tensor *w) { return ggml_mul(ctx, ggml_rms_norm(ctx, x, cfg.rms_norm_eps), w); };
        auto rope = [&](Tensor *x) {
            return ggml_rope_ext(ctx, x, pos, nullptr, d, GGML_ROPE_TYPE_NEOX, 0, cfg.rope_theta, 1, 0, 1, 0, 0);
        };
        auto perm = [&](Tensor *x) { return ggml_permute(ctx, x, 0, 2, 1, 3); };
        auto view = [&](Tensor *x, int len, int off) {
            return ggml_view_4d(ctx, x, d, keys, len, 2, x->nb[1], x->nb[2], x->nb[3], off*x->nb[2]);
        };

        // On 1.7B both hidden and *all* code embeddings start in Talker
        // space (2048). Project every input row, not just the two-token prefill.
        Tensor *h = input;
        if (model.code_pred_proj) {
            h = mm(model.code_pred_proj, h);
            if (model.code_pred_proj_bias) h = ggml_add(ctx, h, model.code_pred_proj_bias);
        }
        REQUIRE(h->ne[0] == width);
        for (int i = 0; i < cfg.code_pred_layers; ++i) {
            auto &layer = model.code_pred_layers[i];
            Tensor *a = norm(h, layer.attn_norm), *q, *k, *v;
            if (step) {
                auto qkv = mm(layer.attn_qkv, a);
                auto part = [&](int count, int offset) {
                    return ggml_view_4d(ctx, qkv, d, count, nt, 2, sizeof(float)*d,
                                        qkv->nb[1], nt*qkv->nb[1], sizeof(float)*offset*d);
                };
                q = part(heads, 0); k = part(keys, heads); v = part(keys, heads+keys);
            } else {
                q = ggml_reshape_4d(ctx, mm(layer.attn_q, a), d, heads, nt, 2);
                k = ggml_reshape_4d(ctx, mm(layer.attn_k, a), d, keys, nt, 2);
                v = ggml_reshape_4d(ctx, mm(layer.attn_v, a), d, keys, nt, 2);
            }
            q = rope(norm(q, layer.attn_q_norm));
            k = rope(norm(k, layer.attn_k_norm));
            auto kc = kv.k_cache[i], vc = kv.v_cache[i];
            ggml_build_forward_expand(graph, ggml_cpy(ctx, k, view(kc, nt, past)));
            ggml_build_forward_expand(graph, ggml_cpy(ctx, v, view(vc, nt, past)));
            Tensor *y;
            if (step) {
                y = ggml_flash_attn_ext(ctx, perm(q), perm(view(kc, past+1, 0)),
                                        perm(view(vc, past+1, 0)), nullptr, scale, 0, 0);
                ggml_flash_attn_ext_set_prec(y, GGML_PREC_F32);
            } else {
                auto scores = ggml_diag_mask_inf(ctx, ggml_mul_mat(ctx, perm(k), perm(q)), 0);
                y = ggml_mul_mat(ctx, ggml_cont(ctx, ggml_transpose(ctx, perm(v))),
                                 ggml_soft_max_ext(ctx, scores, nullptr, scale, 0));
            }
            h = ggml_add(ctx, mm(layer.attn_output, ggml_cont_2d(ctx, perm(y), heads*d, rows)), h);
            auto up = mm(layer.ffn_gate_up, norm(h, layer.ffn_norm));
            h = ggml_add(ctx, mm(layer.ffn_down, ggml_swiglu(ctx, up)), h);
        }
        h = norm(h, model.code_pred_output_norm);
        if (!step) h = ggml_cont(ctx, ggml_view_2d(ctx, h, width, 2, 2*h->nb[1], h->nb[1]));
        logits = ggml_mul_mat(ctx, model.code_pred_head[step], h);
        ggml_set_output(logits);
        ggml_build_forward_expand(graph, logits);
        sched = ggml_backend_sched_new(&tr.state_.backend, nullptr, 1, 1024, false, false);
        REQUIRE(sched && ggml_backend_sched_alloc_graph(sched, graph));
    }
};

struct Sentence {
    int slot = 0, past = 0, frames = 0;
    bool done = false;
    bool use_sampling = false;
    std::mt19937 rng{42};
    int max_frames = MAX_FRAMES;
    Vec hidden, logits, pad, trail, probs, sum, row;
    std::unordered_set<int32_t> seen;
    Codes code{};
    std::vector<int32_t> pending;

    bool start(TTSTransformer &tr, const TextTokenizer &tok, int index, const std::string &text, const Vec &speaker,
               const std::vector<int32_t> &instruct) {
        slot = index;
        if (text.size() > 4096) return false;
        auto tokens = tok.encode_for_tts(text);
        if (tokens.size() > 192) return false;
        const int width = tr.get_config().hidden_size;
        // Short or style-conditioned prompts can miss EOS under greedy decoding. Use seeded
        // Talker sampling per sentence so pairing never changes the RNG state.
        Vec prefill, output;
        use_sampling = !instruct.empty() || (width == 1024 && tokens.size() <= 20);
        max_frames = std::min(MAX_FRAMES, 64 + 12*std::max(1, int(tokens.size())-8));
        if (instruct.empty()) {
            MODEL(tr, build_prefill_graph(tokens.data(), tokens.size(), speaker.data(), 2050, prefill, trail, pad, true));
        } else {
            MODEL(tr, build_prefill_graph_instruct(tokens.data(), tokens.size(), speaker.data(), 2050,
                  instruct.data(), instruct.size(), prefill, trail, pad, true));
        }
        past = prefill.size() / width;
        REQUIRE(past > 0 && past < CONTEXT && pad.size() == size_t(width));
        MODEL(tr, forward_prefill(prefill.data(), past, 0, output, &logits, slot));
        hidden = tr.last_hidden_;
        sum.resize(width); row.resize(width); probs.resize(logits.size());
        pending.reserve((CHUNK+1)*16);
        return true;
    }

    void sample(TTSTransformer &tr) {
        sample_token_params p;
        p.vocab_size = tr.get_config().codec_vocab_size;
        p.eos_id = tr.get_config().codec_eos_id;
        p.suppress_start = p.vocab_size-1024;
        p.repetition_penalty = 1.05f; p.temperature = use_sampling ? 0.9f : 0.f; p.top_k = 50;
        p.min_new_tokens = 2; p.n_generated = frames;
        code[0] = sample_token(logits, seen, nullptr, nullptr, probs, rng, p);
        done = code[0] == p.eos_id;
        if (!done) {
            REQUIRE(code[0] >= 0 && code[0] < VOCAB);
            seen.insert(code[0]);
        }
    }

    void advance(TTSTransformer &tr) {
        auto &model = tr.model_;
        MODEL(tr, lookup_single_embedding_row(model.codec_embd, code[0], sum.data()));
        for (int t = 0; t < 15; ++t) {
            MODEL(tr, lookup_single_embedding_row(model.code_pred_embd[t], code[t+1], row.data()));
            for (size_t j = 0; j < sum.size(); ++j) sum[j] += row[j];
        }
        size_t offset = size_t(frames)*sum.size();
        auto overlay = offset < trail.size() ? trail.data()+offset : pad.data();
        for (size_t j = 0; j < sum.size(); ++j) sum[j] += overlay[j];
        MODEL(tr, forward_step(sum.data(), past, logits, &hidden, slot));
        ++past; ++frames;
    }
};

void predict_pair(TTSTransformer &tr, PairPlan *plans, Sentence *s) {
    const auto &m = tr.model_;
    const int width = m.config.hidden_size;
    for (int t = 0; t < 15; ++t) {
        auto &p = plans[t];
        auto dst = static_cast<float *>(p.input->data); // CPU only
        for (int j = 0; j < 2; ++j) {
            if (!t) {
                memcpy(dst, s[j].hidden.data(), width*sizeof(float));
                dst += width;
            }
            MODEL(tr, lookup_single_embedding_row(t ? m.code_pred_embd[t-1] : m.codec_embd, s[j].code[t], dst));
            dst += width;
        }
        const int32_t positions[] = {t ? t+1 : 0, 1};
        ggml_backend_tensor_set(p.pos, positions, 0, (t ? 1 : 2)*sizeof(int32_t));
        REQUIRE(ggml_backend_sched_graph_compute(p.sched, p.graph) == GGML_STATUS_SUCCESS);
        for (int j = 0; j < 2; ++j) {
            const float *z = static_cast<float *>(p.logits->data) + j*VOCAB;
            const float *best = std::max_element(z, z+VOCAB);
            REQUIRE(std::isfinite(*best));
            s[j].code[t+1] = best-z;
        }
    }
}

// Per request: a single consumer owns both streams and the decoder. Jobs own
// their codes; no references to the producer's live buffers cross the queue.
class DecodeQueue {
#if defined(RB_CPU_ONLY) && !defined(__ARM_FEATURE_DOTPROD)
    // Baseline ARM64: two concurrent four-thread pools can stall on mobile.
    // Defer decoding until generation finishes. The queue holds only codes
    // (at most 2 * MAX_FRAMES * 16 integers), not intermediate PCM tensors.
    static constexpr bool deferred = true;
#else
    static constexpr bool deferred = false;
#endif
    struct Job { int slot; bool last; std::vector<int32_t> codes; };
    AudioTokenizerDecoder &decoder;
    vocoder_stream streams[2] = {vocoder_stream(72), vocoder_stream(72)};
    std::mutex mu;
    std::condition_variable changed;
    std::deque<Job> jobs;
    bool closed = false;
    std::thread worker;

    void consume() {
        Vec raw;
        for (;;) {
            std::unique_lock<std::mutex> lock(mu);
            changed.wait(lock, [&]{ return closed || !jobs.empty(); });
            if (jobs.empty()) return;
            Job job = std::move(jobs.front());
            jobs.pop_front();
            lock.unlock(); changed.notify_one();
            const int n = job.codes.size()/16;
            auto &dest = pcm[job.slot];
            MODEL(decoder, decode_chunk(streams[job.slot], job.codes.data(), n, raw, job.last));
            REQUIRE(raw.size() == size_t(n)*SAMPLES);
            for (float x : raw) dest.push_back(int16_t(std::clamp(x, -1.f, 1.f)*32767.f));
            ++chunks[job.slot];
        }
    }

public:
    std::vector<int16_t> pcm[2];
    int chunks[2] = {};
    explicit DecodeQueue(AudioTokenizerDecoder &d) : decoder(d) {
        if (!deferred) worker = std::thread(&DecodeQueue::consume, this);
    }
    void submit(Sentence &s, bool last) {
        // Hold one frame to distinguish a full final chunk at exact multiples
        // of 16. The lookahead belongs to the NEXT chunk, never to both.
        if (!last) {
            s.pending.insert(s.pending.end(), s.code.begin(), s.code.end());
            if (s.pending.size() < (CHUNK+1)*16) return;
        }
        const size_t take = last ? s.pending.size() : CHUNK*16;
        REQUIRE(take && take <= CHUNK*16);
        std::unique_lock<std::mutex> lock(mu);
        if (!deferred) changed.wait(lock, [&]{ return jobs.size() < 2; });
        jobs.push_back({s.slot, last, std::vector<int32_t>(s.pending.begin(), s.pending.begin()+take)});
        s.pending.erase(s.pending.begin(), s.pending.begin()+take);
        lock.unlock(); changed.notify_one();
    }
    void finish(bool cancel) {
        {
            std::lock_guard<std::mutex> lock(mu);
            closed = true;
            if (cancel) jobs.clear();
        }
        changed.notify_one();
        if (deferred) consume(); else worker.join();
    }
};

void write_wav(const DecodeQueue &audio, const Sentence *s, int count) {
    const uint32_t size = (s[0].frames + s[1].frames)*SAMPLES*2;
    // Android arm64 little-endian, mono PCM16, 24000 Hz. No extra RIFF chunks.
    uint8_t header[44] = {};
    auto put = [&](int off, uint32_t val) { memcpy(header+off, &val, 4); };
    memcpy(header, "RIFF", 4); put(4, 36+size); memcpy(header+8, "WAVEfmt ", 8);
    put(16, 16); put(20, 0x00010001); put(24, 24000); put(28, 48000);
    put(32, 0x00100002); memcpy(header+36, "data", 4); put(40, size);
    FILE *file = fopen("out/ggml.wav", "wb");
    REQUIRE(file && fwrite(header, 1, sizeof(header), file) == sizeof(header));
    for (int i = 0; i < count; ++i) {
        auto &pcm = audio.pcm[i];
        REQUIRE(s[i].done && pcm.size() == size_t(s[i].frames)*SAMPLES);
        REQUIRE(fwrite(pcm.data(), sizeof(int16_t), pcm.size(), file) == pcm.size());
    }
    REQUIRE(fclose(file) == 0);
}

void request(TTSTransformer &tr, TextTokenizer &tok, PairPlan *plans, AudioTokenizerDecoder &decoder,
             const char *backend, int reply, const std::string &id, int speaker_id, int count, std::string *text,
             const std::string &style) {
    std::vector<int32_t> instruct;
    if (!style.empty()) {
        if (tr.get_config().hidden_size == 2048 && style.size() <= 640) instruct = tok.encode_instruct(style);
        if (instruct.empty() || instruct.size() > 192) {
            REQUIRE(dprintf(reply, "RB %s STYLE 0\n", id.c_str()) > 0);
            return;
        }
    }
    Sentence s[2];
    Vec speaker;
    MODEL(tr, named_speaker_row(speaker_id, speaker));
    tr.clear_kv_cache();
    tr.clear_code_pred_kv_cache();
    bool limit = false;
    for (int i = 0; i < count; ++i) {
        if (!s[i].start(tr, tok, i, text[i], speaker, instruct)) { limit = true; break; }
    }
    DecodeQueue audio(decoder);
    int paired = 0, single = 0;
    const bool verify = getenv("RB_VERIFY_PAIR") != nullptr;
    const bool trace = getenv("RB_TRACE_CODES") != nullptr;
    std::vector<int32_t> residual;
    while (!limit) {
        int live = 0, index = 0;
        for (int i = 0; i < count; ++i) {
            auto &v = s[i];
            if (v.done) continue;
            v.sample(tr);
            if (v.done) { audio.submit(v, true); continue; }
            // Sample EOS before the limit check, but never grow the KV buffer:
            // both sentence slots and all persistent predictor plans stay valid.
            if (v.frames >= v.max_frames || v.past >= CONTEXT) { limit = true; break; }
            index = i; ++live;
        }
        if (limit || !live) break;
        if (live == 2) {
            predict_pair(tr, plans, s);
            if (verify) for (auto &v : s) {
                MODEL(tr, predict_codes_autoregressive(v.hidden.data(), v.code[0], residual, 0.f));
                REQUIRE(std::equal(residual.begin(), residual.end(), v.code.begin()+1));
            }
            ++paired;
        } else {
            // Predictor KV is frame-local. Slot zero works even when the
            // surviving Talker uses slot one, and reuses the same serial plans.
            auto &v = s[index];
            MODEL(tr, predict_codes_autoregressive(v.hidden.data(), v.code[0], residual, 0.f));
            REQUIRE(residual.size() == 15);
            std::copy(residual.begin(), residual.end(), v.code.begin()+1);
            ++single;
        }
        if (trace) for (int i = 0; i < count; ++i) if (!s[i].done) {
            std::ostringstream line;
            for (auto value : s[i].code) line << ' ' << value;
            fprintf(stderr,"CODES %s %d %d%s\n",id.c_str(),i,s[i].frames,line.str().c_str());
        }
        for (int i = 0; i < count; ++i) if (!s[i].done) audio.submit(s[i], false);
        for (int i = 0; i < count; ++i) if (!s[i].done) s[i].advance(tr);
    }
    audio.finish(limit);
    fprintf(stderr, "RB job=%s talker=CPU threads=4 predictor=%s decoder=%s paired_steps=%d single_steps=%d "
                    "chunks=%d+%d frames=%d+%d status=%s\n", id.c_str(), KERNEL, backend, paired, single,
            audio.chunks[0], audio.chunks[1], s[0].frames, s[1].frames, limit ? "LIMIT" : "OK");
    if (limit) {
        REQUIRE(dprintf(reply, "RB %s LIMIT 0\n", id.c_str()) > 0);
        return;
    }
    write_wav(audio, s, count);
    REQUIRE(dprintf(reply, "RB %s OK %d %d\n", id.c_str(), s[0].frames+s[1].frames, s[0].frames) > 0);
}
} // namespace

int main(int argc, char **argv) {
#if defined(RB_CPU_ONLY) && !defined(__ARM_FEATURE_DOTPROD)
    if (argc == 2 && !strcmp(argv[1], "--features")) {
        constexpr unsigned long fast = HWCAP_ASIMDDP | HWCAP_FPHP | HWCAP_ASIMDHP;
        puts((getauxval(AT_HWCAP) & fast) == fast ? "FAST" : "BASE");
        return 0;
    }
#endif
    const int reply = dup(STDOUT_FILENO);
    REQUIRE(reply >= 0 && dup2(STDERR_FILENO, STDOUT_FILENO) >= 0);
#ifdef RB_CPU_ONLY
    REQUIRE(argc == 4 && !strcmp(argv[3], "CPU"));
    REQUIRE(unsetenv("QWEN3_TTS_MAX_STRICT") == 0); // HTP-only placement audit
    fprintf(stderr, "RB CPU kernel=%s llamafile=%d\n", KERNEL, ggml_cpu_has_llamafile());
#ifdef RB_LLAMAFILE
    REQUIRE(ggml_cpu_has_llamafile());
#endif
#else
    REQUIRE(argc == 4 && (!strcmp(argv[3], "HTP0") || !strcmp(argv[3], "CPU")));
#endif
    REQUIRE(mkdir("out", 0700) == 0 || errno == EEXIST);
    REQUIRE(unsetenv("QWEN3_TTS_FORCE_CPU") == 0);
    REQUIRE(setenv("QWEN3_TTS_TRANSFORMER_BACKEND", "CPU", 1) == 0);
    REQUIRE(setenv("QWEN3_TTS_DECODER_BACKEND", argv[3], 1) == 0);
    // decode_chunk requires the same stateful max_graph on CPU and HTP.
    REQUIRE(setenv("QWEN3_TTS_MAX_VOCODER", "1", 1) == 0);
    REQUIRE(setenv("QWEN3_TTS_VALIDATE_LOGITS", "1", 1) == 0);

    TextTokenizer tok;
    auto gguf = gguf_init_from_file(argv[1], {true, nullptr});
    REQUIRE(gguf);
    MODEL(tok, load_from_gguf(gguf));
    gguf_free(gguf);
    TTSTransformer tr;
    MODEL(tr, load_model(argv[1]));
    tr.set_n_threads(THREADS);
    tr.rng_.seed(42);
    const auto &cfg = tr.get_config();
    REQUIRE(tr.state_.threadpool && ggml_backend_is_cpu(tr.state_.backend));
    REQUIRE(cfg.n_codebooks == 16 && cfg.code_pred_vocab_size == VOCAB && cfg.code_pred_layers == 5);
    MODEL(tr, init_kv_cache(CONTEXT, 2));
    MODEL(tr, init_code_pred_kv_cache(16, 2));
    PairPlan plans[15];
    for (int t = 0; t < 15; ++t) plans[t].init(tr, t);
    AudioTokenizerDecoder decoder;
    MODEL(decoder, load_model(argv[2]));
    decoder.set_n_threads(THREADS);
    REQUIRE(decoder.get_config().sample_rate == 24000 && decoder.get_config().n_codebooks == 16);
    fprintf(stderr, "RB loaded talker=CPU/%d predictor=%s/%d decoder=%s kv=72 chunk=16+1 ctx=%d max_frames=%d\n",
            cfg.hidden_size, KERNEL, cfg.code_pred_hidden_size, argv[3], CONTEXT, MAX_FRAMES);
    REQUIRE(dprintf(reply, "RB READY\n") > 0);
    std::string header;
    while (std::getline(std::cin, header)) {
        std::istringstream fields(header);
        std::string id, extra, text[2];
        int speaker, count;
        REQUIRE((fields >> id >> speaker >> count) && (count == 1 || count == 2));
        std::string style;
        if (fields >> extra) {
            REQUIRE(extra == "style" && !(fields >> extra));
            REQUIRE(std::getline(std::cin, style));
        }
        for (int i = 0; i < count; ++i) {
            REQUIRE(std::getline(std::cin, text[i]));
            if (!text[i].empty() && text[i].back() == '\r') text[i].pop_back();
            REQUIRE(!text[i].empty());
        }
        request(tr, tok, plans, decoder, argv[3], reply, id, speaker, count, text, style);
    }
    close(reply);
    return std::cin.eof() ? 0 : 2;
}
