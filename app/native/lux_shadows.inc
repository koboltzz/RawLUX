// SPDX-License-Identifier: GPL-3.0-or-later
// Suppress isolated, noisy chroma excursions larger than the directional kernel.
// The guide is read-only except for the correction fields. Each band builds its
// own guide on the same global 4-pixel grid before touching the destination.
typedef struct {
    int16_t u,v;
    uint8_t y,grain;
    int8_t a,b;
} LxPatch;

// Look for a distinct color boundary in several directions. A small dot,
// printed letter or thin stroke can be isolated too. Irregular casts with
// a slow transition seldom have a single consistent step on several rays.
static int lx_patch_stroke(LuxBand *img,int x,int y,float u,float v,float a,float b,float sig){
    int cx=x+1,cy=y+1,hits=0;
    float highest=-1e9f;
    for(int j=0;j<4;j++){
        const uint8_t *p=lux_at(img,y+j)+4*x;
        for(int i=0;i<4;i++,p+=4){
            float d=(u-du(p))*a+(v-dv(p))*b;
            if(d>highest){highest=d;cx=x+i;cy=y+j;}
        }
    }
    const int dx[8]={1,0,-1,0,1,-1,-1,1},dy[8]={0,1,0,-1,1,1,-1,-1};
    // Faint color boundaries need more protection. For larger excursions
    // require stronger spatial agreement across the soft transition.
    const int limit=sig<32.f*32.f ? 3 : 6;
    int bands=0;
    const float jump=fmaxf(.49f*sig,14.5f*sqrtf(sig));
    for(int k=0;k<8;k++){
        float prev=highest, hist[4]={highest,highest,highest,highest};
        int xx=cx,yy=cy;
        for(int t=0;t<27;t++){
            xx+=dx[k];yy+=dy[k];
            const uint8_t *p=lux_at(img,yy)+4*xx;
            float next=(u-du(p))*a+(v-dv(p))*b;
            if(prev>.61f*sig && next<.46f*sig && prev-next>jump){
                if(++hits>=3)return 1;
                break;
            }
            if(hist[t&3]>.67f*sig && next<.38f*sig && hist[t&3]-next>fmaxf(.58f*sig,12.f*sqrtf(sig))){
                if(++bands+hits>=limit)return 1;
                break;
            }
            hist[t&3]=next;
            if(next<.19f*sig)break;
            prev=next;
        }
    }
    return hits+bands>=limit;
}

static void lx_patch_target(LxPatch *p,int n,LuxBand *img,int x,int y){
    if(p->y>=123 || abs(p->u)>62 || abs(p->v)>62)return;
    // A validated RAW patch also opens the candidate search in quiet
    // surroundings. Real strokes, boundaries and moving detail keep the veto.
    const LuxSupport *s=lx_near19(img,4*x+2,4*y+2);
    float neutral=0;
    if(s && lux_info(img->reference)->shadows){
        if(!lx_bad19(s) && s->edge<70 && s->neutral>=96)
            neutral=s->neutral*(1.f/255.f);
    }
    const int d[8]={8,7+3*n,6+6*n,3+7*n,8*n,-3+7*n,-6+6*n,-7+3*n};
    float u=0,v=0,t=0,scatter=0,grain=0,lum=0;
    int valid=0;
    for(int k=0;k<16;k++){
        const LxPatch *q=p+(k<8?1:-1)*d[k&7];
        int dy=q->y-p->y;
        if(abs(dy)>41 || abs(q->u)>74 || abs(q->v)>74)continue;
        float w=1.f/(1.f+sq(dy)*(1.f/324.f));
        u+=w*q->u;v+=w*q->v;lum+=w*dy;
        scatter+=w*(sq(q->u)+sq(q->v));
        grain+=w*(q->grain<7?q->grain:7);t+=w;
        ++valid;
    }
    if(valid<10 || t<5.f || grain<(2.5f-1.6f*neutral)*t)return;
    u/=t;v/=t;
    float var=fmaxf(scatter/t-u*u-v*v,0.f);
    float du=u-p->u,dv=v-p->v,sig=du*du+dv*dv;
    if((var<7.f && neutral<.5f) || var>=360.f || sig<100.f-36.f*neutral || sig>4356.f)return;
    float k=lx_ramp((grain/t-2.5f+1.6f*neutral)/1.7f)*lx_ramp((123.f-p->y)/36.f)*
            lx_ramp((360.f-var)/165.f)*lx_ramp((66.f-sqrtf(sig))/14.f);
    // A shadow detail that also differs in brightness from the outer
    // ring is less likely to be isolated chroma noise.
    k*=1.f-lx_ramp((fabsf(lum/t)-10.f)/6.f);
    // Look for continuation of a line or an extended patch in the same hue.
    // Isolated outliers must stand out against most of the circumference.
    int similar=0;
    for(int i=0;i<8;i++){
        const LxPatch *l=p-d[i],*r=p+d[i];
        float a=(u-l->u)*du+(v-l->v)*dv;
        float b=(u-r->u)*du+(v-r->v)*dv;
        if(a>.47f*sig && b>.47f*sig)return;
        similar+=(a>.53f*sig)+(b>.53f*sig);
    }
    if(similar>3)return;
    float threshold=10.f+.42f*sqrtf(var)-3.f*neutral;
    k*=lx_ramp((sqrtf(sig)-threshold)/13.f)*(.93f-.17f*similar);
    if(k<.02f || lx_patch_stroke(img,4*x,4*y,u,v,du,dv,sig))return;
    if(img->reference && (!img->map || lux_info(img->reference)->shadows)){
        const int row=4*y+2;
        const int vote=lx_vote(img->reference,4*x+2,img->firstY+row);
        if(row>=img->top && row<img->end){
            if(img->collect){img->examined++;img->protectedColor+=vote>0;img->confirmed+=vote<0;}
        }
        if(vote>0)return;
        // Only strengthen a correction that passed all spatial tests.
        if(vote<0)k=fminf(.97f,(1.14f+.20f*neutral)*k);
    }
    p->a=(int8_t)lx_round(du*k*2.f);
    p->b=(int8_t)lx_round(dv*k*2.f);
}

static void lx_shadow_colour(LuxBand *img){
    int w=img->w,h=img->h,cols=w/4,rows=h/4;
    if(cols<19 || rows<19)return;
    LxPatch *m=(LxPatch*)img->work;
    for(int j=0;j<rows;j++)for(int i=0;i<cols;i++){
        int u=0,v=0,y=0,e=0;
        for(int b=0;b<4;b++){
            const uint8_t *p=lux_at(img,j*4+b)+i*16;
            for(int a=0;a<4;a++,p+=4){
                u+=du(p);v+=dv(p);int f=luma(p);
                y+=f;e+=f*f;
            }
        }
        m[j*cols+i]=(LxPatch){(int16_t)lx_round(u*.0625f),(int16_t)lx_round(v*.0625f),
                  (uint8_t)((y+8)>>4),(uint8_t)lx_round(sqrtf((float)(16*e-y*y))*.0625f),0,0};
    }
    for(int j=8;j<rows-8;j++)for(int i=8;i<cols-8;i++)lx_patch_target(m+j*cols+i,cols,img,i,j);
    for(int y=30;y<rows*4-30;y++){
        int j=(y-2)/4,fy=(y-2)%4*2+1;
        uint8_t *p=lux_at(img,y)+30*4;
        for(int x=30;x<cols*4-30;x++,p+=4){
            int i=(x-2)/4,fx=(x-2)%4*2+1;
            const LxPatch *q=m+j*cols+i;
            if(!(q->a|q->b|q[1].a|q[1].b|q[cols].a|q[cols].b|q[cols+1].a|q[cols+1].b))continue;
            #define LX_GRID(z) (((8-fx)*q->z+fx*q[1].z)*(8-fy)+((8-fx)*q[cols].z+fx*q[cols+1].z)*fy)
            float a=LX_GRID(a)*(1.f/128.f),b=LX_GRID(b)*(1.f/128.f);
            float pow=a*a+b*b;
            if(pow<.64f)continue;
            int u=du(p),v=dv(p),light=luma(p);
            if(abs(u)>72 || abs(v)>72 || light>126)continue;
            // Do not export the correction across an adjacent clean detail.
            float toward=(u-LX_GRID(u)*(1.f/64.f))*a+(v-LX_GRID(v)*(1.f/64.f))*b;
            float k=lx_unit(1.f-toward/(pow+1.f)) * lx_ramp((126.f-light)/28.f);
            #undef LX_GRID
            float g=(-.2126f*a-.0722f*b),d[3]={g+a,g,g+b};
            for(int z=0;z<3;z++){
                if(d[z]*k>255-p[z])k=(255-p[z])/d[z];
                if(d[z]*k< -p[z])k=-p[z]/d[z];
            }
            for(int z=0;z<3;z++)p[z]=(uint8_t)clampi(p[z]+lx_round(d[z]*k),0,255);
        }
    }
}
