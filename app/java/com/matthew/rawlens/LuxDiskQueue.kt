// SPDX-License-Identifier: GPL-3.0-or-later
package com.matthew.rawlens

import android.content.Context
import android.graphics.ImageFormat
import android.hardware.camera2.TotalCaptureResult
import android.net.Uri
import android.provider.MediaStore
import com.rawlens.srpipeline.SrpBridge
import java.io.*
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.channels.FileChannel
import java.util.UUID
import java.util.zip.CRC32
import java.util.zip.CheckedInputStream
import java.util.zip.CheckedOutputStream

/** Counts bytes which the filesystem cannot see yet. Once the files are committed
 * usableSpace already accounts for them. A published image releases its allowance. */
internal class LuxSpace {
    data class Cost(val input: Long, val output: Long)
    private var owed = 0L
    private var copying = 0
    @Synchronized fun fits(free: Long, cost: Cost, ram: Long?): Boolean =
        cost.input > 0 && cost.output > 0 && free - X9uPolicy.RESERVE - owed >= cost.input + cost.output &&
            (copying == 0 || ram == null || ram >= X9uPolicy.RESERVE + minOf(cost.input, 128L * X9uPolicy.MIB))

    inner class Claim internal constructor(val cost: Cost, val compress: Boolean) {
        private var staged = false
        private var done = false
        fun staged() = synchronized(this@LuxSpace) {
            if (!staged) {
                copying--
                owed -= cost.input
                staged = true
            }
        }
        fun done() = synchronized(this@LuxSpace) {
            if (!done) {
                staged()
                owed -= cost.output
                done = true
            }
        }
    }

    @Synchronized fun reserve(cost: Cost, live: Boolean): Claim {
        val claim = Claim(cost, live && copying == 0)
        owed += cost.input + cost.output
        copying++
        return claim
    }

    companion object {
        val global = LuxSpace()
        fun estimate(px: Long, count: Int, scale: Int, format: CaptureFormat, hdr: Boolean): Cost {
            // Reserve tight RAW16 even on packed sensors, plus padding, metadata and LUT.
            val media = (if (format.includesJpeg) 3 else 0) +
                (if (format.includesDng) if (hdr) 12 else 6 else 0)
            return Cost((px * 2 + X9uPolicy.MIB) * count + 8 * X9uPolicy.MIB,
                px * scale * scale * media + 8 * X9uPolicy.MIB)
        }
    }
}

/** A file job has no references to the HAL, camera, activities or camera buffers. */
internal data class LuxFileJob(val dir: File, val count: Int, val outputReserve: Long) {
    // Per-session diagnostics only. A recovered job has no live write timer.
    var diagnostics: LuxStages? = null
    var readyNs = 0L
    var storeMs = -1L
    var originalBytes = -1L
    var liveCodec = 0
    val raw get() = File(dir, "burst.raw")
    val craw get() = File(dir, "burst.craw")
    val index get() = File(dir, "recipe.bin")
    fun finish() {
        val done = File(dir.parentFile, dir.name.removeSuffix(".ready") + ".done")
        if (dir.renameTo(done)) done.deleteRecursively()
    }
}

internal data class LuxStoredFrame(val info: LuxPlaneInfo, override val staged: RawImageView) : MergeFrame {
    override val timestampNanos get() = info.timestamp
    override val result: TotalCaptureResult? get() = null
    override fun view() = staged
}

internal class LuxLoaded(val archive: LuxArchive, private val nativeBuffers: Boolean) : Closeable {
    val frames = ArrayList<LuxStoredFrame>()
    override fun close() {
        if (nativeBuffers) frames.forEach { SrpBridge.nativeFreeDirect(it.staged.buffer!!) }
        frames.clear()
    }
}

internal object LuxDiskQueue {
    // Keep the B25 saver override readable in backups. New jobs always use
    // Original RAW in saver. Existing jobs are decoded using their stored ID.
    const val SAVER_LIVE = "lux_queue_saver_v2"
    fun liveEnabled(prefs: android.content.SharedPreferences): Boolean =
        !prefs.getBoolean(X9uPolicy.SAVER, false) && prefs.getBoolean(LIVE, true)

    fun recommendation(saver: Boolean, low: Boolean, ramMiB: Long, cores: Int): String {
        val ram = if (ramMiB > 0) String.format(java.util.Locale.US,"%.1f GiB usable RAM. ",ramMiB / 1024.0) else ""
        return ram + when {
            saver -> "Battery saver uses Original RAW to skip compression."
            low || ramMiB in 1..5632L || cores < 6 -> "Try Original RAW first for less CPU work on this device."
            else -> "Try CRAW Live v2 first for longer queues."
        }
    }

    const val LIVE = "lux_queue_live_v1"
    const val FAST_PACK = "lux_queue_fast_pack"
    fun codec(fast: Boolean) = if (fast) CrawWriter.CODEC_LIVE_V1 else CrawWriter.CODEC_LIVE
    const val LOCAL = "lux_local_residual_v1"
    private const val TAG = "RawLUXQueue"
    private val scanned = HashSet<String>()
    private val name = Regex("""(\d+)-(\d+)-(\d+)-[a-f0-9-]{36}\.(ready|writing|done)""")
    fun root(context: Context) = File(context.noBackupFilesDir, "lkr-v1")

    // Scan once per process before any writer is started. Incomplete writes were never
    // committed. A failed merge leaves a complete, retryable job on disk.
    @Synchronized fun recover(root: File): List<LuxFileJob> {
        if (!scanned.add(root.absolutePath)) return emptyList()
        return root.listFiles().orEmpty().sortedBy { it.name }.mapNotNull { dir ->
            val g = name.matchEntire(dir.name)?.groupValues ?: return@mapNotNull null
            if (g[4] != "ready") { dir.deleteRecursively(); return@mapNotNull null }
            val n = g[2].toIntOrNull()?.takeIf { it in 2..59 } ?: return@mapNotNull null
            val out = g[3].toLongOrNull()?.takeIf { it > 0 } ?: return@mapNotNull null
            LuxFileJob(dir, n, out)
        }
    }

    private fun syncDir(dir: File) {
        // The JVM harness has no Android Os. fsync file data unconditionally.
        if (System.getProperty("java.vm.name") != "Dalvik") return
        val fd = android.system.Os.open(dir.absolutePath, android.system.OsConstants.O_RDONLY, 0)
        try { android.system.Os.fsync(fd) } finally { android.system.Os.close(fd) }
    }

    private fun index(file: File, archive: LuxArchive) {
        FileOutputStream(file).use { stream ->
            val check = CRC32()
            val out = DataOutputStream(CheckedOutputStream(BufferedOutputStream(stream), check))
            LuxJobCodec.write(out, archive)
            out.writeLong(check.value)
            out.flush()
            stream.fd.sync()
        }
    }
    fun readIndex(job: LuxFileJob): LuxArchive = FileInputStream(job.index).use { stream ->
        require(job.index.length() in 12L..64L*1024*1024)
        val check = CRC32()
        val input = DataInputStream(CheckedInputStream(BufferedInputStream(stream), check))
        val data = LuxJobCodec.read(input)
        val expected = check.value
        require(input.readLong() == expected && input.read() == -1) { "Damaged capture settings" }
        require(data.frames.size == job.count && job.count in 2..59 &&
            data.recipe.hdrTail in 0 until job.count && data.recipe.settings.isOn(MfsrEngine.LKR) &&
            !data.recipe.settings.keepSourceBurst)
        data
    }

    private fun checksum(buf: ByteBuffer) = CRC32().apply { update(buf.duplicate()) }.value
    private fun plane(v: RawImageView) = requireNotNull(v.buffer).duplicate().apply { rewind() }

    fun commit(root: File, recipe: LuxRecipe, views: List<RawImageView>, info: List<LuxPlaneInfo>,
               output: Long, live: Boolean, ticket: Long? = null, fast: Boolean = false, diagnostics: Boolean = false): LuxFileJob {
        val storeStart = if (diagnostics) System.nanoTime() else 0L
        RawLuxProgress.checkpoint(ticket)
        require(info.size in 2..59 && info.size == views.size && output > 0)
        val first = views.first()
        require(views.all { it.width == first.width && it.height == first.height &&
            it.format == first.format && it.planeCount == 1 && it.buffer != null &&
            (PackedRawFormat.ofInt(it.format) != null || it.pixelStride == 2) })
        require(root.isDirectory || root.mkdirs() || root.isDirectory)
        val bytes = views.sumOf { plane(it).remaining().toLong() }
        check(root.usableSpace >= X9uPolicy.RESERVE + bytes + output)
        val stem = "${recipe.shutter}-${views.size}-$output-${UUID.randomUUID()}"
        val job = LuxFileJob(File(root, "$stem.writing"), views.size, output)
        check(job.dir.mkdir())
        try {
            val encoded = if (live && CrawWriter.available && CrawReader.available) {
                try { encode(job, views, info, bytes, ticket, codec(fast)) }
                catch (stop: LuxDiscarded) { throw stop }
                catch (failure: Exception) {
                    Log.w(TAG, "Using original RAW planes for this shot", failure)
                    null
                } catch (_: OutOfMemoryError) { null }
            } else null
            val frames = encoded ?: run {
                if (job.craw.exists()) check(job.craw.delete())
                FileOutputStream(job.raw).use { stream ->
                    val channel = stream.channel
                    val records = views.mapIndexed { i, v ->
                        RawLuxProgress.checkpoint(ticket)
                        val src = plane(v)
                        val rec = info[i].copy(bytes = src.remaining(), crc = checksum(src))
                        while (src.hasRemaining()) check(channel.write(src) > 0)
                        rec
                    }
                    check(channel.position() == bytes)
                    stream.fd.sync()
                    records
                }
            }
            RawLuxProgress.checkpoint(ticket)
            index(job.index, LuxArchive(recipe, encoded != null, frames))
            readIndex(job)
            syncDir(job.dir)
            val ready = job.copy(dir = File(root, "$stem.ready"))
            check(job.dir.renameTo(ready.dir))
            runCatching { syncDir(root) }
            if (diagnostics) {
                ready.readyNs = System.nanoTime()
                ready.storeMs = (ready.readyNs - storeStart) / 1_000_000L
                ready.originalBytes = bytes
            }
            if (encoded != null) ready.liveCodec = codec(fast)
            return ready
        } catch (e: Throwable) {
            job.dir.deleteRecursively()
            throw e
        }
    }

    // One scratch plane and one payload. The camera burst keeps ownership until
    // the whole directory is durable, so any encoder failure can use the originals.
    private fun encode(job: LuxFileJob, views: List<RawImageView>, info: List<LuxPlaneInfo>,
                       bytes: Long, ticket: Long?, codec: Int): List<LuxPlaneInfo>? {
        val w = views[0].width
        val h = views[0].height
        val packed = PackedRawFormat.ofInt(views[0].format)
        if (w%2 != 0 || h%4 != 0 || w.toLong()*h !in 1..100_000_000L) return null
        val size = w*h*2
        val work = if (packed == null) null else ByteBuffer.allocateDirect(size).order(ByteOrder.nativeOrder())
        val dst = ByteBuffer.allocateDirect(CrawFormat.payloadBound(w,h))
        val order = views.indices.sortedBy { info[it].timestamp }
        if (order.zipWithNext().any { info[it.first].timestamp >= info[it.second].timestamp }) return null
        val records = info.toMutableList()
        val handle = CrawWriter.open(job.craw.absolutePath,
            """{"recordingType":"BURST","encoder":"RawLUX","width":$w,"height":$h}""")
        try {
            for (i in order) {
                RawLuxProgress.checkpoint(ticket)
                val v = views[i]
                val f = info[i]
                val src = plane(v)
                val raw = if (packed != null) {
                    RawPackedUnpacker.unpackNativeCodes(src,w,h,v.rowStride,packed,work!!)
                    work.apply { rewind() }
                } else {
                    if (v.rowStride != w*2 || src.remaining() < size) return null
                    src.apply { limit(size) }
                }
                val cfa = f.meta.cfaPattern?.ordinal ?: return null
                dst.clear()
                val n = CrawWriter.encodeFrame(raw,size,w,h,w*2,0,h,dst,false,cfa,
                    packed?.bitsPerPixel ?: CrawWriter.bitDepthFor(f.meta.whiteLevel?.toInt() ?: 65535),
                    codec)
                if (n >= src.remaining()) return null
                dst.flip()
                CrawWriter.writeFrame(handle,dst,n,f.timestamp,
                    """{"width":$w,"height":$h,"codec":"${CrawWriter.codecName(codec)}","timestamp":${f.timestamp},"slot":$i}""")
                records[i] = f.copy(bytes=size,crc=checksum(raw))
            }
        } finally { CrawWriter.close(handle) }
        if (job.craw.length() >= bytes || CrawFormat.closedFrameCount(job.craw) != views.size) return null
        if (!CrawReader.inspect(job.craw).timestamps.contentEquals(order.map { info[it].timestamp }.toLongArray())) return null
        RandomAccessFile(job.craw,"rw").use { it.fd.sync() }
        return records
    }

    /** Mappings are private so repairs never change a retry's source data. CRAW
     * decodes directly into the same tight native RAW16 buffers LK-R normally
     * allocates when unpacking RAW10. No entire burst lives on the Java heap. */
    fun load(job: LuxFileJob, data: LuxArchive = readIndex(job), nativeBuffers: Boolean = true): LuxLoaded {
        val loaded = LuxLoaded(data,data.live && nativeBuffers)
        fun add(f:LuxPlaneInfo, pixels:ByteBuffer) {
            val m = f.meta
            val v = RawImageView(m.imageWidth,m.imageHeight,
                if(data.live) ImageFormat.RAW_SENSOR else f.format, f.timestamp,null,
                pixels.order(ByteOrder.nativeOrder()), if(data.live) m.imageWidth*2 else f.stride,
                if(data.live) 2 else f.pixelStride,1,fileBacked = !data.live)
            check(checksum(pixels) == f.crc) { "RAW checksum mismatch" }
            loaded.frames.add(LuxStoredFrame(f,v))
        }
        try {
            if (data.live) {
                if (nativeBuffers) SrpBridge.loadLibrary()
                check(CrawFormat.closedFrameCount(job.craw) == job.count)
                val handle = CrawReader.open(job.craw.absolutePath)
                try {
                    for (f in data.frames) {
                        RawLuxProgress.checkpoint()
                        require(f.bytes in 1..200_000_000 && f.meta.imageWidth.toLong()*f.meta.imageHeight*2 == f.bytes.toLong())
                        val buf = if(nativeBuffers) SrpBridge.nativeAllocDirect(f.bytes.toLong())
                            ?: throw OutOfMemoryError("CRAW decoding") else ByteBuffer.allocateDirect(f.bytes)
                        try {
                            check(CrawReader.decodeFrame(handle,f.timestamp,buf,0,f.bytes) == f.bytes)
                            add(f,buf)
                        } catch(e:Throwable) {
                            if(nativeBuffers) SrpBridge.nativeFreeDirect(buf)
                            throw e
                        }
                    }
                } finally { CrawReader.closeReader(handle) }
            } else RandomAccessFile(job.raw,"rw").use { raw ->
                require(raw.length() == data.frames.sumOf { it.bytes.toLong() })
                var offset = 0L
                for(f in data.frames) {
                    RawLuxProgress.checkpoint()
                    require(f.bytes>0)
                    add(f,raw.channel.map(FileChannel.MapMode.PRIVATE,offset,f.bytes.toLong()))
                    offset += f.bytes
                }
            }
            return loaded
        } catch(e:Throwable) { loaded.close(); throw e }
    }
}

/** Journal the app-owned pending row before publication. A crash between publishing
 * and retiring the inputs must not cause another copy of the same photo. */
internal object LuxPublish {
    private val current = ThreadLocal<LuxFileJob>()
    fun <T> during(job:LuxFileJob, body:()->T):T {
        current.set(job)
        try { return body() } finally { current.remove() }
    }
    fun pending(kind:String, uri:Uri) {
        val job = current.get() ?: return
        val file = File(job.dir, "$kind.row")
        FileOutputStream(file).use {
            it.write(uri.toString().toByteArray())
            it.fd.sync()
        }
    }
    fun published(context:Context,kind:String):Boolean {
        val job = current.get() ?: return false
        val marker = File(job.dir, "$kind.row")
        if (!marker.exists()) return false
        val uri = Uri.parse(marker.readText())
        if (uri.scheme != "content" || uri.authority != MediaStore.AUTHORITY) return false
        val columns = arrayOf(MediaStore.MediaColumns.IS_PENDING,MediaStore.MediaColumns.SIZE)
        return context.contentResolver.query(uri,columns,null,null,null)?.use {
            it.moveToFirst() && it.getInt(0)==0 && it.getLong(1)>0
        } ?: false
    }
}
