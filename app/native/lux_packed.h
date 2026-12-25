// SPDX-License-Identifier: GPL-3.0-or-later
#pragma once
#include <stddef.h>
#include <stdint.h>
#include <math.h>

// Read native sensor codes only in the same middle half used by
// BurstSharpness.measure. No RAW16 staging and no change to the input.
static inline int lx_code(const uint8_t *row, int x, int bits) {
    if (bits == 12) {
        const uint8_t *p = row + (x >> 1) * 3;
        return (p[x & 1] << 4) | ((p[2] >> (4 * (x & 1))) & 15);
    }
    const int lane = x & 3;
    if (bits == 10) {
        const uint8_t *p = row + (x >> 2) * 5;
        return (p[lane] << 2) | ((p[4] >> (2 * lane)) & 3);
    }
    const uint8_t *p = row + (x >> 2) * 7;
    const unsigned low = p[4] | (p[5] << 8) | (p[6] << 16);
    return (p[lane] << 6) | ((low >> (6 * lane)) & 63);
}

static double lx_packed_score(const uint8_t *raw, size_t size, int w, int h, int stride, int bits,
                              const int cfa[4], const float black[4]) {
    if (!raw || !cfa || !black || w < 4 || h < 4 || w > 32768 || h > 32768 || (w & 3) ||
        (bits != 10 && bits != 12 && bits != 14) || stride < w * bits / 8 ||
        (uint64_t)(h - 1) * stride + (unsigned)(w * bits / 8) > size)
        return NAN;
    double sum = 0, level = 0;
    for (int y = h / 4; y < h - h / 4 - 1; y++) {
        const uint8_t *a = raw + (size_t)y * stride, *b = a + stride;
        for (int x = w / 4; x < w - w / 4 - 1; x++) {
            int idx = 2 * (y & 1) + (x & 1);
            if (cfa[idx] != 1)
                continue;
            float c = lx_code(a, x, bits) - black[idx];
            float right = lx_code(b, x + 1, bits) - black[idx ^ 3];
            float left = lx_code(b, x - 1, bits) - black[idx ^ 3];
            sum += fabsf(right - c) + fabsf(left - c);
            level += c;
        }
    }
    return level > 0 ? sum / level : 0.;
}
