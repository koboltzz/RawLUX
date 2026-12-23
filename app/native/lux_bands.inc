// SPDX-License-Identifier: GPL-3.0-or-later
// Allocate the largest of the three workspaces once per band. Either all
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
    return need;
}

static void *lux_worker(void *arg) {
    LuxBand *img=(LuxBand *)arg;
    if(img->base_amount>0) lucid_band(img);
    if(img->extra>0) lux_color(img);
    if(img->smooth>0 || img->sharp>0) lux_detail(img);
    return NULL;
}

// Returns the number of threads used, or zero on failure. All shared inputs
// are consumed before dispatch. Align stripe positions to both guide grids.
// NULL disables edge work independently of the live high-ISO color pass.
static int lux_run_controlled(uint8_t *rgba,int w,int h,size_t stride,float base,float extra,
            float smooth,float sharp,int requested,int live_lkr,int *edge_stats) {
    if(!rgba || w<1 || h<1 || w>32768 || h>32768 || stride<(size_t)w*4 ||
       stride>SIZE_MAX/(size_t)h || (size_t)w*h>160000000u ||
       !(base>=0 && base<=1 && extra>=0 && extra<=1 && smooth>=0 && smooth<=1 && sharp>=0 && sharp<=1)) return 0;
    if(base==0 && extra==0 && smooth==0 && sharp==0) return 1;
    // The full guide+interpolation radii are <=14 and <=36 source rows,
    // respectively. Add 6 for luma, then round up each radius to 8 rows.
    const float boost=live_lkr && extra>.75f ? (extra-.75f)*4.f : 0.f;
    const int halo=(base>0?16:0)+(extra>0?40:0)+(smooth>0 || sharp>0?8:0);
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
                .base_amount=base,.extra=extra,.smooth=smooth,.sharp=sharp,.boost=boost};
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
            // Inspect the four actual image sides, never a worker boundary.
            if(live_lkr && extra>0 && edge_stats) {
                edge_stats[1]=-1;
#ifdef __ANDROID__
                struct timespec begin,end;
                const int timed=clock_gettime(CLOCK_MONOTONIC,&begin)==0;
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
