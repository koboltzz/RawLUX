// SPDX-License-Identifier: GPL-3.0-or-later
// RawLUX camera changes, 2026-12-22
package com.matthew.rawlens

import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.channels.FileChannel

/** Queue storage on the app's private filesystem. Unlink before writing any pixels.
 * A mapping keeps the unlinked file alive after close. The kernel can reclaim clean
 * pages, and process death leaves neither a pathname nor recoverable queue state.
 * A mapped buffer belongs to the VM and must NEVER go through nativeFreeDirect.
 */
internal object X9uSpool {
    fun stage(dir: File, sources: List<ByteBuffer>): List<ByteBuffer> {
        require(sources.isNotEmpty() && sources.all { it.limit() > 0 })
        val bytes = sources.sumOf { it.limit().toLong() }
        if (dir.usableSpace < bytes + X9uPolicy.RESERVE) throw IOException("Low free storage")
        val file = File.createTempFile("lkr-", ".tmp", dir)
        try {
            return RandomAccessFile(file, "rw").use { raw ->
                if (!file.delete()) throw IOException("Cannot unlink queue file")
                val channel = raw.channel
                val offsets = sources.map { plane ->
                    val src = plane.duplicate().apply { rewind() }
                    val offset = channel.position()
                    while (src.hasRemaining()) {
                        if (channel.write(src) <= 0) throw IOException("Incomplete RAW copy")
                    }
                    offset
                }
                check(channel.size() == bytes)
                sources.mapIndexed { i, src ->
                    channel.map(FileChannel.MapMode.READ_WRITE, offsets[i], src.limit().toLong())
                        .order(ByteOrder.LITTLE_ENDIAN)
                }
            }
        } finally {
            if (file.exists()) file.delete()
        }
    }
}
