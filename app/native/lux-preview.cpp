// SPDX-License-Identifier: GPL-3.0-or-later
// Native-value Bayer (packed RAW10 or unpacked) to RGGB half-floats. Live display only.
#include <jni.h>
#include <stdint.h>
#include <string.h>
#if defined(__aarch64__)
#include <arm_neon.h>
#endif
namespace {
struct Calibration { float offset, scale; };
#if defined(__aarch64__)
static inline uint16x8_t convert(uint16x8_t input, Calibration c) {
    auto part = [c](uint16x4_t a) {
        float32x4_t v = vcvtq_f32_u32(vmovl_u16(a));
        v = vmulq_n_f32(vsubq_f32(v, vdupq_n_f32(c.offset)), c.scale);
        v = vmaxq_f32(vdupq_n_f32(0.f),vminq_f32(vdupq_n_f32(1.f),v));
        return vreinterpret_u16_f16(vcvt_f16_f32(v));
    };
    return vcombine_u16(part(vget_low_u16(input)),part(vget_high_u16(input)));
}
#endif
static void unpackCells(const uint16_t *src, int pitch, uint16_t *dst, int w, int h,
                        int red, const Calibration *cal) {
    for (int y=0;y<h;++y) {
        const auto *a = src + 2*y*pitch;
        const auto *b = a + pitch;
        auto *d = dst + 4*y*w;
        int x=0;
#if defined(__aarch64__)
        // Each pair of 16-site rows becomes eight interleaved RGGB texels.
        for (; x+8<=w; x+=8) {
            uint16x8x2_t t = vld2q_u16(a+2*x), u = vld2q_u16(b+2*x);
            uint16x8x4_t o;
            o.val[red]   = convert(t.val[0],cal[0]);
            o.val[red^1] = convert(t.val[1],cal[1]);
            o.val[red^2] = convert(u.val[0],cal[2]);
            o.val[red^3] = convert(u.val[1],cal[3]);
            vst4q_u16(d+4*x,o);
        }
#endif
        for (;x<w;++x) for(int i=0;i<4;i++) {
            float v=(((i<2)?a:b)[2*x+(i&1)]-cal[i].offset)*cal[i].scale;
            _Float16 f=(_Float16)(v<0.f ? 0.f : v>1.f ? 1.f : v);
            memcpy(d+4*x+(red^i),&f,2);
        }
    }
}
}
extern "C" JNIEXPORT jboolean JNICALL
Java_com_matthew_rawlens_LuxPreviewNative_linearNative(
    JNIEnv *env, jobject, jobject src, jint offset, jint remaining, jint stride,
    jint left, jint top, jint w, jint h, jint red, jintArray levels, jobject dst) {
    if(!src || !levels || !dst || env->IsSameObject(src,dst) || env->GetArrayLength(levels)!=8 ||
       offset<0 || remaining<=0 || stride<4 || stride>131072 ||
       left<0 || top<0 || top>65535 || ((offset|stride|left|top)&1) ||
       w<=0 || h<=0 || w>2304 || h>2304 || red<0 || red>3 ||
       2LL*left+4LL*w>stride) return JNI_FALSE;
    const int64_t end=(top+2LL*h-1)*stride+2LL*left+4LL*w;
    if(end>remaining || offset+end>env->GetDirectBufferCapacity(src) ||
       8LL*w*h>env->GetDirectBufferCapacity(dst)) return JNI_FALSE;
    auto *s = static_cast<uint8_t*>(env->GetDirectBufferAddress(src));
    auto *d = static_cast<uint16_t*>(env->GetDirectBufferAddress(dst));
    if(!s || !d || ((uintptr_t(s)|uintptr_t(d))&1))return JNI_FALSE;
    jint q[8];
    env->GetIntArrayRegion(levels,0,8,q);
    if(env->ExceptionCheck())return JNI_FALSE;
    Calibration c[4];
    for(int i=0;i<4;++i){
        if(q[i+4]<=0)return JNI_FALSE;
        c[i]={q[i]*(1.f/64.f),64.f/q[i+4]};
    }
    const auto *start = reinterpret_cast<const uint16_t*>(s + offset + int64_t(top)*stride + 2*left);
    unpackCells(start,stride/2,d,w,h,red,c);
    return JNI_TRUE;
}

namespace {
#if defined(__aarch64__)
// Decode exactly four RAW10 groups (20 bytes). Overlap loads by 12 bytes,
// so even the last pixel of an unpadded line is safe. 16..31 refer to p+4.
static inline uint16x8x2_t pairs10(const uint8_t* p) {
    const uint8x16x2_t packed={vld1q_u8(p),vld1q_u8(p+4)};
    const uint8x16_t highs={0,1,2,3,5,6,7,8,10,11,12,13,15,28,29,30};
    const uint8x16_t tails={4,4,4,4,9,9,9,9,14,14,14,14,31,31,31,31};
    const int8x16_t shifts={0,-2,-4,-6,0,-2,-4,-6,0,-2,-4,-6,0,-2,-4,-6};
    const auto hi=vqtbl2q_u8(packed,highs);
    const auto lo=vandq_u8(vshlq_u8(vqtbl2q_u8(packed,tails),shifts),vdupq_n_u8(3));
    const auto a=vaddw_u8(vshll_n_u8(vget_low_u8(hi),2),vget_low_u8(lo));
    const auto b=vaddw_u8(vshll_n_u8(vget_high_u8(hi),2),vget_high_u8(lo));
    return vuzpq_u16(a,b);
}
#endif

// The diagnostic, WB and metering paths still use the original unpacker on
// frames that actually require CPU samples. Normal preview skips that plane.
static void raw10Cells(const uint8_t* src, int pitch, uint16_t* dst, int left,
                       int w, int h, int red, const Calibration* cal) {
    for(int y=0;y<h;y++) {
        const auto *a=src+2*y*pitch, *b=a+pitch;
        auto *d=dst+4*y*w;
        auto scalar=[&](int x){
            for(int i=0;i<4;i++) {
                int col=left+2*x+(i&1), lane=col%4;
                auto *group=(i<2?a:b)+5*(col/4);
                int code=4*group[lane]+((group[4]>>(2*lane))&3);
                float v=(code-cal[i].offset)*cal[i].scale;
                _Float16 f=(_Float16)(v<0.f ? 0.f : v>1.f ? 1.f : v);
                memcpy(d+4*x+(red^i),&f,2);
            }
        };
        int x=0;
#if defined(__aarch64__)
        if(left%4) scalar(x++);
        for(;x+8<=w;x+=8) {
            int off=((left+2*x)/4)*5;
            auto t=pairs10(a+off), u=pairs10(b+off);
            uint16x8x4_t o;
            o.val[red]   = convert(t.val[0],cal[0]);
            o.val[red^1] = convert(t.val[1],cal[1]);
            o.val[red^2] = convert(u.val[0],cal[2]);
            o.val[red^3] = convert(u.val[1],cal[3]);
            vst4q_u16(d+4*x,o);
        }
#endif
        for(;x<w;x++) scalar(x);
    }
}
}
extern "C" JNIEXPORT jboolean JNICALL
Java_com_matthew_rawlens_LuxPreviewNative_packed10Native(
    JNIEnv *env, jobject, jobject src, jint offset, jint remaining, jint stride,
    jint left, jint top, jint w, jint h, jint red, jintArray levels, jobject dst) {
    if(!src || !levels || !dst || env->IsSameObject(src,dst) || env->GetArrayLength(levels)!=8 ||
       offset<0 || remaining<=0 || stride<5 || stride>131072 ||
       left<0 || top<0 || top>65535 || ((left|top)&1) ||
       w<=0 || h<=0 || w>2304 || h>2304 || red<0 || red>3) return JNI_FALSE;
    const int64_t rowBytes=((left+2LL*w+3)/4)*5;
    const int64_t end=(top+2LL*h-1)*stride+rowBytes;
    if(rowBytes>stride || end>remaining || offset+end>env->GetDirectBufferCapacity(src) ||
       8LL*w*h>env->GetDirectBufferCapacity(dst)) return JNI_FALSE;
    auto *s=static_cast<uint8_t*>(env->GetDirectBufferAddress(src));
    auto *d=static_cast<uint16_t*>(env->GetDirectBufferAddress(dst));
    if(!s || !d || (uintptr_t(d)&1))return JNI_FALSE;
    jint q[8];
    env->GetIntArrayRegion(levels,0,8,q);
    if(env->ExceptionCheck())return JNI_FALSE;
    Calibration c[4];
    for(int i=0;i<4;++i){
        if(q[i+4]<=0)return JNI_FALSE;
        c[i]={q[i]*(1.f/64.f),64.f/q[i+4]};
    }
    raw10Cells(s+offset+int64_t(top)*stride,stride,d,left,w,h,red,c);
    return JNI_TRUE;
}

namespace {
#if defined(__aarch64__)
static inline uint16x4_t mean4(uint16x8_t a, uint16x8_t b, Calibration c) {
    // Pairwise widening also covers 16-bit sites, including clipped whites.
    const auto sum = vaddq_u32(vpaddlq_u16(a),vpaddlq_u16(b));
    auto v = vsubq_f32(vmulq_n_f32(vcvtq_f32_u32(sum),.25f),vdupq_n_f32(c.offset));
    v = vmaxq_f32(vdupq_n_f32(0.f),vminq_f32(vdupq_n_f32(1.f),vmulq_n_f32(v,c.scale)));
    return vreinterpret_u16_f16(vcvt_f16_f32(v));
}
#endif
// Anti-aliased 4x4 to RGGB, independent of photo development. Each output
// channel averages its four same-colour sites. Never interpolate different CFAs.
template<bool packed>
static void saverCells(const uint8_t* src,int pitch,uint16_t* dst,int left,
                       int w,int h,int red,const Calibration* cal) {
    for(int y=0;y<h;y++) {
        const auto* row=src+4*y*pitch;
        auto *d=dst+4*y*w;
        int x=0;
#if defined(__aarch64__)
        if(!packed || left%4==0) for(;x+4<=w;x+=4) {
            const int col=left+4*x;
            auto fetch=[&](int dy) {
                auto p=row+dy*pitch;
                if constexpr(packed) return pairs10(p+5*(col/4));
                else return vld2q_u16(reinterpret_cast<const uint16_t*>(p)+col);
            };
            auto r0=fetch(0), r1=fetch(1), r2=fetch(2), r3=fetch(3);
            uint16x4x4_t o;
            o.val[red]   = mean4(r0.val[0],r2.val[0],cal[0]);
            o.val[red^1] = mean4(r0.val[1],r2.val[1],cal[1]);
            o.val[red^2] = mean4(r1.val[0],r3.val[0],cal[2]);
            o.val[red^3] = mean4(r1.val[1],r3.val[1],cal[3]);
            vst4_u16(d+4*x,o);
        }
#endif
        for(;x<w;x++) for(int i=0;i<4;i++) {
            int sum=0;
            for(int dy=(i>>1);dy<4;dy+=2) for(int dx=(i&1);dx<4;dx+=2) {
                int col=left+4*x+dx;
                const auto* p=row+dy*pitch;
                if constexpr(packed) {
                    const auto *g=p+5*(col/4);
                    sum+=4*g[col%4]+((g[4]>>(2*(col%4)))&3);
                } else {
                    uint16_t v;
                    memcpy(&v,p+2*col,2);
                    sum+=v;
                }
            }
            float v=(sum*.25f-cal[i].offset)*cal[i].scale;
            _Float16 f=(_Float16)(v<0.f ? 0.f : v>1.f ? 1.f : v);
            memcpy(d+4*x+(red^i),&f,2);
        }
    }
}
}
extern "C" JNIEXPORT jboolean JNICALL
Java_com_matthew_rawlens_LuxPreviewNative_saverNative(
    JNIEnv *env, jobject, jobject src, jint offset, jint remaining, jint stride,
    jint left, jint top, jint w, jint h, jint red, jintArray levels, jobject dst, jboolean packed) {
    if(!src || !levels || !dst || env->IsSameObject(src,dst) || env->GetArrayLength(levels)!=8 ||
       offset<0 || remaining<=0 || stride<5 || stride>131072 ||
       left<0 || top<0 || top>65535 || ((left|top)&1) || (!packed && ((stride|offset)&1)) ||
       w<=0 || h<=0 || w>1080 || h>1080 || red<0 || red>3) return JNI_FALSE;
    const int64_t cols=left+4LL*w;
    const int64_t rowBytes=packed ? (cols+3)/4*5 : cols*2;
    const int64_t end=(top+4LL*h-1)*stride+rowBytes;
    if(rowBytes>stride || end>remaining || offset+end>env->GetDirectBufferCapacity(src) ||
       8LL*w*h>env->GetDirectBufferCapacity(dst)) return JNI_FALSE;
    auto *s=static_cast<uint8_t*>(env->GetDirectBufferAddress(src));
    auto *d=static_cast<uint16_t*>(env->GetDirectBufferAddress(dst));
    if(!s || !d || (uintptr_t(d)&1) || (!packed && (uintptr_t(s)&1)))return JNI_FALSE;
    jint q[8];
    env->GetIntArrayRegion(levels,0,8,q);
    if(env->ExceptionCheck())return JNI_FALSE;
    Calibration c[4];
    for(int i=0;i<4;++i){
        if(q[i+4]<=0)return JNI_FALSE;
        c[i]={q[i]*(1.f/64.f),64.f/q[i+4]};
    }
    const auto* start=s+offset+int64_t(top)*stride;
    if(packed) saverCells<true>(start,stride,d,left,w,h,red,c);
    else saverCells<false>(start,stride,d,left,w,h,red,c);
    return JNI_TRUE;
}
