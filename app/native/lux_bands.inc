// SPDX-License-Identifier: GPL-3.0-or-later
#include "lux_shadows.inc"
// Allocate the largest workspace once per band. Either all
// allocations succeed before the first write or a smaller team is tried.
static size_t lux_bytes(const LuxBand *img) {
    const int w=img->w,h=img->h;
    size_t need=0;
    if(img->base_amount>0)
        need=(size_t)((w+3)/4)*((h+3)/4)*(sizeof(Guide)+sizeof(UV))+2*img->bytes;
    if(img->extra>0) {
        size_t color=(size_t)((w+7)/8)*((h+7)/8)*sizeof(LuxCell);
        if(need<color) need=color;
    }
    if(img->smooth>0 || img->sharp>0) {
        const int n=13, pitch=w+n-1;
        size_t detail=lux_column_offset(pitch,n);
        if(img->smooth>0) detail+=(size_t)pitch*sizeof(LuxColumn);
        if(need<detail) need=detail;
    }
    if(img->experiments & LX_COLOUR) {
        size_t rows=(size_t)(w+8)*9*sizeof(LxColour);
        if(LX_COLOUR_PLANAR && w%4==0) rows+=(size_t)(w+8)*10*3*sizeof(float);
        if(need<rows)need=rows;
    }
    if(img->experiments & LX_CONTOURS) {
        size_t rows=(size_t)(w+2*LX_R)*LX_ROWS*sizeof(LxArea);
        if(need<rows)need=rows;
    }
    if(img->experiments & LX_SHADOW){
        size_t grid=(size_t)(w/4)*(h/4)*sizeof(LxPatch);
        if(need<grid)need=grid;
    }
    return need;
}

// Timing stays per job and per thread. Wall times of parallel bands
// overlap, so we report the longest band and the sum of *CPU* times.
static int64_t lx_clock(int thread){
#if defined(__ANDROID__) || (defined(CLOCK_MONOTONIC) && defined(CLOCK_THREAD_CPUTIME_ID))
    struct timespec t;
    if(!clock_gettime(thread ? CLOCK_THREAD_CPUTIME_ID : CLOCK_MONOTONIC,&t))
        return 1000000000LL*t.tv_sec+t.tv_nsec;
#else
    (void)thread;
#endif
    return -1;
}
static int64_t lx_diff(int64_t start,int64_t end){
    return start>=0 && end>=start ? end-start : -1;
}
static int lx_ms(int64_t ns){
    return ns<0 || ns/1000000>=INT32_MAX ? -1 : (int)((ns+500000)/1000000);
}

static void *lux_worker(void *arg) {
    LuxBand *img=(LuxBand *)arg;
    if(img->base_amount>0) lucid_band(img);
    if(img->extra>0) lux_color(img);
    if(img->experiments & LX_COLOUR){
        const int64_t wall=img->profiling?lx_clock(0):0,start=img->profiling?lx_clock(1):0;
        lx_colour(img);
        int64_t end=0;
        if(img->profiling) {
            end=lx_clock(1);
            img->colourCpuNs=lx_diff(start,end);
            img->colourWallNs=lx_diff(wall,lx_clock(0));
        }
        if(img->experiments & LX_SHADOW){
            lx_shadow_colour(img);
            if(img->profiling)img->shadowCpuNs=lx_diff(end,lx_clock(1));
        }
    }
    if(img->experiments & LX_CONTOURS){
        // Use the area transition instead of stacking it on B12 sharpening.
        if(img->smooth>0){
            float amount=img->sharp;
            img->sharp=0;
            lux_detail(img);
            img->sharp=amount;
        }
        lx_contours(img);
    }else if(img->smooth>0 || img->sharp>0) lux_detail(img);
    return NULL;
}

// Returns the number of threads used, or zero on failure. All shared inputs
// are consumed before dispatch. Align stripe positions to both guide grids.
// NULL disables edge work independently of the live high-ISO color pass.
static int lx_run_profiled(uint8_t *rgba,int w,int h,size_t stride,float base,float extra,
            float smooth,float sharp,int requested,int live_lkr,int *edge_stats,int flags,
            const void* guide,size_t bytes,int* totals,int *profile) {
    if(!rgba || w<1 || h<1 || w>32768 || h>32768 || stride<(size_t)w*4 ||
       stride>SIZE_MAX/(size_t)h || (size_t)w*h>160000000u ||
       !(base>=0 && base<=1 && extra>=0 && extra<=1 && smooth>=0 && smooth<=1 && sharp>=0 && sharp<=1)) return 0;
    flags &= (LX_COLOUR | LX_CONTOURS | LX_SHADOW | LX_CLASSIC);
    if(!(flags & LX_COLOUR))flags &= ~LX_CLASSIC;
    if(!(flags & LX_COLOUR))flags &= ~LX_SHADOW;
    if(sharp==0)flags &= ~LX_CONTOURS;
    const LuxReference* reference=lx_vote_open(guide,bytes,w,h);
    const int guided=lx_ready19(reference);
    if(!(flags&LX_SHADOW) && !guided)reference=NULL;
    if(lux_is19(reference) && !guided)reference=NULL;
    if(totals){totals[0]=reference?0:-1;totals[1]=totals[2]=0;}
    if(base==0 && extra==0 && smooth==0 && sharp==0 && flags==0) return 1;
    // The full guide+interpolation radii are <=14 and <=36 source rows,
    // respectively. Add 6 for luma, then round up each radius to 8 rows.
    const float boost=live_lkr && extra>.75f ? (extra-.75f)*4.f : 0.f;
    const int halo=(base>0?16:0)+(extra>0?40:0)+(smooth>0 || sharp>0?8:0)
        +((flags&LX_COLOUR)?8:0)+((flags&LX_SHADOW)?40:0)+((flags&LX_CONTOURS)?16:0);
    const size_t row=(size_t)w*4;
    enum { MAX_THREADS=4 };
    int limit=clampi(requested,1,MAX_THREADS);
    while(limit>1 && h<128*limit) --limit;
    for(int n=limit;n>=1;--n) {
        LuxBand bands[MAX_THREADS]={0};
        int ok=1;
        for(int i=0;i<n;++i) {
            const int start=(i*h/n)&~7;
            const int end=i+1==n?h:(((i+1)*h/n)&~7);
            const int top=i?halo:0, bottom=i+1<n?halo:0;
            LuxBand *b=bands+i;
            *b=(LuxBand){.base=rgba+start*stride,.stride=stride,.bytes=row,
                .w=w,.h=end-start+top+bottom,.top=top,.end=end-start+top,
                .profiling=profile!=NULL,.collect=totals!=NULL,
                .base_amount=base,.extra=extra,.smooth=smooth,.sharp=sharp,.boost=boost,.experiments=flags,.reference=reference,.firstY=start-top};
            if(guided){
                b->map=lux_support(reference);
                b->sx=reference->rawW/(8.f*w);b->sy=reference->rawH/(8.f*h);
                b->ox=.5f*b->sx-reference->dx*.125f-.5f;
                b->oy=.5f*b->sy-reference->dy*.125f-.5f;
            }
            const size_t need=lux_bytes(b);
            b->work=malloc(need+(top+bottom)*row);
            if(!b->work) { ok=0; break; }
            b->border=b->work+need;
            for(int j=0;j<top;j++) memcpy(b->border+j*row,rgba+(start-top+j)*stride,row);
            for(int j=0;j<bottom;j++) memcpy(b->border+(top+j)*row,rgba+(end+j)*stride,row);
        }
        int used=1;
        if(ok) {
            pthread_t threads[MAX_THREADS];
            int started[MAX_THREADS]={0};
            for(int i=1;i<n;i++) {
                started[i]=pthread_create(&threads[i],NULL,lux_worker,&bands[i])==0;
                used+=started[i];
            }
            lux_worker(&bands[0]);
            for(int i=1;i<n;i++) {
                if(started[i]) pthread_join(threads[i],NULL);
                else lux_worker(&bands[i]);
            }
        }
        for(int i=0;i<n;i++) free(bands[i].work);
        if(ok) {
            if(reference && totals)for(int i=0;i<n;++i){
                totals[0]+=bands[i].examined;totals[1]+=bands[i].protectedColor;totals[2]+=bands[i].confirmed;
            }
            if(profile && (flags & LX_COLOUR)) {
                int64_t cpu=0,wall=0,shadow=0;
                for(int i=0;i<n;i++){
                    if(cpu<0 || bands[i].colourCpuNs<0)cpu=-1;
                    else cpu+=bands[i].colourCpuNs;
                    if(wall<0 || bands[i].colourWallNs<0)wall=-1;
                    else if(wall<bands[i].colourWallNs)wall=bands[i].colourWallNs;
                    if(shadow<0 || bands[i].shadowCpuNs<0)shadow=-1;
                    else shadow+=bands[i].shadowCpuNs;
                }
                profile[0]=lx_ms(cpu);profile[1]=lx_ms(wall);profile[2]=lx_ms(shadow);
            }
            // Inspect the four actual image sides, never a worker boundary.
            if(live_lkr && extra>0 && edge_stats) {
                edge_stats[1]=-1;
#ifdef __ANDROID__
                struct timespec begin,end;
                const int timed=profile && clock_gettime(CLOCK_MONOTONIC,&begin)==0;
#endif
                edge_stats[0]=lux_rim(rgba,w,h,stride,extra);
#ifdef __ANDROID__
                if(timed && clock_gettime(CLOCK_MONOTONIC,&end)==0) {
                    const int64_t ns=(end.tv_sec-begin.tv_sec)*1000000000LL+end.tv_nsec-begin.tv_nsec;
                    if(ns>=0 && ns/1000<=INT32_MAX) edge_stats[1]=(int)(ns/1000);
                }
#endif
            }
            return used;
        }
    }
    return 0;
}

int lux_run_referenced(uint8_t *rgba,int w,int h,size_t stride,float base,float extra,
            float smooth,float sharp,int requested,int live_lkr,int *edge_stats,int flags,
            const void* guide,size_t bytes,int* totals) {
    return lx_run_profiled(rgba,w,h,stride,base,extra,smooth,sharp,requested,live_lkr,
                           edge_stats,flags,guide,bytes,totals,NULL);
}

int lux_run_experiments(uint8_t *rgba,int w,int h,size_t stride,float base,float extra,
            float smooth,float sharp,int requested,int live_lkr,int *edge_stats,int flags) {
    return lux_run_referenced(rgba,w,h,stride,base,extra,smooth,sharp,requested,live_lkr,edge_stats,flags,NULL,0,NULL);
}

static int lux_run_controlled(uint8_t *rgba,int w,int h,size_t stride,float base,float extra,
            float smooth,float sharp,int requested,int live_lkr,int *edge_stats) {
    return lux_run_experiments(rgba,w,h,stride,base,extra,smooth,sharp,requested,live_lkr,edge_stats,0);
}

// Regression helpers explicitly exercise both stages together.
int lux_run_photo(uint8_t *rgba,int w,int h,size_t stride,float base,float extra,
            float smooth,float sharp,int requested,int live_lkr) {
    int stats[2]={0};
    return lux_run_controlled(rgba,w,h,stride,base,extra,smooth,sharp,requested,live_lkr,stats);
}

int lux_run(uint8_t *rgba,int w,int h,size_t stride,float base,float extra,
            float smooth,float sharp,int requested) {
    return lux_run_photo(rgba,w,h,stride,base,extra,smooth,sharp,requested,1);
}

// Stable single-thread entry points for the desktop regression suite.
int lucid_finish(uint8_t *rgba,int w,int h,size_t stride,float amount) {
    return amount>0 && lux_run(rgba,w,h,stride,amount,0,0,0,1);
}
int lux_finish(uint8_t *rgba,int w,int h,size_t stride,float extra,float smooth,float sharp) {
    return lux_run(rgba,w,h,stride,0,extra,smooth,sharp,1);
}
