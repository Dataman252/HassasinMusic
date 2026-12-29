// Takes a song apart into the voice and the music. The network is Spleeter's 2-stem U-Net (Deezer, MIT licence);
// this is a small runner of our own for exactly that network, reading its weights straight from the published files.
#include "split.h"
#include <algorithm>
#include <cmath>
#include <cstdint>
#include <cstdio>
#include <cstring>
#include <functional>
#include <thread>
#include <vector>

namespace {
constexpr int N = 4096, HOP = 1024, T = 512, F = 1024;
using V = std::vector<float>;

float half(uint16_t h) {
    const uint32_t s = (uint32_t) (h & 0x8000) << 16; uint32_t e = (h >> 10) & 31, m = h & 1023, r;
    if (e == 0) { if (!m) r = s; else { e = 113; while (!(m & 1024)) { m <<= 1; e--; } r = s | (e << 23) | ((m & 1023) << 13); } }
    else if (e == 31) r = s | 0x7f800000 | (m << 13); else r = s | ((e + 112) << 23) | (m << 13);
    float f; memcpy(&f, &r, 4); return f;
}

void rows(int n, int threads, const std::function<void(int, int)> & f) {
    std::vector<std::thread> t; const int k = std::max(1, std::min(threads, n));
    for (int i = 1; i < k; i++) t.emplace_back(f, n * i / k, n * (i + 1) / k);
    f(0, n / k); for (auto & x : t) x.join();
}

/** acc += what [ci] inputs give through a kernel cell; [w] holds co values for each input. */
inline void add(float * __restrict acc, const float * __restrict v, const float * __restrict w, int ci, int co) {
    int i = 0;
    for (; i + 4 <= ci; i += 4) {
        const float a = v[i], b = v[i + 1], c = v[i + 2], d = v[i + 3]; const float * p = w + (size_t) i * co, * q = p + co, * r = q + co, * s = r + co;
        for (int o = 0; o < co; o++) acc[o] += a * p[o] + b * q[o] + c * r[o] + d * s[o];
    }
    for (; i < ci; i++) { const float a = v[i]; const float * p = w + (size_t) i * co; for (int o = 0; o < co; o++) acc[o] += a * p[o]; }
}

struct Layer { int ci, co; V w, b, g, m; /* weights as [ky][kx][ci][co], bias, then batch norm as gain and offset */ };
struct Map { int h, w, c; V x; };

struct Net {
    Layer down[6], up[6]; V last, lastB;
    bool load(const char * path) {
        FILE * f = fopen(path, "rb"); if (!f) return false; std::vector<uint8_t> raw; fseek(f, 0, SEEK_END); raw.resize((size_t) ftell(f)); fseek(f, 0, SEEK_SET);
        const bool ok = fread(raw.data(), 1, raw.size(), f) == raw.size(); fclose(f); if (!ok || raw.size() < 19681000) return false;
        auto get = [&](size_t at, size_t n) { V v(n); for (size_t i = 0; i < n; i++) v[i] = half((uint16_t) (raw[at + 2 * i] | raw[at + 2 * i + 1] << 8)); return v; };
        auto norm = [&](Layer & l, size_t g, size_t b, size_t m, size_t v) {
            const V G = get(g, l.co), B = get(b, l.co), M = get(m, l.co), S = get(v, l.co); l.g.resize(l.co); l.m.resize(l.co);
            for (int i = 0; i < l.co; i++) { l.g[i] = G[i] / std::sqrt(S[i] + 0.001f); l.m[i] = B[i] - M[i] * l.g[i]; }
        };
        static const size_t D[6][6] = { { 21879, 23498, 23549, 23598, 23655, 23711 }, { 23775, 49395, 49479, 49561, 49651, 49740 }, { 49836, 152258, 152408, 152556, 152712, 152867 }, { 153028, 562651, 562930, 563207, 563492, 563776 }, { 564066, 2202489, 2203024, 2203557, 2204098, 2204638 }, { 2205186, 8758809 } }; static const size_t U[6][6] = { { 8759867, 15313488, 15314023, 15314556, 2204098, 2204638 }, { 15315102, 18591923, 18592202, 18592479, 563492, 563776 }, { 18592766, 19411986, 19412136, 19412284, 152712, 152867 }, { 19412443, 19617261, 19617345, 19617427, 49651, 49740 }, { 19617521, 19668739, 19668791, 19668841, 23655, 23711 }, { 19668901, 19670519, 19670542, 19670563, 19670592, 19670620 } };
        for (int k = 0; k < 6; k++) {
            Layer & l = down[k]; l.ci = k ? 8 << k : 2; l.co = 16 << k; const V w = get(D[k][0], (size_t) l.ci * l.co * 25); l.b = get(D[k][1], l.co); l.w.resize(w.size());
            for (int o = 0; o < l.co; o++) for (int i = 0; i < l.ci; i++) for (int z = 0; z < 25; z++) l.w[((size_t) z * l.ci + i) * l.co + o] = w[((size_t) o * l.ci + i) * 25 + z];
            if (k < 5) norm(l, D[k][2], D[k][3], D[k][4], D[k][5]);
        }
        for (int k = 0; k < 6; k++) {
            Layer & l = up[k]; l.ci = k ? 1024 >> k : 512; l.co = k == 5 ? 1 : 256 >> k; const V w = get(U[k][0], (size_t) l.ci * l.co * 25); l.b = get(U[k][1], l.co); l.w.resize(w.size());
            for (int i = 0; i < l.ci; i++) for (int o = 0; o < l.co; o++) for (int z = 0; z < 25; z++) l.w[((size_t) z * l.ci + i) * l.co + o] = w[((size_t) i * l.co + o) * 25 + z];
            norm(l, U[k][2], U[k][3], U[k][4], U[k][5]);
        }
        last = get(19670648, 32); lastB = get(19670730, 2); return true;
    }
    static Map conv(const Map & x, const Layer & l, int threads) {
        Map y { x.h / 2, x.w / 2, l.co, V((size_t) x.h / 2 * (x.w / 2) * l.co) };
        rows(y.h, threads, [&](int a, int b) { for (int j = a; j < b; j++) for (int i = 0; i < y.w; i++) {
            float * o = &y.x[((size_t) j * y.w + i) * l.co]; memcpy(o, l.b.data(), sizeof(float) * l.co);
            for (int ky = 0; ky < 5; ky++) { const int sy = 2 * j + ky - 1; if (sy < 0 || sy >= x.h) continue;
                for (int kx = 0; kx < 5; kx++) { const int sx = 2 * i + kx - 1; if (sx < 0 || sx >= x.w) continue; add(o, &x.x[((size_t) sy * x.w + sx) * x.c], &l.w[(size_t) (ky * 5 + kx) * l.ci * l.co], l.ci, l.co); } }
        } });
        return y;
    }
    /** Twice the size, then ReLU and norm. */
    static Map grow(const Map & x, const Layer & l, int threads) {
        Map y { x.h * 2, x.w * 2, l.co, V((size_t) x.h * 2 * x.w * 2 * l.co) };
        rows(y.h, threads, [&](int a, int b) { for (int j = a; j < b; j++) for (int i = 0; i < y.w; i++) {
            float * o = &y.x[((size_t) j * y.w + i) * l.co]; memcpy(o, l.b.data(), sizeof(float) * l.co); const int Y = j + 1, X = i + 1;
            for (int ky = Y & 1; ky < 5; ky += 2) { const int sy = (Y - ky) / 2; if (Y < ky || sy >= x.h) continue;
                for (int kx = X & 1; kx < 5; kx += 2) { const int sx = (X - kx) / 2; if (X < kx || sx >= x.w) continue; add(o, &x.x[((size_t) sy * x.w + sx) * x.c], &l.w[(size_t) (ky * 5 + kx) * l.ci * l.co], l.ci, l.co); } }
            for (int c = 0; c < l.co; c++) o[c] = std::max(0.f, o[c]) * l.g[c] + l.m[c];
        } });
        return y;
    }
    /** How strong its own part is in [x] (time by frequency, two channels). */
    V run(const Map & x, int threads) const {
        Map d[6]; Map in = x;
        for (int k = 0; k < 6; k++) {
            d[k] = conv(in, down[k], threads); if (k == 5) break;
            in = d[k]; const Layer & l = down[k];
            rows(in.h, threads, [&](int a, int b) { for (size_t p = (size_t) a * in.w; p < (size_t) b * in.w; p++) { float * o = &in.x[p * l.co]; for (int c = 0; c < l.co; c++) { const float v = o[c] * l.g[c] + l.m[c]; o[c] = v > 0 ? v : 0.2f * v; } } });
        }
        Map u = grow(d[5], up[0], threads);
        for (int k = 1; k < 6; k++) {
            const Map & s = d[5 - k]; Map j { u.h, u.w, u.c + s.c, V((size_t) u.h * u.w * (u.c + s.c)) };
            for (size_t p = 0; p < (size_t) u.h * u.w; p++) { memcpy(&j.x[p * j.c], &s.x[p * s.c], sizeof(float) * s.c); memcpy(&j.x[p * j.c + s.c], &u.x[p * u.c], sizeof(float) * u.c); }
            u = grow(j, up[k], threads);
        }
        V y(x.x.size());
        rows(u.h, threads, [&](int a, int b) { for (int j = a; j < b; j++) for (int i = 0; i < u.w; i++) for (int c = 0; c < 2; c++) {
            float s = lastB[c]; for (int ky = 0; ky < 4; ky++) { const int sy = j + 2 * ky - 3; if (sy < 0 || sy >= u.h) continue; for (int kx = 0; kx < 4; kx++) { const int sx = i + 2 * kx - 3; if (sx >= 0 && sx < u.w) s += u.x[(size_t) sy * u.w + sx] * last[c * 16 + ky * 4 + kx]; } }
            const size_t p = ((size_t) j * u.w + i) * 2 + c; y[p] = x.x[p] / (1 + std::exp(-s));
        } });
        return y;
    }
};

struct Fft {
    V c, s; std::vector<int> r;
    Fft() : c(N / 2), s(N / 2), r(N) { for (int i = 0; i < N / 2; i++) { c[i] = (float) cos(2 * M_PI * i / N); s[i] = (float) -sin(2 * M_PI * i / N); } for (int i = 0; i < N; i++) { int v = 0; for (int b = 0; b < 12; b++) if (i >> b & 1) v |= 1 << (11 - b); r[i] = v; } }
    /** In place; the inverse is the same with the parts swapped. */
    void run(float * a, float * b) const {
        for (int i = 0; i < N; i++) if (r[i] > i) { std::swap(a[i], a[r[i]]); std::swap(b[i], b[r[i]]); }
        for (int len = 2; len <= N; len <<= 1) { const int h = len / 2, st = N / len; for (int i = 0; i < N; i += len) for (int k = 0; k < h; k++) {
            const float x = a[i + k + h] * c[k * st] - b[i + k + h] * s[k * st], y = a[i + k + h] * s[k * st] + b[i + k + h] * c[k * st];
            a[i + k + h] = a[i + k] - x; b[i + k + h] = b[i + k] - y; a[i + k] += x; b[i + k] += y; } }
    }
};
struct Split { Net voice, music; Fft fft; V win; };
}

void * split_open(const char * voice, const char * music) {
    auto * s = new Split; if (!s->voice.load(voice) || !s->music.load(music)) { delete s; return nullptr; }
    s->win.resize(N); for (int i = 0; i < N; i++) s->win[i] = (float) (0.5 - 0.5 * cos(2 * M_PI * i / N)); return s;
}
void split_close(void * h) { delete (Split *) h; }

void split_run(void * h, const float * pcm, float * out, int threads) {
    const auto & s = *(Split *) h; const int n = SPLIT_FRAMES; V re((size_t) T * N), im((size_t) T * N); Map x { T, F, 2, V((size_t) T * F * 2) };
    // Left and right go through one transform together, as the two parts of a complex number.
    rows(T, threads, [&](int a, int b) { for (int t = a; t < b; t++) {
        float * p = &re[(size_t) t * N], * q = &im[(size_t) t * N]; const int o = t * HOP - (N - HOP) / 2;
        for (int i = 0; i < N; i++) { const int k = o + i; const bool in = k >= 0 && k < n; p[i] = in ? pcm[k * 2] * s.win[i] : 0; q[i] = in ? pcm[k * 2 + 1] * s.win[i] : 0; }
        s.fft.run(p, q);
        for (int k = 0; k < F; k++) { const int m = (N - k) & (N - 1); const float lr = (p[k] + p[m]) / 2, li = (q[k] - q[m]) / 2, rr = (q[k] + q[m]) / 2, ri = (p[m] - p[k]) / 2;
            x.x[((size_t) t * F + k) * 2] = std::sqrt(lr * lr + li * li); x.x[((size_t) t * F + k) * 2 + 1] = std::sqrt(rr * rr + ri * ri); }
    } });
    const V v = s.voice.run(x, threads), m = s.music.run(x, threads); V acc((size_t) (n + 2 * N) * 2, 0.f); std::vector<V> part(std::max(1, threads));
    // Every other set of frames at a time, so that threads never write the same place.
    rows(T, threads, [&](int a, int b) { for (int t = a; t < b; t++) {
        float * p = &re[(size_t) t * N], * q = &im[(size_t) t * N]; float gl[N / 2 + 1], gr[N / 2 + 1]; float * g[2] = { gl, gr };
        for (int c = 0; c < 2; c++) {
            for (int k = 0; k < F; k++) { const float y = v[((size_t) t * F + k) * 2 + c], z = m[((size_t) t * F + k) * 2 + c]; g[c][k] = (y * y + 1e-10f) / (y * y + z * z + 2e-10f); }
            // Above 12 kHz the network hears nothing: there the voice keeps what it had just below.
            float top = 0; for (int k = F - 128; k < F; k++) top += g[c][k] / 128; for (int k = F; k <= N / 2; k++) g[c][k] = top;
        }
        for (int k = 0; k <= N / 2; k++) {
            const int w = (N - k) & (N - 1); const float lr = (p[k] + p[w]) / 2 * gl[k], li = (q[k] - q[w]) / 2 * gl[k], rr = (q[k] + q[w]) / 2 * gr[k], ri = (p[w] - p[k]) / 2 * gr[k];
            p[k] = lr - ri; q[k] = li + rr; p[w] = lr + ri; q[w] = rr - li;
        }
        s.fft.run(q, p);
    } });
    for (int t = 0; t < T; t++) { const int o = t * HOP - (N - HOP) / 2 + N; const float * p = &re[(size_t) t * N], * q = &im[(size_t) t * N]; for (int i = 0; i < N; i++) { const float w = s.win[i] / (1.5f * N); acc[(size_t) (o + i) * 2] += p[i] * w; acc[(size_t) (o + i) * 2 + 1] += q[i] * w; } }
    memcpy(out, &acc[(size_t) N * 2], sizeof(float) * 2 * n);
}
