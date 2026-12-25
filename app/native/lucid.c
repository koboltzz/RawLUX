// SPDX-License-Identifier: GPL-3.0-or-later
// RawLens Lucid R3. Display-referred, chroma-only pass on a mutable RGBA8888 JPEG base.
// The two signed opponent channels are R-G and B-G. The correction stays in gamut.
// All guide reads refer to the unmodified image, including the line support check.
#include <stddef.h>
#include <stdint.h>
#include <stdlib.h>
#include <string.h>
#include <math.h>
#include <pthread.h>
#include "lux_reference.h"
#ifdef __ANDROID__
#include <time.h>
#endif

// Each worker writes only its own rows. The narrow overlap comes from a
// private copy made before any worker starts. Identical sample coordinates
// across stripes matter for both the 4x4 and the 8x8 guides.
typedef struct {
    uint8_t *base,*border,*work;
    size_t stride, bytes;
    int w,h,top,end,experiments;
    const LuxReference* reference;
    const LuxSupport* map;
    float sx,sy,ox,oy;
    int firstY,examined,protectedColor,confirmed,profiling,collect;
    int64_t colourCpuNs,colourWallNs,shadowCpuNs;
    float base_amount,extra,smooth,sharp,boost;
} LuxBand;

static inline uint8_t *lux_at(const LuxBand *img,int y) {
    if (y<img->top) return img->border+(size_t)y*img->bytes;
    if (y>=img->end) return img->border+(size_t)(img->top+y-img->end)*img->bytes;
    return img->base+(size_t)(y-img->top)*img->stride;
}

typedef struct { int16_t u,v,y; } Guide;
typedef struct { int16_t u,v; } UV;
static int clampi(int x,int a,int b) { return x<a?a:x>b?b:x; }
static int luma(const uint8_t *p) { return (77*p[0]+150*p[1]+29*p[2]+128)>>8; }
static int du(const uint8_t *p) { return p[0]-p[1]; }
static int dv(const uint8_t *p) { return p[2]-p[1]; }
static int sq(int x) { return x*x; }
static int nearest(float x) { return (int)(x+(x<0?-.5f:.5f)); }
#include "lux_support.inc"
static int gap(UV a, UV b) { return sq(a.u-b.u)+sq(a.v-b.v); }
static float guideWeight(UV a,int u,int v,int spatial) {
    float w=92.f+sq(a.u-u)+sq(a.v-v);
    return spatial/(w*w);
}
static int similar(const uint8_t *q,int u,int v,int threshold) {
    return sq(du(q)-u)+sq(dv(q)-v)<=threshold;
}

// If a short line of neighbors has the same unusual color it may be real detail.
// Require support on opposite sides, including diagonals. An isolated speck lacks it.
static int supported(const uint8_t *prev,const uint8_t *p,const uint8_t *next,int u,int v,int d) {
    const int t=(d<25)?0:3+d/7;
    return (similar(p-4,u,v,t) && similar(p+4,u,v,t)) ||
           (similar(prev,u,v,t) && similar(next,u,v,t)) ||
           (similar(prev-4,u,v,t) && similar(next+4,u,v,t)) ||
           (similar(prev+4,u,v,t) && similar(next-4,u,v,t));
}

// Correct RGB while keeping the 8-bit JPEG luma proxy within half a code of its input.
// Near a gamut limit back off both chroma corrections together.
static void correct(uint8_t *p,int u,int v,float k) {
    float g=-(77*u+29*v)*(1.f/256.f);
    float r=u+g, b=v+g;
    for (int attempt=0;attempt<5;attempt++,k*=.5f) {
        int dr=nearest(r*k),db=nearest(b*k);
        int dg=nearest(-(77*dr+29*db)*(1.f/150.f));
        if ((unsigned)(p[0]+dr)>255 || (unsigned)(p[2]+db)>255 || (unsigned)(p[1]+dg)>255) continue;
        p[0]=(uint8_t)(p[0]+dr);
        p[1]=(uint8_t)(p[1]+dg);
        p[2]=(uint8_t)(p[2]+db);
        return;
    }
}

static void lucid_band(LuxBand *img) {
    const int w=img->w, h=img->h, nx=(w+3)/4, ny=(h+3)/4;
    const float amount=img->base_amount;
    const size_t cells=(size_t)nx*ny, row=img->bytes;
    Guide *guide=(Guide *)img->work;
    UV *map=(UV *)(guide+cells);
    uint8_t *rows=(uint8_t *)(map+cells);
    for (int j=0;j<ny;j++) for (int i=0;i<nx;i++) {
        int u=0,v=0,y=0,n=0;
        for(int iy=j*4;iy<j*4+4 && iy<h;iy++) {
            const uint8_t *p=lux_at(img,iy)+16*i;
            for(int ix=i*4;ix<i*4+4 && ix<w;ix++,p+=4) {
                u+=du(p); v+=dv(p); y+=luma(p); n++;
            }
        }
        guide[j*nx+i]=(Guide){nearest((float)u/n),nearest((float)v/n),(y+n/2)/n};
    }
    // A compact bilateral guide suppresses both pixel speckle and small colored patches.
    // In bright areas tighten the color and brightness thresholds.
    for (int j=0;j<ny;j++) for(int i=0;i<nx;i++) {
        const Guide c=guide[j*nx+i];
        float inv=1.f/(float)sq(17-(c.y>140?8:c.y/18));
        float a=0,b=0,t=0;
        for (int y=(j>2?j-2:0);y<=j+2 && y<ny;y++) for (int x=(i>2?i-2:0);x<=i+2 && x<nx;x++) {
            Guide p=guide[y*nx+x];
            int d=sq(p.u-c.u)+sq(p.v-c.v)+2*sq(p.y-c.y);
            float weight=1.f-(float)d*inv;
            if (weight<=0) continue;
            weight*=weight*(1.f-.069f*(sq(x-i)+sq(y-j)));
            a+=weight*p.u; b+=weight*p.v; t+=weight;
        }
        map[j*nx+i]=(UV){nearest(a/t),nearest(b/t)};
    }
    for (int y=0;y<h;y++) {
        uint8_t *dst=lux_at(img,y),*cur=rows+(size_t)(y&1)*row;
        uint8_t *prev=rows+(size_t)(1-(y&1))*row;
        const uint8_t *next=y+1<h?lux_at(img,y+1):cur;
        memcpy(cur,dst,row);
        int jy=(2*y+5)/8,fy=(2*y+5)%8;
        int j0=clampi(jy-1,0,ny-1)*nx, j1=clampi(jy,0,ny-1)*nx;
        for(int x=0;x<w;x++,dst+=4) {
            const uint8_t *p=cur+4*x;
            int ix=(2*x+5)/8,fx=(2*x+5)%8;
            int i0=clampi(ix-1,0,nx-1), i1=clampi(ix,0,nx-1);
            UV a=map[j0+i0],b=map[j0+i1],c=map[j1+i0],d=map[j1+i1];
            int u=du(p),v=dv(p);
            int ru=nearest((((8-fx)*a.u+fx*b.u)*(8-fy)+((8-fx)*c.u+fx*d.u)*fy)/64.f)-u;
            int rv=nearest((((8-fx)*a.v+fx*b.v)*(8-fy)+((8-fx)*c.v+fx*d.v)*fy)/64.f)-v;
            // Across a color boundary interpolate preferentially from the matching side.
            // A plain bilinear upsample bleeds color even at constant luma.
            if (gap(a,d)>196 || gap(b,c)>196 || gap(a,b)>196 || gap(a,c)>196) {
                float wa=guideWeight(a,u,v,(8-fx)*(8-fy)), wb=guideWeight(b,u,v,fx*(8-fy));
                float wc=guideWeight(c,u,v,(8-fx)*fy), wd=guideWeight(d,u,v,fx*fy);
                float t=1.f/(wa+wb+wc+wd);
                ru=nearest((a.u*wa+b.u*wb+c.u*wc+d.u*wd)*t)-u;
                rv=nearest((a.v*wa+b.v*wb+c.v*wc+d.v*wd)*t)-v;
            }
            int dist=sq(ru)+sq(rv);
            if (!dist) continue;
            int light=luma(p);
            const int limit=light<80?26:light<155?19:13;
            float k=amount*(light<80?1.f:light<155?.84f:.65f);
            if(dist>sq(limit)) k*=(float)sq(limit)/dist;
            if(img->map && dist>=9){
                LuxWeights z=lx_weight19(img,x,y,0,0);
                // The base slider is already at full strength on many dark
                // pixels. Adapt the outlier cap and preserve color boundaries.
                k=fminf(1.f,k*(1.f+.30f*z.noise))*(1.f-.32f*z.protect-.16f*z.edge);
            }
            if ((dist>=25 || sq(u)+sq(v)>=64 || gap(a,d)>64 || gap(b,c)>64) &&
                y>0 && y+1<h && x>0 && x+1<w &&
                supported(prev+4*x,p,next+4*x,u,v,dist)) continue;
            correct(dst,ru,rv,k);
        }
    }
}

#include "rawlux.inc"
#include "lux_rim.inc"
#include "lux_lights.inc"
#include "lux_vote.inc"
#include "lux_guard.inc"
#include "lux_contour.inc"
#include "lux_bands.inc"

#ifdef __ANDROID__
#include <jni.h>
#include <android/bitmap.h>
JNIEXPORT jboolean JNICALL Java_com_matthew_rawlens_X9uResidual_nativeProtect(
        JNIEnv *env,jclass cls,jobject rgb,jint w,jint h,jobject guide,jintArray counters){
    (void)cls;
    if(!rgb || !guide || (counters && (*env)->GetArrayLength(env,counters)<7))return JNI_FALSE;
    jlong size=(*env)->GetDirectBufferCapacity(env,guide);
    jlong pixels=(*env)->GetDirectBufferCapacity(env,rgb);
    if(w<64 || h<64 || w>32768 || h>32768 || size<64 || size>24*1024*1024 ||
       pixels<12LL*w*h)return JNI_FALSE;
    jint sums[7]={0};
    int ok=lux_protect((*env)->GetDirectBufferAddress(env,rgb),w,h,
        (*env)->GetDirectBufferAddress(env,guide),(size_t)size,counters?sums:NULL);
    if(ok && counters)(*env)->SetIntArrayRegion(env,counters,0,7,sums);
    return ok?JNI_TRUE:JNI_FALSE;
}
JNIEXPORT jint JNICALL Java_com_matthew_rawlens_X9uResidual_nativeLights(
        JNIEnv *env,jclass cls,jobject bitmap) {
    (void)cls;
    AndroidBitmapInfo info;
    void *pixels=NULL;
    if (!bitmap || AndroidBitmap_getInfo(env,bitmap,&info)!=ANDROID_BITMAP_RESULT_SUCCESS ||
        info.format!=ANDROID_BITMAP_FORMAT_RGBA_8888 ||
        AndroidBitmap_lockPixels(env,bitmap,&pixels)!=ANDROID_BITMAP_RESULT_SUCCESS) return -1;
    int changed=lux_lights((uint8_t*)pixels,(int)info.width,(int)info.height,info.stride);
    AndroidBitmap_unlockPixels(env,bitmap);
    return changed;
}
JNIEXPORT jint JNICALL Java_com_matthew_rawlens_X9uResidual_nativeFinish(
        JNIEnv *env,jclass cls,jobject bitmap,jfloat strength,jfloat residual,jfloat smooth,jfloat sharp,jint workers,jboolean live_lkr,jintArray edge_stats,jint flags,jobject guide,jintArray counters) {
    (void)cls;
    AndroidBitmapInfo info;
    void *pixels=NULL;
    if (!bitmap || AndroidBitmap_getInfo(env,bitmap,&info)!=ANDROID_BITMAP_RESULT_SUCCESS ||
        info.format!=ANDROID_BITMAP_FORMAT_RGBA_8888 ||
        AndroidBitmap_lockPixels(env,bitmap,&pixels)!=ANDROID_BITMAP_RESULT_SUCCESS) return 0;
    int report[2]={0,-1};
    int totals[6]={0};
    const void* ptr=guide?(*env)->GetDirectBufferAddress(env,guide):NULL;
    jlong bytes=ptr?(*env)->GetDirectBufferCapacity(env,guide):0;
    int count=lx_run_profiled((uint8_t *)pixels,(int)info.width,(int)info.height,info.stride,
                      strength,residual,smooth,sharp,workers,live_lkr,edge_stats?report:NULL,flags,
                      ptr,bytes>0?(size_t)bytes:0,counters?totals:NULL,counters?totals+3:NULL);
    AndroidBitmap_unlockPixels(env,bitmap);
    if(count && counters && (*env)->GetArrayLength(env,counters)>=3)
        (*env)->SetIntArrayRegion(env,counters,0,(*env)->GetArrayLength(env,counters)>=6?6:3,totals);
    if(count && edge_stats && (*env)->GetArrayLength(env,edge_stats)>=2) {
        const jint results[2]={report[0],report[1]};
        (*env)->SetIntArrayRegion(env,edge_stats,0,2,results);
    }
    return count;
}
#endif

#ifdef __ANDROID__
#include "lux_background.h"
JNIEXPORT jboolean JNICALL Java_com_matthew_rawlens_X9uResidual_nativeBackground(
        JNIEnv *env,jclass cls,jobject plane,jint w,jint h,jint stride,jint bits,
        jint topGreen,jfloatArray result) {
    (void)cls;
    if(!plane || !result || (*env)->GetArrayLength(env,result)!=8)return JNI_FALSE;
    jlong size=(*env)->GetDirectBufferCapacity(env,plane);
    jfloat scores[8];
    if(size<1 || !lux_bg_score((*env)->GetDirectBufferAddress(env,plane),(size_t)size,
                              w,h,stride,bits,topGreen,scores))return JNI_FALSE;
    (*env)->SetFloatArrayRegion(env,result,0,8,scores);
    return JNI_TRUE;
}
JNIEXPORT jdouble JNICALL Java_com_matthew_rawlens_X9uResidual_nativePackedScore(
        JNIEnv *env,jclass cls,jobject plane,jint w,jint h,jint stride,jint bits,
        jintArray cfa,jfloatArray black) {
    (void)cls;
    if(!plane || !cfa || !black || (*env)->GetArrayLength(env,cfa)!=4 ||
       (*env)->GetArrayLength(env,black)!=4)return NAN;
    jlong size=(*env)->GetDirectBufferCapacity(env,plane);
    if(size<1)return NAN;
    jint colors[4];
    jfloat levels[4];
    (*env)->GetIntArrayRegion(env,cfa,0,4,colors);
    (*env)->GetFloatArrayRegion(env,black,0,4,levels);
    return lx_packed_score((*env)->GetDirectBufferAddress(env,plane),(size_t)size,
                            w,h,stride,bits,colors,levels);
}
#endif
