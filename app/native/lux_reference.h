// SPDX-License-Identifier: Apache-2.0
#pragma once
#include <stddef.h>
#include <stdint.h>

// Per-merge scratch. Android owns the direct buffer. Neither JNI library
// retains its address. No reference data are stored on disk.
enum { LX_REF_REQUEST=0x4c585231, LX_REF_READY=0x4c585232, LX_REF_STEP=8 };
typedef struct {
    int32_t magic, index[3], cols, rows, rawW, rawH, outW, outH, dx, dy;
    float noiseA, noiseB;
    int32_t tileUs, reserved;
} LuxReference;
typedef struct { int16_t v[3][3]; } LuxSample;
#ifdef __cplusplus
static_assert(sizeof(LuxReference)==64 && sizeof(LuxSample)==18);
#else
_Static_assert(sizeof(LuxReference)==64 && sizeof(LuxSample)==18,"reference layout");
#endif
static inline size_t lux_ref_size(int cols,int rows) {
    return sizeof(LuxReference)+sizeof(LuxSample)*(size_t)cols*rows;
}


// B18 is an optional append-only extension. Keep the three original samples
// intact for the legacy votes and old jobs, even when the new check is active.
enum { LX_REF_GUIDED=0x4c585234, LX_WANT_EDGE=1, LX_WANT_NR=2,
       LX_ONCE=1, LX_REPEAT=2, LX_MOTION=4, LX_OBSERVED=8, LX_CHECKED=16 };
// Eight auxiliary bytes per RAW region. The orientation is signed and the
// confidence maps are finalized only after every LK-R worker has joined.
typedef struct {
    int8_t nx,ny;
    uint8_t edge,facts,neutral,flat,protect,consensus;
} LuxSupport;
enum { LX_REF_BURST=0x4c585233, LX_REF_EXT=0x4c583138,
       LX_TRIPLE=1, LX_MEDIAN=2, LX_STABLE=4, LX_SHORT=8, LX_SPIKE=16,
       LX_NOISE=32, LX_VETO=64, LX_VISITED=128 };
typedef struct {
    uint32_t mask[8];
    int32_t shadows, frames, matched;
    int32_t version, enabled, edgeCells, isolatedCells, prepared;
} LuxBurstInfo;
typedef struct {
    int16_t median[3], mean[3], shortU, shortV;
    uint8_t peak, flags, samples, scatter;
} LuxEvidence;
#ifdef __cplusplus
static_assert(sizeof(LuxBurstInfo)==64 && sizeof(LuxEvidence)==20);
#else
_Static_assert(sizeof(LuxBurstInfo)==64 && sizeof(LuxEvidence)==20,"guide extension");
#endif
static inline size_t lux_meta_pos(int cols,int rows){
    return (lux_ref_size(cols,rows)+3u)&~(size_t)3;
}
static inline size_t lux_extended_size(int cols,int rows){
    return lux_meta_pos(cols,rows)+sizeof(LuxBurstInfo)+(size_t)cols*rows*sizeof(LuxEvidence);
}
static inline size_t lux_guided_size(int cols,int rows){
    return lux_extended_size(cols,rows)+(size_t)cols*rows*sizeof(LuxSupport);
}
static inline LuxBurstInfo *lux_meta(LuxReference *r){
    return (LuxBurstInfo*)((uint8_t*)r+lux_meta_pos(r->cols,r->rows));
}
static inline const LuxEvidence *lux_cells(const LuxReference *r){
    return (const LuxEvidence*)((const uint8_t*)r+lux_meta_pos(r->cols,r->rows)+sizeof(LuxBurstInfo));
}
static inline const LuxBurstInfo *lux_info(const LuxReference *r){
    return (const LuxBurstInfo*)((const uint8_t*)r+lux_meta_pos(r->cols,r->rows));
}
static inline const LuxSupport *lux_support(const LuxReference *r){
    return (const LuxSupport*)((const uint8_t*)r+lux_extended_size(r->cols,r->rows));
}
static inline int lux_is19(const LuxReference *r){
    return r && r->reserved==LX_REF_EXT && lux_info(r)->version==19;
}
static inline int lux_matched(const LuxBurstInfo *m,int k){
    return (int)((m->mask[(unsigned)k/32]>>(k%32))&1u);
}
