// Finds words we already know (the lyrics) in the sound: how surely they are sung there, and when each one starts and ends.
// Built on whisper.cpp (MIT, see w/LICENSE). Including the source gives access to the decoder's attention.
#include "w/src/whisper.cpp"
#include "ears.h"

// An encoder for Apple's chips, not wanted here.
extern "C" {
struct whisper_aneforge_context * whisper_aneforge_init(const char *) { return nullptr; }
void whisper_aneforge_encode(struct whisper_aneforge_context *, int64_t, int64_t, const float *, float *) {}
void whisper_aneforge_free(struct whisper_aneforge_context *) {}
}

namespace {
/** Which moment of the sound belongs to which token: the cheapest way through the attention, never going back. */
std::vector<int> path(const std::vector<float> & w, int tokens, int frames) {
    std::vector<float> c((size_t) (tokens + 1) * (frames + 1), INFINITY); std::vector<uint8_t> t((size_t) (tokens + 1) * (frames + 1), 0); c[0] = 0;
    auto at = [&](int i, int j) { return (size_t) i * (frames + 1) + j; };
    for (int j = 1; j <= frames; j++) for (int i = 1; i <= tokens; i++) {
        const float a = c[at(i - 1, j - 1)], b = c[at(i - 1, j)], d = c[at(i, j - 1)]; float m; int k;
        if (a < b && a < d) { m = a; k = 0; } else if (b < a && b < d) { m = b; k = 1; } else { m = d; k = 2; }
        c[at(i, j)] = m - w[(size_t) (i - 1) * frames + j - 1]; t[at(i, j)] = (uint8_t) k;
    }
    std::vector<int> first(tokens, 0); int i = tokens, j = frames;
    while (i > 0 && j > 0) { first[i - 1] = j - 1; const int k = t[at(i, j)]; if (k == 0) { i--; j--; } else if (k == 1) i--; else j--; }
    return first;
}

struct Ears { whisper_context * ctx; whisper_state * quiet; };

bool hear(whisper_context * ctx, whisper_state * s, const float * pcm, int n, int threads) {
    // Only as much of the 30-second window as there is sound: much faster.
    s->exp_n_audio_ctx = std::min(1500, std::max(512, (n / 320 + 63) / 64 * 64 + 64));
    return !whisper_pcm_to_mel_with_state(ctx, s, pcm, n, threads) && !whisper_encode_with_state(ctx, s, 0, threads);
}

/** How likely each of the [k] pieces after the first [head] is, as a logarithm. */
bool read(whisper_context * ctx, whisper_state * s, const std::vector<whisper_token> & t, int head, int k, int threads, std::vector<float> & p) {
    whisper_kv_cache_clear(s->kv_self); whisper_batch_prep_legacy(s->batch, t.data(), (int) t.size(), 0, 0); for (size_t i = 0; i < t.size(); i++) s->batch.logits[i] = 1;
    whisper_kv_cache_seq_rm(s->kv_self, 0, 0, -1);
    if (!whisper_decode_internal(*ctx, *s, s->batch, threads, true, nullptr, nullptr) || !s->aheads_cross_QKs) return false;
    const int vocab = ctx->vocab.n_vocab, eot = whisper_token_eot(ctx); p.resize(k);
    for (int i = 0; i < k; i++) {
        const float * l = s->logits.data() + (size_t) vocab * (head + i - 1); float m = -INFINITY; for (int v = 0; v < eot; v++) m = std::max(m, l[v]);
        double z = 0; for (int v = 0; v < eot; v++) z += exp(l[v] - m);
        p[i] = (float) (l[t[head + i]] - m - log(z));
    }
    return true;
}
}

void * ears_open(const char * model) {
    whisper_log_set([](ggml_log_level, const char *, void *) {}, nullptr);
    whisper_context_params p = whisper_context_default_params(); p.use_gpu = false; p.flash_attn = false; p.dtw_token_timestamps = true; p.dtw_aheads_preset = WHISPER_AHEADS_BASE;
    auto * ctx = whisper_init_from_file_with_params(model, p); if (!ctx) return nullptr;
    auto * e = new Ears { ctx, whisper_init_state(ctx) };
    // What the words are worth without any sound, to compare with.
    std::vector<float> nothing(9 * 16000, 0.f); if (!e->quiet || !hear(ctx, e->quiet, nothing.data(), (int) nothing.size(), 4)) { ears_close(e); return nullptr; }
    return e;
}
void ears_close(void * h) { auto * e = (Ears *) h; if (e->quiet) whisper_free_state(e->quiet); whisper_free(e->ctx); delete e; }

int ears_hear(void * h, const float * pcm, int n, int threads) { auto * c = ((Ears *) h)->ctx; return hear(c, c->state, pcm, n, threads) ? 0 : 1; }

int ears_find(void * h, int n, const char * lang, const char * text, int threads, int most, int * ids, float * start, float * gain) {
    auto * ctx = ((Ears *) h)->ctx; auto * s = ctx->state;
    std::vector<whisper_token> x(256); const int k = whisper_tokenize(ctx, text, x.data(), 200); if (k <= 0 || k > most - 1) return 0;
    std::vector<whisper_token> t = { whisper_token_sot(ctx), whisper_token_lang(ctx, whisper_lang_id(lang)), whisper_token_transcribe(ctx), whisper_token_not(ctx) };
    const int head = (int) t.size(); t.insert(t.end(), x.begin(), x.begin() + k); t.push_back(whisper_token_eot(ctx));
    std::vector<float> none, here; if (!read(ctx, ((Ears *) h)->quiet, t, head, k, threads, none) || !read(ctx, s, t, head, k, threads, here)) return 0;
    for (int i = 0; i < k; i++) { ids[i] = x[i]; gain[i] = here[i] - none[i]; }
    // Attention of every token, each head brought to the same scale, small spikes removed, then averaged.
    auto * q = s->aheads_cross_QKs; const int nt = (int) q->ne[0], ctxf = (int) q->ne[1], heads = (int) q->ne[2]; const int frames = std::min(ctxf, n / 320), rows = k + 1;
    std::vector<float> d((size_t) nt * ctxf * heads); ggml_backend_tensor_get(q, d.data(), 0, d.size() * sizeof(float));
    // Row 0 belongs to the piece before the first word; the words begin at row 1.
    std::vector<float> w((size_t) (rows + 1) * frames, 0.f);
    for (int a = 0; a < heads; a++) {
        std::vector<float> g((size_t) nt * frames);
        for (int j = 0; j < frames; j++) {
            const float * c = d.data() + ((size_t) a * ctxf + j) * nt; double m = 0, v = 0;
            for (int i = 0; i < nt; i++) m += c[i];
            m /= nt;
            for (int i = 0; i < nt; i++) v += (c[i] - m) * (c[i] - m);
            const float e = 1 / (float) sqrt(v / nt + 1e-9);
            for (int i = 0; i < nt; i++) g[(size_t) i * frames + j] = (float) (c[i] - m) * e;
        }
        for (int i = 0; i <= rows; i++) for (int j = 0; j < frames; j++) {
            float b[7]; for (int z = 0; z < 7; z++) b[z] = g[(size_t) (head - 1 + i) * frames + std::min(frames - 1, std::max(0, j + z - 3))];
            std::nth_element(b, b + 3, b + 7); w[(size_t) i * frames + j] += b[3] / heads;
        }
    }
    const auto f = path({ w.begin() + frames, w.end() }, rows, frames); for (int i = 0; i < rows; i++) start[i] = f[i] * 0.02f;
    // The way through always begins with the sound itself, so the first word would too. The second word is placed well:
    // the first one is looked for again in the moment before it, and what comes before the singing goes to row 0.
    int r = 1; while (r < k && whisper_token_to_str(ctx, x[r])[0] != ' ') r++;
    const int to = std::min(frames, f[r] + 15), from = std::max(0, f[r] - 85), size = to - from;
    if (size > r + 2) {
        std::vector<float> u((size_t) (r + 2) * size); for (int i = 0; i < r + 2; i++) for (int j = 0; j < size; j++) u[(size_t) i * size + j] = w[(size_t) i * frames + from + j];
        const auto g = path(u, r + 2, size); for (int i = 0; i < r; i++) start[i] = std::min(f[r], from + g[i + 1]) * 0.02f;
    }
    return k;
}
const char * ears_token(void * h, int id) { return whisper_token_to_str(((Ears *) h)->ctx, id); }
