// SPDX-License-Identifier: GPL-3.0-or-later
// JPEG-only experiments. Read a rolling window of original samples. Neither a
// previously enhanced pixel nor a worker's output may seed the next correction.
enum { LX_CONTOURS=1, LX_COLOUR=2, LX_SHADOW=4, LX_CLASSIC=8, LX_R=12, LX_ROWS=2*LX_R+1 };
typedef struct { int16_t v[4]; } LxArea; // Y, R, G, B sums, 25 samples per component
static inline float lx_unit(float v){return fminf(1.f,fmaxf(0.f,v));}
static inline float lx_ramp(float v){v=lx_unit(v);return v*v*(3.f-2.f*v);}
static inline float lx_lerp(float a,float b,float t){return a+(b-a)*t;}

// Separable five-pixel area mean. The vertical input is still unmodified
// whenever a new guide enters the ring.
static void lx_area_row(LuxBand *img,int y,LxArea *out) {
    const int w=img->w;
    const uint8_t *src[5];
    for(int k=0;k<5;k++)src[k]=lux_at(img,clampi(y+k-2,0,img->h-1));
    int box[5][3]={{0}},sum[3]={0},slot=0;
    for(int x=-2;x<w+2;x++){
        int i=4*clampi(x,0,w-1);
        for(int k=0;k<3;k++){
            int t=i+k;
            int a=src[0][t]+src[1][t]+src[2][t]+src[3][t]+src[4][t];
            sum[k]+=a-box[slot][k];
            box[slot][k]=a;
        }
        if(++slot==5)slot=0;
        if(x<2)continue;
        LxArea *p=out+LX_R+x-2;
        p->v[0]=(54*sum[0]+183*sum[1]+19*sum[2]+128)>>8;
        for(int k=0;k<3;k++)p->v[k+1]=(int16_t)sum[k];
    }
    for(int i=0;i<LX_R;i++) {
        out[i]=out[LX_R];
        out[LX_R+w+i]=out[LX_R+w-1];
    }
}
typedef struct {const LxArea *m,*a,*b;} LxStrip;
static inline LxStrip lx_strip(LxArea **row,int x,int y,int tx,int ty){
    LxStrip s={row[y]+x,row[y+ty]+x+tx,row[y-ty]+x-tx};
    return s;
}
static inline float lx_avg(LxStrip s,int ch){
    return (s.a->v[ch]+s.b->v[ch]+2*s.m->v[ch])*.01f;
}
static inline int lx_round(float a){return (int)(a+(a>=0.f?.5f:-.5f));}
static inline void lx_border(uint8_t *p,LxArea **row,int x,float amount,const LuxBand *img,int y){
    // Use luminance by preference, but include equally bright colour boundaries.
    const LxArea *l=row[0]+x-3,*r=row[0]+x+3,*t=row[-3]+x,*b=row[3]+x;
    int gx=r->v[0]-l->v[0],gy=b->v[0]-t->v[0],ch=0;
    int score=(gx*gx+gy*gy)*2;
    for(int c=1;c<=3;c++){
        int u=r->v[c]-l->v[c],v=b->v[c]-t->v[c],s=u*u+v*v;
        if(s>score){ch=c;score=s;gx=u;gy=v;}
    }
    if(score<2*125*125)return;
    const float inv=1.f/sqrtf((float)(gx*gx+gy*gy));
    const float nx=gx*inv,ny=gy*inv;
    const int tx=lx_round(-4.f*ny),ty=lx_round(4.f*nx);
    const int u=lx_round(3.f*nx),v=lx_round(3.f*ny);
    const LxStrip n0=lx_strip(row,x-u,-v,tx,ty),n1=lx_strip(row,x+u,v,tx,ty);
    const int g0=n1.a->v[ch]-n0.a->v[ch],g1=n1.b->v[ch]-n0.b->v[ch];
    if(g0<=25 || g1<=25)return;
    float near=lx_avg(n1,ch)-lx_avg(n0,ch);
    if(near<=4.2f)return;
    const LxStrip mid=lx_strip(row,x,0,tx,ty);
    float center=lx_avg(mid,ch);
    // Outer strips estimate both plateaus. Bring them closer for fine strokes
    // whose opposite edge has already reversed the long-range contrast.
    const int a=lx_round(9.f*nx),d=lx_round(9.f*ny);
    LxStrip lo=lx_strip(row,x-a,-d,tx,ty),hi=lx_strip(row,x+a,d,tx,ty);
    float left=lx_avg(lo,ch),right=lx_avg(hi,ch),span=right-left;
    int narrow=0;
    if(span<near*1.06f || center<left || center>right){
        const int ax=lx_round(5.f*nx),ay=lx_round(5.f*ny);
        lo=lx_strip(row,x-ax,-ay,tx,ty);hi=lx_strip(row,x+ax,ay,tx,ty);
        left=lx_avg(lo,ch);right=lx_avg(hi,ch);span=right-left;
        narrow=1;
    }
    if(span<=7.f || center<=left || center>=right)return;
    int f0=hi.a->v[ch]-lo.a->v[ch],f1=hi.b->v[ch]-lo.b->v[ch];
    float support=fminf((float)f0,(float)f1)/25.f;
    if(support<span*.22f)return;
    float deviation=(abs(lo.a->v[ch]-lo.b->v[ch])+abs(hi.a->v[ch]-hi.b->v[ch]))*.02f;
    float quality=lx_ramp((span-7.f)/10.f)*lx_ramp((near-4.2f)/6.5f);
    quality*=lx_ramp((support/span-.22f)*2.1f)*lx_ramp(1.48f-1.6f*deviation/span);
    // A linear ramp has almost the same slope on both scales. Preserve it.
    float extent=narrow?5.f:9.f;
    float ratio=near*extent/(span*(nx*u+ny*v));
    quality*=lx_ramp((ratio-1.03f)/(narrow?.27f:.49f));
    if(quality<.025f)return;
    float phase=(center-left)/span;
    float active=lx_ramp(fminf(phase,1.f-phase)*9.f);
    float confirmed=0;
    if(img->map){
        // Only after the JPEG itself has passed the edge and plateau tests.
        LuxWeights z=lx_weight19(img,x-LX_R,y,nx,ny);
        confirmed=z.edge;
        float noise=z.noise*(1.f-confirmed);
        float enhanced=amount*(1.f+.78f*confirmed-.32f*noise);
        // Keep the 0% endpoint and the original midpoint. The user slider
        // remains monotone, including the upper end of its range.
        amount=fminf(1.48f,enhanced);
    }
    float mix=lx_unit(amount*1.26f)*quality*active;
    if(mix<=.01f)return;
    // Keep the 50% crossing stable and compress only its flanks.
    float target=lx_ramp(.5f+(phase-.5f)*(1.55f+amount*1.15f));
    for(int c=1;c<=3;c++){
        float low=lx_avg(lo,c),high=lx_avg(hi,c);
        float dest=lx_lerp(low,high,target);
        float delta=dest-p[c-1];
        float limit=fminf(fabsf(high-low)*.48f,72.f);
        delta=fminf(limit,fmaxf(-limit,delta));
        if(confirmed>0){
            float q=p[c-1];
            delta=fminf(fmaxf(0.f,fmaxf(low,high)-q),
                        fmaxf(fminf(0.f,fminf(low,high)-q),delta));
        }
        p[c-1]=(uint8_t)clampi(p[c-1]+lx_round(mix*delta),0,255);
    }
}
// The wide plateau detector above deliberately avoids opposing edges. Thin strokes
// often have two within 9 px. Confirm the shorter transition on three parallel
// tracks, use only its luma, then bound the change by the measured endpoints.
// Source guide rows are immutable, including at worker boundaries.
static inline int lx_stroke(const uint8_t *p,LxArea **row,int x,float amount,const LuxBand *img,int y) {
    const int gx=row[0][x+2].v[0]-row[0][x-2].v[0];
    const int gy=row[2][x].v[0]-row[-2][x].v[0];
    const int energy=gx*gx+gy*gy;
    if(energy<175*175) return 0;
    const float inv=1.f/sqrtf((float)energy);
    const float nx=gx*inv,ny=gy*inv;
    const int ax=lx_round(nx*3.f), ay=lx_round(ny*3.f);
    const int tx=lx_round(-ny*2.f), ty=lx_round(nx*2.f);
    LxStrip lo=lx_strip(row,x-ax,-ay,tx,ty), hi=lx_strip(row,x+ax,ay,tx,ty);
    const float a=lx_avg(lo,0),b=lx_avg(hi,0),span=b-a;
    if(span<9.f) return 0;
    const int support=fminf(hi.a->v[0]-lo.a->v[0],hi.b->v[0]-lo.b->v[0]);
    if(support<span*8.f) return 0;
    const float center=row[0][x].v[0]*.04f;
    const float phase=(center-a)/span;
    if(phase<=.025f || phase>=.975f) return 0;
    const float mid=.5f*(a+b);
    const float luma=(54*p[0]+183*p[1]+19*p[2])*(1.f/256.f);
    // Compare the centre to the wider neighbourhood to reject a linear ramp.
    float wide=(row[-2*ay][x-2*ax].v[0]-row[2*ay][x+2*ax].v[0])*(-.04f);
    // A broad, isolated step with visible plateaus is better served by the
    // original long-range detector and its stronger multi-frame support.
    if(wide>56.f && wide>=.94f*span) return 0;
    const float shape=lx_ramp((1.85f-wide/span)*1.8f);
    const float coherence=lx_ramp((support/(25.f*span)-.32f)*2.1f);
    float confidence=shape*coherence*lx_ramp((span-9.f)/12.f);
    if(confidence<.08f) return 0;
    if(img->map){
        LuxWeights z=lx_weight19(img,x-LX_R,y,nx,ny);
        confidence*=1.f+.25f*z.edge-.48f*z.noise*(1.f-z.edge);
    }
    const float diff=luma-mid;
    if(diff*(center-mid)<0.f) return 0;
    const float room=diff>0.f? b-luma:luma-a;
    if(room<=0.f) return 0;
    // Gentle knee. Avoid amplifying high-frequency grain or drawing haloes.
    const float lift=(.32f*diff+1.68f*(center-mid))*confidence*(2.3f*amount/(.65f+amount));
    const float limit=fminf(room,fminf(span*.27f,18.f));
    return lx_round(fminf(limit,fmaxf(-limit,lift)));
}
static void lx_contours(LuxBand *img){
    int w=img->w,h=img->h,pitch=w+2*LX_R;
    LxArea *row[LX_ROWS],*mem=(LxArea*)img->work;
    for(int k=0;k<LX_ROWS;k++) {
        row[k]=mem+k*pitch;
        lx_area_row(img,clampi(k-LX_R,0,h-1),row[k]);
    }
    for(int y=0;y<h;y++){
        uint8_t *p=lux_at(img,y);
        for(int x=LX_R;x<LX_R+w;x++,p+=4) {
            float strength=img->sharp;
            if(!img->map && img->reference && img->reference->reserved==LX_REF_EXT)
                strength*=1.f-.26f*lx_uncertainty(img->reference,x-LX_R,img->firstY+y);
            const int fine=lx_stroke(p,row+LX_R,x,strength,img,y);
            if(fine){
                const int down=-((int)fminf(p[0],fminf(p[1],p[2])));
                const int up=255-(int)fmaxf(p[0],fmaxf(p[1],p[2]));
                int delta=clampi(fine,down,up);
                for(int c=0;c<3;c++)p[c]=(uint8_t)(p[c]+delta);
            } else lx_border(p,row+LX_R,x,strength,img,y);
        }
        if(y+1==h)break;
        LxArea *old=row[0];
        for(int k=1;k<LX_ROWS;k++)row[k-1]=row[k];
        row[LX_ROWS-1]=old;
        if(y+1+LX_R<h)lx_area_row(img,y+1+LX_R,old);
        else memcpy(old,row[LX_ROWS-2],(size_t)pitch*sizeof(LxArea));
    }
}

// Lab variant with orientation protection for isoluminant colour texture.
// 7x7 support. The exponential is tabulated in steps of 1/128. Chroma only.
typedef struct { float y,u,v; } LxColour;
static void lx_colour_row(LxColour *dst,const uint8_t *p,int w){
    for(int x=0;x<w;x++,p+=4)dst[x+4]=(LxColour){.2126f*p[0]+.7152f*p[1]+.0722f*p[2],
        (float)p[0]-p[1],(float)p[2]-p[1]};
    for(int x=0;x<4;x++){ dst[x]=dst[4];dst[w+4+x]=dst[w+3]; }
}
// Average four neighbours along a possible narrow stripe. Excluding the
// centre keeps an isolated speck from voting for its own survival.
static inline float lx_stripe(LxColour **row, int x, int dx, int dy) {
    float u[3] = {0}, v[3] = {0};
    for (int k = -1; k <= 1; k++) {
        for (int i = 1; i <= 2; i++) {
            const LxColour a = row[4 + dy * i + dx * k][x + dx * i - dy * k];
            const LxColour b = row[4 - dy * i + dx * k][x - dx * i - dy * k];
            u[k + 1] += a.u + b.u;
            v[k + 1] += a.v + b.v;
        }
    }
    float du = (u[2] - u[0]) * .25f, dv = (v[2] - v[0]) * .25f;
    float cu = (2 * u[1] - u[0] - u[2]) * .125f, cv = (2 * v[1] - v[0] - v[2]) * .125f;
    return fmaxf(du * du + dv * dv, cu * cu + cv * cv);
}

// Shared by the scalar and four-lane kernels. The RAW guide is optional.
static inline void lx_colour_pixel(LuxBand *img, uint8_t *p, LxColour **row, int x, int y, float xx, float xy,
                                   float yy, float ws, float us, float vs) {
    LxColour t = row[4][x];
    float orient = sqrtf((xx - yy) * (xx - yy) + 4.f * xy * xy) / (xx + yy + 25.f);
    // Strengthen the estimate only with substantial local support.
    // Tensor energy is already available from the direction test.
    // Flat colour, coherent edges and isolated colour accents get
    // little or no extra blend. Never extrapolate past the mean.
    float flat = lx_ramp((.55f - orient) * 4.f);
    float support = lx_ramp((ws - 4.f) * .10f);
    float grain = lx_ramp((xx + yy - 115.f) * (1.f / 1020.f));
    // When the user disables adaptive RAW in LK-R, keep the old
    // coefficients and even the order of the floating-point operations.
    const int classic = img->experiments & LX_CLASSIC;
    float adapt = classic ? 0.f : flat * support * grain;
    float direction = 1.f - .95f * lx_unit((orient - .40f) / .38f);
    float oldBlend = .85f * direction / ws;
    float conf = .85f;
    float protect = 1.f;
    // A dot or tight bend has no single orientation. Keep a crisp
    // chroma step when at least two neighbors agree on its far side.
    if (img->experiments & LX_SHADOW) {
        const LxColour *nb[4] = {row[4] + x - 1, row[4] + x + 1, row[3] + x, row[5] + x};
        float first = 0.f, second = 0.f;
        for (int k = 0; k < 4; k++) {
            float a = nb[k]->u - t.u, b = nb[k]->v - t.v;
            float d = a * a + b * b;
            second = fmaxf(second, fminf(first, d));
            first = fmaxf(first, d);
        }
        protect = 1.f - .90f * lx_ramp((second - 180.f) / 220.f);
    }
    oldBlend *= protect;
    if (img->map) {
        LuxWeights z = lx_weight19(img, x - 4, y, 0, 0);
        float quiet = lx_unit((.52f - orient) * 3.f);
        float factor = 1.f + .17f * quiet * z.noise - .48f * z.protect - .19f * z.edge;
        conf *= factor;
        oldBlend *= factor;
        adapt *= lx_unit(1.f - 2.f * z.protect - 1.6f * z.edge);
    } else if (img->reference && img->reference->reserved == LX_REF_EXT && orient < .4f) {
        float k = lx_uncertainty(img->reference, x - 4, img->firstY + y);
        conf *= 1.f + .15f * k;
        oldBlend *= 1.f + .15f * k;
    }
    // Distinguish a coherent colour-only line from random grain. Scale
    // the evidence floor with the chroma gradient energy in this window.
    if (adapt > 0.f) {
        protect += (1.f - protect) * .65f * adapt * lx_ramp((xx + yy - 4000.f) / 9000.f);
        float shape = fmaxf(lx_stripe(row, x, 1, 0), lx_stripe(row, x, 0, 1));
        shape = fmaxf(shape, fmaxf(lx_stripe(row, x, 1, 1), lx_stripe(row, x, 1, -1)));
        float floor = 19.f + (xx + yy) * .0085f;
        protect *= 1.f - .70f * lx_ramp((shape - floor) / floor);
    }
    conf += fminf(.145f, fmaxf(0.f, .995f - conf)) * adapt;
    float blend = classic ? oldBlend : conf * direction * protect / ws;
    float u = us * blend, v = vs * blend, g = -.2126f * u - .0722f * v;
    float d[3] = {g + u, g, g + v}, scale = 1.f;
    for (int c = 0; c < 3; c++) {
        if (d[c] > 255 - p[c])
            scale = fminf(scale, (255 - p[c]) / d[c]);
        if (d[c] < -p[c])
            scale = fminf(scale, -p[c] / d[c]);
    }
    // Independent rounding of three RGB deltas may discard both small
    // opponent corrections. Quantize the two colour differences together
    // only if the resulting luminance error stays below a quarter code.
    if (!classic && protect > .85f && orient < .45f && ws > 6.f && scale == 1.f) {
        int ru = lx_round(u), rv = lx_round(v);
        float offset = -.2126f * ru - .0722f * rv;
        int dg = lx_round(offset), r = p[0] + ru + dg, m = p[1] + dg, b = p[2] + rv + dg;
        if (fabsf(dg - offset) <= .24f && (unsigned)(r | m | b) < 256) {
            p[0] = (uint8_t)r;
            p[1] = (uint8_t)m;
            p[2] = (uint8_t)b;
            return;
        }
    }
    for (int c = 0; c < 3; c++)
        p[c] = (uint8_t)clampi(p[c] + lx_round(d[c] * scale), 0, 255);
}

static void lx_colour_scalar(LuxBand *img) {
    const int w = img->w, h = img->h, pitch = w + 8;
    LxColour *row[9], *mem = (LxColour *)img->work;
    float lut[1537];
    for (int i = 0; i <= 1536; i++)
        lut[i] = expf(-i * (1.f / 128.f));
    for (int i = 0; i < 9; i++) {
        row[i] = mem + i * pitch;
        lx_colour_row(row[i], lux_at(img, clampi(i - 4, 0, h - 1)), w);
    }
    for (int y = 0; y < h; y++) {
        uint8_t *p = lux_at(img, y);
        for (int x = 4; x < w + 4; x++, p += 4) {
            LxColour t = row[4][x];
            float dx = (row[4][x + 2].y - row[4][x - 2].y) * .25f, dy = (row[6][x].y - row[2][x].y) * .25f;
            float dir = .65f / (25.f + dx * dx + dy * dy);
            float xx = 0.f, xy = 0.f, yy = 0.f, ws = 0.f, us = 0.f, vs = 0.f;
            for (int j = -3; j <= 3; j++) {
                LxColour *a = row[4 + j] + x, *up = row[3 + j] + x, *down = row[5 + j] + x;
                for (int i = -3; i <= 3; i++) {
                    float ux = a[i + 1].u - a[i - 1].u, uy = down[i].u - up[i].u;
                    float vx = a[i + 1].v - a[i - 1].v, vy = down[i].v - up[i].v;
                    xx += ux * ux + vx * vx;
                    yy += uy * uy + vy * vy;
                    xy += ux * uy + vx * vy;
                    float du = a[i].u - t.u, dv = a[i].v - t.v, dl = a[i].y - t.y, cross = dx * i + dy * j;
                    float energy = .095f * (i * i + j * j) + dir * cross * cross + .011f * dl * dl +
                                   .0034f * (du * du + dv * dv);
                    float k = energy > 12.f ? 0.f : lut[(int)(128.f * energy + .5f)];
                    ws += k;
                    us += k * du;
                    vs += k * dv;
                }
            }
            lx_colour_pixel(img, p, row, x, y, xx, xy, yy, ws, us, vs);
        }
        if (y + 1 == h)
            break;
        LxColour *old = row[0];
        for (int k = 1; k < 9; k++)
            row[k - 1] = row[k];
        row[8] = old;
        if (y + 5 < h)
            lx_colour_row(old, lux_at(img, y + 5), w);
        else
            memcpy(old, row[7], (size_t)pitch * sizeof(LxColour));
    }
}

// Nine immutable source rows, deinterleaved to allow unaligned loads of
// adjacent pixels. The inner 7 x 7 reduction keeps scalar accumulation order.
// Four pixels per vector on ARM64. Odd widths use the exact same scalar policy.
#if (defined(__clang__) || (defined(__GNUC__) && __GNUC__ >= 9)) && !defined(LX_SCALAR_ONLY)
#define LX_COLOUR_PLANAR 1
typedef float LxFloat4 __attribute__((vector_size(16)));
typedef int LxInt4 __attribute__((vector_size(16)));
static inline LxFloat4 lx_load4(const float *p) {
    LxFloat4 a;
    memcpy(&a, p, sizeof(a));
    return a;
}
static inline LxFloat4 lx_splat(float a) {
    return (LxFloat4){a, a, a, a};
}
static void lx_planes(float *p, int stride, LxColour *row) {
    for (int i = 0; i < stride; i++) {
        p[i] = row[i].y;
        p[i + stride] = row[i].u;
        p[i + 2 * stride] = row[i].v;
    }
}
// A vertical seven-sample sum can be reused by seven horizontal windows.
// Differences in the opponent planes are integral, so all column sums and
// practical tensor sums are exact in float. Repeat the scalar reduction in
// the exceptional range where the sum could round in a different order.
static void lx_columns(float *__restrict sums, float **d, int pitch) {
    for (int x = 1; x < pitch - 1; x++) {
        float xx = 0, xy = 0, yy = 0;
        for (int j = 1; j <= 7; j++) {
            const int m = pitch + x, n = m + pitch;
            float ux = d[j][m + 1] - d[j][m - 1], uy = d[j + 1][m] - d[j - 1][m];
            float vx = d[j][n + 1] - d[j][n - 1], vy = d[j + 1][n] - d[j - 1][n];
            xx += ux * ux + vx * vx;
            yy += uy * uy + vy * vy;
            xy += ux * uy + vx * vy;
        }
        sums[x] = xx;
        sums[x + pitch] = xy;
        sums[x + 2 * pitch] = yy;
    }
}
static inline LxFloat4 lx_across(const float *s) {
    LxFloat4 k = lx_load4(s - 3);
    for (int i = -2; i <= 3; i++)
        k += lx_load4(s + i);
    return k;
}
static void lx_wide_tensor(LxColour **row, int x, float *xx, float *xy, float *yy) {
    *xx = *xy = *yy = 0.f;
    for (int j = 1; j <= 7; j++)
        for (int i = x - 3; i <= x + 3; i++) {
            float ux = row[j][i + 1].u - row[j][i - 1].u, uy = row[j + 1][i].u - row[j - 1][i].u;
            float vx = row[j][i + 1].v - row[j][i - 1].v, vy = row[j + 1][i].v - row[j - 1][i].v;
            *xx += ux * ux + vx * vx;
            *yy += uy * uy + vy * vy;
            *xy += ux * uy + vx * vy;
        }
}
static void lx_colour(LuxBand *img) {
    if (img->w % 4) {
        lx_colour_scalar(img);
        return;
    }
    const int w = img->w, h = img->h, pitch = w + 8;
    LxColour *row[9], *mem = (LxColour *)img->work;
    // The zero sentinel replaces the scalar branch for distant samples.
    float lut[1538];
    lut[1537] = 0;
    for (int i = 0; i <= 1536; i++)
        lut[i] = expf(-i * (1.f / 128.f));
    for (int i = 0; i < 9; i++) {
        row[i] = mem + i * pitch;
        lx_colour_row(row[i], lux_at(img, clampi(i - 4, 0, h - 1)), w);
    }

    float *buf = (float *)(mem + 9 * pitch), *d[9];
    for (int j = 0; j < 9; j++) {
        d[j] = buf + j * pitch * 3;
        lx_planes(d[j], pitch, row[j]);
    }
    for (int y = 0; y < h; y++) {
        uint8_t *p = lux_at(img, y);
        float *sums = buf + 9 * pitch * 3;
        lx_columns(sums, d, pitch);
        for (int x0 = 4; x0 < w + 4; x0 += 4) {
            LxFloat4 ty = lx_load4(d[4] + x0), tu = lx_load4(d[4] + pitch + x0),
                     tv = lx_load4(d[4] + 2 * pitch + x0);
            LxFloat4 dx = (lx_load4(d[4] + x0 + 2) - lx_load4(d[4] + x0 - 2)) * lx_splat(.25f),
                     dy = (lx_load4(d[6] + x0) - lx_load4(d[2] + x0)) * lx_splat(.25f);
            LxFloat4 dir = lx_splat(.65f) / (lx_splat(25.f) + dx * dx + dy * dy);
            LxFloat4 W = {0}, U = {0}, V = {0};
            for (int j = -3; j <= 3; j++) {
                float *a = d[4 + j] + x0;
                for (int i = -3; i <= 3; i++) {
                    int m = pitch + i, n = m + pitch;
                    LxFloat4 du = lx_load4(a + m) - tu, dv = lx_load4(a + n) - tv, dl = lx_load4(a + i) - ty,
                             cross = dx * lx_splat(i) + dy * lx_splat(j);
                    LxFloat4 energy = lx_splat(.095f * (i * i + j * j)) + dir * cross * cross +
                                      lx_splat(.011f) * dl * dl + lx_splat(.0034f) * (du * du + dv * dv);
                    LxInt4 ix = __builtin_convertvector(lx_splat(128.f) * energy + lx_splat(.5f), LxInt4);
                    LxInt4 mask = energy > lx_splat(12.f);
                    ix = (ix & ~mask) | (mask & (LxInt4){1537, 1537, 1537, 1537});
                    LxFloat4 k = (LxFloat4){lut[ix[0]], lut[ix[1]], lut[ix[2]], lut[ix[3]]};
                    W += k;
                    U += k * du;
                    V += k * dv;
                }
            }
            LxFloat4 X = lx_across(sums + x0), A = lx_across(sums + pitch + x0),
                     Y = lx_across(sums + 2 * pitch + x0);
            for (int lane = 0; lane < 4; lane++, p += 4) {
                float xx = X[lane], xy = A[lane], yy = Y[lane];
                if (xx >= 16777216.f || yy >= 16777216.f)
                    lx_wide_tensor(row, x0 + lane, &xx, &xy, &yy);
                lx_colour_pixel(img, p, row, x0 + lane, y, xx, xy, yy, W[lane], U[lane], V[lane]);
            }
        }
        float *tmp = d[0];
        for (int j = 1; j < 9; j++)
            d[j - 1] = d[j];
        d[8] = tmp;
        if (y + 1 == h)
            break;
        LxColour *old = row[0];
        for (int k = 1; k < 9; k++)
            row[k - 1] = row[k];
        row[8] = old;
        if (y + 5 < h)
            lx_colour_row(old, lux_at(img, y + 5), w);
        else
            memcpy(old, row[7], (size_t)pitch * sizeof(LxColour));
        lx_planes(d[8], pitch, row[8]);
    }
}

#else
#define LX_COLOUR_PLANAR 0
#define lx_colour lx_colour_scalar
#endif
