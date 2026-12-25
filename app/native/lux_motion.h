// SPDX-License-Identifier: GPL-3.0-or-later
// Experimental JPEG-only motion correction. All coordinates in the tracker
// are 2x2 Bayer cells. The output grid stores motion during ONE exposure in RAW pixels.
#pragma once
#include <algorithm>
#include <cmath>
#include <cstdint>
#include <cstring>
#include <vector>

namespace lux_motion {
constexpr int pitch=16, search=6, radius=8;
struct V {
    float x=0, y=0;
    V operator+(V a) const {return {x+a.x,y+a.y};}
    V operator-(V a) const {return {x-a.x,y-a.y};}
    V operator*(float s) const {return {x*s,y*s};}
    float length() const {return std::sqrt(x*x+y*y);}
};
struct Cell {V motion;float weight=0;};
static_assert(sizeof(Cell)==12);
inline float sat(float x){return std::clamp(x,0.f,1.f);}
struct Plane {
    const uint8_t* src;
    size_t bytes;
    int width,height,stride,bits;
    bool valid() const {
        if(!src || width<128||width>16384||height<128||height>16384||
           stride<1||stride>1048576||bits<0||bits>16) return false;
        int n=(width*(bits?bits:16)+7)/8;
        return (!bits||bits>=8) && stride>=n && bytes>=size_t(height-1)*stride+n;
    }
    int get(int x,int y) const {
        auto row=src+size_t(stride)*y;
        if(!bits)return row[2*x]+256*row[2*x+1];
        // Little-endian LK-R staging. Camera2 RAW10/12/14 was unpacked earlier.
        int bit=x*bits;
        auto p=row+(bit>>3);
        unsigned v=p[0];
        if((bit&7)+bits>8)v|=unsigned(p[1])<<8;
        if((bit&7)+bits>16)v|=unsigned(p[2])<<16;
        return (v>>(bit&7))&((1u<<bits)-1);
    }
};
struct Image {
    int w,h;
    std::vector<uint16_t> y;
    Image(Plane p,int ox,int oy,int rw,int rh):w(rw/2),h(rh/2),y(size_t(w)*h) {
        for(int j=0;j<h;++j)for(int i=0;i<w;++i){
            int x=ox+2*i,t=oy+2*j;
            y[j*w+i]=uint16_t((p.get(x,t)+p.get(x+1,t)+p.get(x,t+1)+p.get(x+1,t+1)+2)/4);
        }
    }
};
struct Match { V d;float quality=0; };
// Zero-mean normalized correlation with a uniqueness check and parabolic refinement.
// Samples remain in the sensor's linear space. A dark flat or repeated patch is ambiguous.
inline Match match(const Image& a,const Image& b,int cx,int cy) {
    constexpr int n=2*search+1;
    float scores[n][n];
    double x=0,xx=0;
    const auto* ref=a.y.data()+(cy-8)*a.w+cx-8;
    for(int j=0;j<16;j+=2)for(int i=0;i<16;i+=2){
        double r=ref[j*a.w+i];x+=r;xx+=r*r;
    }
    double v=xx-x*x/64;
    if(v<144)return {};
    int bx=0,by=0;float best=-1;
    for(int dy=0;dy<n;++dy)for(int dx=0;dx<n;++dx){
        auto ar=ref;
        auto br=b.y.data()+(cy-8+dy-search)*b.w+cx-8+dx-search;
        double y=0,yy=0,xy=0;
        for(int j=0;j<16;j+=2,ar+=2*a.w,br+=2*b.w)
            for(int i=0;i<16;i+=2){double t=br[i];y+=t;yy+=t*t;xy+=ar[i]*t;}
        double u=yy-y*y/64;
        float z=u>v*.32&&u<v*3.1?float((xy-x*y/64)/std::sqrt(u*v)):-1.f;
        scores[dy][dx]=z;
        if(z>best){best=z;bx=dx;by=dy;}
    }
    if(best<.77f||bx==0||by==0||bx==n-1||by==n-1)return {};
    float runner=-1;
    for(int j=0;j<n;++j)for(int i=0;i<n;++i)
        if(std::max(std::abs(i-bx),std::abs(j-by))>1)runner=std::max(runner,scores[j][i]);
    float gap=best-runner;
    if(gap<.028f)return {};
    auto sub=[best](float l,float r){
        return std::clamp(.5f*(r-l)/std::max(.0001f,2*best-l-r),-.5f,.5f);
    };
    float dx=bx-search+sub(scores[by][bx-1],scores[by][bx+1]);
    float dy=by-search+sub(scores[by-1][bx],scores[by+1][bx]);
    return {{dx,dy},sat((best-.77f)/.14f)*sat((gap-.028f)/.09f)};
}
inline float median(std::vector<float>& values){
    auto m=values.begin()+values.size()/2;
    std::nth_element(values.begin(),m,values.end());return *m;
}
inline int cells(int size){return size/(2*pitch);}
// After finding the same feature twice, test the direction against the
// temporal mean along the fitted trajectory. This veto is used on the wider
// searches, where an incorrect large match would be more conspicuous.
inline bool coherent(const Image& a,const Image& b,const Image& c,int cx,int cy,V l,V r) {
    auto tap=[](const Image& im,int x,int y,V d) {
        const int i=int(std::floor(d.x)),j=int(std::floor(d.y));
        const float u=d.x-i,v=d.y-j;
        const auto* p=&im.y[(y+j)*im.w+x+i];
        return (1-v)*((1-u)*p[0]+u*p[1])+v*((1-u)*p[im.w]+u*p[im.w+1]);
    };
    double aligned=0,still=0;
    for(int y=cy-7;y<cy+8;y+=2)for(int x=cx-7;x<cx+8;x+=2) {
        const float mid=a.y[y*a.w+x];
        const float m=(tap(b,x,y,l)+tap(c,x,y,r)+mid)/3.f;
        const float z=(b.y[y*b.w+x]+c.y[y*c.w+x]+mid)/3.f;
        aligned+=(m-mid)*(m-mid); still+=(z-mid)*(z-mid);
    }
    return aligned<.91*still;
}
inline int solveScale(const Image& a,const Image& b,const Image& c,int cols,int rows,
                      float t1,float t2,Cell* out,int* reason,int scale){
    std::vector<Cell> field(cols*rows);
    std::vector<float> xs,ys;
    for(int j=1;j<rows-1;j++)for(int i=1;i<cols-1;i++){
        int x=i*pitch+pitch/2,y=j*pitch+pitch/2;
        auto l=match(a,b,x,y);
        if(l.quality<=0)continue;
        auto r=match(a,c,x,y);
        if(r.quality<=0)continue;
        // Actual relative shutter midpoints in units of reference exposure time.
        V velocity=(l.d*t1+r.d*t2)*(1/(t1*t1+t2*t2));
        float residual=std::max((l.d-velocity*t1).length(),(r.d-velocity*t2).length());
        if(residual>.55f)continue;
        float q=std::min(l.quality,r.quality)*sat((.55f-residual)/.35f);
        if(q<.15f)continue;
        field[j*cols+i]={velocity*2,q};
        xs.push_back(velocity.x*2);ys.push_back(velocity.y*2);
    }
    if(xs.size()<size_t(std::max(20,cols*rows/35))){if(reason)*reason=2;return 0;}
    V background{median(xs),median(ys)};
    int consensus=0;
    for(auto m:field)if(m.weight>0 && (m.motion-background).length()<.85f)consensus++;
    if(consensus<.55f*xs.size()){if(reason)*reason=3;return 0;}
    if(background.length()*scale>1.75f){if(reason)*reason=4;return 0;}
    int hits=0;
    for(int j=1;j<rows-1;++j)for(int i=1;i<cols-1;++i){
        int k=j*cols+i;
        auto cur=field[k];float len=cur.motion.length();
        if(cur.weight<.2f||len<1.1f||len>8.f||(cur.motion-background).length()<1.25f)continue;
        float sum=0;V dir{};int neighbors=0;
        for(int y=-1;y<=1;++y)for(int x=-1;x<=1;++x){
            auto m=field[k+y*cols+x];
            if(m.weight>.15f&&(cur.motion-m.motion).length()<.9f+.10f*len){
                dir=dir+m.motion*m.weight;sum+=m.weight;neighbors++;
            }
        }
        if(neighbors>=4&&sum>2.f){
            if(scale>1 && !coherent(a,b,c,i*pitch+8,j*pitch+8,cur.motion*(.5f*t1),cur.motion*(.5f*t2)))continue;
            out[k]={dir*(1/sum),sat(sum/5.f)*sat(cur.weight*1.6f)};
            ++hits;
        }
    }
    if(hits<3||hits>cols*rows/3){
        if(reason)*reason=hits<3?5:6;
        std::fill_n(out,cols*rows,Cell{});return 0;
    }
    if(reason)*reason=0;
    return hits;
}

inline int track(const Plane planes[3],int ox,int oy,int w,int h,float t1,float t2,Cell* out,int* reason=nullptr,int* usedScale=nullptr) {
    if(usedScale)*usedScale=0;
    if(reason) *reason=1;
    if(!out||w<256||h<256||w>16384||h>16384||int64_t(w)*h>18000000||
       ox<0||oy<0||ox>16384||oy>16384||((ox|oy|w|h)&1))return -1;
    for(int i=0;i<3;i++)if(!planes[i].valid()||ox+w>planes[i].width||oy+h>planes[i].height)return -1;
    for(float t:{t1,t2})if(!std::isfinite(t)||std::abs(t)<.75f||std::abs(t)>3.3f)return -1;
    if(std::abs(t1-t2)<.65f)return -1;
    int cols=cells(w),rows=cells(h);
    std::fill_n(out,cols*rows,Cell{});
    Image a(planes[0],ox,oy,w,h),b(planes[1],ox,oy,w,h),c(planes[2],ox,oy,w,h);
    // Keep fine matches exactly as they are. Pool Bayer-cell averages only
    // on failure. Shrink in place, bounding peak scratch memory.
    auto pool=[](Image& im) {
        const int width=im.w/2,height=im.h/2;
        for(int y=0;y<height;y++)for(int x=0;x<width;x++) {
            const auto* p=im.y.data()+2*y*im.w+2*x;
            int n=p[0]+p[1]+p[im.w]+p[im.w+1];
            im.y[y*width+x]=uint16_t((n+2)/4);
        }
        im.w=width;im.h=height;
    };
    int why=1,first=1;
    for(int scale:{1,2,4,8}) {
        if(scale>1) {
            if(w/scale<256 || h/scale<256) break;
            pool(a);pool(b);pool(c);
        }
        const int cw=cols/scale,ch=rows/scale;
        std::vector<Cell> coarse;
        if(scale>1) coarse.resize(cw*ch);
        const int n=solveScale(a,b,c,cw,ch,t1,t2,scale==1?out:coarse.data(),&why,scale);
        if(scale==1)first=why;
        if(why==4 || why==6) {first=why;break;}
        if(!n)continue;
        if(scale==1) {
            if(reason)*reason=0;
            if(usedScale)*usedScale=1;
            return n;
        }
        // Expand only inside a verified moving patch. A static edge within
        // a coarse patch must itself agree with the temporal displacement.
        int accepted=0;
        for(int j=1;j<ch-1;++j)for(int i=1;i<cw-1;++i){
            const auto& cell=coarse[j*cw+i];
            if(!(cell.weight>.22f) || cell.motion.length()*scale>26.f) continue;
            const V velocity=cell.motion*float(scale);
            for(int y=j*scale;y<(j+1)*scale;++y)for(int x=i*scale;x<(i+1)*scale;++x){
                auto cost=[&](int idx,float t){
                    const int dx=int(std::round(velocity.x*t*.5f))*2;
                    const int dy=int(std::round(velocity.y*t*.5f))*2;
                    const int left=ox+x*32,top=oy+y*32;
                    if(left+dx<ox||top+dy<oy||left+dx+32>ox+w||top+dy+32>oy+h)return 0.f;
                    float changed=0,aligned=0;
                    for(int v=top;v<top+32;v+=8)for(int u=left;u<left+32;u+=8) {
                        auto sum=[&](int f,int x0,int y0) {
                            int z=0;
                            for(int r=0;r<4;r++)for(int c=0;c<4;c++)z+=planes[f].get(x0+c,y0+r);
                            return float(z);
                        };
                        float ref=sum(0,u,v);
                        changed+=std::abs(sum(idx,u,v)-ref);
                        aligned+=std::abs(sum(idx,u+dx,v+dy)-ref);
                    }
                    return (changed-aligned)/(changed+1.f);
                };
                const float f=cost(1,t1),g=cost(2,t2);
                if(f<-.08f || g<-.08f || f+g<.13f)continue;
                out[y*cols+x]={velocity,cell.weight*sat(.45f+f+g)};
                ++accepted;
            }
        }
        if(accepted>=3) {
            if(reason)*reason=0;
            if(usedScale)*usedScale=scale;
            return accepted;
        }
        std::fill_n(out,cols*rows,Cell{});
    }
    if(reason)*reason=first;
    return 0;
}

// Verify one earlier short exposure. Keep only a tapered high-frequency
// luminance residual where the predicted motion matches both shape and edge.
// Never retain sensor buffers, overwrite colour or transplant an entire tile.
inline int shortSupport(Plane ref,Plane guide,int ox,int oy,int w,int h,
                        float dt,float ratio,float black,float white,
                        const Cell* grid,uint8_t* mask,int8_t* detail=nullptr) {
    if(!grid||!mask||!ref.valid()||!guide.valid()||ox<0||oy<0||ox>16384||oy>16384||
       w<256||h<256||w>16384||h>16384||int64_t(w)*h>18000000||((ox|oy|w|h)&1)||
       ox+w>std::min(ref.width,guide.width)||oy+h>std::min(ref.height,guide.height)||
       !(dt>=(detail?-20.f:-3.3f)&&dt<=-.48f&&ratio>=.011f&&ratio<=.16f)||
       !(black>=0&&white>=black+128&&white<=65535))return -1;
    const int cols=cells(w),rows=cells(h);
    std::fill_n(mask,cols*rows,uint8_t(0));
    if(detail)std::fill_n(detail,size_t(w/2)*(h/2),int8_t(0));
    const float range=white-black;
    auto read=[&](Plane p,int x,int y) {
        x=ox+2*x;y=oy+2*y;
        return (.25f*(p.get(x,y)+p.get(x+1,y)+p.get(x,y+1)+p.get(x+1,y+1))-black)/range;
    };
    int count=0;
    for(int j=1;j<rows-1;++j)for(int i=1;i<cols-1;++i){
        int k=j*cols+i;
        auto cell=grid[k];
        float length=cell.motion.length();
        if(!(cell.weight>=.35f&&length>=(detail?2.75f:4.f)&&length<=(detail?24.f:8.f)))continue;
        V offset=cell.motion*(.5f*dt),dir=cell.motion*(1.f/length);
        int sx=int(std::floor(offset.x)),sy=int(std::floor(offset.y));
        float dx=offset.x-sx,dy=offset.y-sy;
        if(i*16+sx<0 || j*16+sy<0 || i*16+sx+16>=w/2 || j*16+sy+16>=h/2)continue;
        // Longer offsets require especially strong evidence. Do not extend
        // a trajectory through an occlusion or unverified appearance change.
        float a[16][16],b[16][16];
        double sum=0,ss=0,sab=0,sa=0,sb=0;
        int clipped=0;
        for(int y=0;y<16;++y)for(int x=0;x<16;++x){
            int u=i*16+x,v=j*16+y;
            float f=read(ref,u,v);
            u+=sx;v+=sy;
            float g=((1-dy)*((1-dx)*read(guide,u,v)+dx*read(guide,u+1,v))+
                     dy*((1-dx)*read(guide,u,v+1)+dx*read(guide,u+1,v+1)))/ratio;
            clipped+=f>.88f||g>1.1f;
            a[y][x]=f;b[y][x]=g;
            sa+=f;sb+=g;sum+=f*f;ss+=g*g;sab+=f*g;
        }
        // Reject clipped highlights, lost signal, occlusion and inconsistent scene radiance.
        if(clipped>4||sa*ratio<256*1.5f/range||std::abs(sb-sa)>.16*sa+.75)continue;
        sum-=sa*sa/256;ss-=sb*sb/256;sab-=sa*sb/256;
        if(sum<.025||ss<.025||sab<=0)continue;
        float correlation=float(sab/std::sqrt(sum*ss));
        if(correlation<(dt< -3.3f?.95f:.88f))continue;
        auto gradient=[&](float p[16][16],int x,int y){
            return dir.x*(p[y][x+1]-p[y][x-1])+dir.y*(p[y+1][x]-p[y-1][x]);
        };
        double aa=0,ab=0,bb=0;
        for(int y=1;y<15;++y)for(int x=1;x<15;++x){
            float g=gradient(a,x,y),s=gradient(b,x,y);
            aa+=g*g;ab+=g*s;bb+=s*s;
        }
        // Project onto the reference edge, so uncorrelated guide noise adds no detail.
        if(aa<.02||bb<.02||ab<=aa*1.015)continue;
        float direction=float(ab/std::sqrt(aa*bb));
        float trust=sat((correlation-.88f)/.075f)*sat((direction-.72f)/.16f)*
                    sat(float(ab/aa-1.015)/.10f)*sat((cell.weight-.35f)/.35f);
        if(trust<.05f || (dt< -3.3f && direction<.87f))continue;
        if(detail) {
            for(int y=1;y<15;y++)for(int x=1;x<15;x++){
                auto band=[&](float p[16][16]){
                    const float along=dir.x*dir.x*(p[y][x+1]+p[y][x-1])+
                                      dir.y*dir.y*(p[y+1][x]+p[y-1][x]);
                    return p[y][x]-.5f*along;
                };
                const float f=band(a),s=band(b);
                if(f*s<=0.f || std::abs(s)<=std::abs(f) || a[y][x]<.012f)continue;
                // A short exposure may strengthen an existing extremum, but
                // cannot introduce a new one. Fade to zero at every boundary.
                const float taper=sat(.34f*std::min({x,y,15-x,15-y}));
                const float cap=std::min(.12f,.8f*std::abs(f)/a[y][x]);
                const float v=std::clamp((s-f)/a[y][x],-cap,cap);
                detail[(j*16+y)*(w/2)+i*16+x]=int8_t(std::lround(1000.f*v*taper*trust));
            }
        }
        mask[k]=uint8_t(std::lround(255*trust));
        ++count;
    }
    return count;
}

// Windowed residual of a regularized directional inverse. Only amplify the
// recoverable part of the first lobe of a uniform-exposure motion PSF.
// Taking differences to the centre preserves DC even after windowing.
struct Kernels {
    float a[13][radius+1]{};
    Kernels() {
        constexpr float pi=3.14159265359f;
        for(int len=1;len<=12;++len) for(int i=0;i<128;++i) {
            float w=pi*(i+.5f)/128, phase=w*len*.5f;
            if(phase>=2.85f)continue;
            float h=std::sin(phase)/phase;
            float g=std::clamp(h*1.08f/(h*h+.08f)-1.f,0.f,.85f)*sat((2.85f-phase)/.85f);
            for(int j=1;j<=radius;++j)
                a[len][j]+=g*std::cos(w*j)*(.5f+.5f*std::cos(pi*j/(radius+1)))/128;
        }
    }
};
inline int restore(float* rgb,int w,int h,const Cell* grid,int rw,int rh,const uint8_t* mask=nullptr,const int8_t* detail=nullptr) {
    if(!rgb||!grid||rw<256||rh<256||rw>16384||rh>16384||int64_t(rw)*rh>18000000||
       w<128||h<128||w>2*rw||h>2*rh||int64_t(w)*h>72000000||
       std::abs(float(w)/rw-float(h)/rh)>.02f)return -1;
    const int cols=cells(rw),rows=cells(rh);
    int changed=0;
    constexpr int border=radius+1,depth=2*border+1;
    const float sx=float(w)/rw,sy=float(h)/rh;
    // Keep an unmodified luminance halo to prevent feedback into the next row.
    std::vector<float> lum(size_t(w)*depth);
    const Kernels k;
    // Robust noise floor measured in the rendered buffer. Diagonal second
    // differences reject a constant or a linear ramp. The median resists edges.
    // Bin by signal level so dark fur does not inherit the bright sky estimate.
    std::vector<float> scatter[4];
    auto band=[](float v){return v<.04f?0:v<.12f?1:v<.32f?2:3;};
    auto Y=[](const float* p){return (p[0]+2*p[1]+p[2])*.25f;};
    int step=std::max(3,std::min(w,h)/96);
    for(int y=1;y<h-1;y+=step)for(int x=1;x<w-1;x+=step) {
        auto p=rgb+3*(y*w+x);
        float a=Y(p),b=Y(p+3),c=Y(p+3*w),d=Y(p+3*w+3);
        float v=std::abs(a-b-c+d);
        if(std::isfinite(v))scatter[band(.25f*(a+b+c+d))].push_back(v);
    }
    float sigma[4]={};
    for(int i=0;i<4;i++)if(scatter[i].size()>=30)sigma[i]=.7413f*median(scatter[i]);
    auto read=[&](float x,float y) {
        int i=int(x),j=int(y);
        float ax=x-i,ay=y-j;
        auto p=lum.data()+(j%depth)*w+i,q=lum.data()+((j+1)%depth)*w+i;
        return (p[0]+ax*(p[1]-p[0]))*(1-ay)+(q[0]+ax*(q[1]-q[0]))*ay;
    };
    for(int r=0;r<h;++r) {
        auto src=rgb+size_t(r)*w*3;
        float* line=lum.data()+r%depth*w;
        for(int i=0;i<w;++i,src+=3)line[i]=.25f*(src[0]+src[2])+.5f*src[1];
        int y=r-border;
        if(y<border)continue;
        float gy=(y+.5f)/(32*sy)-.5f;
        int j=int(gy);
        if(gy<0||j>=rows-1)continue;
        float dy=gy-j;
        for(int i=0;i<cols-1;++i){
            auto g=grid+j*cols+i;
            if(g[0].weight+g[1].weight+g[cols].weight+g[cols+1].weight<.23f)continue;
            int x0=std::max(border,int(std::ceil((i+.5f)*32*sx-.5f)));
            int x1=std::min(w-border,int(std::ceil((i+1.5f)*32*sx-.5f)));
            for(int x=x0;x<x1;++x) {
                float dx=(x+.5f)/(32*sx)-.5f-i;
                float q=0,mag=0;
                V d{};
                auto add=[&](const Cell& c,float a) {
                    a*=c.weight;q+=a;d=d+c.motion*a;mag+=a*c.motion.length();
                };
                add(g[0],(1-dx)*(1-dy));add(g[1],dx*(1-dy));
                add(g[cols],(1-dx)*dy);add(g[cols+1],dx*dy);
                if(!(q>.25f&&q<=1.001f&&d.length()>=.96f*mag))continue;
                d={sx*d.x/q,sy*d.y/q};
                float len=d.length();
                if(!(len>=1.55f&&len<=52.f))continue;
                d=d*(1/len);
                int n=std::min(12,int(len+.5f));
                auto p=rgb+3*(y*w+x);
                float mid=lum[y%depth*w+x];
                if(!(mid>.003f && mid<.94f) || std::min({p[0],p[1],p[2]})<0)continue;
                float lo=mid,hi=mid,delta=0;
                for(int t=1;t<=radius;++t) {
                    float l=read(x-t*d.x,y-t*d.y),u=read(x+t*d.x,y+t*d.y);
                    if(t<=n/2+1){lo=std::min({lo,l,u});hi=std::max({hi,l,u});}
                    delta+=k.a[n][t]*(l+u-2*mid);
                }
                if(!std::isfinite(delta)||hi>=.98f||lo<0)continue;
                float noise=std::max(.00025f,sigma[band(mid)]);
                // For short smears, inversion can cost more in amplified
                // noise than it gains in edge contrast. Use the actual
                // rendered noise floor, independent of lens and sensor ISO.
                float resolvable=sat((len-1.6f)/1.6f)+sat((.004f-noise)/.002f);
                if(len<2.8f && noise>.0033f)continue;
                float reliable=std::min(1.f,resolvable)*sat((hi-lo-3.f*noise-.002f)/(.007f+.075f*mid+2.f*noise));
                if(reliable<=0)continue;
                // The same edge should carry a similar signed residual on
                // neighbouring scanlines perpendicular to motion. Require
                // corroboration as the residual approaches the noise floor.
                float across=0;
                for(int sign:{-1,1}) {
                    float u=x+sign*d.y,v=y-sign*d.x;
                    float ym=read(u,v);
                    float off=std::min(2.5f,len*.58f);
                    across+=2*ym-read(u-d.x*off,v-d.y*off)-read(u+d.x*off,v+d.y*off);
                }
                float aligned=sat((delta>0?across:-across)/(4.f*noise));
                float need=sat(3.f*noise/(std::abs(delta)+.0001f));
                float gain=.98f*std::min(1.f,12.f/len)*sat((q-.25f)/.5f)*reliable*(1-need*(1-aligned));
                if(mask) {
                    const uint8_t* m=mask+j*cols+i;
                    float evidence=(1-dy)*((1-dx)*m[0]+dx*m[1])+dy*((1-dx)*m[cols]+dx*m[cols+1]);
                    // Keep the original bounds, noise veto and chromaticity.
                    gain*=1.f+.35f*(evidence/255.f)*aligned;
                    if(detail && aligned>0.f && evidence>0.f){
                        const float px=(x+.5f)/(2*sx)-.5f,py=(y+.5f)/(2*sy)-.5f;
                        const int l=int(px),t=int(py),pitch=rw/2;
                        if(l>=0 && t>=0 && l+1<pitch && t+1<rh/2){
                            const float u=px-l,v=py-t;
                            const auto* z=detail+t*pitch+l;
                            const float guide=.001f*mid*((1-v)*((1-u)*z[0]+u*z[1])+v*((1-u)*z[pitch]+u*z[pitch+1]));
                            if(guide*delta>0.f)
                                delta+=aligned*std::clamp(guide,-.6f*std::abs(delta),.6f*std::abs(delta));
                        }
                    }
                }
                float amount=std::clamp(gain*delta,std::max(-.22f*mid,lo-mid),std::min(.22f*mid,hi-mid));
                if(!(std::abs(amount)>1e-6f))continue;
                float scale=1+amount/mid;
                if(scale*std::max({p[0],p[1],p[2]})>.995f)continue;
                p[0]*=scale;p[1]*=scale;p[2]*=scale;++changed;
            }
        }
    }
    return changed;
}
} // namespace lux_motion
