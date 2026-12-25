// SPDX-License-Identifier: Apache-2.0
#pragma once
#include "../../../../../../app/native/lux_reference.h"
#include <algorithm>
#include <cmath>
#include <cstring>

namespace lkrl {
// LK coordinates start at the red site. All inputs are already normalized
// for black, gain and phase before this function. Ignore clipped windows.
inline bool LuxMean(const float* src,int n,int x,int y,int16_t* out,float* peak=nullptr,float multiplier=1.f,float* slope=nullptr) {
    if (x<0 || y<0 || x+8>n || y+8>n) return false;
    float r=0, g=0, b=0, gx=0, gy=0;
    for (int j=0;j<8;j+=2) {
        const float* p=src+(y+j)*n+x;
        for (int i=0;i<8;i+=2) {
            const float a=p[i]*multiplier,b1=p[i+1]*multiplier,
                b2=p[i+n]*multiplier,d=p[i+n+1]*multiplier;
            if (!(a<.97f && b1<.97f && b2<.97f && d<.97f)) return false;
            if(peak)*peak=std::max(*peak,std::max(std::max(a,b1),std::max(b2,d)));
            r+=a; g+=b1+b2; b+=d;
            if(slope){
                // Opposite halves have identical Bayer phase populations.
                const float v=(a+d)+(b1+b2);
                gx+=i<4?-v:v;gy+=j<4?-v:v;
            }
        }
    }
    if(slope){slope[0]=gx/32.f;slope[1]=gy/32.f;}
    const float rgb[]={r/16,g/32,b/16};
    for (int c=0;c<3;c++) {
        if (!(rgb[c]>=-.25f && rgb[c]<.97f)) return false;
        out[c]=int16_t(std::lround(30000.f*rgb[c]));
    }
    return true;
}

inline LuxReference* LuxPrepare(void* ptr,size_t bytes,int k,int w,int h,int dx,int dy,float a,float b) {
    if (!ptr || (uintptr_t(ptr)%alignof(LuxReference)) || bytes<sizeof(LuxReference)
        || w<64 || h<64 || w>32768 || h>32768 || k<3) return nullptr;
    auto* ref=static_cast<LuxReference*>(ptr);
    const bool guided=ref->magic==LX_REF_GUIDED;
    const bool ext=guided || ref->magic==LX_REF_BURST;
    if(!ext && ref->magic!=LX_REF_REQUEST)return nullptr;
    LuxBurstInfo meta{};
    if(ext){
        if(k>256 || bytes<(guided?lux_guided_size(w/8,h/8):lux_extended_size(w/8,h/8)))return nullptr;
        if(guided){
            meta.version=19;
            std::memcpy(&meta.enabled,static_cast<uint8_t*>(ptr)+52,4);
            if(meta.enabled<0 || meta.enabled>3)return nullptr;
        }
        std::memcpy(meta.mask,static_cast<uint8_t*>(ptr)+16,sizeof(meta.mask));
        std::memcpy(&meta.shadows,static_cast<uint8_t*>(ptr)+48,4);
        meta.frames=k;
        for(int i=0;i<k;i++)meta.matched+=lux_matched(&meta,i);
        if(meta.matched<3)return nullptr;
        for(int id:ref->index)if(id<0 || id>=k || !lux_matched(&meta,id))return nullptr;
    }
    ref->reserved=ext?LX_REF_EXT:0;
    ref->magic=0;
    if(ref->index[0]!=0 || ref->index[1]<=0 || ref->index[2]<=ref->index[1] ||
       ref->index[2]>=k || !std::isfinite(a) || !std::isfinite(b) || a<0 || b<0 ||
       (a==0 && b==0) || bytes<lux_ref_size(w/8,h/8))return nullptr;
    ref->cols=w/8;ref->rows=h/8;ref->rawW=w;ref->rawH=h;
    ref->dx=dx;ref->dy=dy;ref->noiseA=a;ref->noiseB=b;
    // Unwritten cells, including invalid correspondences, are never votes.
    std::memset(ref+1,0,lux_ref_size(w/8,h/8)-sizeof(*ref));
    if(ext) {
        auto *m=lux_meta(ref); *m=meta;
        std::memset(m+1,0,size_t(ref->rows)*ref->cols*(sizeof(LuxEvidence)+(guided?sizeof(LuxSupport):0)));
    }
    return ref;
}

// P maps a moving frame into the reference. Invert it, including LK-R's
// local start field. Do not mix colors by sampling across Bayer phases.
inline bool LuxAlignedSample(const float* tile,const float* p,int k,int n,
    const float* local,const float* fine,int x,int y,int16_t* out,float* peak=nullptr,float multiplier=1.f,float* slope=nullptr) {
    const float* a=p+6*k;
    const float det=a[0]*a[4]-a[1]*a[3];
    if (!(det>.75f && det<1.33f))return false;
    float u=0,v=0;
    for(int pass=0;pass<2;pass++){
        float tx=x-a[2]-u,ty=y-a[5]-v;
        float xx=(a[4]*tx-a[1]*ty)/det, yy=(a[0]*ty-a[3]*tx)/det;
        if (!(xx>=3 && yy>=3 && xx<n-2 && yy<n-2))return false;
        if(pass || (!local && !fine)){
            int sx=2*int(std::floor(.5f*xx+.5f))-4,sy=2*int(std::floor(.5f*yy+.5f))-4;
            return LuxMean(tile+size_t(k)*n*n,n,sx,sy,out,peak,multiplier,slope);
        }
        auto offset=[&](const float* f,int block){
            int d=(n+block-1)/block;
            return f+2*((size_t(k)*d+int(yy)/block)*d+int(xx)/block);
        };
        const float* vec=fine ? offset(fine,8) : nullptr;
        if ((!vec || vec[0]>=1.e8f))vec=local?offset(local,16):nullptr;
        if(vec){u=vec[0];v=vec[1];}
    }
    return false;
}

#include "lux_burst.h"

// Only the closest tile owns a given cell. Adjacent tiles use the same
// half-open boundary, even for an irregular final overlap. No shared writes.
inline void LuxTile(LuxReference* ref,const float* tile,const float* p,
        const float* local,const float* fine,int n,int gx,int gy,int x0,int y0,int x1,int y1,const float* rel=nullptr){
    auto* grid=reinterpret_cast<LuxSample*>(ref+1);
    auto* evidence=ref->reserved==LX_REF_EXT?reinterpret_cast<LuxEvidence*>(lux_meta(ref)+1):nullptr;
    auto* signals=lux_is19(ref) ? const_cast<LuxSupport*>(lux_support(ref)):nullptr;
    for(int y=(y0+3)/8;y<ref->rows && 8*y+4<y1;y++) {
        for(int x=(x0+3)/8;x<ref->cols && 8*x+4<x1;x++) {
            LuxSample& cell=grid[size_t(y)*ref->cols+x];
            int mx=x*8+4-gx,my=y*8+4-gy;
            float peak=0.f;
            float* pk=evidence ? &peak : nullptr;
            float slope[6]={};
            if(!LuxMean(tile,n,mx-4,my-4,cell.v[0],pk,1.f,signals?slope:nullptr) ||
               !LuxAlignedSample(tile,p,ref->index[1],n,local,fine,mx,my,cell.v[1],pk,1.f,signals?slope+2:nullptr) ||
               !LuxAlignedSample(tile,p,ref->index[2],n,local,fine,mx,my,cell.v[2],pk,1.f,signals?slope+4:nullptr))
                cell.v[0][0]=INT16_MIN;
            if(evidence)LuxEvidenceAt(ref,evidence[size_t(y)*ref->cols+x],cell,tile,p,local,fine,n,mx,my,rel,peak,signals?signals+size_t(y)*ref->cols+x:nullptr,slope);
        }
    }
}
} // namespace lkrl

