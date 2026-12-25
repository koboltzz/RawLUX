// SPDX-License-Identifier: Apache-2.0
#pragma once
#include <algorithm>
#include <array>
#include <cmath>

namespace lkrl {
using LuxAffine = std::array<double, 6>;

// P maps absolute moving-grid coordinates to absolute reference coordinates.
// A large translation used to leave a strip with no samples along EVERY tile.
// Gather the moving window near the inverse-mapped reference centre. Shift
// only by complete Bayer cells. Keep subpixel residuals in the solver.
struct LuxWindow {
    int x, y;
    LuxAffine local;
    bool clipped = false;
};

inline LuxWindow LuxWindowFor(const LuxAffine& p, int x, int y, int n,
                              int w, int h, int overlap, bool follow) {
    int mx=x, my=y;
    bool clipped=false;
    const double det=p[0]*p[4]-p[1]*p[3];
    if (follow && det > .75 && det < 1.33 && std::abs(p[0]-1.)<.30 &&
        std::abs(p[4]-1.)<.30 && std::abs(p[3])<.36 && std::abs(p[1])<.36) {
        const double c=.5*(n-1), u=x+c-p[2], v=y+c-p[5];
        const double dx=(p[4]*u-p[1]*v)/det-c-x, dy=(p[0]*v-p[3]*u)/det-c-y;
        const double margin=std::max(2.,.375*overlap);
        if (std::isfinite(dx) && std::isfinite(dy) &&
            (std::abs(dx)>margin || std::abs(dy)>margin)) {
            auto axis=[&](int origin,double delta,int extent){
                const double desired=origin+2.*std::round(.5*delta);
                const double bounded=std::clamp(desired,0.,double((extent-n)&~1));
                if (std::abs(bounded-desired)>margin) clipped=true;
                return int(bounded);
            };
            mx=axis(x,dx,w);
            my=axis(y,dy,h);
        }
    }
    return {mx,my,{p[0],p[1],p[0]*mx+p[1]*my+p[2]-x,
                   p[3],p[4],p[3]*mx+p[4]*my+p[5]-y},clipped};
}

// Local LK in a flat region can reduce its residual by throwing almost
// everything out of view. Check its displacement at all four corners in
// the half-resolution LK space before accepting the fit.
inline bool LuxCredibleFit(const LuxAffine& seed, const LuxAffine& fit, int width) {
    const double det=fit[0]*fit[4]-fit[1]*fit[3];
    if (!(det>.75 && det<1.33)) return false;
    const double limit=std::max(10.,.15*width);
    for (int j:{0,width-1}) for(int i:{0,width-1}) for(int k:{0,3}) {
        const double diff=(fit[k]-seed[k])*i+(fit[k+1]-seed[k+1])*j+fit[k+2]-seed[k+2];
        if (!(std::abs(diff)<=limit)) return false;
    }
    return true;
}
}  // namespace lkrl
