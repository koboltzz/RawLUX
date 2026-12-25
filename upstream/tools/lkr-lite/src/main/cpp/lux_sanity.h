// SPDX-License-Identifier: Apache-2.0
#pragma once
#include <algorithm>
#include <cmath>
#include <cstddef>

namespace lkrl {
// Solver output is planar, in the same units as its local reference. Only visit the
// mosaic on a grossly implausible value. An HDR lamp can exceed the normal white
// level by several stops. If the reference supports a highlight, leave it alone.
inline bool LuxInvalidPixel(const float* z, size_t plane, size_t q, int width, int s,
                            const float* ref, int w, int h, float clip) {
    const float r=z[q], g=z[plane+q], b=z[2*plane+q];
    if (!std::isfinite(r) || !std::isfinite(g) || !std::isfinite(b)) return true;
    const float lo=std::min({r,g,b}), hi=std::max({r,g,b});
    if (lo>=-.12f*clip && hi<=.32f*clip) return false;
    if (hi>32.f*clip || lo < -8.f*clip) return true;
    const int x=int(q%width)/s, y=int(q/width)/s;
    float peak=0.f;
    for(int j=std::max(y-3,0);j<=std::min(y+3,h-1);j++)
        for(int i=std::max(x-3,0);i<=std::min(x+3,w-1);i++) {
            peak=std::max(peak,ref[size_t(j)*w+i]);
            if (peak>=.10f*clip) return false;
        }
    return hi>6.f*peak+.20f*clip || lo< -3.f*peak-.08f*clip;
}

// Independent of the optional JPEG guide. This is the last check on the joined
// tiles before whole-image colour filtering and the output white estimate.
// Callback fetches a 6x6 patch of the actual phase-aligned base exposure.
// No pixels from a different shot, warped neighbour or bracket are substituted.
template <class Patch>
inline size_t LuxRangeGuard(float *rgb, int w, int h, int scale, int ox, int oy,
                            int rw, int rh, float clip, const Patch &fetch) {
    size_t repaired=0;
    for(int y=0;y<h;y++) {
        float *p=rgb+size_t(w)*y*3;
        for(int x=0;x<w;x++,p+=3) {
            const bool finite=std::isfinite(p[0])&&std::isfinite(p[1])&&std::isfinite(p[2]);
            if (finite && std::min({p[0],p[1],p[2]}) >= -.35f*clip &&
                std::max({p[0],p[1],p[2]}) <= 1.65f*clip) continue;
            if(rw<6 || rh<6) {
                if(!finite) p[0]=p[1]=p[2]=0;
                continue;
            }
            const int a=std::clamp((x-ox)/scale,0,rw-1), b=std::clamp((y-oy)/scale,0,rh-1);
            const int left=std::clamp((a&~1)-2,0,rw-6), top=std::clamp((b&~1)-2,0,rh-6);
            float raw[36], peak=0.f;
            fetch(left,top,raw);
            for (float v:raw) peak=std::max(peak,v);
            // Real highlights and saturated colour edges have RAW support.
            if (finite && peak >= .24f) continue;
            float total[3]={}, weight[3]={};
            for(int j=0;j<6;j++) for(int i=0;i<6;i++) {
                const int c=((j+top)&1)+((i+left)&1);
                const int dx=i+left-a, dy=j+top-b;
                const float f=1.f/float(1+dx*dx+dy*dy);
                const float v=raw[6*j+i];
                if(std::isfinite(v)) { total[c]+=f*v; weight[c]+=f; }
            }
            for(int c=0;c<3;c++) p[c]=weight[c]>0 ? total[c]/weight[c] : 0.f;
            ++repaired;
        }
    }
    return repaired;
}
}
