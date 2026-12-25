// SPDX-License-Identifier: Apache-2.0
// Included inside lkrl. The existing 8x8 cell, its LK-R warp and its
// per-frame noise estimates are reused. All local scratch dies with the tile.
inline int LuxByte(float v){return std::clamp(int(v*255.f+.5f),0,255);}
inline void LuxCollectSupport(LuxReference *r,LuxSupport &s,LuxEvidence &e,
        const LuxSample &anchors,const float *tile,const float *p,
        const float *local,const float *fine,int n,int x,int y,const float *slope,
        float low,float high,float dev) {
    const auto *meta=lux_info(r);
    const bool stable=high-low<=3.f*dev+.14f*low && low>=-dev;
    e.flags|=stable?LX_STABLE:LX_VETO;
    if((!meta->enabled && !meta->shadows) || high<dev || (e.flags&LX_SHORT))return;
    if(!stable && high-low>.24f*std::max(low,0.f)+6*dev){s.facts|=LX_MOTION;return;}

    const bool color=(meta->shadows || (meta->enabled & LX_WANT_NR)) && high<.45f;
    const int K=meta->frames;
    int16_t v[256][3],sorted[256];
    int observed=0,agree=0;
    float gx=0,gy=0,total=0;
    // The standard deviation of a difference of two 32-sample means is
    // approximately a quarter of the standard deviation of one photosite.
    const float limit=2.9f*dev+.014f*std::max(high,0.f);
    for(int k=0;k<K;k++){
        if(!lux_matched(meta,k))continue;
        float g[2];
        const int idx=k==0?0:(k==r->index[1]?1:(k==r->index[2]?2:-1));
        if(idx>=0){
            std::memcpy(v[observed],anchors.v[idx],sizeof(v[0]));
            g[0]=slope[2*idx];g[1]=slope[2*idx+1];
        }else if(!LuxAlignedSample(tile,p,k,n,local,fine,x,y,v[observed],nullptr,1.f,g))continue;
        const float level=LuxLevel(v[observed]);
        if(level>high+4*dev+.12f*high || level<low-4*dev-.12f*high)continue;
        float norm2=g[0]*g[0]+g[1]*g[1];
        if(norm2>limit*limit){
            float len=std::sqrt(norm2);
            gx+=g[0]/len;gy+=g[1]/len;total+=std::min(len/limit,3.f);agree++;
        }
        ++observed;
    }
    if(observed<3 || 3*observed<2*meta->matched){s.facts|=LX_MOTION;return;}
    s.facts|=LX_OBSERVED;
    if(stable && agree>=3 && agree*3>=observed*2){
        float len=std::sqrt(gx*gx+gy*gy);
        float conf=(len/agree-.78f)*5.f;
        if(conf>0){
            s.nx=int8_t(std::lround(127.f*gx/len));
            s.ny=int8_t(std::lround(127.f*gy/len));
            s.edge=uint8_t(LuxByte(std::min(1.f,conf)*std::min(1.f,(total/agree-1.f)*1.5f)*agree/observed));
        }
    }
    if(!color || low<1.3f*dev)return;

    // Retain correspondence across channels. A bad observation in any
    // channel is left out of the robust mean as a unit.
    for(int c=0;c<3;c++){
        for(int k=0;k<observed;k++)sorted[k]=v[k][c];
        e.median[c]=LuxMiddle(sorted,observed);
    }
    const float level=LuxLevel(e.median);
    const float noise=std::max(1.e-7f,(r->noiseB+r->noiseA*level)/16.f);
    const float sigma2=900000000.f*noise;
    int sum[3]={},kept=0,drift=0,unusual=0;
    float scatter=0,ux=0,uy=0;
    for(int k=0;k<observed;k++){
        const int a=v[k][0]-e.median[0], b=v[k][1]-e.median[1], c=v[k][2]-e.median[2];
        // Model the correlation from the shared green channel. Check both
        // signs of both color axes to treat all hues symmetrically.
        const float u=float(a-b),w=float(c-b);
        const float distance=(.75f*(u*u+w*w)-.5f*u*w)/sigma2;
        const float brightness=std::abs(a+2.f*b+c)/120000.f;
        if(brightness>2.65f*dev+.105f*level)drift++;
        if(distance>15.f){
            const float length=std::sqrt(u*u+w*w);
            if(unusual && ux*u+uy*w>.78f*length)s.facts|=LX_REPEAT;
            ux=u/length;uy=w/length;unusual++;
            continue;
        }
        if(brightness>2.65f*dev+.105f*level)continue;
        scatter+=distance;
        for(int j=0;j<3;j++)sum[j]+=v[k][j];
        ++kept;
    }
    if(unusual==1 && observed>=4 && kept==observed-1)s.facts|=LX_ONCE;
    if(drift>1 || (!stable && !(s.facts&LX_ONCE)) || kept<3 || kept*3<observed*2){
        s.facts|=LX_MOTION;return;
    }
    if(unusual>=2)s.facts|=LX_REPEAT;
    for(int j=0;j<3;j++)e.mean[j]=int16_t(sum[j]/kept);
    e.samples=uint8_t(std::min(kept,255));
    e.flags|=LX_MEDIAN;
    e.scatter=uint8_t(LuxByte(scatter/(4.f*kept)));
    s.consensus=uint8_t(LuxByte(float(kept)/observed));
    if(scatter>kept*6.5f)s.facts|=LX_MOTION;
}
