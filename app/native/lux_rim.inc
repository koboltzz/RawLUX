// SPDX-License-Identifier: GPL-3.0-or-later
// LK-R JPEG edge correction. Always operate on the full frame. A side has
// to show excess chroma variation along much of its length. The correction
// fades toward the interior, with independent checks for coherent lines.
enum { RIM_DEPTH=14, RIM_BLOCK=96, RIM_MAX_BLOCKS=32768/RIM_BLOCK };
typedef struct {
    uint8_t *start;
    ptrdiff_t along, inward;
    int length;
} LuxSide;
typedef struct { uint8_t gain[RIM_DEPTH]; } LuxRimMask;

static inline uint8_t *rim_pixel(const LuxSide *s,int t,int d) {
    return s->start + t*s->along + d*s->inward;
}

static int rim_activity(const LuxSide *s,int start,int stop,int d) {
    int total=0,n=0;
    for(int t=start;t+6<stop;t+=5) {
        const uint8_t *a=rim_pixel(s,t,d),*b=a+6*s->along;
        total+=clampi(sq(du(a)-du(b))+sq(dv(a)-dv(b)),0,4096);
        ++n;
    }
    return total/n;
}

// Compute all masks before writing, so even corners never depend on which
// edge happened to run first. Quiet depths, e.g. a coloured rule, stay intact.
static int rim_masks(const LuxSide *s,LuxRimMask *m,int strength) {
    static const int fade[RIM_DEPTH]={225,225,225,219,206,184,158,131,106,82,60,40,22,9};
    const int blocks=s->length/RIM_BLOCK;
    int hits=0;
    for(int i=0;i<blocks;i++) {
        const int lo=i==0?16:i*s->length/blocks;
        const int hi=i+1==blocks?s->length-16:(i+1)*s->length/blocks;
        int ref=(rim_activity(s,lo,hi,18)+rim_activity(s,lo,hi,24))/2;
        int near=rim_activity(s,lo,hi,1), next=rim_activity(s,lo,hi,3);
        int score=near>next?near:next;
        if(score<2*ref+100) {
            memset(&m[i],0,sizeof(m[i]));
            continue;
        }
        ++hits;
        for(int d=0;d<RIM_DEPTH;d++) {
            int v=d==1?near:d==3?next:rim_activity(s,lo,hi,d);
            const int confidence=clampi((v-8)*256/(ref+32),0,256);
            m[i].gain[d]=(uint8_t)((fade[d]*strength*confidence+32768)>>16);
        }
    }
    return hits*2>=blocks;
}

// Match only colour differences. Choose G from the rounded R and B deltas
// so the change in (77R+150G+29B)/256 stays within 75/256 of a code value.
static inline void rim_adjust(uint8_t *p,int r,int b,int y,int k) {
    int lum=luma(p);
    if(lum>=144 || abs(lum-y)>=48 || abs(du(p))>150 || abs(dv(p))>150) return;
    const int red=clampi(lum+r,0,255),blue=clampi(lum+b,0,255);
    const int dr=((red-p[0])*k+128)>>8,db=((blue-p[2])*k+128)>>8;
    const int dg=(38475-77*dr-29*db)/150-256;
    if((unsigned)(p[1]+dg)>255) return;
    p[0]+=dr; p[1]+=dg; p[2]+=db;
}

static void rim_strip(const LuxSide *s,const LuxRimMask *m,
                      const LuxRimMask *first,const LuxRimMask *last) {
    const int blocks=s->length/RIM_BLOCK;
    for(int i=0;i<blocks;i++) {
        const int lo=i*s->length/blocks,hi=(i+1)*s->length/blocks;
        const uint8_t *gain=m[i].gain;
        for(int t=lo;t<hi;t++) {
            int cross=255;
            if(t<RIM_DEPTH) cross=first?first->gain[t]:0;
            if(t>=s->length-RIM_DEPTH) cross=last?last->gain[s->length-1-t]:0;
            if(!cross) continue;
            // A single colour reference per inward ray, read only from
            // outside the write area. Protect high-contrast boundaries.
            const int u=clampi(t,18,s->length-19);
            const uint8_t *a=rim_pixel(s,u-3,17),*b=rim_pixel(s,u+3,17);
            const uint8_t *c=rim_pixel(s,u-2,24),*e=rim_pixel(s,u+2,24);
            int ra=a[0]+b[0]+c[0]+e[0],ga=a[1]+b[1]+c[1]+e[1],ba=a[2]+b[2]+c[2]+e[2];
            if(abs(luma(a)-luma(e))>36 || abs(luma(b)-luma(c))>36 ||
               abs(du(a)-du(e))>55 || abs(dv(b)-dv(c))>55) continue;
            const int y=(77*ra+150*ga+29*ba+512)>>10;
            const int red=((ra+2)>>2)-y,blue=((ba+2)>>2)-y;
            for(int d=0;d<RIM_DEPTH;d++) {
                int k=gain[d]<cross?gain[d]:cross;
                if(k) rim_adjust(rim_pixel(s,t,d),red,blue,y,k);
            }
        }
    }
}

static int lux_rim(uint8_t *pixels,int w,int h,size_t stride,float amount) {
    if(w<256 || h<256 || w>32768 || h>32768 || stride>PTRDIFF_MAX/(size_t)h || !(amount>0)) return 0;
    const ptrdiff_t dy=(ptrdiff_t)stride;
    const int strength=amount>=.75f?256:nearest(amount*(256.f/.75f));
    const LuxSide sides[]={
        {pixels,4,dy,w},{pixels+(h-1)*dy,4,-dy,w},
        {pixels,dy,4,h},{pixels+4*(w-1),dy,-4,h}
    };
    LuxRimMask masks[4][RIM_MAX_BLOCKS];
    int active[4],count=0;
    for(int i=0;i<4;i++) {
        active[i]=rim_masks(&sides[i],masks[i],strength);
        count+=active[i];
    }
    for(int i=0;i<4;i++) if(active[i]) {
        const int end=i==1?h/RIM_BLOCK-1:0;
        rim_strip(&sides[i],masks[i],i<2 && active[2]?masks[2]+end:NULL,
                                    i<2 && active[3]?masks[3]+end:NULL);
    }
    return count;
}
