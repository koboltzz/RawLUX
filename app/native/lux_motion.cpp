// SPDX-License-Identifier: GPL-3.0-or-later
#include <jni.h>
#include "lux_motion.h"
namespace {
using namespace lux_motion;
template<class T> T* data(JNIEnv* env,jobject buffer,int64_t count) {
    if(!buffer||count<=0||env->GetDirectBufferCapacity(buffer)<count*int64_t(sizeof(T)))return nullptr;
    auto ptr=env->GetDirectBufferAddress(buffer);
    return uintptr_t(ptr)%alignof(T)?nullptr:static_cast<T*>(ptr);
}
}
extern "C" JNIEXPORT jint JNICALL Java_com_matthew_rawlens_LuxMotionNative_track(
    JNIEnv* env,jclass,jobject a,jobject b,jobject c,jint w,jint h,jint stride,jint bits,
    jint x,jint y,jint rw,jint rh,jfloat t1,jfloat t2,jobject grid,jintArray diagnostics) {
    try {
        auto plane=[&](jobject buffer) {
            auto ptr=data<uint8_t>(env,buffer,1);
            return Plane{ptr,ptr?size_t(env->GetDirectBufferCapacity(buffer)):0,w,h,stride,bits};
        };
        Plane p[]={plane(a),plane(b),plane(c)};
        auto out=data<Cell>(env,grid,int64_t(cells(rw))*cells(rh));
        int reason=1,scale=0;
        const int valid=track(p,x,y,rw,rh,t1,t2,out,diagnostics?&reason:nullptr,&scale);
        if(diagnostics && env->GetArrayLength(diagnostics)>=1) {
            const jint code=reason;
            env->SetIntArrayRegion(diagnostics,0,1,&code);
            if(env->GetArrayLength(diagnostics)>=2)env->SetIntArrayRegion(diagnostics,1,1,&scale);
        }
        return valid;
    } catch(...) {return -1;}
}
extern "C" JNIEXPORT jint JNICALL Java_com_matthew_rawlens_LuxMotionNative_support(
    JNIEnv* env,jclass,jobject a,jobject b,jint w,jint h,jint stride,jint bits,
    jint x,jint y,jint rw,jint rh,jfloat dt,jfloat ratio,jfloat black,jfloat white,jobject grid,jobject mask,jobject detail) {
    auto plane=[&](jobject buffer) {
        auto ptr=data<uint8_t>(env,buffer,1);
        return Plane{ptr,ptr?size_t(env->GetDirectBufferCapacity(buffer)):0,w,h,stride,bits};
    };
    const int64_t n=int64_t(cells(rw))*cells(rh);
    auto residual=data<int8_t>(env,detail,int64_t(rw/2)*(rh/2));
    if(detail&&!residual)return -1;
    return shortSupport(plane(a),plane(b),x,y,rw,rh,dt,ratio,black,white,
                        data<Cell>(env,grid,n),data<uint8_t>(env,mask,n),residual);
}
extern "C" JNIEXPORT jint JNICALL Java_com_matthew_rawlens_LuxMotionNative_restore(
    JNIEnv* env,jclass,jobject rgb,jint w,jint h,jobject grid,jint rw,jint rh,jobject mask,jobject detail) {
    if(w<128||h<128||w>32768||h>32768)return -1;
    try {
        const int64_t n=int64_t(cells(rw))*cells(rh);
        auto m=data<uint8_t>(env,mask,n);
        auto residual=data<int8_t>(env,detail,int64_t(rw/2)*(rh/2));
        if((mask&&!m)||(detail&&(!residual||!m)))return -1;
        return restore(data<float>(env,rgb,3LL*w*h),w,h,
            data<Cell>(env,grid,n),rw,rh,m,residual);
    } catch(...) {return -1;}
}
