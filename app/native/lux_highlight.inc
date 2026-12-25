// SPDX-License-Identifier: GPL-3.0-or-later
// Bright islands can span many samples of the narrow guard. Find nearby
// undisturbed parts of the SAME light. Work at 8x8 for the search only.
// Guide coordinates refer to the bitmap, irrespective of EXIF rotation.
enum { HL_TILE=8, HL_REACH=16, HL_BRIGHT=1, HL_ANCHOR=2, HL_USE=4, HL_MOTTLED=8 };
typedef struct {
    uint8_t flags, spikes, y;
    int8_t u,v;
} HlGuide;

static inline int hl_pulse(int a,int b,int c){
    return (b-a>=8 && b-c>=8) || (a-b>=8 && c-b>=8);
}

// Do not treat clean repeated lines, small glyphs or other two-tone
// structures as a burst of colour noise. The compact test deliberately
// treats a mixed or irregular patch differently from a repeated step.
static int hl_flat_colours(const uint8_t *base,size_t pitch,int use_u,int split) {
    // Split on the opponent channel with the greater range. Min and max
    // are independent of scan order and also protect diagonal strokes.
    int lo[2][3]={{255,255,255},{255,255,255}},hi[2][3]={{0}};
    for(int j=0;j<HL_TILE;j++) for(int i=0;i<HL_TILE;i++) {
        const uint8_t *p=base+j*pitch+4*i;
        int k=2*(use_u?du(p):dv(p))>split;
        for(int c=0;c<3;c++){
            if(p[c]<lo[k][c])lo[k][c]=p[c];
            if(p[c]>hi[k][c])hi[k][c]=p[c];
            if(hi[k][c]-lo[k][c]>6)return 0;
        }
    }
    return 1;
}

// A clean stroke may bend or run between the four sampled axes. The
// narrow guard must not turn it white merely because the background clips.
static int hl_stroke(const uint8_t *ring,size_t row,int cy,int len,int x) {
    const uint8_t *q=ring+(cy%len)*row+4*x;
    int count=0,reaches=0;
    for(int j=-4;j<=4;j++){
        const uint8_t *p=ring+((cy+j)%len)*row+4*(x-4);
        for(int i=-4;i<=4;i++,p+=4){
            if(abs(p[0]-q[0])>4 || abs(p[1]-q[1])>4 || abs(p[2]-q[2])>4)continue;
            count++;
            reaches|=abs(j)==4 || abs(i)==4;
        }
    }
    return count>=6 && reaches;
}

static HlGuide hl_sample(const uint8_t *base,size_t pitch) {
    HlGuide z={0};
    int u0=255,u1=-255,v0=255,v1=-255,y0=255,y1=0;
    int su=0,sv=0,sy=0;
    for(int j=0;j<HL_TILE;j++){
        const uint8_t *p=base+j*pitch;
        for(int i=0;i<HL_TILE;i++,p+=4){
            int y=luma(p);
            if(y<199)return z;
            int u=du(p),v=dv(p);
            if(u<u0)u0=u;
            if(u>u1)u1=u;
            if(v<v0)v0=v;
            if(v>v1)v1=v;
            if(y<y0)y0=y;
            if(y>y1)y1=y;
            su+=u;sv+=v;sy+=y;
        }
    }
    if(sy<218*64 || y1-y0>49)return z;
    z.flags=HL_BRIGHT;
    z.y=(uint8_t)((sy+32)/64);
    if(u1-u0<10 && v1-v0<10 && y1-y0<7 && z.y>=226 &&
       abs(su)<=22*64 && abs(sv)<=22*64 && abs(su-sv)<=22*64){
        z.flags|=HL_ANCHOR;
        z.u=(int8_t)nearest(su/64.f); z.v=(int8_t)nearest(sv/64.f);
    }else if(u1-u0>=10 || v1-v0>=10){
        // An abrupt chroma excursion and return is much less likely on a
        // true step edge. Do not treat a uniform warm lamp as an impulse.
        for(int j=0;j<HL_TILE;j++) for(int i=0;i<HL_TILE;i++){
            const uint8_t *p=base+j*pitch+4*i;
            if((i>0 && i<7 && (hl_pulse(du(p-4),du(p),du(p+4)) ||
                                hl_pulse(dv(p-4),dv(p),dv(p+4)))) ||
               (j>0 && j<7 && (hl_pulse(du(p-pitch),du(p),du(p+pitch)) ||
                                hl_pulse(dv(p-pitch),dv(p),dv(p+pitch)))))z.spikes++;
        }
        int use_u=u1-u0>=v1-v0;
        if(z.spikes && hl_flat_colours(base,pitch,use_u,use_u?u1+u0:v1+v0))z.spikes=0;
    }
    return z;
}

static int hl_ray(const HlGuide *grid,int w,int h,int x,int y,int dx,int dy){
    for(int r=1;r<=HL_REACH;r++){
        x+=dx; y+=dy;
        if((unsigned)x>=(unsigned)w || (unsigned)y>=(unsigned)h)return 0;
        const HlGuide *z=grid+y*w+x;
        if(!(z->flags&HL_BRIGHT))return 0;
        if(z->flags&HL_ANCHOR)return r;
    }
    return 0;
}
static void hl_predict(HlGuide *grid,int w,int h,int x,int y){
    HlGuide *p=grid+y*w+x;
    if(!(p->flags&HL_BRIGHT) || (p->flags&HL_ANCHOR))return;
    int cnt=0,active=0;
    for(int j=-1;j<=1;j++)for(int i=-1;i<=1;i++){
        int n=p[j*w+i].spikes;
        cnt+=n; active+=n!=0;
    }
    if(!cnt || (!p->spikes && active<2))return;
    // Search both ways, allowing unequal distances on either side of the
    // blemish. Stop at any dark or strongly textured tile. The guide stores
    // predictions only on non-anchors so no corrected sample feeds back.
    static const int dx[4]={1,0,1,1}, dy[4]={0,1,1,-1};
    float u=0,v=0,t=0,ws=0;
    int pairs=0;
    for(int i=0;i<4;i++){
        int a=hl_ray(grid,w,h,x,y,dx[i],dy[i]);
        if(!a)continue;
        int b=hl_ray(grid,w,h,x,y,-dx[i],-dy[i]);
        if(!b)continue;
        const int offset=dx[i]+w*dy[i];
        const HlGuide *l=p+a*offset,*r=p-b*offset;
        int d=abs(l->u-r->u)+abs(l->v-r->v);
        if(d>22 || abs(l->y-r->y)>13 || l->y+r->y<464)continue;
        float wt=1.f/((a+b)*(a+b)*(8+d));
        u+=(b*l->u+a*r->u)*wt;
        v+=(b*l->v+a*r->v)*wt;
        t+=(b*l->y+a*r->y)*wt;
        ws+=(a+b)*wt;
        pairs++;
    }
    if(pairs<2 || fabsf(t/ws-p->y)>18.f)return;
    p->flags|=HL_USE;
    if(active>=2 && cnt>=5 && pairs>=3 && fabsf(t/ws-p->y)<=13.f)
        p->flags|=HL_MOTTLED;
    p->y=(uint8_t)nearest(t/ws);
    p->u=(int8_t)nearest(u/ws);
    p->v=(int8_t)nearest(v/ws);
}
static HlGuide *hl_plan(const uint8_t *rgba,int w,int h,size_t stride){
    if((size_t)w*h>160000000u)return NULL;
    int nx=w/HL_TILE,ny=h/HL_TILE;
    HlGuide *grid=calloc((size_t)nx*ny,sizeof(*grid));
    if(!grid)return NULL;
    int count=0;
    for(int y=0;y<ny;y++) for(int x=0;x<nx;x++){
        HlGuide q=hl_sample(rgba+(size_t)y*HL_TILE*stride+x*4*HL_TILE,stride);
        count+=q.spikes!=0;
        grid[y*nx+x]=q;
    }
    if(!count){free(grid);return NULL;}
    for(int y=1;y<ny-1;y++)for(int x=1;x<nx-1;x++)
        hl_predict(grid,nx,ny,x,y);
    return grid;
}
static int hl_correct(uint8_t *q,const HlGuide *z){
    int u=du(q),v=dv(q);
    int err=abs(z->u-u)+abs(z->v-v);
    int dense=z->flags&HL_MOTTLED;
    int dy=luma(q)-z->y;
    if(abs(dy)>31 || light_span(q)>154 || (err<=6 && (!dense || dy<3)))return 0;
    // Keep the tint of this light, even when it is off-white. Only in
    // a mottled region supported by several pairs of flat surroundings
    // can a residual bright lattice be attenuated with the chroma error.
    float blend=clampi(err-6,0,9)*(1.f/9.f);
    float a=u+blend*(z->u-u), b=v+blend*(z->v-v);
    float y=(77*q[0]+150*q[1]+29*q[2])*(1.f/256.f);
    if(dense && dy>=-15 && dy<=17){
        float confidence=dy>=3?1.f:blend;
        y+=confidence*.90f*(z->y-y);
    }
    float g=-(77*a+29*b)*(1.f/256.f);
    float mx=g+fmaxf(0.f,fmaxf(a,b));
    float mul=mx>255.f-y?(255.f-y)/mx:1.f;
    int r1=nearest(y+mul*(a+g)),g1=nearest(y+mul*g),b1=nearest(y+mul*(b+g));
    q[0]=(uint8_t)clampi(r1,0,255);q[1]=(uint8_t)clampi(g1,0,255);
    q[2]=(uint8_t)clampi(b1,0,255);
    return 1;
}

