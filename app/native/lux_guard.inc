// SPDX-License-Identifier: GPL-3.0-or-later
// Correct only the linear JPEG input. At this point any requested DNG has
// already been written, and the HDR gain map has not yet been generated.
static inline int lx_bound(int edge,int size,int raw,int d){
    return clampi((int)(((int64_t)(edge*8+d)*size+raw/2)/raw),0,size);
}
static inline float lx_peak3(const float *p){return fmaxf(p[0],fmaxf(p[1],p[2]));}
static inline float lx_green_y(const float *p){return .25f*(p[0]+2.f*p[1]+p[2]);}
static inline float lx_level16(const int16_t *p){return (p[0]+2*p[1]+p[2])*(1.f/120000.f);}

static inline float lx_spread_value(const LuxEvidence *e){
    return (e->flags&LX_NOISE)?fminf(1.f,e->scatter/108.f):0.f;
}
// Interpolate across cells to avoid seams at zoom, tile and band boundaries.
static inline float lx_uncertainty(const LuxReference *r,int x,int y){
    float fx=((x+.5f)*r->rawW/r->outW-r->dx)*.125f-.5f;
    float fy=((y+.5f)*r->rawH/r->outH-r->dy)*.125f-.5f;
    if(fx<0 || fy<0 || fx>=r->cols-1 || fy>=r->rows-1)return 0;
    int a=(int)fx,b=(int)fy;
    fx-=a;fy-=b;
    const LuxEvidence *p=lux_cells(r)+b*r->cols+a;
    return (1.f-fy)*((1.f-fx)*lx_spread_value(p)+fx*lx_spread_value(p+1))+
         fy*((1.f-fx)*lx_spread_value(p+r->cols)+fx*lx_spread_value(p+r->cols+1));
}

static int lx_safe_dark(const LuxEvidence *p){
    return (p->flags&(LX_STABLE|LX_VETO|LX_SHORT))==LX_STABLE && p->peak<110 &&
        lx_level16(p->mean)>.001f && lx_level16(p->mean)<.16f;
}

static int lx_roam(LuxReference *r,LuxEvidence *cells,int first,int *x0,int *y0,int *x1,int *y1) {
    // Limit both work and memory per island. Mark an over-large component
    // unusable by also rejecting boxes with evidence on their outer border.
    int stack[128],n=1;
    stack[0]=first;cells[first].flags|=LX_VISITED;
    for(int k=0;k<n;k++){
        int x=stack[k]%r->cols,y=stack[k]/r->cols;
        if(x<*x0)*x0=x;
        if(x>*x1)*x1=x;
        if(y<*y0)*y0=y;
        if(y>*y1)*y1=y;
        if(x<1||y<1||x>=r->cols-1||y>=r->rows-1)return 0;
        for(int j=-1;j<=1;j++)for(int i=-1;i<=1;i++){
            int q=stack[k]+j*r->cols+i;
            if((cells[q].flags&(LX_SPIKE|LX_VISITED))!=LX_SPIKE)continue;
            if(n>=128)return 0;
            cells[q].flags|=LX_VISITED;stack[n++]=q;
        }
    }
    return n;
}

static float lx_anchor(const LuxEvidence *q,int c){
    // Retain genuine local contrast in the selected main frame.
    return fmaxf(0,(q->median[c]+q->mean[c])*(1.f/60000.f));
}

static int lx_repair(float *rgb,int w,int h,LuxReference *r,LuxEvidence *cells,int first) {
    int x0=first%r->cols,x1=x0,y0=first/r->cols,y1=y0;
    int n=lx_roam(r,cells,first,&x0,&y0,&x1,&y1);
    if(n<2 || x1-x0>11 || y1-y0>11 || x0<2 || y0<2 ||
        x1>=r->cols-2 || y1>=r->rows-2 || n*4<(x1-x0+1)*(y1-y0+1))return 0;
    // Calibrate gently for lens shading on the actual surrounding surface.
    float expected[3]={0},seen[3]={0},gain[3];
    int anchors=0;
    for(int j=y0-1;j<=y1+1;j++)for(int i=x0-1;i<=x1+1;i++){
        const LuxEvidence *q=&cells[j*r->cols+i];
        if(!lx_safe_dark(q))return 0;
        if(i>=x0 && i<=x1 && j>=y0 && j<=y1)continue;
        if(q->flags&LX_SPIKE)return 0;
        int x=lx_bound(i,w,r->rawW,r->dx+4),y=lx_bound(j,h,r->rawH,r->dy+4);
        const float *z=rgb+3*((size_t)y*w+x);
        if(!isfinite(z[0]+z[1]+z[2]) || lx_peak3(z)>.56f || lx_green_y(z)<.0002f)return 0;
        for(int c=0;c<3;c++){expected[c]+=lx_anchor(q,c);seen[c]+=z[c];}
        anchors++;
    }
    for(int c=0;c<3;c++){
        if(expected[c]<.0003f*anchors)return 0;
        gain[c]=seen[c]/expected[c];
        if(!(gain[c]>.37f && gain[c]<4.25f))return 0;
    }
    int left=lx_bound(x0,w,r->rawW,r->dx-3),right=lx_bound(x1+1,w,r->rawW,r->dx+3);
    int top=lx_bound(y0,h,r->rawH,r->dy-3),bottom=lx_bound(y1+1,h,r->rawH,r->dy+3);
    int count=0;
    // Some merge failures contain both clipped and zero samples. Validate
    // dark holes while their bright neighbours are still untouched. This
    // also covers a partial cell on the rim without extending the mask over
    // genuine dark texture outside the defective region.
    for(int phase=0;phase<2;phase++)
    for(int y=top;y<bottom;y++)for(int x=left;x<right;x++){
        float *p=rgb+3*((size_t)y*w+x);
        float v=lx_peak3(p);
        if(phase==0){
            if(!(v<.0005f) || x<1 || y<1 || x>=w-1 || y>=h-1)continue;
            int hot=0;
            for(int j=-1;j<=1;j++)for(int i=-1;i<=1;i++)
                hot+=lx_peak3(p+3*(j*w+i))>.95f;
            if(hot<3)continue;
        }else if(!(v>.045f))continue;
        float ax=((x+.5f)*r->rawW/w-r->dx)*.125f-.5f;
        float ay=((y+.5f)*r->rawH/h-r->dy)*.125f-.5f;
        int i=(int)ax,j=(int)ay;
        if(i<0 || j<0 || i>=r->cols-1 || j>=r->rows-1)continue;
        ax-=i;ay-=j;
        const LuxEvidence *q=&cells[j*r->cols+i];
        float target[3];
        for(int c=0;c<3;c++)
            target[c]=gain[c]*((1-ay)*((1-ax)*lx_anchor(q,c)+ax*lx_anchor(q+1,c))+
                   ay*((1-ax)*lx_anchor(q+r->cols,c)+ax*lx_anchor(q+r->cols+1,c)));
        // A normal texture or an edge in the rectangle is not itself a defect.
        float maxv=lx_peak3(target);
        if(phase==0){
            if(!(v<.04f*maxv))continue;
        }else{
            if(!(v>3.8f*maxv))continue;
            int cx=clampi((int)(i+ax+.5f),0,r->cols-1),cy=clampi((int)(j+ay+.5f),0,r->rows-1);
            if(!(cells[cy*r->cols+cx].flags&LX_SPIKE) && v<.24f)continue;
        }
        memcpy(p,target,sizeof(target));count++;
    }
    return count;
}

// Only isolated chroma impulses surrounded by bright light on both sides.
// Short exposures must independently show a stable local hue. Never copy
// the brightness of a negative-EV sample into the output.
static int lx_light_detail(float *rgb,int w,int h,const LuxReference *r,const LuxEvidence *q,int i,int j){
    int dirs[4]={1,r->cols,r->cols+1,r->cols-1},supported=0;
    for(int a=0;a<4;a++){
        const LuxEvidence *l=q-dirs[a],*s=q+dirs[a];
        if(!(l->flags&LX_SHORT) || !(s->flags&LX_SHORT))continue;
        int dl=abs(l->shortU-q->shortU)+abs(l->shortV-q->shortV);
        int dr=abs(s->shortU-q->shortU)+abs(s->shortV-q->shortV);
        if(dl<900 && dr<900)supported++;
    }
    if(supported<2)return 0;
    int x0=lx_bound(i,w,r->rawW,r->dx),y0=lx_bound(j,h,r->rawH,r->dy);
    int x1=lx_bound(i+1,w,r->rawW,r->dx),y1=lx_bound(j+1,h,r->rawH,r->dy);
    if(x0<2 || y0<2 || x1>=w-2 || y1>=h-2)return 0;
    int changed=0;
    const int d[4]={6,w*6,(w+1)*6,(w-1)*6};
    for(int y=y0;y<y1;y++)for(int x=x0;x<x1;x++){
        float *p=rgb+3*((size_t)y*w+x);
        float lum=lx_green_y(p);
        if(!(lum>.48f && lum<128.f))continue;
        float u=(p[0]-p[1])/lum,v=(p[2]-p[1])/lum;
        float su=0,sv=0;int yes=0;
        for(int a=0;a<4;a++){
            const float *l=p-d[a],*s=p+d[a];
            float ll=lx_green_y(l),ls=lx_green_y(s);
            if(!(fabsf(ll-lum)<.14f*lum && fabsf(ls-lum)<.14f*lum))continue;
            float lu=(l[0]-l[1])/ll,lv=(l[2]-l[1])/ll;
            float ru=(s[0]-s[1])/ls,rv=(s[2]-s[1])/ls;
            if(!(fabsf(lu-ru)+fabsf(lv-rv)<.045f))continue;
            su+=.5f*(lu+ru);sv+=.5f*(lv+rv);yes++;
        }
        if(yes<3)continue;
        su/=yes;sv/=yes;
        float err=fabsf(su-u)+fabsf(sv-v);
        if(!(err>.13f && err<.65f))continue;
        // A short exposure showing the same color as the center vetoes it.
        float au=q->shortU*.0001f,av=q->shortV*.0001f;
        if(fabsf(u-au)+fabsf(v-av)<=fabsf(su-au)+fabsf(sv-av)+.035f)continue;
        float du=.72f*(su-u)*lum,dv=.72f*(sv-v)*lum,g=-.25f*(du+dv);
        if(p[0]+du+g<0 || p[1]+g<0 || p[2]+dv+g<0)continue;
        p[0]+=du+g;p[1]+=g;p[2]+=dv+g;changed++;
    }
    return changed;
}


int lux_protect(float *rgb,int w,int h,void *guide,size_t len,int *sums){
    if(!rgb || (uintptr_t)rgb%4 || w<64 || h<64 || w>32768 || h>32768 ||
       (size_t)w*h>160000000u || !lx_vote_open(guide,len,w,h))return 0;
    LuxReference *r=(LuxReference*)guide;
    if(r->reserved!=LX_REF_EXT || w<r->rawW/2 || h<r->rawH/2 ||
        w>4*r->rawW || h>4*r->rawH)return 0;
    LuxBurstInfo *m=lux_meta(r);
    if(m->matched<3 || m->matched>m->frames || m->frames>256)return 0;
    LuxEvidence *cells=(LuxEvidence*)(m+1);
    // The guide and all pixel operations are independent of the optional receipt.
    if(lux_is19(r))lx_finalize19(r,sums!=NULL);
    if(sums){memset(sums,0,7*sizeof(*sums));sums[0]=m->matched;}
    for(int y=1;y<r->rows-1;y++)for(int x=1;x<r->cols-1;x++){
        LuxEvidence *q=cells+y*r->cols+x;
        if(lux_is19(r)){
            const LuxSupport *s=lux_support(r)+y*r->cols+x;
            if(lx_bad19(s))q->flags|=LX_VETO;
            if(sums && s->flat>0)sums[5]++;
            if(sums && (q->flags&LX_MEDIAN) && m->shadows)sums[1]++;
        }
        if(sums && (q->flags&LX_VETO))sums[6]++;
        if(q->flags&LX_SHORT){
            const int fixed=lx_light_detail(rgb,w,h,r,q,x,y);
            if(sums){sums[2]++;sums[4]+=fixed;}
            continue;
        }
        if(!lux_is19(r) && (q->flags&LX_MEDIAN) && m->shadows){
            if(sums)sums[1]++;
            float mid=lx_level16(q->mean);
            float threshold=.075f*mid+1.5f*sqrtf(fmaxf(0,(mid*r->noiseA+r->noiseB)/16.f));
            int flat=0;
            const int d[4]={1,-1,r->cols,-r->cols};
            for(int i=0;i<4;i++){
                LuxEvidence *p=q+d[i];
                flat+=((p->flags&LX_STABLE) && !(p->flags&LX_VETO) &&
                       fabsf(lx_level16(p->mean)-mid)<threshold);
            }
            if(flat==4 && !(q->flags&LX_VETO) && q->scatter>=24 &&
               lx_vote(r,lx_bound(x,w,r->rawW,r->dx+4),lx_bound(y,h,r->rawH,r->dy+4))<0) {
                q->flags|=LX_NOISE;
                if(sums)sums[5]++;
            }
        }
        if(!lx_safe_dark(q))continue;
        // Look for a very bright reconstruction unsupported by any anchor.
        // Ignore small highlights, uncertain registrations or clipped cells.
        int x0=lx_bound(x,w,r->rawW,r->dx),y0=lx_bound(y,h,r->rawH,r->dy);
        int x1=lx_bound(x+1,w,r->rawW,r->dx),y1=lx_bound(y+1,h,r->rawH,r->dy);
        int hits=0;
        float cutoff=fmaxf(.95f,14.f*lx_level16(q->median));
        for(int j=y0+1;j<y1 && hits<2;j+=4)for(int i=x0+1;i<x1;i+=4){
            const float *p=rgb+3*((size_t)j*w+i);
            if(lx_peak3(p)>cutoff && lx_green_y(p)>.35f)hits++;
        }
        if(hits>=2)q->flags|=LX_SPIKE;
    }
    for(int i=0;i<r->rows*r->cols;i++)
        if((cells[i].flags&(LX_SPIKE|LX_VISITED))==LX_SPIKE){
            int fixed=lx_repair(rgb,w,h,r,cells,i);
            if(sums)sums[3]+=fixed;
        }
    return 1;
}
