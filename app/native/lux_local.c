// SPDX-License-Identifier: GPL-3.0-or-later
// Optional post-LK-R filter. No change to LK-R, white balance or tone mapping.
// Only the small grid of weights and five unfiltered scanlines are retained.
#include <stddef.h>
#include <stdint.h>
#include <math.h>
#include <stdlib.h>
#include <string.h>
#ifdef __ANDROID__
#include <jni.h>
#endif

static inline float sat(float x) { return x<0 ? 0.f : x>1 ? 1.f : x; }
static inline float lum(const float *p) { return .25f*(p[0]+2*p[1]+p[2]); }

// A conservative motion veto. Test small, Bayer-balanced areas of the actual
// equal-exposure inputs. Motion may veto filtering but never mixes input pixels.
static float agreement(const uint16_t *const *src,int n,int stride,int x,int y,float variance) {
    float first=0,agree=0;
    for(int k=0;k<n;k++){
        unsigned total=0;
        for(int j=0;j<4;j++){
            const uint16_t *p=src[k]+(size_t)(y+j)*stride+x;
            total+=p[0]+p[1]+p[2]+p[3];
        }
        float avg=(float)total/16;
        if(!k) first=avg;
        else {
            const float d=first-avg;
            agree+=sat(1.5f-d*d/(variance+1.e-7f));
        }
    }
    return sat((agree/(n-1)-.5f)*2.5f);
}

static float confidence(const float *rgb, int w,int x,int y,float a,float b,int n,int step) {
    // Residual variance, plus two lags to distinguish faint repeated texture
    // from noise. Never bridge saturated or high-contrast boundaries.
    float yy[16][16];
    float sum[3]={0}, power=0,mean=0;
    const float *origin=rgb+3*((size_t)(y-8)*w+x-8);
    for(int j=0;j<16;j++){
        const float *p=origin+3*w*j;
        for(int i=0;i<16;i++,p+=3){
            float g=lum(p);
            if(!(g>-.025f && g<.48f)) return 0;
            yy[j][i]=g;
            mean+=g;
            for(int c=0;c<3;c++){sum[c]+=p[c];power+=p[c]*p[c];}
        }
    }
    mean/=256;
    const float noise=a*fmaxf(0,mean)+b;
    if(noise<1.e-10f || !isfinite(noise)) return 0;
    float variance=0;
    for(int c=0;c<3;c++) variance+=sum[c]*sum[c];
    variance=fmaxf(0,(power-variance/256)/(3*256));
    float cap= step==1 ? .044f+.31f/sqrtf((float)n) : .075f+.47f*fmaxf(0,1.f/n-1.f/6);
    float flat=sat((cap-variance/noise)/(.32f*cap));
    if(flat<=0) return 0;
    float pwr=0,horiz=0,vert=0,diag=0,back=0;
    int d=step*2+1;
    for(int j=0;j<16-d;j++) for(int i=0;i<16-d;i++){
        float p=yy[j][i]-mean,q=yy[j][i+d]-mean;
        float r=yy[j+d][i]-mean,s=yy[j+d][i+d]-mean;
        pwr+=p*p+q*q+r*r+s*s;
        horiz+=p*q+r*s; vert+=p*r+s*q; diag+=p*s; back+=q*r;
    }
    float repeat=fmaxf(2*fmaxf(fabsf(horiz),fabsf(vert)),4*fmaxf(fabsf(diag),fabsf(back)))/(pwr+1.e-10f);
    return flat*sat((.31f-repeat)*8.f)*sat((.38f-mean)*4.f);
}

int lux_local(float *rgb,int w,int h,float a,float b,float strength,const uint16_t *const *src,
              int n,int sw,int sh,int ox,int oy,int cw,int ch,float black,float white){
    if (!rgb||!src||w<24||h<24||w>32768||h>32768||sw<8||sh<8||sw>32768||sh>32768||
        ox<0||oy<0||cw<8||ch<8||cw>sw||ch>sh||ox>sw-cw||oy>sh-ch||n<2||n>59||
        !isfinite(a+b+black+white+strength)||white<=black||a<0||b<0||a+b<=0||strength<=0) return 0;
    for(int k=0;k<n;k++) if(!src[k]) return 0;
    int nx=(w+7)/8+1,ny=(h+7)/8+1;
    const int d=(w>cw)?2:1;
    float *grid=calloc((size_t)nx*ny,sizeof(float));
    const size_t row=(size_t)w*3;
    float *lines=malloc(sizeof(float)*row*5);
    if(!grid||!lines){ free(grid);free(lines);return 0; }
    // Spend more of the existing confidence mask on noisy, flat shadows.
    // The sigma is relative to a 3% patch, using the merge's measured model.
    float sigma=sqrtf(.03f*a+b)/.03f;
    float scale=(.26f+.18f*sat((sigma-.06f)/.22f))*sat(strength/.6f)*(.75f+.25f*sat(12.f/n));
    // Two or three native-resolution frames give weak evidence for fine texture.
    if(d==1 && n<6) scale*=.28f+.18f*(n-2);
    for(int j=1;j*8<=h-8;j++) for(int i=1;i*8<=w-8;i++){
        int x=i*8,y=j*8;
        float flat=confidence(rgb,w,x,y,a,b,n,d);
        if(flat<=0) continue;
        int sx=((ox+x*cw/w)-2)&~1, sy=((oy+y*ch/h)-2)&~1;
        if(sx<0||sy<0||sx>sw-4||sy>sh-4) continue;
        float noise=(a*fmaxf(0,lum(rgb+3*((size_t)y*w+x)))+b)*(white-black)*(white-black);
        grid[j*nx+i]=flat*scale*agreement(src,n,sw,sx,sy,noise);
    }
    for(int j=0;j<h;j++){
        memcpy(lines+(j%5)*row,rgb+j*row,sizeof(float)*row);
        if(j<2*d) continue;
        int y=j-d;
        const float *mid=lines+(y%5)*row;
        const float *up=lines+((y-d)%5)*row,*down=lines+(j%5)*row;
        float *out=rgb+y*row;
        const float *g=grid+nx*(y/8);
        const float fy=(y%8)*.125f;
        for(int x=d;x<w-d;x++){
            int i=x/8,k=3*x;
            float fx=(x%8)*.125f;
            float t=(1-fy)*((1-fx)*g[i]+fx*g[i+1])+fy*((1-fx)*g[i+nx]+fx*g[i+nx+1]);
            if(!(t>0)) continue;
            const float l=lum(mid+k),f=a*fmaxf(l,0)+b;
            float delta[3],e=0;
            for(int c=0;c<3;c++){
                int r=k+c;
                float z=(mid[r-3*d]+mid[r+3*d]+up[r]+down[r])*.25f-mid[r];
                delta[c]=z;
                e+=z*z;
            }
            if(!(l>-.015f && l<.4f && f>0 && isfinite(e)) || mid[k]>=.85f || mid[k+1]>=.85f || mid[k+2]>=.85f) continue;
            t*=sat(1.7f-e/(2.f*f));
            for(int c=0;c<3;c++) out[k+c]+=delta[c]*t;
        }
    }
    free(grid);free(lines);return 1;
}

#ifdef __ANDROID__
JNIEXPORT jboolean JNICALL Java_com_matthew_rawlens_X9uResidual_nativeAdaptive(
 JNIEnv *env,jclass type,jobject buffer,jint w,jint h,jfloat a,jfloat b,jfloat strength,
 jobjectArray frames,jint sw,jint sh,jintArray crop,jfloat black,jfloat white){
    (void)type;
    if(!buffer||!frames||w<1||h<1||w>32768||h>32768||sw<1||sh<1||sw>32768||sh>32768||
       (*env)->GetDirectBufferCapacity(env,buffer)<(jlong)w*h*12) return JNI_FALSE;
    float *rgb=(*env)->GetDirectBufferAddress(env,buffer);
    int n=(*env)->GetArrayLength(env,frames);
    if(n<2||n>59) return JNI_FALSE;
    const uint16_t *src[59];
    for(int i=0;i<n;i++){
        jobject p=(*env)->GetObjectArrayElement(env,frames,i);
        if(!p||(*env)->GetDirectBufferCapacity(env,p)<(jlong)sw*sh*2) return JNI_FALSE;
        src[i]=(*env)->GetDirectBufferAddress(env,p);
        (*env)->DeleteLocalRef(env,p);
    }
    jint rect[4]={0,0,sw,sh};
    if(crop){
        if((*env)->GetArrayLength(env,crop)!=4) return JNI_FALSE;
        (*env)->GetIntArrayRegion(env,crop,0,4,rect);
    }
    return lux_local(rgb,w,h,a,b,strength,src,n,sw,sh,rect[0],rect[1],rect[2],rect[3],black,white)?JNI_TRUE:JNI_FALSE;
}
#endif
