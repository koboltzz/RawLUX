// SPDX-License-Identifier: Apache-2.0
#pragma once
#include <algorithm>
#include <array>
#include <cmath>
#include <cstdint>
#include <vector>
namespace lkrl {

// A subject can move even if the global transform is the identity. Record
// aligned, unbracketed luma BEFORE tile LK independently fits the two sides.
// Only intervene where the two actual solutions also disagree in the overlap.
class LuxScene {
    static constexpr int step=16;
    int w,h,nx,ny;
    std::vector<std::vector<float>> levels;
    std::vector<float> moving, error;
    std::vector<int> hits, seen;
    struct Bias {
        float rg=0,bg=0,energy=0,level=0,centre=0,span=0;
        int n=0;
    };
    // Index horizontal and vertical overlap runs separately. Average on
    // the same sensor samples so genuine colour boundaries cancel out.
    std::vector<Bias> bias[2];
    float a=0,b=0;
    float noise(float v) const { return std::sqrt(std::max(0.f,a*v+b)); }
    static float sat(float x) {return std::clamp(x,0.f,1.f);}
    int id(int x,int y) const { return std::clamp(y,0,ny-1)*nx+std::clamp(x,0,nx-1); }
    template<class F> void around(int x,int y,int r,F f) const {
        for(int j=std::max(0,y-r);j<=std::min(ny-1,y+r);j++)
            for(int i=std::max(0,x-r);i<=std::min(nx-1,x+r);i++)
                f(j*nx+i,i-x,j-y);
    }
public:
    int cells=0,seams=0,pixels=0,biasRuns=0;
private:
    // The usual case is a small, systematic colour offset, below a
    // single-pixel noise threshold. A block replacement would be too noisy
    // here. Remove only the difference between the two tile solutions, with
    // opposite signs across the overlap. Preserve the local mean and luma.
    void balance(float* out,int ow,int oh,int scale,int offx,int offy){
        for(int axis=0;axis<2;axis++){
            auto& field=bias[axis];
            for(int y=0;y<ny;y++)for(int x=0;x<nx;x++){
                const auto& d=field[y*nx+x];
                if(d.n<5)continue;
                const float amplitude=std::sqrt(d.rg*d.rg+d.bg*d.bg)/d.n;
                const float cut=.0007f+.085f*noise(d.level/d.n);
                const float coherence=amplitude*amplitude*d.n/std::max(1.e-12f,d.energy);
                const float strength=sat((coherence-.42f)*3.f)*sat((amplitude-cut)/cut);
                if(strength<.05f) continue;
                // Corroboration along the seam prevents an isolated colour
                // detail or an isolated noisy block from causing a correction.
                bool supported=false;
                for(int sign:{-1,1}) {
                    int u=x+(axis?sign:0),v=y+(axis?0:sign);
                    if(u<0 || v<0 || u>=nx || v>=ny)continue;
                    const auto& z=field[v*nx+u];
                    if(z.n>=5 && z.centre==d.centre && d.rg*z.rg+d.bg*z.bg>.52f*cut*amplitude*d.n*z.n)
                        supported=true;
                }
                if(!supported)continue;
                ++biasRuns;
                const float gain=strength*std::min(1.f,.022f/amplitude)/d.n;
                const float red=d.rg*gain,blue=d.bg*gain,avg=.25f*(red+blue);
                const float along=(axis?x:y)*step+8.f;
                const float reach=.5f*d.span+32.f;
                const int ax=axis?offy:offx,ay=axis?offx:offy;
                const int aw=axis?oh:ow,ah=axis?ow:oh;
                for(int j=std::max(0,int((along-step)*scale)+ay);j<std::min(ah,int((along+step)*scale)+ay);j++){
                    float weight=sat(1.f-std::abs((j-ay+.5f)/scale-along)/step);
                    for(int i=std::max(0,int((d.centre-reach)*scale)+ax);i<std::min(aw,int((d.centre+reach)*scale)+ax);i++){
                        float pos=(i-ax+.5f)/scale-d.centre;
                        float* p=out+3*(axis?(size_t(i)*ow+j):(size_t(j)*ow+i));
                        const float peak=std::max({p[0],p[1],p[2]});
                        if(peak>.86f || std::min({p[0],p[1],p[2]})<=0)continue;
                        float k=weight*std::clamp(pos/d.span,-.5f,.5f)*sat((reach-std::abs(pos))/32.f)
                                  *sat((.86f-peak)*8.f)*sat(peak/(amplitude*2));
                        const float dr=k*(avg-red),dg=k*avg,db=k*(avg-blue);
                        if(p[0]+dr<0 || p[1]+dg<0 || p[2]+db<0)continue;
                        p[0]+=dr; p[1]+=dg; p[2]+=db;
                    }
                }
            }
        }
    }
public:
    LuxScene(int width,int height,int k,bool enabled):w(width),h(height),nx((w+15)/16),ny((h+15)/16) {
        if(!enabled || k<3 || nx<5 || ny<5 || int64_t(nx)*ny>512000) return;
        levels.resize(k);
        const int chosen=std::min(k,13);
        for(int j=0;j<chosen;j++) levels[j*(k-1)/(chosen-1)].assign(nx*ny,-1.f);
    }
    void observe(int k,const float* grey,int bw,int bh,int bin,int dx,int dy,const std::array<double,6>& p) {
        if(k<0 || k>=int(levels.size()) || levels[k].empty() || (bin!=4 && bin!=2)) return;
        const double det=p[0]*p[4]-p[1]*p[3];
        if(!(det>.8 && det<1.2)) return;
        // The small patch tracks its centre with subpixel accuracy.
        const int r=step/(2*bin);
        for(int y=0;y<ny;y++) for(int x=0;x<nx;x++) {
            const double u=x*step+8-p[2],v=y*step+8-p[5];
            const double fx=((u*p[4]-v*p[1])/det+dx)/bin-r;
            const double fy=((v*p[0]-u*p[3])/det+dy)/bin-r;
            if(!(fx>=0 && fy>=0 && fx+2*r<bw && fy+2*r<bh)) continue;
            const int ix=int(fx), iy=int(fy);
            const float tx=fx-ix,ty=fy-iy;
            float acc=0;
            for(int j=0;j<2*r;j++) {
                const float* t=grey+(j+iy)*bw+ix;
                for(int i=0;i<2*r;i++,t++)
                    acc+=(t[0]*(1-tx)+t[1]*tx)*(1-ty)+(t[bw]*(1-tx)+t[bw+1]*tx)*ty;
            }
            const float z=acc/(4*r*r);
            if(z>=-.02f && z<.78f) levels[k][y*nx+x]=std::max(0.f,z);
        }
    }
    void finish(float shot,float read,float sigma) {
        if(levels.empty()) return;
        a=std::max(0.f,shot); b=std::max(0.f,read);
        if(a==0 && b==0) b=sigma*sigma;
        std::vector<float> voted(nx*ny);
        for(int y=0;y<ny;y++) for(int x=0;x<nx;x++) {
            const int i=y*nx+x;
            const float ref=levels[0][i];
            if(ref<0) continue;
            float grad=0;
            around(x,y,1,[&](int j,int,int){
                if(levels[0][j]>=0) grad=std::max(grad,std::abs(ref-levels[0][j]));
            });
            int yes=0,valid=0;
            for(size_t k=1;k<levels.size();k++) {
                if(levels[k].empty()) continue;
                float z=levels[k][i];
                if(z<0) continue;
                ++valid;
                // Two independent 16x16 averages, a registration tolerance
                // proportional to the local slope and a quantisation floor.
                if(std::abs(z-ref)>.0014f+.32f*noise(std::max(z,ref))+.16f*grad+.025f*ref) ++yes;
            }
            if(yes>=2 && yes*4>=valid) voted[i]=sat(2.f*yes/valid);
        }
        levels.clear();
        moving.assign(nx*ny,0);
        for(int y=0;y<ny;y++) for(int x=0;x<nx;x++) {
            const int i=y*nx+x;
            if(!voted[i]) continue;
            int votes=0;
            around(x,y,1,[&](int j,int,int){votes+=voted[j]>0;});
            if(votes<3) continue;
            cells++;
            around(x,y,1,[&](int j,int,int){moving[j]=std::max(moving[j],voted[i]);});
        }
        // A bad global transform or exposure jump is not subject motion.
        if(cells>nx*ny*.45f || !cells) {moving.clear();return;}
        for(auto& d:bias)d.resize(nx*ny);
        error.assign(nx*ny,0); hits.assign(nx*ny,0); seen.assign(nx*ny,0);
    }
    bool active() const {return !moving.empty();}
    // Called in ordered blend, never from concurrent solve workers. Only
    // regular two-way overlaps are used, not corners or an irregular last tile.
    void compare(int x,int y,const float* prev,float old,float r,float g,float bl,int axis=0,float centre=0,float span=0) {
        if(!active() || x<0 || y<0 || x>=w || y>=h || old<.13f || old>.87f) return;
        const int j=(y/step)*nx+x/step;
        if(!moving[j]) return;
        const float u=prev[0]/old,v=prev[1]/old,t=prev[2]/old;
        if(!(std::max({u,v,t,r,g,bl})<.86f)) return;
        const float dr=r-u,dg=g-v,db=bl-t;
        const float lum=std::abs((dr+dg*2+db)*.25f);
        const float chroma=std::max(std::abs(dr-dg),std::abs(db-dg));
        const float z=std::max(0.f,(g+v)*.5f);
        const float score=std::max(lum,.72f*chroma)/(.002f+.40f*noise(z)+.055f*z);
        if(span>0 && (axis==0 || axis==1) && centre>=0 && centre<(axis?h:w)) {
            const int pos=int(centre)/step;
            auto& d=bias[axis][axis?id(x/step,pos):id(pos,y/step)];
            d.rg+=dr-dg; d.bg+=db-dg; d.level+=z;
            d.energy+=(dr-dg)*(dr-dg)+(db-dg)*(db-dg);
            d.centre=centre; d.span=span; d.n++;
        }
        ++seen[j];
        if(score>1.f) {++hits[j]; error[j]+=std::min(3.f,score);}
    }

    template<class Loader>
    void guard(float* out,int ow,int oh,int scale,int offx,int offy,Loader load) {
        if(!active() || scale<1) return;
        balance(out,ow,oh,scale,offx,offy);
        std::vector<float> mask(nx*ny);
        for(int y=0;y<ny;y++) for(int x=0;x<nx;x++) {
            int i=y*nx+x;
            if(hits[i]<3 || hits[i]*4<seen[i]) continue;
            ++seams;
            const float conf=sat(error[i]/seen[i])*moving[i];
            around(x,y,3,[&](int j,int dx,int dy){
                const float falloff=sat(1.45f-.145f*(dx*dx+dy*dy));
                mask[j]=std::max(mask[j],conf*falloff*(moving[j]>0?1.f:.46f));
            });
        }
        if(!seams) return;
        // A small Bayer patch per affected cell, with shared halo and continuous
        // mask. Same colour phase on both sides, no full-frame RGB allocation.
        const int rad=noise(.04f)>.009f ? 2 : 1;
        constexpr int side=32;
        float patch[side*side];
        for(int y=0;y<ny;y++) for(int x=0;x<nx;x++) {
            float maxMask=0;
            around(x,y,1,[&](int j,int,int){maxMask=std::max(maxMask,mask[j]);});
            if(!maxMask) continue;
            const int left=std::clamp(x*step-8,0,(w-side)&~1);
            const int top=std::clamp(y*step-8,0,(h-side)&~1);
            load(left,top,side,side,patch);
            float rgb[16][16][3];
            for(int j=0;j<16;j++) for(int k=0;k<16;k++) {
                float sum[3]={}; float wt=0;
                for(int v=std::max(0,j-rad);v<=std::min(15,j+rad);v++)
                for(int u=std::max(0,k-rad);u<=std::min(15,k+rad);u++) {
                    const float* p=patch+2*side*v+2*u;
                    float m=float((1+rad-std::abs(u-k))*(1+rad-std::abs(v-j)));
                    sum[0]+=m*p[0];sum[1]+=m*.5f*(p[1]+p[side]);sum[2]+=m*p[side+1];wt+=m;
                }
                for(int c=0;c<3;c++) rgb[j][k][c]=std::max(0.f,sum[c]/wt);
            }
            for(int Y=std::max(0,offy+y*step*scale);Y<std::min(oh,offy+std::min(h,(y+1)*step)*scale);Y++)
            for(int X=std::max(0,offx+x*step*scale);X<std::min(ow,offx+std::min(w,(x+1)*step)*scale);X++) {
                const float rx=(X-offx+.5f)/scale,ry=(Y-offy+.5f)/scale;
                const float fx=rx/step-.5f,fy=ry/step-.5f;
                const int ix=int(std::floor(fx)),iy=int(std::floor(fy));
                const float tx=fx-ix,ty=fy-iy;
                float m=(1-ty)*((1-tx)*mask[id(ix,iy)]+tx*mask[id(ix+1,iy)])
                        +ty*((1-tx)*mask[id(ix,iy+1)]+tx*mask[id(ix+1,iy+1)]);
                if(m<.01f) continue;
                float* dst=out+3*(size_t(Y)*ow+X);
                const float px=std::clamp((rx-left)*.5f-.5f,0.f,14.999f);
                const float py=std::clamp((ry-top)*.5f-.5f,0.f,14.999f);
                const int k=int(px),j=int(py);const float u=px-k,v=py-j;
                float anchor[3];
                float peak=0;
                for(int c=0;c<3;c++) {
                    anchor[c]=(1-v)*((1-u)*rgb[j][k][c]+u*rgb[j][k+1][c])
                              +v*((1-u)*rgb[j+1][k][c]+u*rgb[j+1][k+1][c]);
                    peak=std::max({peak,anchor[c],dst[c]});
                }
                m*=sat((.86f-peak)*8.f);
                if(m<=0 || std::max({std::abs(anchor[0]-dst[0]),std::abs(anchor[1]-dst[1]),
                                      std::abs(anchor[2]-dst[2])})<1.e-6f) continue;
                // Stronger fallback for colour than luma to preserve detail.
                const float dy=((anchor[0]-dst[0])+2*(anchor[1]-dst[1])+(anchor[2]-dst[2]))*.25f;
                for(int c=0;c<3;c++) dst[c]=std::max(0.f,dst[c]+m*(anchor[c]-dst[c]-.20f*dy));
                ++pixels;
            }
        }
    }
};
}
