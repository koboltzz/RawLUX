// SPDX-License-Identifier: Apache-2.0
// Included inside lkrl after LuxAlignedSample. All helpers operate on a
// worker's current, exposure-normalized tile. Never retain sensor pointers.
inline float LuxLevel(const int16_t *v){
    return (v[0]+2*v[1]+v[2])*(1.f/120000.f);
}
inline int16_t LuxMiddle(int16_t *d,int n){
    if(n<=12)std::sort(d,d+n);
    else {
        std::nth_element(d,d+n/2,d+n);
        if(!(n&1))d[n/2-1]=*std::max_element(d,d+n/2);
    }
    return int16_t((d[(n-1)/2]+d[n/2])/2);
}
#include "lux_guided.h"
inline void LuxEvidenceAt(LuxReference *r,LuxEvidence &e,const LuxSample& first,
        const float* tile,const float* p,const float* local,const float* fine,
        int n,int x,int y,const float* rel,float peak,LuxSupport *support,float *slope){
    const LuxBurstInfo *m=lux_meta(r);
    const bool valid=first.v[0][0]!=INT16_MIN;
    e={};e.peak=255;
    // The solver has already divided by the exposure ratio. Recover sensor
    // units for the short sample, so the clipping test uses its own white.
    if(rel && (!valid || peak>.68f)){
        float best=0;
        for(int k=1;k<m->frames;k++){
            if(!(rel[k]>.001f && rel[k]<.75f && rel[k]>best))continue;
            int16_t v[3];
            if(!LuxAlignedSample(tile,p,k,n,local,fine,x,y,v,nullptr,rel[k]))continue;
            const float mu=LuxLevel(v);
            float sigma=std::sqrt(std::max(0.f,r->noiseB+r->noiseA*mu)/16.f);
            if(mu<std::max(.014f,6.f*sigma) || std::min({v[0],v[1],v[2]})<100)continue;
            e.shortU=int16_t(std::clamp(std::lround((v[0]-v[1])/(3.f*mu)),-30000L,30000L));
            e.shortV=int16_t(std::clamp(std::lround((v[2]-v[1])/(3.f*mu)),-30000L,30000L));
            e.flags|=LX_SHORT;best=rel[k];
        }
    }
    if(!valid)return;
    e.flags|=LX_TRIPLE;
    e.peak=uint8_t(std::clamp(std::lround(peak*255),0L,255L));
    float low=1.f,high=0.f;
    for(int k=0;k<3;k++){
        float f=LuxLevel(first.v[k]);
        low=std::min(low,f);high=std::max(high,f);
    }
    const float noise=std::max(1.e-7f,(r->noiseB+r->noiseA*high)/16.f);
    const float dev=std::sqrt(noise);
    e.samples=3;
    for(int c=0;c<3;c++){
        const int a=first.v[0][c],b=first.v[1][c],d=first.v[2][c];
        e.mean[c]=int16_t((a+b+d)/3);
        e.median[c]=int16_t(a+b+d-std::min({a,b,d})-std::max({a,b,d}));
    }
    if(support){
        LuxCollectSupport(r,*support,e,first,tile,p,local,fine,n,x,y,slope,low,high,dev);
        return;
    }
    // A brightness discontinuity can be a moving subject. Leave it alone.
    if(high-low>3.f*dev+.14f*low || low < -dev){e.flags|=LX_VETO;return;}
    e.flags|=LX_STABLE;
    if(!m->shadows || high>.29f || low<1.3f*dev)return;
    // Skip quiet samples when their temporal spread is negligible. Never
    // select a region based on JPEG coordinates or on a specific hue.
    float spread=0;
    for(int k=0;k<3;k++)for(int c=0;c<3;c++)
        spread=std::max(spread,std::abs(first.v[k][c]-e.median[c])/30000.f);
    if(spread<.75f*dev && m->matched>3)return;

    int16_t data[3][256];
    int count=0;
    for(int k=0;k<m->frames;k++){
        if(!lux_matched(m,k))continue;
        int16_t v[3];
        int slot=k==0?0:(k==r->index[1]?1:(k==r->index[2]?2:-1));
        if(slot>=0)std::memcpy(v,first.v[slot],sizeof(v));
        else if(!LuxAlignedSample(tile,p,k,n,local,fine,x,y,v))continue;
        const float light=LuxLevel(v);
        if(std::abs(light-LuxLevel(first.v[0]))>4.f*dev+.18f*high)continue;
        for(int c=0;c<3;c++)data[c][count]=v[c];
        count++;
    }
    if(count<3 || count*3<m->matched*2){e.flags|=LX_VETO;return;}
    float worst=0;
    for(int c=0;c<3;c++){
        const int mid=LuxMiddle(data[c],count);
        const float stddev=std::sqrt(std::max(1.e-7f,(r->noiseB+r->noiseA*std::max(0.f,mid/30000.f))/(c==1?32.f:16.f)));
        const float s=30000.f*stddev;
        int sum=0,kept=0;float err2=0;
        for(int i=0;i<count;i++){
            int d=data[c][i]-mid;
            if(std::abs(d)>3.f*s)continue;
            sum+=data[c][i];err2+=float(d*d);kept++;
        }
        if(kept<2 || kept*3<count*2){e.flags|=LX_VETO;return;}
        e.median[c]=int16_t(mid);e.mean[c]=int16_t(sum/kept);
        worst=std::max(worst,err2/(s*s*kept));
    }
    e.samples=uint8_t(std::min(count,255));e.flags|=LX_MEDIAN;
    e.scatter=uint8_t(std::min(255.f,90.f*worst));
    if(worst>2.65f)e.flags|=LX_VETO;
}

