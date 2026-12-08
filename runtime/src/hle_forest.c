/*
 * hle_forest.c - Clean-room native ARM64 NEON overrides for hot Unity 5.6.5p4, CRT, and FMOD
 * Vorbis compute kernels in The Forest (Win64).
 *
 * Registered via w64_add_override() so Clean-Room Lazy JIT builds execute these hot kernels
 * natively on ARM64 NEON instead of JIT-translating scalar x86-64 loops, AND wired into
 * se_dispatch_bridge() via w64_hle_forest_fast_se() for zero-copy SeCpu dispatch.
 */
#define _GNU_SOURCE
#include "w64.h"
#include <math.h>
#include <stdint.h>
#include <string.h>
#if defined(__aarch64__) && defined(__ARM_NEON)
#include <arm_neon.h>
#endif

extern uint64_t w64_tls_get(uint32_t i);
extern void w64_add_override(uint64_t va, w64_fn fn, const char *name);

static int g_hle_forest_active = 0;

/* ---- Core compute kernels (shared between CPU* and zero-copy SeCpu* paths) ---- */

static inline void hle_skin4_mat(float *out, const float *bones, const uint8_t *wrec)
{
    const float *w = (const float *)wrec;
    const int32_t *idx = (const int32_t *)(wrec + 16);
    const float *b0 = bones + ((int64_t)idx[0] << 4);
    const float *b1 = bones + ((int64_t)idx[1] << 4);
    const float *b2 = bones + ((int64_t)idx[2] << 4);
    const float *b3 = bones + ((int64_t)idx[3] << 4);
#if defined(__aarch64__) && defined(__ARM_NEON)
    float32x4_t w0 = vdupq_n_f32(w[0]);
    float32x4_t w1 = vdupq_n_f32(w[1]);
    float32x4_t w2 = vdupq_n_f32(w[2]);
    float32x4_t w3 = vdupq_n_f32(w[3]);
    for (int col = 0; col < 16; col += 4) {
        float32x4_t r = vmulq_f32(vld1q_f32(b0 + col), w0);
        r = vfmaq_f32(r, vld1q_f32(b1 + col), w1);
        r = vfmaq_f32(r, vld1q_f32(b2 + col), w2);
        r = vfmaq_f32(r, vld1q_f32(b3 + col), w3);
        vst1q_f32(out + col, r);
    }
#else
    float w0 = w[0], w1 = w[1], w2 = w[2], w3 = w[3];
    for (int k = 0; k < 16; k++)
        out[k] = b0[k] * w0 + b1[k] * w1 + b2[k] * w2 + b3[k] * w3;
#endif
}

static inline void hle_skin4_pnt(const uint8_t *in_p, int32_t count, int64_t norm_off, int64_t tang_off,
                                 int64_t in_stride, uint8_t *out_p, int64_t out_stride,
                                 const float *bones, const uint8_t *wbase)
{
    if (count <= 0) return;
#if defined(__aarch64__) && defined(__ARM_NEON)
    static const uint32_t wmask_arr[4] = { 0u, 0u, 0u, 0xFFFFFFFFu };
    uint32x4_t wmask = vld1q_u32(wmask_arr);
    for (int32_t i = 0; i < count; i++, in_p += in_stride, out_p += out_stride, wbase += 32) {
        const float *w = (const float *)wbase;
        const int32_t *idx = (const int32_t *)(wbase + 16);
        const float *b0 = bones + ((int64_t)idx[0] << 4);
        const float *b1 = bones + ((int64_t)idx[1] << 4);
        const float *b2 = bones + ((int64_t)idx[2] << 4);
        const float *b3 = bones + ((int64_t)idx[3] << 4);
        float32x4_t w0 = vdupq_n_f32(w[0]);
        float32x4_t w1 = vdupq_n_f32(w[1]);
        float32x4_t w2 = vdupq_n_f32(w[2]);
        float32x4_t w3 = vdupq_n_f32(w[3]);
        float32x4_t c0 = vfmaq_f32(vfmaq_f32(vfmaq_f32(vmulq_f32(vld1q_f32(b0 + 0), w0),  vld1q_f32(b1 + 0), w1),  vld1q_f32(b2 + 0), w2),  vld1q_f32(b3 + 0), w3);
        float32x4_t c1 = vfmaq_f32(vfmaq_f32(vfmaq_f32(vmulq_f32(vld1q_f32(b0 + 4), w0),  vld1q_f32(b1 + 4), w1),  vld1q_f32(b2 + 4), w2),  vld1q_f32(b3 + 4), w3);
        float32x4_t c2 = vfmaq_f32(vfmaq_f32(vfmaq_f32(vmulq_f32(vld1q_f32(b0 + 8), w0),  vld1q_f32(b1 + 8), w1),  vld1q_f32(b2 + 8), w2),  vld1q_f32(b3 + 8), w3);
        float32x4_t c3 = vfmaq_f32(vfmaq_f32(vfmaq_f32(vmulq_f32(vld1q_f32(b0 + 12), w0), vld1q_f32(b1 + 12), w1), vld1q_f32(b2 + 12), w2), vld1q_f32(b3 + 12), w3);

        float32x4_t vp = vld1q_f32((const float *)in_p);
        float32x4_t vn = vld1q_f32((const float *)(in_p + norm_off));
        float32x4_t vt = vld1q_f32((const float *)(in_p + tang_off));

        float32x4_t op = vfmaq_laneq_f32(vfmaq_laneq_f32(vfmaq_laneq_f32(c3, c0, vp, 0), c1, vp, 1), c2, vp, 2);
        float32x4_t on = vfmaq_laneq_f32(vfmaq_laneq_f32(vmulq_laneq_f32(c0, vn, 0), c1, vn, 1), c2, vn, 2);
        float32x4_t ot = vfmaq_laneq_f32(vfmaq_laneq_f32(vmulq_laneq_f32(c0, vt, 0), c1, vt, 1), c2, vt, 2);

        vst1q_f32((float *)out_p,            vbslq_f32(wmask, vp, op));
        vst1q_f32((float *)(out_p + norm_off), vbslq_f32(wmask, vn, on));
        vst1q_f32((float *)(out_p + tang_off), vbslq_f32(wmask, vt, ot));
    }
#else
    for (int32_t i = 0; i < count; i++, in_p += in_stride, out_p += out_stride, wbase += 32) {
        const float *w = (const float *)wbase;
        const int32_t *idx = (const int32_t *)(wbase + 16);
        const float *b0 = bones + ((int64_t)idx[0] << 4);
        const float *b1 = bones + ((int64_t)idx[1] << 4);
        const float *b2 = bones + ((int64_t)idx[2] << 4);
        const float *b3 = bones + ((int64_t)idx[3] << 4);
        float m[16];
        for (int k = 0; k < 16; k++)
            m[k] = b0[k] * w[0] + b1[k] * w[1] + b2[k] * w[2] + b3[k] * w[3];
        float vp[4], vn[4], vt[4], op[4], on[4], ot[4];
        memcpy(vp, in_p, 16); memcpy(vn, in_p + norm_off, 16); memcpy(vt, in_p + tang_off, 16);
        for (int j = 0; j < 3; j++) {
            op[j] = m[j] * vp[0] + m[4 + j] * vp[1] + m[8 + j] * vp[2] + m[12 + j];
            on[j] = m[j] * vn[0] + m[4 + j] * vn[1] + m[8 + j] * vn[2];
            ot[j] = m[j] * vt[0] + m[4 + j] * vt[1] + m[8 + j] * vt[2];
        }
        op[3] = vp[3]; on[3] = vn[3]; ot[3] = vt[3];
        memcpy(out_p, op, 16); memcpy(out_p + norm_off, on, 16); memcpy(out_p + tang_off, ot, 16);
    }
#endif
}

/* Unity MinMaxAABB::Encapsulate(Vector3f const& p) — 0x140049FD0 */
static inline void hle_aabb_encapsulate(float *aabb, const float *p)
{
    float px = p[0], py = p[1], pz = p[2];
    if (aabb[0] > px) aabb[0] = px;
    if (aabb[1] > py) aabb[1] = py;
    if (aabb[2] > pz) aabb[2] = pz;
    if (px > aabb[3]) aabb[3] = px;
    if (py > aabb[4]) aabb[4] = py;
    if (pz > aabb[5]) aabb[5] = pz;
}

/* Unity Heightmap::CalculateNormalSobel — 0x1406A1240 */
static inline void hle_terrain_sobel(float *out, int32_t y, int32_t x, int32_t h, int32_t w,
                                     const int16_t *heights, float sx, float sy, float sz)
{
    int32_t hmax = h - 1, wmax = w - 1;
    int32_t ym1 = (y - 1 < 0) ? 0 : (y - 1 > hmax ? hmax : y - 1);
    int32_t y0  = (y     < 0) ? 0 : (y     > hmax ? hmax : y);
    int32_t yp1 = (y + 1 < 0) ? 0 : (y + 1 > hmax ? hmax : y + 1);
    int32_t xm1 = (x - 1 < 0) ? 0 : (x - 1 > wmax ? wmax : x - 1);
    int32_t x0  = (x     < 0) ? 0 : (x     > wmax ? wmax : x);
    int32_t xp1 = (x + 1 < 0) ? 0 : (x + 1 > wmax ? wmax : x + 1);

    const int16_t *rm1 = heights + (int64_t)ym1 * w;
    const int16_t *r0  = heights + (int64_t)y0  * w;
    const int16_t *rp1 = heights + (int64_t)yp1 * w;

    float h00 = (float)rm1[xm1] * sy, h01 = (float)rm1[x0] * sy, h02 = (float)rm1[xp1] * sy;
    float h10 = (float)r0[xm1]  * sy,                             h12 = (float)r0[xp1]  * sy;
    float h20 = (float)rp1[xm1] * sy, h21 = (float)rp1[x0] * sy, h22 = (float)rp1[xp1] * sy;

    float dx = -((h20 + 2.0f * h21 + h22) - (h00 + 2.0f * h01 + h02)) / sx;
    float dz = -((h02 + 2.0f * h12 + h22) - (h00 + 2.0f * h10 + h20)) / sz;
    float len2 = dx * dx + 64.0f + dz * dz;
    float inv = (len2 != 0.0f) ? (1.0f / sqrtf(len2)) : len2;
    out[0] = dx * inv;
    out[1] = 8.0f * inv;
    out[2] = dz * inv;
}

/* Unity Heightmap::GetInterpolatedNormal — 0x1406A1D90 */
static inline void hle_terrain_interp_normal(const uint8_t *hm, float *out, float u, float v)
{
    int32_t h = *(const int32_t *)(hm + 0x78);
    int32_t w = *(const int32_t *)(hm + 0x7C);
    float sx = *(const float *)(hm + 0x88);
    float sy = *(const float *)(hm + 0x8C) / 32766.0f;
    float sz = *(const float *)(hm + 0x90);
    const int16_t *heights = *(const int16_t *const *)(hm + 0x08);

    float fx = (float)(h - 1) * u;
    float fy = (float)(w - 1) * v;
    int32_t ix = (int32_t)fx;
    int32_t iy = (int32_t)fy;
    float tx = fx - (float)ix;
    float ty = fy - (float)iy;
    float omt_x = 1.0f - tx;
    float omt_y = 1.0f - ty;

    float n00[3], n10[3], n01[3], n11[3];
    hle_terrain_sobel(n00, ix,     iy,     h, w, heights, sx, sy, sz);
    hle_terrain_sobel(n10, ix + 1, iy,     h, w, heights, sx, sy, sz);
    hle_terrain_sobel(n01, ix,     iy + 1, h, w, heights, sx, sy, sz);
    hle_terrain_sobel(n11, ix + 1, iy + 1, h, w, heights, sx, sy, sz);

    float ax = n00[0] * omt_x + n10[0] * tx;
    float ay = n00[1] * omt_x + n10[1] * tx;
    float az = n00[2] * omt_x + n10[2] * tx;
    float bx = n01[0] * omt_x + n11[0] * tx;
    float by = n01[1] * omt_x + n11[1] * tx;
    float bz = n01[2] * omt_x + n11[2] * tx;

    float nx = ax * omt_y + bx * ty;
    float ny = ay * omt_y + by * ty;
    float nz = az * omt_y + bz * ty;
    float len2 = nx * nx + ny * ny + nz * nz;
    float inv = (len2 != 0.0f) ? (1.0f / sqrtf(len2)) : len2;
    out[0] = nx * inv;
    out[1] = ny * inv;
    out[2] = nz * inv;
}

/* ---- FMOD Vorbis ARM64 NEON helpers ---- */

static inline void fmod_bs_advance_native(uint8_t *bs, int32_t nbits)
{
    unsigned __int128 bits;
    memcpy(&bits, bs, 16);
    uint32_t un = (uint32_t)nbits;
    bits = (un < 128u) ? (bits >> un) : 0;
    int32_t avail = *(int32_t *)(bs + 0x10) - nbits;
    *(int32_t *)(bs + 0x10) = avail;
    memcpy(bs, &bits, 16);
    if (avail >= 64) return;
    int32_t rem = *(int32_t *)(bs + 0x40);
    if (rem <= 0) return;
    uint8_t *ptr = *(uint8_t **)(bs + 0x20);
    uint32_t sh = (uint32_t)(64 - avail);
    uint64_t lo, hi;
    memcpy(&lo, ptr, 8);
    memcpy(&hi, ptr + 8, 8);
    uint32_t half = (*(uint32_t *)(bs + 0x30)) ^= 1u;
    unsigned __int128 inc = ((unsigned __int128)(half ? hi : lo)) << 64;
    if (sh < 128u) bits |= (inc >> sh);
    memcpy(bs, &bits, 16);
    *(uint8_t **)(bs + 0x20) = ptr + ((size_t)half << 4);
    int32_t take = (rem < 8) ? rem : 8;
    *(int32_t *)(bs + 0x40) = rem - take;
    *(int32_t *)(bs + 0x10) = avail + (take << 3);
}

static inline int32_t fmod_huffman_native(const uint8_t *book, uint8_t *bs)
{
    int32_t max_bits = *(const int8_t *)(book + 0x35);
    int32_t lut_bits = *(const int8_t *)(book + 0x3A);
    uint32_t word = *(const uint32_t *)bs;
    int32_t avail = *(const int32_t *)(bs + 0x10);
    int32_t peek;
    if (avail < lut_bits) peek = -1;
    else if (lut_bits <= 0) peek = 0;
    else peek = (int32_t)(word & (0xFFFFFFFFu >> (32 - lut_bits)));

    int32_t start_idx = 0;
    if (peek >= 0) {
        const uint16_t *lut = *(const uint16_t *const *)(book + 0x18);
        uint16_t e = lut[peek];
        if (!(e & 0x8000u)) {
            int32_t sym = (int32_t)e - 1;
            const int8_t *lens = *(const int8_t *const *)(book + 0x10);
            fmod_bs_advance_native(bs, (int32_t)lens[sym]);
            return sym;
        }
        start_idx = (int32_t)(e & 0x7FFFu);
    }

    uint32_t bits;
    if (avail <= 0) {
        bits = 0xFFFFFFFFu;
    } else {
        int32_t k = (avail < max_bits) ? avail : max_bits;
        bits = (k <= 0) ? 0u : (word & (0xFFFFFFFFu >> (32 - k)));
    }
#if defined(__clang__) && defined(__aarch64__)
    uint32_t rev = __builtin_bitreverse32(bits);
#else
    uint32_t rev = (bits >> 16) | (bits << 16);
    rev = ((rev & 0xFF00FF00u) >> 8) | ((rev & 0x00FF00FFu) << 8);
    rev = ((rev & 0xF0F0F0F0u) >> 4) | ((rev & 0x0F0F0F0Fu) << 4);
    rev = ((rev & 0xCCCCCCCCu) >> 2) | ((rev & 0x33333333u) << 2);
    rev = ((rev & 0xAAAAAAAAu) >> 1) | ((rev & 0x55555555u) << 1);
#endif
    int32_t res;
    if (*(const uint8_t *)(book + 0x38) == 2) {
        int32_t n = *(const int16_t *)(book + 0x32);
        const uint16_t *tab = *(const uint16_t *const *)(book + 0x8);
        uint16_t key = (uint16_t)(rev >> 16);
        int32_t idx = start_idx & ~7;
        if (n - idx > 16) {
            int32_t lo = idx, hi = n;
            while (lo < hi) {
                int32_t mid = lo + ((hi - lo) >> 1);
                if (tab[mid] <= key) lo = mid + 1;
                else hi = mid;
            }
            res = lo - 1;
        } else {
            while (idx < n && tab[idx] <= key) idx++;
            res = idx - 1;
        }
    } else {
        const uint32_t *tab = *(const uint32_t *const *)(book + 0x8);
        uint32_t key = rev >> 1;
        int32_t idx = start_idx & ~3;
        while ((tab[idx] >> 1) <= key) idx++;
        res = idx - 1;
    }
    const int8_t *lens = *(const int8_t *const *)(book + 0x10);
    fmod_bs_advance_native(bs, (int32_t)lens[res]);
    return res;
}

static inline void fmod_vq4_native(const uint8_t *book, uint8_t *bs, float *out)
{
    int32_t sym = fmod_huffman_native(book, bs);
    uint32_t v;
    if (*(const uint8_t *)(book + 0x39) == 1) {
        const uint8_t *qtab = *(const uint8_t *const *)(book + 0x20);
        v = qtab[(uint32_t)sym];
    } else {
        const uint16_t *qtab = *(const uint16_t *const *)(book + 0x20);
        v = qtab[(uint32_t)sym];
    }
    int32_t bits = *(const int8_t *)(book + 0x37);
    uint32_t mask = (1u << (uint32_t)(bits & 31)) - 1u;
    float vmin = *(const float *)book;
    float delta = *(const float *)(book + 4);
    for (int i = 0; i < 4; i++) {
        uint32_t sh = (uint32_t)(bits * i);
        uint32_t q = (sh < 32u) ? ((v >> sh) & mask) : 0u;
        out[i] = delta * (float)(int32_t)q + vmin;
    }
}

static inline void fmod_floor1_line_native(int32_t n, int32_t x0, int32_t x1, int32_t y0, int32_t y1, float *out)
{
    int32_t dy = y1 - y0;
    int32_t adx = x1 - x0;
    int32_t ady = (dy < 0) ? -dy : dy;
    int32_t base = dy / adx;
    int32_t sy = (dy < 0) ? (base - 1) : (base + 1);
    int32_t err = 0;
    int32_t bmul = base * adx;
    ady -= (bmul < 0) ? -bmul : bmul;
    int32_t limit = (n > x1) ? x1 : n;
    const float *lut = (const float *)(uintptr_t)GVA(0x18011DA90ull);
    if (x0 < limit)
        out[x0] *= lut[y0];
    for (int32_t x = x0 + 1; x < limit; x++) {
        err += ady;
        if (err >= adx) {
            err -= adx;
            y0 += sy;
        } else {
            y0 += base;
        }
        out[x] *= lut[y0];
    }
}

static inline void fmod_imdct_bfly_native(const float *T, float *x, int64_t n, int64_t st)
{
    float *p0 = x + (n >> 1) - 8;
    float *p1 = x + n - 8;
    const float *t = T;
#if defined(__aarch64__) && defined(__ARM_NEON)
    static const uint32_t sign_mask_arr[4] = { 0u, 0x80000000u, 0u, 0x80000000u };
    uint32x4_t sign_mask = vld1q_u32(sign_mask_arr);
    do {
        float32x4_t a0 = vld1q_f32(p0);
        float32x4_t a1 = vld1q_f32(p0 + 4);
        float32x4_t b0 = vld1q_f32(p1);
        float32x4_t b1 = vld1q_f32(p1 + 4);

        float32x4_t wA = vcombine_f32(vld1_f32(t + st * 3), vld1_f32(t + st * 2));
        float32x4_t wB = vcombine_f32(vld1_f32(t + st), vld1_f32(t));

        vst1q_f32(p1, vaddq_f32(a0, b0));
        vst1q_f32(p1 + 4, vaddq_f32(a1, b1));

        float32x4_t d0 = vsubq_f32(b0, a0);
        float32x4_t d1 = vsubq_f32(b1, a1);

        float32x4_t d0_even = vtrn1q_f32(d0, d0);
        float32x4_t d0_odd  = vtrn2q_f32(d0, d0);
        float32x4_t wA_flip = vreinterpretq_f32_u32(veorq_u32(vreinterpretq_u32_f32(wA), sign_mask));
        float32x4_t wA_swap = vrev64q_f32(wA);
        vst1q_f32(p0, vaddq_f32(vmulq_f32(wA_swap, d0_odd), vmulq_f32(wA_flip, d0_even)));

        float32x4_t d1_even = vtrn1q_f32(d1, d1);
        float32x4_t d1_odd  = vtrn2q_f32(d1, d1);
        float32x4_t wB_flip = vreinterpretq_f32_u32(veorq_u32(vreinterpretq_u32_f32(wB), sign_mask));
        float32x4_t wB_swap = vrev64q_f32(wB);
        vst1q_f32(p0 + 4, vaddq_f32(vmulq_f32(wB_swap, d1_odd), vmulq_f32(wB_flip, d1_even)));

        p0 -= 8;
        p1 -= 8;
        t += st * 4;
    } while ((uintptr_t)p0 >= (uintptr_t)x);
#else
    do {
        const float *t0 = t, *t1 = t + st, *t2 = t + st * 2, *t3 = t + st * 3;
        float a0[4], a1[4], b0[4], b1[4], s0[4], d0[4], s1[4], d1[4];
        memcpy(a0, p0, 16); memcpy(a1, p0 + 4, 16);
        memcpy(b0, p1, 16); memcpy(b1, p1 + 4, 16);
        for (int i = 0; i < 4; i++) {
            s0[i] = a0[i] + b0[i]; d0[i] = b0[i] - a0[i];
            s1[i] = a1[i] + b1[i]; d1[i] = b1[i] - a1[i];
        }
        memcpy(p1, s0, 16); memcpy(p1 + 4, s1, 16);
        float o0[4] = {
            d0[1]*t3[1] + d0[0]*t3[0], d0[1]*t3[0] - d0[0]*t3[1],
            d0[3]*t2[1] + d0[2]*t2[0], d0[3]*t2[0] - d0[2]*t2[1]
        };
        float o1[4] = {
            d1[1]*t1[1] + d1[0]*t1[0], d1[1]*t1[0] - d1[0]*t1[1],
            d1[3]*t0[1] + d1[2]*t0[0], d1[3]*t0[0] - d1[2]*t0[1]
        };
        memcpy(p0, o0, 16); memcpy(p0 + 4, o1, 16);
        p0 -= 8;
        p1 -= 8;
        t += st * 4;
    } while ((uintptr_t)p0 >= (uintptr_t)x);
#endif
}

#if defined(__aarch64__) && defined(__ARM_NEON)
static inline float32x4_t fmod_rot4_neon(float32x4_t d, float32x4_t c_swap, float32x4_t c_flip)
{
    return vaddq_f32(vmulq_f32(vtrn2q_f32(d, d), c_swap), vmulq_f32(vtrn1q_f32(d, d), c_flip));
}
static inline void fmod_bfly8_neon(float32x4_t a, float32x4_t b, float *out0, float *out1)
{
    static const float c050[4] = { -1.0f, -1.0f, 1.0f, 1.0f };
    static const float c060[4] = { 1.0f, -1.0f, -1.0f, 1.0f };
    float32x4_t diff = vsubq_f32(b, a);
    float32x4_t sum  = vaddq_f32(b, a);
    float32x2_t dlo  = vrev64_f32(vget_low_f32(diff));
    float32x2_t dhi  = vget_high_f32(diff);
    float32x2_t slo  = vget_low_f32(sum);
    float32x2_t shi  = vget_high_f32(sum);
    vst1q_f32(out0, vaddq_f32(vmulq_f32(vcombine_f32(dlo, dlo), vld1q_f32(c060)), vcombine_f32(dhi, dhi)));
    vst1q_f32(out1, vaddq_f32(vmulq_f32(vcombine_f32(slo, slo), vld1q_f32(c050)), vcombine_f32(shi, shi)));
}
#endif

static inline void fmod_imdct_bfly16_native(float *x)
{
#if defined(__aarch64__) && defined(__ARM_NEON)
    static const uint32_t c070_sw[4] = { 0x3f3504f3u, 0x3f3504f3u, 0x3f800000u, 0x00000000u };
    static const uint32_t c070_fl[4] = { 0x3f3504f3u, 0xbf3504f3u, 0x00000000u, 0xbf800000u };
    static const uint32_t c080_sw[4] = { 0xbf3504f3u, 0x3f3504f3u, 0x00000000u, 0x3f800000u };
    static const uint32_t c080_fl[4] = { 0x3f3504f3u, 0x3f3504f3u, 0x3f800000u, 0x80000000u };
    float32x4_t x0 = vld1q_f32(x), x1 = vld1q_f32(x + 4), x2 = vld1q_f32(x + 8), x3 = vld1q_f32(x + 12);
    float32x4_t d0 = vsubq_f32(x0, x2), s0 = vaddq_f32(x2, x0);
    float32x4_t d1 = vsubq_f32(x3, x1), s1 = vaddq_f32(x3, x1);
    float32x4_t r0 = fmod_rot4_neon(d0, vreinterpretq_f32_u32(vld1q_u32(c070_sw)), vreinterpretq_f32_u32(vld1q_u32(c070_fl)));
    float32x4_t r1 = fmod_rot4_neon(d1, vreinterpretq_f32_u32(vld1q_u32(c080_sw)), vreinterpretq_f32_u32(vld1q_u32(c080_fl)));
    fmod_bfly8_neon(r0, r1, x, x + 4);
    fmod_bfly8_neon(s0, s1, x + 8, x + 12);
#else
    static const float s = 0.7071067690849304f;
    float d0[4], d1[4], s0[4], s1[4];
    for (int i = 0; i < 4; i++) {
        d0[i] = x[i] - x[8 + i]; s0[i] = x[8 + i] + x[i];
        d1[i] = x[12 + i] - x[4 + i]; s1[i] = x[12 + i] + x[4 + i];
    }
    float r0[4] = { d0[1]*s + d0[0]*s, d0[1]*s - d0[0]*s, d0[3], -d0[2] };
    float r1[4] = { -d1[1]*s + d1[0]*s, d1[1]*s + d1[0]*s, d1[2], d1[3] };
    float pairs[2][2][4];
    memcpy(pairs[0][0], r0, 16); memcpy(pairs[0][1], r1, 16);
    memcpy(pairs[1][0], s0, 16); memcpy(pairs[1][1], s1, 16);
    for (int p = 0; p < 2; p++) {
        float *a = pairs[p][0], *b = pairs[p][1];
        float df[4], sm[4];
        for (int i = 0; i < 4; i++) { df[i] = b[i] - a[i]; sm[i] = b[i] + a[i]; }
        float *o0 = x + p * 8, *o1 = o0 + 4;
        o0[0] =  df[1] + df[2]; o0[1] = -df[0] + df[3]; o0[2] = -df[1] + df[2]; o0[3] =  df[0] + df[3];
        o1[0] = -sm[0] + sm[2]; o1[1] = -sm[1] + sm[3]; o1[2] =  sm[0] + sm[2]; o1[3] =  sm[1] + sm[3];
    }
#endif
}

static inline void fmod_imdct_bfly32_native(float *x)
{
#if defined(__aarch64__) && defined(__ARM_NEON)
    static const uint32_t c0c0_sw[4] = { 0x3ec3ef15u, 0x3f6c835eu, 0x3f3504f3u, 0x3f3504f3u };
    static const uint32_t c0c0_fl[4] = { 0x3f6c835eu, 0xbec3ef15u, 0x3f3504f3u, 0xbf3504f3u };
    static const uint32_t c0b0_sw[4] = { 0xbf6c835eu, 0xbec3ef15u, 0xbf800000u, 0x00000000u };
    static const uint32_t c0b0_fl[4] = { 0xbec3ef15u, 0x3f6c835eu, 0x00000000u, 0x3f800000u };
    static const uint32_t c0a0_sw[4] = { 0xbf6c835eu, 0x3ec3ef15u, 0xbf3504f3u, 0x3f3504f3u };
    static const uint32_t c0a0_fl[4] = { 0x3ec3ef15u, 0x3f6c835eu, 0x3f3504f3u, 0x3f3504f3u };
    static const uint32_t c090_sw[4] = { 0xbec3ef15u, 0x3f6c835eu, 0x00000000u, 0x3f800000u };
    static const uint32_t c090_fl[4] = { 0x3f6c835eu, 0x3ec3ef15u, 0x3f800000u, 0x80000000u };
    float32x4_t x0 = vld1q_f32(x),      x1 = vld1q_f32(x + 4),  x2 = vld1q_f32(x + 8),  x3 = vld1q_f32(x + 12);
    float32x4_t x4 = vld1q_f32(x + 16), x5 = vld1q_f32(x + 20), x6 = vld1q_f32(x + 24), x7 = vld1q_f32(x + 28);
    vst1q_f32(x,      fmod_rot4_neon(vsubq_f32(x0, x4), vreinterpretq_f32_u32(vld1q_u32(c0c0_sw)), vreinterpretq_f32_u32(vld1q_u32(c0c0_fl))));
    vst1q_f32(x + 4,  fmod_rot4_neon(vsubq_f32(x5, x1), vreinterpretq_f32_u32(vld1q_u32(c0b0_sw)), vreinterpretq_f32_u32(vld1q_u32(c0b0_fl))));
    vst1q_f32(x + 8,  fmod_rot4_neon(vsubq_f32(x6, x2), vreinterpretq_f32_u32(vld1q_u32(c0a0_sw)), vreinterpretq_f32_u32(vld1q_u32(c0a0_fl))));
    vst1q_f32(x + 12, fmod_rot4_neon(vsubq_f32(x7, x3), vreinterpretq_f32_u32(vld1q_u32(c090_sw)), vreinterpretq_f32_u32(vld1q_u32(c090_fl))));
    vst1q_f32(x + 16, vaddq_f32(x4, x0));
    vst1q_f32(x + 20, vaddq_f32(x5, x1));
    vst1q_f32(x + 24, vaddq_f32(x6, x2));
    vst1q_f32(x + 28, vaddq_f32(x7, x3));
#else
    static const float c1 = 0.9238795042037964f, s1 = 0.3826834261417389f, sq = 0.7071067690849304f;
    float d0[4], d1[4], d2[4], d3[4], s0[4], sm1[4], sm2[4], sm3[4];
    for (int i = 0; i < 4; i++) {
        d0[i] = x[i] - x[16+i]; s0[i] = x[16+i] + x[i];
        d1[i] = x[20+i] - x[4+i]; sm1[i] = x[20+i] + x[4+i];
        d2[i] = x[24+i] - x[8+i]; sm2[i] = x[24+i] + x[8+i];
        d3[i] = x[28+i] - x[12+i]; sm3[i] = x[28+i] + x[12+i];
    }
    x[0] = d0[1]*s1 + d0[0]*c1;  x[1] = d0[1]*c1 - d0[0]*s1;  x[2] = d0[3]*sq + d0[2]*sq;  x[3] = d0[3]*sq - d0[2]*sq;
    x[4] = -d1[1]*c1 - d1[0]*s1; x[5] = -d1[1]*s1 + d1[0]*c1; x[6] = -d1[3];                x[7] = d1[2];
    x[8] = -d2[1]*c1 + d2[0]*s1; x[9] = d2[1]*s1 + d2[0]*c1;  x[10]= -d2[3]*sq + d2[2]*sq;  x[11]= d2[3]*sq + d2[2]*sq;
    x[12]= -d3[1]*s1 + d3[0]*c1; x[13]= d3[1]*c1 + d3[0]*s1;  x[14]= d3[2];                 x[15]= d3[3];
    memcpy(x + 16, s0, 16); memcpy(x + 20, sm1, 16); memcpy(x + 24, sm2, 16); memcpy(x + 28, sm3, 16);
#endif
    fmod_imdct_bfly16_native(x);
    fmod_imdct_bfly16_native(x + 16);
}

static inline void fmod_imdct_bflies_native(const float *T, float *x, int32_t stages, int32_t points)
{
    for (int32_t s = 0; s < stages - 1; s++) {
        int32_t len = points >> s;
        int32_t st = 4 << s;
        int32_t cnt = 1 << s;
        float *p = x;
        for (int32_t j = 0; j < cnt; j++, p += len)
            fmod_imdct_bfly_native(T, p, (int64_t)len, (int64_t)st);
    }
    if (points > 0) {
        uint32_t blocks = ((uint32_t)(points - 1) >> 5) + 1u;
        float *p = x;
        for (uint32_t b = 0; b < blocks; b++, p += 32)
            fmod_imdct_bfly32_native(p);
    }
}

/* ---- Standard w64_fn (CPU *) wrappers ---- */
static void ovr_memmove(CPU *c) { if (c->r8) memmove((void *)(uintptr_t)c->rcx, (const void *)(uintptr_t)c->rdx, (size_t)c->r8); c->rax = c->rcx; c->rsp += 8; }
static void ovr_memset(CPU *c)  { if (c->r8) memset((void *)(uintptr_t)c->rcx, (int)(c->rdx & 0xFFu), (size_t)c->r8); c->rax = c->rcx; c->rsp += 8; }
static void ovr_memcmp(CPU *c)  { int r = c->r8 ? memcmp((const void *)(uintptr_t)c->rcx, (const void *)(uintptr_t)c->rdx, (size_t)c->r8) : 0; c->rax = (uint64_t)(int64_t)(r < 0 ? -1 : (r > 0 ? 1 : 0)); c->rsp += 8; }
static void ovr_chkstk(CPU *c)  { c->rsp += 8; }
static void ovr_fmodf(CPU *c)   { c->xmm[0].f32[0] = fmodf(c->xmm[0].f32[0], c->xmm[1].f32[0]); c->rsp += 8; }
static void ovr_fmod(CPU *c)    { c->xmm[0].f64[0] = fmod(c->xmm[0].f64[0], c->xmm[1].f64[0]); c->rsp += 8; }
static void ovr_tls_gfx(CPU *c) { c->rax = w64_tls_get(rd32(GVA(0x1414470ACull))); c->rsp += 8; }
static void ovr_aabb_encapsulate(CPU *c) { hle_aabb_encapsulate((float *)(uintptr_t)c->rcx, (const float *)(uintptr_t)c->rdx); c->rsp += 8; }
static void ovr_skin4_mat(CPU *c) { hle_skin4_mat((float *)(uintptr_t)c->rcx, (const float *)(uintptr_t)c->rdx, (const uint8_t *)(uintptr_t)(c->r8 + (c->r9 << 5))); c->rsp += 8; }
static void ovr_skin4_pnt(CPU *c)
{
    hle_skin4_pnt((const uint8_t *)(uintptr_t)c->rcx, (int32_t)(uint32_t)c->rdx,
                  (int64_t)(int32_t)(uint32_t)c->r8, (int64_t)(int32_t)(uint32_t)c->r9,
                  (int64_t)(int32_t)rd32(c->rsp + 0x28ull), (uint8_t *)(uintptr_t)rd64(c->rsp + 0x30ull),
                  (int64_t)(int32_t)rd32(c->rsp + 0x38ull), (const float *)(uintptr_t)rd64(c->rsp + 0x40ull),
                  (const uint8_t *)(uintptr_t)rd64(c->rsp + 0x48ull));
    c->rsp += 8;
}
static void ovr_terrain_sobel(CPU *c)
{
    const int16_t *const *hptr = (const int16_t *const *)(uintptr_t)rd64(c->rsp + 0x30ull);
    const float *sc = (const float *)(uintptr_t)rd64(c->rsp + 0x38ull);
    hle_terrain_sobel((float *)(uintptr_t)c->rcx, (int32_t)(uint32_t)c->rdx, (int32_t)(uint32_t)c->r8,
                      (int32_t)(uint32_t)c->r9, (int32_t)rd32(c->rsp + 0x28ull), *hptr, sc[0], sc[1], sc[2]);
    c->rax = c->rcx;
    c->rsp += 8;
}
static void ovr_terrain_interp_normal(CPU *c)
{
    hle_terrain_interp_normal((const uint8_t *)(uintptr_t)c->rcx, (float *)(uintptr_t)c->rdx,
                              c->xmm[2].f32[0], c->xmm[3].f32[0]);
    c->rax = c->rdx;
    c->rsp += 8;
}
static void ovr_fmod_bs_adv(CPU *c)   { fmod_bs_advance_native((uint8_t *)(uintptr_t)c->rcx, (int32_t)(uint32_t)c->rdx); c->rsp += 8; }
static void ovr_fmod_huffman(CPU *c)  { c->rax = (uint64_t)(uint32_t)fmod_huffman_native((const uint8_t *)(uintptr_t)c->rcx, (uint8_t *)(uintptr_t)c->rdx); c->rsp += 8; }
static void ovr_fmod_vq4(CPU *c)      { fmod_vq4_native((const uint8_t *)(uintptr_t)c->rcx, (uint8_t *)(uintptr_t)c->rdx, (float *)(uintptr_t)c->r8); c->rax = 0; c->rsp += 8; }
static void ovr_fmod_floor1(CPU *c)   { fmod_floor1_line_native((int32_t)(uint32_t)c->rcx, (int32_t)(uint32_t)c->rdx, (int32_t)(uint32_t)c->r8, (int32_t)(uint32_t)c->r9, (int32_t)rd32(c->rsp + 0x28ull), (float *)(uintptr_t)rd64(c->rsp + 0x30ull)); c->rsp += 8; }
static void ovr_fmod_bfly(CPU *c)     { fmod_imdct_bfly_native((const float *)(uintptr_t)c->rcx, (float *)(uintptr_t)c->rdx, (int64_t)(int32_t)(uint32_t)c->r8, (int64_t)(int32_t)(uint32_t)c->r9); c->rsp += 8; }
static void ovr_fmod_bfly16(CPU *c)   { fmod_imdct_bfly16_native((float *)(uintptr_t)c->rcx); c->rsp += 8; }
static void ovr_fmod_bfly32(CPU *c)   { fmod_imdct_bfly32_native((float *)(uintptr_t)c->rcx); c->rsp += 8; }
static void ovr_fmod_bflies(CPU *c)   { fmod_imdct_bflies_native((const float *)(uintptr_t)c->rcx, (float *)(uintptr_t)c->rdx, (int32_t)(uint32_t)c->r8, (int32_t)(uint32_t)c->r9); c->rsp += 8; }
static void ovr_fmod_ftz(CPU *c)
{
    uint32_t old_mxcsr = c->mxcsr;
    if (c->rcx) wr32(c->rcx, old_mxcsr);
    c->mxcsr = old_mxcsr | 0x8840u;
#if defined(__aarch64__)
    uint64_t fpcr;
    __asm__ volatile("mrs %0, fpcr" : "=r"(fpcr));
    fpcr |= (1ull << 24);
    __asm__ volatile("msr fpcr, %0" :: "r"(fpcr));
#endif
    c->rax = 0;
    c->rsp += 8;
}

/* ---- Zero-copy SeCpu fast dispatcher for Clean-Room Lazy JIT ---- */
int w64_hle_forest_fast_se(uint64_t *r, uint8_t xmm[16][16], uint64_t target)
{
    if (__builtin_expect(!g_hle_forest_active, 0)) return 0;
    switch (target) {
    case 0x140A0CB90ull:
    case 0x180100DC0ull:
    case 0x18113F0E0ull:
        if (r[8]) memmove((void *)(uintptr_t)r[1], (const void *)(uintptr_t)r[2], (size_t)r[8]);
        r[0] = r[1];
        break;
    case 0x140A0CFA0ull:
    case 0x180100AF0ull:
    case 0x18113F660ull:
        if (r[8]) memset((void *)(uintptr_t)r[1], (int)(r[2] & 0xFFu), (size_t)r[8]);
        r[0] = r[1];
        break;
    case 0x140A10EE0ull: {
        int res = r[8] ? memcmp((const void *)(uintptr_t)r[1], (const void *)(uintptr_t)r[2], (size_t)r[8]) : 0;
        r[0] = (uint64_t)(int64_t)(res < 0 ? -1 : (res > 0 ? 1 : 0));
        break;
    }
    case 0x140A0F550ull:
        break;
    case 0x1402C1C00ull:
        r[0] = w64_tls_get(rd32(GVA(0x1414470ACull)));
        break;
    case 0x140A111C0ull: {
        float a, b;
        memcpy(&a, xmm[0], 4); memcpy(&b, xmm[1], 4);
        float res = fmodf(a, b);
        memcpy(xmm[0], &res, 4);
        break;
    }
    case 0x140A11690ull: {
        double a, b;
        memcpy(&a, xmm[0], 8); memcpy(&b, xmm[1], 8);
        double res = fmod(a, b);
        memcpy(xmm[0], &res, 8);
        break;
    }
    case 0x140049FD0ull:
        hle_aabb_encapsulate((float *)(uintptr_t)r[1], (const float *)(uintptr_t)r[2]);
        break;
    case 0x140426D00ull:
        hle_skin4_mat((float *)(uintptr_t)r[1], (const float *)(uintptr_t)r[2],
                      (const uint8_t *)(uintptr_t)(r[8] + (r[9] << 5)));
        break;
    case 0x140427B70ull:
        hle_skin4_pnt((const uint8_t *)(uintptr_t)r[1], (int32_t)(uint32_t)r[2],
                      (int64_t)(int32_t)(uint32_t)r[8], (int64_t)(int32_t)(uint32_t)r[9],
                      (int64_t)(int32_t)rd32(r[4] + 0x28ull), (uint8_t *)(uintptr_t)rd64(r[4] + 0x30ull),
                      (int64_t)(int32_t)rd32(r[4] + 0x38ull), (const float *)(uintptr_t)rd64(r[4] + 0x40ull),
                      (const uint8_t *)(uintptr_t)rd64(r[4] + 0x48ull));
        break;
    case 0x1406A1240ull: {
        const int16_t *const *hptr = (const int16_t *const *)(uintptr_t)rd64(r[4] + 0x30ull);
        const float *sc = (const float *)(uintptr_t)rd64(r[4] + 0x38ull);
        hle_terrain_sobel((float *)(uintptr_t)r[1], (int32_t)(uint32_t)r[2], (int32_t)(uint32_t)r[8],
                          (int32_t)(uint32_t)r[9], (int32_t)rd32(r[4] + 0x28ull), *hptr, sc[0], sc[1], sc[2]);
        r[0] = r[1];
        break;
    }
    case 0x1406A1D90ull: {
        float u, v;
        memcpy(&u, xmm[2], 4); memcpy(&v, xmm[3], 4);
        hle_terrain_interp_normal((const uint8_t *)(uintptr_t)r[1], (float *)(uintptr_t)r[2], u, v);
        r[0] = r[2];
        break;
    }
    case 0x1800022D0ull:
        fmod_bs_advance_native((uint8_t *)(uintptr_t)r[1], (int32_t)(uint32_t)r[2]);
        break;
    case 0x1800055A0ull:
        r[0] = (uint64_t)(uint32_t)fmod_huffman_native((const uint8_t *)(uintptr_t)r[1], (uint8_t *)(uintptr_t)r[2]);
        break;
    case 0x180005290ull:
        fmod_vq4_native((const uint8_t *)(uintptr_t)r[1], (uint8_t *)(uintptr_t)r[2], (float *)(uintptr_t)r[8]);
        r[0] = 0;
        break;
    case 0x1800082D0ull:
        fmod_floor1_line_native((int32_t)(uint32_t)r[1], (int32_t)(uint32_t)r[2], (int32_t)(uint32_t)r[8],
                                (int32_t)(uint32_t)r[9], (int32_t)rd32(r[4] + 0x28ull),
                                (float *)(uintptr_t)rd64(r[4] + 0x30ull));
        break;
    case 0x180009C80ull:
        fmod_imdct_bfly_native((const float *)(uintptr_t)r[1], (float *)(uintptr_t)r[2],
                               (int64_t)(int32_t)(uint32_t)r[8], (int64_t)(int32_t)(uint32_t)r[9]);
        break;
    case 0x180009940ull:
        fmod_imdct_bfly16_native((float *)(uintptr_t)r[1]);
        break;
    case 0x180009AA0ull:
        fmod_imdct_bfly32_native((float *)(uintptr_t)r[1]);
        break;
    case 0x180009840ull:
        fmod_imdct_bflies_native((const float *)(uintptr_t)r[1], (float *)(uintptr_t)r[2],
                                 (int32_t)(uint32_t)r[8], (int32_t)(uint32_t)r[9]);
        break;
    default:
        return 0;
    }
    r[4] += 8;
    return 1;
}

static void add_if_mapped(uint64_t va, w64_fn fn, const char *name)
{
    if (w64_module_by_va(va))
        w64_add_override(va, fn, name);
}

void w64_hle_forest_init(void)
{
    if (getenv("W64_NO_OVERRIDES")) return;
    /* TheForest.exe */
    add_if_mapped(0x140049FD0ull, ovr_aabb_encapsulate,      "MinMaxAABB::Encapsulate");
    add_if_mapped(0x1402C1C00ull, ovr_tls_gfx,               "GetGfxDevice");
    add_if_mapped(0x140426D00ull, ovr_skin4_mat,             "SkinMesh4_Mat");
    add_if_mapped(0x140427B70ull, ovr_skin4_pnt,             "SkinMesh4_PNT");
    add_if_mapped(0x1406A1240ull, ovr_terrain_sobel,         "Heightmap::CalcNormalSobel");
    add_if_mapped(0x1406A1D90ull, ovr_terrain_interp_normal, "Heightmap::GetInterpolatedNormal");
    add_if_mapped(0x140A0CB90ull, ovr_memmove,               "TheForest!memmove");
    add_if_mapped(0x140A0CFA0ull, ovr_memset,                "TheForest!memset");
    add_if_mapped(0x140A0F550ull, ovr_chkstk,                "TheForest!chkstk");
    add_if_mapped(0x140A10EE0ull, ovr_memcmp,                "TheForest!memcmp");
    add_if_mapped(0x140A111C0ull, ovr_fmodf,                 "TheForest!fmodf");
    add_if_mapped(0x140A11690ull, ovr_fmod,                  "TheForest!fmod");
    /* fmod.dll */
    add_if_mapped(0x1800022D0ull, ovr_fmod_bs_adv,           "fmod!vorbis_bs_advance");
    add_if_mapped(0x180005290ull, ovr_fmod_vq4,              "fmod!vorbis_vq4");
    add_if_mapped(0x1800055A0ull, ovr_fmod_huffman,          "fmod!vorbis_huffman");
    add_if_mapped(0x1800082D0ull, ovr_fmod_floor1,           "fmod!vorbis_floor1_line");
    add_if_mapped(0x180009840ull, ovr_fmod_bflies,           "fmod!vorbis_imdct_bflies");
    add_if_mapped(0x180009940ull, ovr_fmod_bfly16,           "fmod!vorbis_imdct_bfly16");
    add_if_mapped(0x180009AA0ull, ovr_fmod_bfly32,           "fmod!vorbis_imdct_bfly32");
    add_if_mapped(0x180009C80ull, ovr_fmod_bfly,             "fmod!vorbis_imdct_bfly");
    add_if_mapped(0x1800B58D0ull, ovr_fmod_ftz,              "fmod!enable_ftz");
    add_if_mapped(0x180100AF0ull, ovr_memset,                "fmod!memset");
    add_if_mapped(0x180100DC0ull, ovr_memmove,               "fmod!memmove");
    /* fmodstudio.dll */
    add_if_mapped(0x18113F0E0ull, ovr_memmove,               "fmodstudio!memmove");
    add_if_mapped(0x18113F660ull, ovr_memset,                "fmodstudio!memset");
    g_hle_forest_active = 1;
}
