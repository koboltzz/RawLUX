// SPDX-License-Identifier: GPL-3.0-or-later
#pragma once
#include "lux_packed.h"

// Measure the persistence of fine detail outside the centre. Sample both
// green phases independently. Multiplying signed gradients cancels the
// expected contribution of independent shot/read noise. Normalise by the
// wider gradient so that another room or a brighter frame cannot win on
// contrast alone. Invalid or textureless zones cast no vote.
static inline int lux_bg_code(const uint8_t* src,int stride,int bits,int x,int y) {
    const uint8_t* p=src+(size_t)y*stride;
    return bits==16 ? p[2*x]+256*p[2*x+1] : lx_code(p,x,bits);
}
static int lux_bg_score(const uint8_t* src,size_t size,int w,int h,int stride,int bits,
        int topGreen,float* out) {
    if(!src || !out || w<128 || h<128 || w>32768 || h>32768 || (w&3) ||
       (bits!=10 && bits!=12 && bits!=14 && bits!=16) || (unsigned)topGreen>1 ||
       stride<w*bits/8 || (uint64_t)(h-1)*stride+(unsigned)(w*bits/8)>size) return 0;
    int zone=0;
    for(int by=0;by<3;by++)for(int bx=0;bx<3;bx++){
        if(bx==1 && by==1)continue;
        double fine=0,coarse=0,energy=0;
        for(int j=0;j<32;j++)for(int i=0;i<48;i++){
            // Keep at least 8 pixels on all sides. Locations are independent
            // of lens ID, sensor orientation, row padding and black level.
            int x=(10+((w-22)*(96*bx+2*i+1))/288)&~1;
            int y=(10+((h-22)*(64*by+2*j+1))/192)&~1;
            for(int d=0;d<2;d++){
                int a[2],b[2];
                for(int phase=0;phase<2;phase++){
                    const int u=x+(topGreen^phase),v=y+phase,dx=d?0:2,dy=d?2:0;
                    a[phase]=lux_bg_code(src,stride,bits,u+dx,v+dy)-lux_bg_code(src,stride,bits,u-dx,v-dy);
                    b[phase]=lux_bg_code(src,stride,bits,u+4*dx,v+4*dy)-lux_bg_code(src,stride,bits,u-4*dx,v-4*dy);
                }
                fine+=(double)a[0]*a[1];
                coarse+=(double)b[0]*b[1];
                energy+=(double)b[0]*b[0]+(double)b[1]*b[1];
            }
        }
        // Avoid letting noise-only patches and nearly uniform gradients
        // determine the reference in a dark room.
        out[zone++]=(coarse>energy*.18 && fine>coarse*.025 && fine<coarse*1.35)
            ?(float)(fine/coarse):0.f;
    }
    return 1;
}
