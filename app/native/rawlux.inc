// SPDX-License-Identifier: GPL-3.0-or-later
// RawLUX R3.4. Additional stages in display space, shared by SDR and HDR bases.
// The 8x8 field contains corrections, not replacement colours. A flat coloured
// patch has zero correction regardless of saturation. The guard also accounts
// for isoluminant colour edges, which a luminance-only guide would miss.
typedef struct { Guide g; int16_t u,v,span,quiet,confidence; } LuxCell;

// The last part of the high-ISO control targets small colour clusters.
// Estimate the local colour from a ring of cells. Require similar luminance
// in most directions and a noisy surround, so solid colours and coherent
// details do not get replaced by a global low-saturation target.
static void lux_surround(LuxCell *grid,int nx,int ny,int x,int y,float boost) {
    LuxCell *cell=grid+y*nx+x;
    const Guide c=cell->g;
    if(x<2 || x+2>=nx || y<2 || y+2>=ny || c.y>=116 ||
       abs(c.u)>=66 || abs(c.v)>=66 || cell->span>=70) return;
    int n=0,su=0,sv=0,sqsum=0,spans=0,dx=0,dy=0,ex=0,ey=0;
    for(int j=-2;j<=2;j++) for(int i=-2;i<=2;i++) {
        if(abs(i)!=2 && abs(j)!=2) continue;
        const LuxCell *t=grid+(y+j)*nx+x+i;
        const int a=t->g.u-c.u,b=t->g.v-c.v;
        if(abs(t->g.y-c.y)>14 || t->span>64 || sq(a)+sq(b)>1764) continue;
        su+=a; sv+=b; sqsum+=sq(a)+sq(b); spans+=clampi(t->span,0,30);
        dx+=i*a;dy+=j*a;ex+=i*b;ey+=j*b;
        ++n;
    }
    if(n<13 || spans<=n*9) return;
    // Reject a dominant spatial colour gradient, even on isoluminant edges.
    const float energy=(float)sqsum-(float)(sq(su)+sq(sv))/n;
    if(energy<=n*4 || energy>n*225) return;
    const float slope=(sq(dx)+sq(dy)+sq(ex)+sq(ey))/(44.f*energy);
    if(slope>=.48f) return;
    // Look for a continuation through the centre in four directions.
    // Repeated narrow bands of the same colour are likely to be detail.
    const int mu=c.u+nearest((float)su/n),mv=c.v+nearest((float)sv/n);
    const int cu=c.u-mu,cv=c.v-mv,sig=sq(cu)+sq(cv);
    if(sig>=16) {
        const int paths[4]={1,nx,nx-1,nx+1};
        for(int i=0;i<4;i++) {
            const int off=paths[i];
            const Guide left=cell[-off].g,right=cell[off].g;
            const int near1=(left.u-mu)*cu+(left.v-mv)*cv;
            const int near2=(right.u-mu)*cu+(right.v-mv)*cv;
            if(near1*3>=sig && near2*3>=sig) return;
            const Guide far1=cell[-2*off].g,far2=cell[2*off].g;
            const int both=(far1.u+far2.u-2*mu)*cu+(far1.v+far2.v-2*mv)*cv;
            if(both>sig && near1+near2>sig/2) return;
        }
    }
    float q=boost*clampi(n-12,0,3)/3.f*clampi(116-c.y,0,40)/40.f;
    q*=clampi(spans-9*n,0,7*n)/(7.f*n)*clampi(70-cell->span,0,18)/18.f;
    if(slope>.18f) q*=(.48f-slope)/.30f;
    if(energy>n*130.f) q*=(n*225.f-energy)/(n*95.f);
    float k=.36f*q;
    cell->u+=nearest(k*clampi(nearest(256.f*su/n)-cell->u,-3584,3584));
    cell->v+=nearest(k*clampi(nearest(256.f*sv/n)-cell->v,-3584,3584));
    cell->quiet=nearest(152.f*q);
}
static void lux_color(LuxBand *img) {
    const int w=img->w,h=img->h,nx=(w+7)/8,ny=(h+7)/8;
    const float strength=img->extra;
    LuxCell *grid=(LuxCell *)img->work;
    for(int j=0;j<ny;j++) for(int i=0;i<nx;i++) {
        int u=0,v=0,l=0,n=0;
        int umin=255,umax=-255,vmin=255,vmax=-255;
        for(int y=8*j;y<8*j+8 && y<h;y++) {
            const uint8_t *p=lux_at(img,y)+i*32;
            for(int x=i*8;x<i*8+8 && x<w;x++,p+=4) {
                int a=du(p),b=dv(p);
                if (a<umin) umin=a;
                if (a>umax) umax=a;
                if (b<vmin) vmin=b;
                if (b>vmax) vmax=b;
                u+=a; v+=b; l+=luma(p); n++;
            }
        }
        grid[j*nx+i].span=(int16_t)(umax-umin>vmax-vmin?umax-umin:vmax-vmin);
        grid[j*nx+i].g=(Guide){nearest((float)u/n),nearest((float)v/n),(l+n/2)/n};
    }
    for(int j=0;j<ny;j++) for(int i=0;i<nx;i++) {
        LuxCell *cell=grid+j*nx+i;
        Guide c=cell->g;
        float su=0,sv=0,total=0;
        int range=clampi(36-c.y/6,14,30);
        LuxWeights z={0};
        if(img->map) {
            z=lx_weight19(img,8*i+4,8*j+4,0,0);
            range=clampi(range+nearest(11.f*z.noise-5.f*z.protect-3.f*z.edge),12,41);
        }
        for(int b=clampi(j-3,0,ny-1);b<=j+3 && b<ny;b++)
        for(int a=clampi(i-3,0,nx-1);a<=i+3 && a<nx;a++) {
            Guide t=grid[b*nx+a].g;
            if (grid[b*nx+a].span>60 && (i!=a || j!=b)) continue;
            int dc=sq(t.u-c.u)+sq(t.v-c.v);
            int dl=sq(t.y-c.y);
            float weight=1.f-(dc+3*dl)/(float)sq(range);
            if(weight<=0) continue;
            weight*=weight*(1.f-.05f*(sq(b-j)+sq(a-i)));
            su+=weight*(t.u-c.u); sv+=weight*(t.v-c.v); total+=weight;
        }
        float gain=strength*(c.y<=75?1.f:clampi(175-c.y,0,100)*.01f);
        if(img->map)gain=fminf(1.f,gain*(1.f+.16f*z.noise-.55f*z.protect-.22f*z.edge));
        // Reuse the 8px grid for the fine residual. Widening only the outer
        // spatial search does little for uncorrelated pixel noise.
        cell->confidence=img->map?nearest(255.f*z.noise*(1.f-z.edge)*(1.f-z.protect)):0;
        cell->u=nearest(256*gain*su/total);
        cell->v=nearest(256*gain*sv/total);
        cell->quiet=0;
        if(img->boost>0){
            float boost=img->boost;
            if(img->map)boost*=1.f+.5f*z.noise-.72f*z.protect-.24f*z.edge;
            lux_surround(grid,nx,ny,i,j,boost);
        }
    }
    for(int y=0;y<h;y++) {
        uint8_t *p=lux_at(img,y);
        int j=(y*2+9)>>4,fy=(y*2+9)&15;
        const LuxCell *top=grid+clampi(j-1,0,ny-1)*nx, *bottom=grid+clampi(j,0,ny-1)*nx;
        for(int x=0;x<w;x++,p+=4) {
            int i=(x*2+9)>>4,fx=(x*2+9)&15;
            int i0=clampi(i-1,0,nx-1),i1=clampi(i,0,nx-1);
            const LuxCell *a=top+i0,*b=top+i1,*c=bottom+i0,*d=bottom+i1;
            // The same interpolated guide drives the range gate and the
            // small residual. Avoid any correction step at a cell boundary.
            #define LUX_INTERP(t) (((16-fx)*a->t+fx*b->t)*(16-fy)+((16-fx)*c->t+fx*d->t)*fy)
            // Reject mixed cells near very thin colored lines and taper off on
            // saturated paint. A luminance gate alone can leave a color halo here.
            int span=LUX_INTERP(span)/256;
            int sat=abs(du(p))>abs(dv(p))?abs(du(p)):abs(dv(p));
            if (sat>=76 || span>=60) continue;
            int gu=LUX_INTERP(g.u)-256*du(p), gv=LUX_INTERP(g.v)-256*dv(p);
            int gl=LUX_INTERP(g.y)-256*luma(p);
            int dr=sq(gu/256)+sq(gv/256)+2*sq(gl/256);
            int quiet=img->boost>0 ? LUX_INTERP(quiet)/256 : 0;
            if(dr>=625 && (quiet<=0 || dr>=1296)) continue;
            int confidence=img->map?LUX_INTERP(confidence)/256:0;
            int u=LUX_INTERP(u), v=LUX_INTERP(v);
            #undef LUX_INTERP
            if(dr<256 && luma(p)<160) {
                float fine=strength*.36f*(256-dr)*clampi(160-luma(p),0,80)/80.f;
                u+=nearest(gu*fine);
                v+=nearest(gv*fine);
            }
            if(confidence && dr<625){
                // Blend the local residual only when RGB and brightness
                // agree. Preserve thin edges and high-saturation features.
                float gate=clampi(18-abs(gl/256),0,11)*(1.f/11.f);
                float blend=.34f*strength*(confidence/255.f)*gate*
                    clampi(155-luma(p),0,80)*(1.f/80.f)*clampi(60-span,0,15)*(1.f/15.f);
                u+=nearest(clampi(gu,-4608,4608)*(256.f*blend));
                v+=nearest(clampi(gv,-4608,4608)*(256.f*blend));
            }
            float protect=dr<=100?1.f:clampi(625-dr,0,525)/525.f;
            if(quiet>0) {
                // Add only a fraction of the residual to the already active
                // correction. Never use the extra gain on a strong luma edge.
                int fyGate=clampi(20-abs(gl/256),0,10);
                float conf=(quiet*fyGate)*(1.f/2560.f);
                float blend=conf*.24f*clampi(dr-12,0,140)/140.f;
                u+=nearest(clampi(gu,-4608,4608)*(256.f*blend));
                v+=nearest(clampi(gv,-4608,4608)*(256.f*blend));
                float ext=clampi(1296-dr,0,672)/672.f;
                protect+=conf*(ext-protect);
            }
            protect*=clampi(76-sat,0,32)*clampi(60-span,0,24)/(32.f*24.f);
            u=nearest(u*(protect/65536.f)); v=nearest(v*(protect/65536.f));
            if(u || v) correct(p,u,v,1.f);
        }
    }
}

// R3.3. A 13x13 rolling window covers the spatially correlated grain left
// after 2x LK-R. The local variance and directional contrasts taper smoothing
// before edges. RGB gets one common delta, avoiding chroma drift.
// R3.6 also reads the outer rows for wider, softer transitions.
typedef struct { int sum, sumsq; } LuxColumn;
static void lux_row(uint8_t *dst,const uint8_t *p,int w,int r) {
    for(int x=0;x<w;x++,p+=4) dst[x+r]=(uint8_t)luma(p);
    memset(dst,dst[r],(size_t)r);
    memset(dst+r+w,dst[w+r-1],(size_t)r);
}
static size_t lux_column_offset(int pitch,int rows) {
    return (((size_t)pitch*rows)+7u)&~(size_t)7u;
}
// Horizontal or vertical edge normal. Look for agreement along the edge
// before trusting weak contrast. Three-pixel sums reject isolated impulses.
// The original 13 source rows stay intact until every use has completed.
static inline int lux_triplet(const uint8_t *p) {
    return p[-1]+p[0]+p[1];
}
static inline int lux_box9(uint8_t **rows,int x,int y) {
    return lux_triplet(rows[y-1]+x)+lux_triplet(rows[y]+x)+lux_triplet(rows[y+1]+x);
}

// On broad edges the old six-level ceiling was reached well before
// the measured plateau, even at modest contrasts. Limit only the
// coherent edge response to 27 levels at 100%, before user scaling.
enum { lux_edge_max = 27, lux_smooth_max = 6 };
static inline float lux_sharpen(uint8_t **rows,int x,float amount,float smooth) {
    const uint8_t *b=rows[-1]+x,*c=rows[0]+x,*d=rows[1]+x;
    const int gx=b[5]-b[-5]+c[5]-c[-5]+d[5]-d[-5];
    const int gy=lux_triplet(rows[5]+x)-lux_triplet(rows[-5]+x);
    const int vertical=abs(gx)>abs(gy);
    if((vertical?abs(gx):abs(gy))<12) return smooth;
    const int dx=vertical?5:0, dy=vertical?0:5;
    const int left=lux_box9(rows,x-dx,-dy);
    const int right=lux_box9(rows,x+dx,dy);
    const int span=abs(right-left);
    if(span<=45) return smooth;
    // The gradients four pixels away on either side must point the same way.
    int first,last;
    if(vertical) {
        const uint8_t *a=rows[-4]+x,*e=rows[4]+x;
        first=lux_triplet(a+5)-lux_triplet(a-5);
        last=lux_triplet(e+5)-lux_triplet(e-5);
    } else {
        const uint8_t *a=rows[-5]+x,*e=rows[5]+x;
        first=lux_triplet(e-4)-lux_triplet(a-4);
        last=lux_triplet(e+4)-lux_triplet(a+4);
    }
    const int direction=right>left?1:-1;
    if(direction*first<=5 || direction*last<=5) return smooth;
    const int mid=lux_triplet(b)+lux_triplet(c)+lux_triplet(d);
    const int delta=2*mid-left-right;
    if(!delta) return smooth;
    const int high=right>left?right:left,low=right>left?left:right;
    // Do not push this sample beyond the measured plateaus. Avoid boosting
    // an isolated bright or dark speck next to a real edge.
    const int head=delta>0?high-c[0]*9:c[0]*9-low;
    if(head<5 || (c[0]*18-left-right)*delta<=0) return smooth;
    const float weight=clampi(span-45,0,72)*(1.f/72.f);
    const int limit=head>9*lux_edge_max?9*lux_edge_max:head;
    const float target=clampi(2*delta,-limit,limit)*(1.f/9.f);
    return smooth*(1.f-amount*weight)+target*(amount*weight);
}

static void lux_detail(LuxBand *img) {
    const int w=img->w,h=img->h;
    const float smooth=img->smooth, sharp=img->sharp;
    enum { r=6, n=13 };
    const int pitch=w+2*r;
    uint8_t *mem=img->work;
    LuxColumn *cols=smooth>0?(LuxColumn *)(mem+lux_column_offset(pitch,n)):NULL;
    if(cols) memset(cols,0,(size_t)pitch*sizeof(*cols));
    uint8_t *rows[13];
    for(int i=0;i<n;i++) {
        rows[i]=mem+i*pitch;
        lux_row(rows[i],lux_at(img,clampi(i-r,0,h-1)),w,r);
        if(cols) for(int x=0;x<pitch;x++) {
            int u=rows[i][x];
            cols[x].sum+=u;
            cols[x].sumsq+=u*u;
        }
    }
    for(int y=0;y<h;y++) {
        uint8_t *p=lux_at(img,y);
        int sum=0,sumsq=0;
        if(cols) for(int i=0;i<n;i++) {
            sum+=cols[i].sum;
            sumsq+=cols[i].sumsq;
        }
        for(int x=r;x<w+r;x++,p+=4) {
            const uint8_t *a=rows[r-2]+x,*b=rows[r-1]+x,*c=rows[r]+x,*d=rows[r+1]+x,*e=rows[r+2]+x;
            int gx0=b[2]-b[-2], gx1=c[2]-c[-2], gx2=d[2]-d[-2];
            int gy0=e[-1]-a[-1], gy1=e[0]-a[0], gy2=e[1]-a[1];
            int gx=abs(gx0+gx1+gx2),gy=abs(gy0+gy1+gy2);
            int gradient=gx>gy?gx:gy;
            float change=0.f;
            if(cols) {
                if(x>r) {
                    sum+=cols[x+r].sum-cols[x-r-1].sum;
                    sumsq+=cols[x+r].sumsq-cols[x-r-1].sumsq;
                }
                float mean=sum*(1.f/169.f),delta=mean-c[0];
                float variance=sumsq*(1.f/169.f)-mean*mean;
                // Two independent masks prevent softening strong borders and
                // isolated high contrast detail, even on a nearly uniform field.
                if(variance<93.f && gradient<54 && fabsf(delta)<18.f) {
                    float flat=variance<=31.f?1.f:(93.f-variance)/62.f;
                    float edge=clampi(54-gradient,0,30)/30.f;
                    float protect=fabsf(delta)<=9.f?1.f:(18.f-fabsf(delta))/9.f;
                    float filtered=smooth*.88f*flat*edge*protect*delta;
                    if(img->map){
                        LuxWeights z=lx_weight19(img,x-r,y,0,0);
                        filtered*=1.f+.13f*z.noise-.64f*z.edge-.25f*z.protect;
                    }
                    // This cap is independent of edge sharpening, including at 0%.
                    change=fminf(lux_smooth_max,fmaxf(-lux_smooth_max,filtered));
                }
            }
            if(sharp>0) {
                change=lux_sharpen(rows+r,x,sharp,change);
                // A thin line can have nearly identical samples on both far
                // sides. Keep the narrow transition test in that case, without
                // adding two sharpening passes together.
                if(gradient>54 && change==0.f) {
                    const int coherent=gx>gy ?
                        ((gx0>4 && gx1>4 && gx2>4)||(gx0< -4 && gx1< -4 && gx2< -4)):
                        ((gy0>4 && gy1>4 && gy2>4)||(gy0< -4 && gy1< -4 && gy2< -4));
                    if(coherent) {
                        const int near=b[0]+d[0]+c[-1]+c[1];
                        const int detail=8*c[0]-near-a[0]-e[0]-c[-2]-c[2];
                        if((4*c[0]-near)*detail>0) {
                            int high=c[0],low=c[0];
                            for(int j=-1;j<=1;j++) {
                                const uint8_t *q=rows[r+j]+x;
                                for(int i=-1;i<=1;i++) {
                                    if(q[i]>high) high=q[i];
                                    if(q[i]<low) low=q[i];
                                }
                            }
                            const float target=clampi(detail,-30,30)*.2f;
                            const float clipped=fminf(high-c[0],fmaxf(low-c[0],target));
                            change=sharp*clipped*(clampi(gradient-54,0,96)/96.f);
                        }
                    }
                }
            }
            const int v=clampi(nearest(change),-lux_edge_max,lux_edge_max);
            if(!v) continue;
            if ((unsigned)(p[0]+v)<256 && (unsigned)(p[1]+v)<256 && (unsigned)(p[2]+v)<256) {
                p[0]+=v; p[1]+=v; p[2]+=v;
            }
        }
        if(y+1<h) {
            uint8_t *old=rows[0];
            if(cols) for(int x=0;x<pitch;x++) {
                int u=old[x];
                cols[x].sum-=u;
                cols[x].sumsq-=u*u;
            }
            for(int i=0;i<n-1;i++) rows[i]=rows[i+1];
            rows[n-1]=old;
            if(y+r+1<h) lux_row(old,lux_at(img,y+r+1),w,r);
            else memcpy(old,rows[n-2],(size_t)pitch);
            if(cols) for(int x=0;x<pitch;x++) {
                int u=old[x];
                cols[x].sum+=u;
                cols[x].sumsq+=u*u;
            }
        }
    }
}
