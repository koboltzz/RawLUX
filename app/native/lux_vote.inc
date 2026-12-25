// SPDX-License-Identifier: GPL-3.0-or-later
// Compare local *contrasts* within each camera-linear frame. Comparing raw
// color values directly with tone-mapped JPEG pixels would be invalid.
static const LuxReference *lx_vote_open(const void *p,size_t bytes,int w,int h){
    if(!p || (uintptr_t)p%4 || bytes<sizeof(LuxReference))return NULL;
    const LuxReference *r=(const LuxReference*)p;
    if(r->magic!=LX_REF_READY || r->outW!=w || r->outH!=h ||
       r->rawW<64 || r->rawH<64 || r->rawW>32768 || r->rawH>32768 ||
       r->cols!=r->rawW/8 || r->rows!=r->rawH/8 || r->dx< -1 || r->dx>1 ||
       r->dy< -1 || r->dy>1 || bytes<lux_ref_size(r->cols,r->rows) ||
       (r->reserved!=0 && r->reserved!=LX_REF_EXT) ||
       (r->reserved==LX_REF_EXT && bytes<lux_extended_size(r->cols,r->rows)) ||
       !(r->noiseA>=0.f && r->noiseB>=0.f && r->noiseA+r->noiseB>0.f && r->noiseA+r->noiseB<1.f))return NULL;
    if(r->reserved==LX_REF_EXT) {
        const LuxBurstInfo *m=lux_info(r);
        if(m->version!=0 && (m->version!=19 || bytes<lux_guided_size(r->cols,r->rows)
             || m->enabled<0 || m->enabled>3))return NULL;
    }
    return r;
}

// Positive: corroborated RAW color, veto the extra shadow correction.
// Negative: three stable observations support a near-neutral local contrast.
// Zero: ambiguity, motion, bad correspondence or insufficient signal. Keep B16.
static int lx_vote(const LuxReference *r,int x,int y){
    const int cx=(int)(((x+.5f)*r->rawW/r->outW-r->dx)*.125f);
    const int cy=(int)(((y+.5f)*r->rawH/r->outH-r->dy)*.125f);
    const int radius=clampi((4*r->rawW+r->outW/2)/r->outW,2,5);
    if(cx<radius||cy<radius||cx+radius>=r->cols||cy+radius>=r->rows)return 0;
    const LuxSample* base=(const LuxSample*)(r+1)+cy*r->cols+cx;
    if(base->v[0][0]==INT16_MIN)return 0;
    if(lx_ready19(r)){
        const LuxSupport *s=lux_support(r)+cy*r->cols+cx;
        if(lx_bad19(s) || s->protect>120)return 1;
        if(s->neutral>=96 && s->edge<70)return -1;
        return 0;
    }
    int d=(radius*7+5)/10;
    int off[4]={radius,d+d*r->cols,radius*r->cols,-d+d*r->cols};
    float u[3],v[3],mag[3],lo=1e6f,hi=-1e6f,maxdev=0.f;
    float inv=1.f/30000.f;
    for(int k=0;k<3;k++){
        float sum[3]={0,0,0};
        int used=0;
        for(int i=0;i<8;i++){
            const LuxSample *q=base+(i<4?off[i]:-off[i-4]);
            if(q->v[0][0]==INT16_MIN)continue;
            for(int j=0;j<3;j++)sum[j]+=q->v[k][j];
            ++used;
        }
        if(used<6)return 0;
        const int16_t *f=base->v[k];
        float m=(f[0]+2*f[1]+f[2])*(.25f*inv);
        float n=(sum[0]+2.f*sum[1]+sum[2])*(.25f*inv/used);
        // Fitted variance per photosite. Each cell has 16 R, 32 G and 16 B.
        float var=(r->noiseB+r->noiseA*fmaxf(m,n))*(1.f/16.f)+1.e-7f;
        float dev=sqrtf(var);
        if(!(m>1.3f*dev && n>1.3f*dev && m<.86f && n<.86f &&
             fabsf(m-n)<.40f*n+3.f*dev))return 0;
        // Correct for shading and common luminance changes without applying a
        // display WB. Scaling within the same sensor channel cancels fixed gains.
        float gain=m/(n*used);
        float scale=inv/sqrtf(var*1.65f*(1.f+m*m/(n*n*used)));
        u[k]=((f[0]-f[1])-(sum[0]-sum[1])*gain)*scale;
        v[k]=((f[2]-f[1])-(sum[2]-sum[1])*gain)*scale;
        mag[k]=u[k]*u[k]+v[k]*v[k];
        lo=fminf(lo,m);hi=fmaxf(hi,m);maxdev=fmaxf(maxdev,dev);
    }
    if(hi-lo>3.f*maxdev+.14f*lo)return 0;
    // Two aligned independent votes may overrule a noisy third, but never a
    // strong opposite vote. One colored outlier alone cannot preserve a blotch.
    int quiet=0;
    for(int i=0;i<3;i++){
        quiet+=mag[i]<2.25f;
        int j=(i+1)%3,k=(i+2)%3;
        float dot=u[i]*u[j]+v[i]*v[j];
        if(mag[i]<3.24f || mag[j]<3.24f || dot<.78f*sqrtf(mag[i]*mag[j]))continue;
        float a=u[i]+u[j],b=v[i]+v[j],support=u[k]*a+v[k]*b;
        if(support>=-.7f*sqrtf(a*a+b*b) && (support>0.f || dot>9.f))return 1;
    }
    if(r->reserved==LX_REF_EXT){
        const LuxEvidence *e=lux_cells(r)+cy*r->cols+cx;
        if(e->flags&LX_VETO)return 1;
        if(e->flags&LX_MEDIAN){
            // Preserve a detail in the sharpest frame even when the temporal
            // median is neutral. It may have moved during the exposure series.
            if(mag[0]>12.25f)return 1;
            float mean[3]={0},med[3]={0};
            int n=0;
            for(int i=0;i<8;i++){
                const LuxEvidence *q=e+(i<4?off[i]:-off[i-4]);
                if(!(q->flags&LX_STABLE) || (q->flags&LX_VETO))continue;
                for(int c=0;c<3;c++){
                    med[c]+=q->median[c]*inv;mean[c]+=q->mean[c]*inv;
                }
                n++;
            }
            if(n<6 || e->samples<3)return 0;
            float cut=.33f/e->samples;
            int agreement=0;
            for(int pass=0;pass<2;pass++){
                const int16_t *a=pass?e->mean:e->median;
                const float *b=pass?mean:med;
                float ma=(a[0]+2*a[1]+a[2])*.25f*inv;
                float mb=(b[0]+2*b[1]+b[2])*.25f/n;
                if(ma<=0 || mb<=0 || fabsf(ma-mb)>.35f*mb+2.f*maxdev)return 0;
                float gain=ma/(n*mb);
                float da=(a[0]-a[1])*inv-(b[0]-b[1])*gain;
                float db=(a[2]-a[1])*inv-(b[2]-b[1])*gain;
                float score=(da*da+db*db)/fmaxf(r->noiseA*fmaxf(ma,mb)+r->noiseB,1.e-7f);
                if(score>3.5f*cut)return 1;
                if(score<cut)agreement++;
            }
            // Never boost the shadow pass on the median's evidence alone.
            return agreement==2 ? -1 : 0;
        }
    }
    return quiet>=2 && fmaxf(mag[0],fmaxf(mag[1],mag[2]))<5.29f ? -1 : 0;
}

