// SPDX-License-Identifier: GPL-3.0-or-later
// Final JPEG base layer of an exposure-bracketed LK-R shot. Narrow false
// colour can survive a merge when individual raw channels clip at different
// positions. Both guards use the original samples and require opposing
// bright support. Only dense irregular patches can adjust brightness.
static inline int light_span(const uint8_t *p) {
    int lo=p[0]<p[1]?p[0]:p[1], hi=p[0]>p[1]?p[0]:p[1];
    return (hi>p[2]?hi:p[2])-(lo<p[2]?lo:p[2]);
}

#include "lux_highlight.inc"

int lux_lights(uint8_t *rgba,int w,int h,size_t stride) {
    enum { R=28, LEN=2*R+1 };
    if(!rgba || w<LEN || h<LEN || w>32768 || h>32768 ||
       stride<(size_t)w*4 || stride>SIZE_MAX/(size_t)h) return 0;
    const size_t row=(size_t)w*4;
    uint8_t *ring=malloc(LEN*row);
    if(!ring) return 0;
    HlGuide *grid=hl_plan(rgba,w,h,stride);
    int changed=0;
    for(int y=0;y<h;y++) {
        memcpy(ring+(y%LEN)*row,rgba+stride*y,row);
        if(y<2*R) continue;
        const uint8_t *mid=ring+((y-R)%LEN)*row;
        const uint8_t *up[3]={ring+((y-R-4)%LEN)*row,ring+((y-R-12)%LEN)*row,ring+((y-2*R)%LEN)*row};
        const uint8_t *down[3]={ring+((y-R+4)%LEN)*row,ring+((y-R+12)%LEN)*row,ring+(y%LEN)*row};
        uint8_t *out=rgba+stride*(y-R);
        // Both existing tests require a channel >= 192 (wide: luma >=
        // 199, narrow: peak >= 226). On little-endian RGBA, detect both
        // high bits of any RGB byte while ignoring the alpha channel.
        for(int block=R;block<w-R;block+=64) {
            int stop=block+64<w-R?block+64:w-R;
            unsigned int hits=0;
            for(int i=block;i<stop;i++){
                uint32_t v;
                memcpy(&v,mid+4*i,4);
                hits|=v&(v<<1);
            }
#if __BYTE_ORDER__ == __ORDER_LITTLE_ENDIAN__
            if(!(hits&0x00808080u)) continue;
#else
            (void)hits;
#endif
            for(int x=block;x<stop;x++) {
            int k=x*4;
            const uint8_t *p=mid+k;
            if(grid && p[1]>=159) {
                const HlGuide *z=grid+((y-R)/HL_TILE)*(w/HL_TILE)+x/HL_TILE;
                if((z->flags&HL_USE) && hl_correct(out+k,z)) {
                    changed+=memcmp(out+k,p,3)!=0;
                    continue;
                }
            }
            if((p[0]<226 && p[1]<226 && p[2]<226) || light_span(p)<19 || luma(p)<126) continue;
            int votes=0,u=0,v=0,across=0,white=0,similar=0,support=255;
            for(int t=0;t<3;t++) {
                int r=(t==0?4:t==1?12:R)*4;
                const uint8_t *q[8]={p-r,p+r,up[t]+k,down[t]+k,
                                      up[t]+k-r,down[t]+k+r,up[t]+k+r,down[t]+k-r};
                int mask=0,aligned=0;
                for(int i=0;i<8;i++) {
                    if(abs(du(q[i])-du(p))+abs(dv(q[i])-dv(p))<15){similar++; aligned|=1<<i;}
                    int l=luma(q[i]);
                    if(l<230 || light_span(q[i])>22) continue;
                    if(l>=244) white++;
                    votes++; u+=du(q[i]); v+=dv(q[i]);
                    mask|=1<<i;
                }
                support&=aligned;
                if(mask & (mask>>1) & 0x55) across++;
            }
            if((support & (support>>1) & 0x55) || !across || votes<5 || white<2 || similar>9) continue;
            int a=nearest((float)u/votes)-du(p), b=nearest((float)v/votes)-dv(p);
            int err=abs(a)+abs(b);
            if(err<=15 || hl_stroke(ring,row,y-R,LEN,x)) continue;
            float amount=err>=40?.94f:.94f*(err-15)/25.f;
            correct(out+k,a,b,amount);
            if(memcmp(out+k,p,3)!=0) changed++;
        }
    }
    }
    free(grid);
    free(ring);
    return changed;
}
