// SPDX-License-Identifier: GPL-3.0-or-later
// Finalize the compact RAW guide before JPEG workers start. All estimates use
// differences within one color space. Never compare a JPEG code to a RAW code.
static inline float lx_sat19(float a){return fminf(1.f,fmaxf(0.f,a));}
static inline float lx_raw_y19(const int16_t *p){return (p[0]+2*p[1]+p[2])*(1.f/120000.f);}
static inline float lx_dev19(const LuxReference *r,float y){
    return sqrtf(fmaxf(1.e-7f,(r->noiseA*y+r->noiseB)/16.f));
}
static inline int lx_bad19(const LuxSupport *q){return q->facts&(LX_MOTION|LX_REPEAT);}

// Complete the within-cell test with a coarse cross-cell test. A step
// exactly on the grid boundary need not have an internal slope at all.
static void lx_cross19(const LuxReference *r,int id,LuxSupport *s) {
    if(s->edge>240 || !(s->facts&LX_OBSERVED) || lx_bad19(s))return;
    const LuxSample *p=(const LuxSample*)(r+1)+id;
    const LuxSample *a=p-1,*b=p+1,*c=p-r->cols,*d=p+r->cols;
    if(a->v[0][0]==INT16_MIN || b->v[0][0]==INT16_MIN ||
       c->v[0][0]==INT16_MIN || d->v[0][0]==INT16_MIN)return;
    const float energy=lx_raw_y19(p->v[0]);
    float cut=3.f*lx_dev19(r,energy)+.035f*fmaxf(0,energy);
    float gx=0,gy=0,contrast=0;
    for(int k=0;k<3;k++){
        float x=lx_raw_y19(b->v[k])-lx_raw_y19(a->v[k]);
        float y=lx_raw_y19(d->v[k])-lx_raw_y19(c->v[k]);
        float v=x*x+y*y;
        if(v<=cut*cut)return;
        float len=sqrtf(v);
        gx+=x/len;gy+=y/len;contrast+=fminf(2.f,len/cut);
    }
    float mag=sqrtf(gx*gx+gy*gy);
    float confidence=lx_sat19((mag-2.7f)*4.f)*lx_sat19((contrast-3.f)*.45f);
    if(confidence*224.f>s->edge) {
        s->nx=(int8_t)nearest(127.f*gx/mag);
        s->ny=(int8_t)nearest(127.f*gy/mag);
        s->edge=(uint8_t)nearest(224.f*confidence);
    }
}

static void lx_classify19(const LuxReference *r,int id,LuxSupport *all){
    const LuxEvidence *e=lux_cells(r)+id;
    LuxSupport *s=all+id;
    if(lx_bad19(s)){s->protect=255;return;}
    if(!(e->flags&LX_MEDIAN) || e->samples<3 || e->flags&LX_SHORT)return;
    const float y=lx_raw_y19(e->mean),dev=lx_dev19(r,y);
    if(y<dev || y>.45f)return;
    const int dy=r->cols;
    const int dir[8]={1,-1,dy,-dy,1+dy,1-dy,dy-1,-1-dy};
    float u=0,v=0,light=0;
    int hits=0,uniform=0;
    for(int j=0;j<8;j++){
        const LuxEvidence* q=e+dir[j];
        const LuxSupport* z=s+dir[j];
        if(!(q->flags&LX_MEDIAN) || lx_bad19(z) || q->flags&LX_SHORT)continue;
        float l=lx_raw_y19(q->mean);
        if(l<dev || fabsf(l-y)>.28f*y+2.6f*dev)continue;
        uniform+=fabsf(l-y)<.085f*y+1.25f*dev;
        light+=l;
        u+=q->mean[0]-q->mean[1];v+=q->mean[2]-q->mean[1];hits++;
    }
    if(hits<5 || light<=0)return;
    float gain=y/light;
    const float a=e->mean[0]-e->mean[1]-gain*u;
    const float b=e->mean[2]-e->mean[1]-gain*v;
    float denom=dev*dev*900000000.f*(1.f/e->samples+1.f/(hits*3.f));
    float diff=(.75f*(a*a+b*b)-.5f*a*b)/denom;
    // A solid color boundary or a sustained contrast must be protected even
    // when the luminance of the two regions is almost identical.
    if(diff>11.f){s->protect=255;return;}
    if(diff>5.f)s->protect=(uint8_t)nearest(255.f*lx_sat19((diff-5.f)/6.f));
    if(uniform<4 || s->edge>102 || s->protect>100)return;
    float neutral=lx_sat19((7.f-diff)*.25f)*lx_sat19((uniform-3.f)/3.f);
    float confidence=neutral*lx_sat19((s->consensus-128.f)/75.f);
    s->neutral=(uint8_t)nearest(confidence*255.f);
    float noisy=lx_sat19((dev/fmaxf(.015f,y)-.008f)*18.f);
    float scatter=lx_sat19(.20f+e->scatter/144.f);
    if(s->facts&LX_ONCE)scatter=fmaxf(scatter,.88f);
    s->flat=(uint8_t)nearest(255.f*confidence*noisy*scatter);
    s->facts|=LX_CHECKED;
}
static void lx_finalize19(LuxReference *r,int report){
    LuxBurstInfo *m=lux_meta(r);
    LuxSupport *all=(LuxSupport*)lux_support(r);
    m->edgeCells=m->isolatedCells=0;
    for(int y=1;y<r->rows-1;y++)for(int x=1;x<r->cols-1;x++){
        int id=y*r->cols+x;
        LuxSupport *s=all+id;
        if(lx_bad19(s))s->edge=0;
        lx_cross19(r,id,s);
        if(report && s->edge>0)m->edgeCells++;
        if(report && (s->facts&LX_ONCE))m->isolatedCells++;
        if(m->shadows || (m->enabled&LX_WANT_NR))lx_classify19(r,id,all);
    }
    m->prepared=1;
}
static inline int lx_ready19(const LuxReference *r){
    return lux_is19(r) && lux_info(r)->prepared==1;
}

// JPEG coordinates are in sensor orientation. Precompute the linear mapping
// once per band. Smooth all strength changes across guide boundaries.
typedef struct {float noise,edge,protect;} LuxWeights;
static inline const LuxSupport *lx_near19(const LuxBand *img,int x,int y){
    if(!img->map)return NULL;
    int a=(int)floorf(x*img->sx+img->ox+.5f),b=(int)floorf((y+img->firstY)*img->sy+img->oy+.5f);
    if(a<0 || b<0 || a>=img->reference->cols || b>=img->reference->rows)return NULL;
    return img->map+b*img->reference->cols+a;
}
static inline LuxWeights lx_weight19(const LuxBand *img,int x,int y,float nx,float ny){
    LuxWeights w={0};
    float fx=x*img->sx+img->ox,fy=(y+img->firstY)*img->sy+img->oy;
    const int pitch=img->reference->cols;
    if(fx<0 || fy<0 || fx>=pitch-1 || fy>=img->reference->rows-1)return w;
    int a=(int)fx,b=(int)fy;
    fx-=a;fy-=b;
    const LuxSupport *q=img->map+b*pitch+a;
    for(int t=0;t<4;t++){
        const LuxSupport* p=q+(t&1)+(t>>1)*pitch;
        float k=((t&1)?fx:1.f-fx)*((t&2)?fy:1.f-fy)*(1.f/255.f);
        w.noise+=p->flat*k;
        w.protect+=p->protect*k;
        if(p->edge){
            float agree=1.f;
            if(nx!=0 || ny!=0) {
                float dot=(p->nx*nx+p->ny*ny)*(1.f/127.f);
                agree=lx_sat19((fabsf(dot)-.81f)*6.f);
            }
            w.edge+=p->edge*agree*k;
        }
    }
    return w;
}
