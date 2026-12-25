// SPDX-License-Identifier: GPL-3.0-or-later
package com.matthew.rawlens

import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.*

/** RAWR NTRL technical transform. The original cube and its packing script are in validation/R1.1-B27.
 * Scene-linear AP1 -> DaVinci Wide Gamut / Intermediate -> encoded sRGB -> linear output.
 * The VF bake and the final shader use the same red-fastest tetrahedra. */
internal object LuxNtrl {
    val nodes: FloatArray by lazy {
        val bytes = requireNotNull(javaClass.getResourceAsStream("/lux/ntrl.bin")).use { it.readBytes() }
        check(bytes.size == 33 * 33 * 33 * 12)
        FloatArray(bytes.size / 4).also { ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer().get(it) }
    }
    // Grade in DaVinci Intermediate, then trim the display output. See the
    // RAWR grade.glsl attribution and compatibility notes in validation/R1.1-B28.
    private fun encode(x: Float) = if (x<=.00262409f) x*10.44426855f else (log2(x+.0075f)+7f)*.07329248f
    private fun decode(y: Float) = if (y<=.02740668f) y/10.44426855f else 2f.pow(y/.07329248f-7f)-.0075f
    private fun bump(x: Float) = exp(-x*x)
    private fun unit(x: Float) = x.coerceIn(0f,1f)
    private fun ramp(x: Float): Float { val t=unit(x); return t*t*(3f-2f*t) }
    private fun gray(v: FloatArray) = .27396f*v[0]+.87375f*v[1]-.14773f*v[2]
    private val pivot = encode(.18f)

    private fun grade(e: FloatArray, ap1: FloatArray, p: FloatArray) {
        val l=gray(e)
        val d=l-pivot
        val x=max(0f,d-.30f)
        val high=.10f*ramp((d-.02f)/.28f)+.25f*(if(x<.10f) 5f*x*x else x-.05f)
        val shadow=(if(p[1]>0f) .0464f else .0094f)*bump((d+.1448f)/.0925f)*ramp(l/(pivot*.25f))
        val y=decode(l)
        if (y>1e-6f) {
            val mid=encode(y*2f.pow(.6f*p[2]*bump(log2(y/.18f)/1.8f)))
            val gain=max(0f,decode(mid+high*p[0]+shadow*p[1]))/y
            for (i in 0..2) e[i]=encode(decode(e[i])*gain)
        }
        if (p[3]==0f) return
        val (r,g,b)=ap1
        val hi=maxOf(r,g,b)
        val sat=unit((hi-minOf(r,g,b))/max(.06f,hi))
        val hue=(g-b)/max(r-b,1e-6f)
        val skin=if(r>=g && g>=b) bump((hue-.45f)/.22f) else 0f
        val k=if(p[3]>0f) .85f*(1f-ramp((sat-.30f)/.55f))*(1f-.67f*skin)*ramp((y-.002f)/.038f)
              else 1f-ramp((sat-.25f)/.50f)
        val mean=gray(e)
        for(i in 0..2) e[i]+=(e[i]-mean)*p[3]*k
    }
    private fun sigmoid(x: Float)=1f/(1f+exp(-x.coerceIn(-30f,30f)))
    private fun trim(s: FloatArray,white: Float,black: Float) {
        val y=unit(.2126f*s[0]+.7152f*s[1]+.0722f*s[2])
        if (y<=1e-7f || y>=1f) return
        var v=y
        if(white>0f) {
            val delta=.903363f*sigmoid((y-.16249f)/.062273f)*y.pow(.05f)*(1f-y).pow(1.015043f)+
                .379452f*y.pow(1.658779f)*(1f-y).pow(.778511f)
            v+=white*(unit(y+delta*sigmoid((y-.015f)/.031046f).pow(1.7695f))-y)
        } else if(white<0f) {
            val tail=((1f-y+.003f).pow(.05f)-.003f.pow(.05f))/(1.003f.pow(.05f)-.003f.pow(.05f))
            v+=white*.153831f*y.pow(2.140354f)*max(0f,tail)
        }
        v=unit(v)
        val delta=if(black>0f) .317947f*v/(v+.001f)*v.pow(.510913f)*(1f-v).pow(1.601792f)
            else -.649198f*v.pow(.429756f)*(1f-v).pow(1.855968f)
        v+=abs(black)*(unit(v+delta)-v)
        for (i in 0..2) s[i]=unit(s[i]*v/y)
    }

    @JvmOverloads fun map(rgb: FloatArray, p3: Boolean, controls: FloatArray? = null): FloatArray {
        val (r, g, b) = rgb
        val e = floatArrayOf(encode(.914831851f*r+.004418583f*g+.080804742f*b),
            encode(.030817741f*r+.784481853f*g+.184652077f*b),
            encode(.067435115f*r+.082966814f*g+.849425002f*b))
        if (controls != null && (0..3).any { controls[it]!=0f }) grade(e,rgb,controls)
        val x=unit(e[0])*32f
        val y=unit(e[1])*32f
        val z=unit(e[2])*32f
        val i = minOf(x.toInt(),31)
        val j = minOf(y.toInt(),31)
        val k = minOf(z.toInt(),31)
        val start = i + 33*j + 1089*k
        var a = x-i; var u = 1
        var m = y-j; var v = 33
        var c = z-k; var w = 1089
        if (m > a) { val t = a; a = m; m = t; val s = u; u = v; v = s }
        if (c > m) { val t = m; m = c; c = t; val s = v; v = w; w = s }
        if (m > a) { val t = a; a = m; m = t; val s = u; u = v; v = s }
        val table = nodes
        val out = FloatArray(3) { ch ->
            val t = 3*start + ch
            ((1f-a)*table[t] + (a-m)*table[t+3*u] +
                (m-c)*table[t+3*(u+v)] + c*table[t+3*1123]).coerceIn(0f,1f)
        }
        if(controls!=null && (controls[4]!=0f || controls[5]!=0f)) trim(out,controls[4],controls[5])
        for (ch in 0..2) {
            val code=out[ch]
            out[ch]=if (code <= .04045f) code/12.92f else ((code+.055f)/1.055f).pow(2.4f)
        }
        if (!p3) return out
        return floatArrayOf(.82246197f*out[0] + .17753803f*out[1],
            .0331942f*out[0] + .9668058f*out[1], .0170826f*out[0] + .0723974f*out[1] + .91052f*out[2])
    }

    val glsl = """
#if __VERSION__ >= 300
highp float ntrl_bump(highp float t){ return exp(-t*t); }
highp float ntrl_enc(highp float x){return x<=.00262409 ? x*10.44426855 : (log2(x+.0075)+7.)*.07329248;}
highp float ntrl_dec(highp float x){return x<=.02740668 ? x/10.44426855 : exp2(x/.07329248-7.)-.0075;}
highp vec3 ntrl_grade(highp vec3 e, highp vec3 rgb, highp vec4 p){
    if(all(equal(p,vec4(0.)))) return e;
    const highp vec3 weight=vec3(.27396,.87375,-.14773);
    highp float l=dot(e,weight), pivot=ntrl_enc(.18), d=l-pivot, x=max(0.,d-.30);
    highp float h=.10*smoothstep(.02,.30,d)+.25*(x<.10 ? 5.*x*x : x-.05);
    highp float shadow=(p.y>0. ? .0464 : .0094)*ntrl_bump((d+.1448)/.0925)*smoothstep(0.,pivot*.25,l);
    highp float y=ntrl_dec(l);
    if(y>1e-6) {
        highp float mid=ntrl_enc(y*exp2(.6*p.z*ntrl_bump(log2(y/.18)/1.8)));
        highp float gain=max(0.,ntrl_dec(mid+h*p.x+shadow*p.y))/y;
        e=vec3(ntrl_enc(ntrl_dec(e.r)*gain),ntrl_enc(ntrl_dec(e.g)*gain),ntrl_enc(ntrl_dec(e.b)*gain));
    }
    if(p.w==0.)return e;
    highp float peak=max(rgb.r,max(rgb.g,rgb.b));
    highp float sat=clamp((peak-min(rgb.r,min(rgb.g,rgb.b)))/max(.06,peak),0.,1.);
    highp float hue=(rgb.g-rgb.b)/max(rgb.r-rgb.b,1e-6);
    highp float skin=(rgb.r>=rgb.g && rgb.g>=rgb.b) ? ntrl_bump((hue-.45)/.22):0.;
    highp float k=p.w>0. ? .85*(1.-smoothstep(.30,.85,sat))*(1.-.67*skin)*smoothstep(.002,.04,y)
        : 1.-smoothstep(.25,.75,sat);
    return e+(e-dot(e,weight))*p.w*k;
}
highp float ntrl_sig(highp float x){return 1./(1.+exp(-clamp(x,-30.,30.)));}
highp vec3 ntrl_trim(highp vec3 rgb, highp vec2 trim){
    if(all(equal(trim,vec2(0.))))return rgb;
    highp float y=clamp(dot(rgb,vec3(.2126,.7152,.0722)),0.,1.);
    if(y<=1.e-7 || y>=1.)return rgb;
    highp float v=y;
    if(trim.x>0.){
        highp float delta=.903363*ntrl_sig((y-.16249)/.062273)*pow(y,.05)*pow(1.-y,1.015043)
            +.379452*pow(y,1.658779)*pow(1.-y,.778511);
        v+=trim.x*(clamp(y+delta*pow(ntrl_sig((y-.015)/.031046),1.7695),0.,1.)-y);
    }else if(trim.x<0.){
        highp float tail=(pow(1.-y+.003,.05)-pow(.003,.05))/(pow(1.003,.05)-pow(.003,.05));
        v+=trim.x*.153831*pow(y,2.140354)*max(0.,tail);
    }
    v=clamp(v,0.,1.);
    highp float delta=trim.y>0. ? .317947*v/(v+.001)*pow(v,.510913)*pow(1.-v,1.601792)
        : -.649198*pow(v,.429756)*pow(1.-v,1.855968);
    v+=abs(trim.y)*(clamp(v+delta,0.,1.)-v);
    return clamp(rgb*(v/y),0.,1.);
}
highp vec3 ntrl_node(highp int i) {
    return texelFetch(u_aces2, ivec2(i % 1089, i / 1089), 0).rgb;
}
highp vec3 lux_ntrl(highp vec3 ap1, int p3) {
    highp vec3 d = mat3(.914831851,.030817741,.067435115,
                        .004418583,.784481853,.082966814,
                        .080804742,.184652077,.849425002) * ap1;
    highp vec3 di = mix((log2(max(d,vec3(0.0))+.0075)+7.0)*.07329248, d*10.44426855,
                         lessThanEqual(d,vec3(.00262409)));
    highp vec3 q = clamp(ntrl_grade(di,ap1,u_tone_look[0]),0.0,1.0)*32.0;
    highp ivec3 cell = min(ivec3(q),ivec3(31));
    highp int id = cell.x + 33*cell.y + 1089*cell.z;
    highp vec3 f = q - vec3(cell);
    highp ivec3 s = ivec3(1,33,1089);
    if(f.y>f.x){ f.xy=f.yx; s.xy=s.yx; }
    if(f.z>f.y){ f.yz=f.zy; s.yz=s.zy; }
    if(f.y>f.x){ f.xy=f.yx; s.xy=s.yx; }
    highp vec3 x = clamp((1.0-f.x)*ntrl_node(id)+(f.x-f.y)*ntrl_node(id+s.x)
                 +(f.y-f.z)*ntrl_node(id+s.x+s.y)+f.z*ntrl_node(id+1123),0.0,1.0);
    x=ntrl_trim(x,u_tone_look[1].xy);
    highp vec3 lin = mix(pow((x+.055)/1.055,vec3(2.4)),x/12.92,lessThanEqual(x,vec3(.04045)));
    if (p3 == 0) return lin;
    return mat3(.82246197,.0331942,.0170826,.17753803,.9668058,.0723974,0.,0.,.91052)*lin;
}
#endif
""".trimIndent()
}
