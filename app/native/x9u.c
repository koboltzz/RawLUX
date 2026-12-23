// SPDX-License-Identifier: GPL-3.0-or-later
// X9U modification, 2026-12-22. Camera-linear post-filter for the LK-R output.
// No full-resolution copy: 12 float4 rows per worker plus shared halos. All guidance comes
// from the original output, never from previously filtered neighbours.
#include <stddef.h>
#include <stdint.h>
#include <stdlib.h>
#include <math.h>
#include <pthread.h>
#include <string.h>
#ifdef __ANDROID__
#include <jni.h>
#endif

typedef float v4 __attribute__((vector_size(16)));
enum { R = 5, D = 2*R+1 };
static inline float sat(float x) { return x < 0.f ? 0.f : x > 1.f ? 1.f : x; }
static inline float norm(float x, float y, float z) { return (x*x+y*y+z*z)*(1.0f/3.0f); }
static inline float uv_energy(v4 d, float wr, float wb) {
    const float u=d[0]*wr-d[1], v=d[2]*wb-d[1];
    return .5f*(u*u+v*v);
}
static inline v4 pixel(const float *p) {
    // Limit only the statistics, never the RGB radiance. Keep halo around a bad pixel out.
    if (!isfinite(p[0]+p[1]+p[2])) return (v4){0.f,0.f,0.f,100.f};
    // Retain the sign of shadow samples to avoid lifting blacks.
    float a=p[0], b=p[1], c=p[2];
    if (a<-.125f || b<-.125f || c<-.125f || a>1.f || b>1.f || c>1.f)
        return (v4){0.f,0.f,0.f,100.f};
    return (v4){a,b,c,norm(a,b,c)};
}

typedef struct {
    float *rgb, *before, *after;
    int w, first, end;
    float a, b, amount, chroma, wr, wb;
    v4 *rows;
} Band;

static void *process_band(void *arg) {
    Band *band=arg;
    const int w=band->w;
    const float a=band->a, b=band->b, amount=band->amount, chroma=band->chroma;
    const float wr=band->wr, wb=band->wb;
    const float invR=1.f/wr, invB=1.f/wb, gain=.5f*(wr*wr+wb*wb);
    float *rgb=band->rgb;
    v4 *rows=band->rows;
    v4 *col=rows+(size_t)w*D;
    for (int j=band->first-R;j<band->end+R;j++) {
        const float *src=rgb+(size_t)w*j*3;
        if (band->before && j<band->first+R)
            src=band->before+(size_t)(j-band->first+R)*w*3;
        if (band->after && j>=band->end-R)
            src=band->after+(size_t)(j-band->end+R)*w*3;
        v4 *old=rows+(j%D)*w;
        for (int x=0;x<w;x++) {
            const v4 now=pixel(src+3*x);
            col[x]+=now-old[x];
            old[x]=now;
        }
        if (j<band->first+R) continue;
        // Rebase periodically to prevent rounding drift across large highlight transitions.
        if (j%64==0) {
            for (int x=0;x<w;x++) {
                v4 s={0};
                for(int k=0;k<D;k++) s+=rows[k*w+x];
                col[x]=s;
            }
        }
        const int cy=j-R;
        float *dst=rgb+(size_t)w*cy*3;
        v4 sum={0};
        for (int x=R;x<w-R;x++) {
            if ((x-R)%64==0) {
                sum=(v4){0};
                for(int k=x-R;k<=x+R;k++) sum+=col[k];
            } else sum+=col[x+R]-col[x-R-1];
            const v4 m=sum*(1.f/(D*D));
            const float var=m[3]-norm(m[0],m[1],m[2]);
            const float level=(m[0]+m[1]+m[2])*(1.f/3);
            // a*x+b is the LK-R single-frame variance fit. The residual after fusion
            // is much smaller. Reduce the blend to zero at textured or coloured edges.
            const float cap=.004f+.06f*level;
            const float noise=a*level+b;
            const float floorVar=noise < cap*cap*8.f ? noise : cap*cap*8.f;
            int base=amount>0.f && floorVar>0.f && var < .22f*floorVar;
            if (!base && !(chroma>0.f && var<.015f)) continue;
            float *p=dst+3*x;
            float hi=p[0]>p[1]?p[0]:p[1];
            if(p[2]>hi) hi=p[2];
            if (hi>=.92f || !isfinite(p[0]+p[1]+p[2])) continue;
            if (base) {
                const float diff=norm(p[0]-m[0],p[1]-m[1],p[2]-m[2]);
                const float flat=sat((.22f-var/floorVar)/.15f);
                const float guard=sat((.72f-diff/floorVar)/.42f)*sat((.92f-hi)*10.f);
                const float t=amount*flat*flat*(3.f-2.f*flat)*guard;
                // Extra chroma cleanup along a constant-Y plane. Scale the local RGB
                // ratio to the pixel's luminance, so slight brightness changes and
                // constant-colour gradients are not softened further. Fade near black.
                const float ym=.2126f*m[0]+.7152f*m[1]+.0722f*m[2];
                const float yp=.2126f*p[0]+.7152f*p[1]+.0722f*p[2];
                const float strength=t<.40f?t:.40f;
                const float color=strength*sat((ym-.005f)*100.f);
                const float ratio=ym>.005f?yp/ym:1.f;
                for (int c=0;c<3;c++)
                    p[c]+=(m[c]-p[c])*t+(m[c]*ratio-p[c])*color;
            }
            // Extra high-ISO pass in WB-linear space. The vector (du,-(du+dv)/2,dv)
            // is orthogonal to the camera intensity weights (1,2,1). Retain tone,
            // suppress large hue changes and fade out in well-lit regions.
            if (chroma<=0.f || var>=.015f) continue;
            const float r=p[0]*wr, g=p[1], bl=p[2]*wb;
            const float yp=.25f*(r+2.f*g+bl);
            const float ym=.25f*(m[0]*wr+2.f*m[1]+m[2]*wb);
            if (yp<-.02f || yp>.46f || ym<-.01f || ym>.46f) continue;
            const float ratio=ym>.002f ? 2.f*sat(.5f*yp/ym) : 1.f;
            const float du=(m[0]*wr-ym)*ratio-(r-yp);
            const float dv=(m[2]*wb-ym)*ratio-(bl-yp);
            const float e=.5f*(du*du+dv*dv);
            const float n=gain*(a*(ym>0.f?ym:0.f)+b);
            const float limit=fminf(.00050f,.46f*n);
            if (limit<1e-12f) continue;
            const float edge=limit/(limit+e);
            // Detect sustained chromatic transitions independently of brightness.
            // Compare opposite strips, rejecting even an isoluminant red/blue edge.
            const v4 dx=(col[x+4]-col[x-4])*(1.f/D);
            const v4 *top=rows+((cy-4)%D)*w+x, *bot=rows+((cy+4)%D)*w+x;
            const v4 dy=((top[-4]-bot[-4])+(top[-2]-bot[-2])+(top[0]-bot[0])+
                         (top[2]-bot[2])+(top[4]-bot[4]))*.2f;
            const float grad=fmaxf(uv_energy(dx,wr,wb),uv_energy(dy,wr,wb));
            const float protect=sat((.00015f-grad)*10000.f);
            const float mix=chroma*edge*protect*sat((.46f-yp)*3.f)*sat((.92f-hi)*10.f);
            p[0]+=mix*du*invR;
            p[1]-=.5f*mix*(du+dv);
            p[2]+=mix*dv*invB;
        }
    }
    return NULL;
}

int x9u_process(float *rgb, size_t bytes, int w, int h, float a, float b, float amount,
                float chroma, float wr, float wb, int workers) {
    if (!rgb || w < D || h < D || w > 32768 || h > 32768 ||
        bytes < (size_t)w*h*3*sizeof(float) || !isfinite(a+b) ||
        a < 0 || b < 0 || a+b <= 0 || !isfinite(amount+chroma) ||
        amount<0.f || amount>.6f || chroma<0.f || chroma>1.f || amount+chroma<=0.f ||
        !isfinite(wr+wb) || wr<.1f || wb<.1f || wr>12.f || wb>12.f) return 0;
    int count=(h<256 || workers<2)?1:(workers>3?3:workers);
    Band bands[3]={0};
    pthread_t threads[3];
    int running[3]={0};
    const size_t haloBytes=(size_t)(2*R)*w*3*sizeof(float);
    int first=R;
    for (int i=0;i<count;i++) {
        // Start on a periodic column rebase, to keep identical results in every mode.
        int end=i==count-1?h-R:((h*(i+1)/count+R)/64)*64-R;
        bands[i]=(Band){rgb,i?bands[i-1].after:NULL,NULL,w,first,end,a,b,amount,chroma,wr,wb,NULL};
        Band *bnd=bands+i;
        bnd->rows=calloc((size_t)w*(D+1),sizeof(v4));
        if (i<count-1) bnd->after=malloc(haloBytes);
        if (!bnd->rows || (i<count-1 && !bnd->after)) {
            for(int j=0;j<=i;j++) { free(bands[j].rows); free(bands[j].after); }
            return count==1?0:x9u_process(rgb,bytes,w,h,a,b,amount,chroma,wr,wb,1);
        }
        // Snapshot both sides before any thread writes in place.
        if (bnd->after) memcpy(bnd->after,rgb+(size_t)(end-R)*w*3,haloBytes);
        first=end;
    }
    for (int i=1;i<count;i++)
        running[i]=pthread_create(&threads[i],NULL,process_band,&bands[i])==0;
    for (int i=0;i<count;i++) if (!running[i]) process_band(&bands[i]);
    for (int i=1;i<count;i++) if (running[i]) pthread_join(threads[i],NULL);
    for (int i=0;i<count;i++) { free(bands[i].rows); free(bands[i].after); }
    return 1;
}

int x9u_reduce(float *rgb, size_t bytes, int w, int h, float a, float b, float amount) {
    return x9u_process(rgb,bytes,w,h,a,b,amount,0.f,1.f,1.f,1);
}

#ifdef __ANDROID__
JNIEXPORT jboolean JNICALL Java_com_matthew_rawlens_X9uResidual_nativeReduce(
        JNIEnv *env, jclass type, jobject buf, jint w, jint h, jfloat a, jfloat b, jfloat amount,
        jfloat chroma, jfloat wr, jfloat wb, jint workers) {
    (void)type;
    if (!buf) return JNI_FALSE;
    jlong n=(*env)->GetDirectBufferCapacity(env,buf);
    if (n<=0) return JNI_FALSE;
    float *rgb=(float*)(*env)->GetDirectBufferAddress(env,buf);
    return x9u_process(rgb,(size_t)n,w,h,a,b,amount,chroma,wr,wb,workers)?JNI_TRUE:JNI_FALSE;
}
#endif
