// SPDX-License-Identifier: GPL-3.0-or-later
package com.matthew.rawlens

import java.nio.ByteBuffer
import java.nio.ByteOrder

/** LK-R owns the input frames. This guide belongs to one JPEG job only. */
class LuxColorReference internal constructor(private val jpeg: LuxJpeg, private val diagnostics: Boolean = false) {
    companion object {
        const val KEY = "lux_zero_ev_color_check"
        const val ADAPTIVE = "lux_adaptive_raw_protection"
        const val REQUEST = 0x4c585231
        const val READY = 0x4c585232
        const val REQUEST18 = 0x4c585233
        const val REQUEST19 = 0x4c585234

        private fun matched(count:Int, minIso:Int, exposure:(Int)->Pair<Long?,Int?>):List<Int> {
            if (count < 3) return emptyList()
            val (time,iso) = exposure(0)
            if (time == null || time <= 0 || iso == null || iso < minIso) return emptyList()
            val matches = mutableListOf(0)
            for (i in 1 until count) {
                val (ns,gain) = exposure(i)
                if (ns == null || gain == null || gain <= 0 || ns <= 0) continue
                val t = ns.toDouble() / time
                val g = gain.toDouble() / iso
                if (t in .89..1.12 && g in .89..1.12 && t*g in .89..1.12) matches.add(i)
            }
            return matches
        }

        private fun anchors(m:List<Int>) = if (m.size < 3) null else intArrayOf(0,m[m.size/2],m.last())
        fun indices(count:Int, exposure:(Int)->Pair<Long?,Int?>) = anchors(matched(count,3200,exposure))

        fun size(width:Int, height:Int, adaptive:Boolean=false, guided:Boolean=false): Int {
            if (width !in 64..32768 || height !in 64..32768) return 0
            val cells = (width/8).toLong() * (height/8)
            val base = 64L + cells*18
            val bytes = if (adaptive) ((base+3) and -4L)+64+cells*(if (guided) 28 else 20) else base
            return if (bytes <= 24L*1024*1024) bytes.toInt() else 0
        }
    }

    private var bytes: ByteBuffer? = null
    private var reason = "unavailable"
    private val counts = intArrayOf(-1,0,0)
    private var gatherUs = 0
    private var extended = false
    private var shadows = false
    private var processed = false
    private var guardMs = 0L
    private val raw = IntArray(7)
    private var confirmedEdges=0
    private var isolatedColors=0
    private var guided=false

    fun prepare(w:Int,h:Int,count:Int,exposure:(Int)->Pair<Long?,Int?>) {
        bytes=null
        counts.fill(0)
        counts[0]=-1
        processed=false
        confirmedEdges=0
        isolatedColors=0
        guided=false
        raw.fill(0)
        guardMs=0
        gatherUs=0
        val iso=if (count>0) exposure(0).second ?: 0 else 0
        shadows=jpeg.directionalChroma && jpeg.colorCheck && iso>=3200
        extended=jpeg.adaptiveRaw && count<=256 && size(w,h,true,jpeg.burstGuided)>0
        guided=extended && jpeg.burstGuided
        reason=when {
            count<3 -> "fewer than 3 frames"
            iso<=0 -> "unknown ISO"
            !extended && !shadows && jpeg.adaptiveRaw -> "guide size limit"
            !extended && !jpeg.directionalChroma -> "directional filter off"
            !extended && !jpeg.colorCheck -> "off"
            !extended && !shadows -> "low ISO"
            else -> ""
        }
        if(reason.isNotEmpty())return
        val m=matched(count,1,exposure)
        val ids=anchors(m)
        if(ids==null){reason="fewer than 3 matched exposures";return}
        fun allocate():ByteBuffer? {
            val n=size(w,h,extended,guided)
            if(n==0){reason="size limit";return null}
            return try {
                ByteBuffer.allocateDirect(n).order(ByteOrder.nativeOrder()).apply {
                    putInt(0,if(guided) REQUEST19 else if(extended) REQUEST18 else REQUEST)
                    for (i in 0..2) putInt(4+4*i,ids[i])
                    if(extended) {
                        // Native consumes the mask before reusing this header for geometry.
                        for (i in m) {
                            val pos=16+(i/32)*4
                            putInt(pos,getInt(pos) or (1 shl (i%32)))
                        }
                        putInt(48,if(shadows)1 else 0)
                        if (guided) {
                            val edge = jpeg.sharp>0 && jpeg.contours
                            val denoise = (iso>400 && jpeg.chroma>0) || (iso>1600 && jpeg.luma>0) || jpeg.directionalChroma
                            putInt(52,(if(edge)1 else 0) or (if(denoise)2 else 0))
                        }
                    }
                }
            } catch (_:OutOfMemoryError) {reason="memory limit";null}
        }
        bytes=allocate()
        if(bytes==null && extended && shadows){extended=false;guided=false;bytes=allocate()}
        if(bytes!=null)reason="no valid alignment"
    }

    fun request(): ByteBuffer? = bytes

    fun ready(w:Int,h:Int): ByteBuffer? {
        val b=bytes ?: return null
        if(b.getInt(0)!=READY || b.getInt(32)!=w || b.getInt(36)!=h)return null
        if (diagnostics) gatherUs=b.getInt(56)
        reason="skipped"
        return b
    }

    fun protect(rgb:ByteBuffer,w:Int,h:Int) {
        if(!extended || processed)return
        val b=ready(w,h) ?: return
        val t=if (diagnostics) android.os.SystemClock.elapsedRealtime() else 0L
        processed=X9uResidual.protect(rgb,w,h,b,if (diagnostics) raw else null)
        if (diagnostics) guardMs=android.os.SystemClock.elapsedRealtime()-t
        if(!processed)reason="RAW check unavailable"
        if (diagnostics && processed && guided) {
            // Diagnostics follow the three-anchor grid in the native metadata.
            val start=(64+18*b.getInt(16)*b.getInt(20)+3) and -4
            if (start>=64 && start<=b.capacity()-64) {
                confirmedEdges=b.getInt(start+52)
                isolatedColors=b.getInt(start+56)
            }
        }
    }

    fun forShadows(w:Int,h:Int):ByteBuffer? =
        if (guided) { if(processed)ready(w,h) else null }
        else if(shadows)ready(w,h) else null
    fun counters()=counts
    fun finish(){bytes=null}

    fun report():String=buildString {
        if(processed){
            append("Adaptive RAW · ${raw[0]} matched · ${raw[1]} median cells · ${raw[2]} short samples · ${raw[3]} bright pixels repaired · ${raw[4]} highlight pixels adjusted · $guardMs ms")
            if (guided) append(" · $confirmedEdges edge cells · $isolatedColors isolated color cells")
            if(!shadows)return@buildString
            append("\n")
        }
        if(counts[0]<0)append(if (jpeg.adaptiveRaw && !processed) "Adaptive RAW · $reason" else "0 EV color check · $reason")
        else append("0 EV color check · ${if (guided && processed) raw[0] else 3} frames · ${counts[0]} areas checked · ${counts[1]} protected · ${counts[2]} reinforced")
    }

    fun measurement():String = "ref0ev=${if (counts[0]<0 || !shadows) 0 else if (guided && processed) raw[0] else 3} refCells=${counts[0]} " +
        "refProtected=${counts[1]} refQuiet=${counts[2]} refTileSumUs=$gatherUs " +
        "adaptiveRaw=$processed matched0ev=${raw[0]} medianCells=${raw[1]} shortCells=${raw[2]} " +
        "brightFixPx=${raw[3]} shortFixPx=${raw[4]} stableCells=${raw[5]} vetoCells=${raw[6]} rawCheckMs=$guardMs " +
        "burstGuided=${guided && processed} edgeCells=$confirmedEdges isolatedColorCells=$isolatedColors"
}

