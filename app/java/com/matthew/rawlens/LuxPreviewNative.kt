// SPDX-License-Identifier: GPL-3.0-or-later
package com.matthew.rawlens

import java.nio.ByteBuffer

/** The existing unpacker supplies ordinary unshifted sensor codes. Keep all four
 * sites per 2x2 cell until the preview shader, including both green phases. */
internal object LuxPreviewNative {
    val available = try { System.loadLibrary("rawLuxPreview"); true }
        catch (_: LinkageError) { false } catch (_: SecurityException) { false }

    fun copy(src: ByteBuffer, stride: Int, g: VfQuadGeometry, channels: IntArray,
             levels: FloatArray, white: Float, dst: ByteBuffer): Boolean {
        if (!available || !src.isDirect || !dst.isDirect || dst.isReadOnly || (g.step != 2 && g.step != 4)) return false
        val (black, den) = VfLevels.toFixedQ6(levels, white)
        return try {
            if (g.step == 4) saverNative(src, src.position(), src.remaining(), stride, g.left, g.top,
                g.width, g.height, channels[0], black + den, dst, false)
            else linearNative(src, src.position(), src.remaining(), stride, g.left, g.top, g.width, g.height,
                channels[0], black + den, dst)
        } catch (_: LinkageError) { false }
    }

    fun copy10(src: ByteBuffer, stride: Int, g: VfQuadGeometry, channels: IntArray,
               levels: FloatArray, white: Float, dst: ByteBuffer): Boolean {
        if (!available || !src.isDirect || !dst.isDirect || dst.isReadOnly || (g.step != 2 && g.step != 4)) return false
        val (black, den) = VfLevels.toFixedQ6(levels, white)
        return try {
            if (g.step == 4) saverNative(src, src.position(), src.remaining(), stride, g.left, g.top,
                g.width, g.height, channels[0], black + den, dst, true)
            else packed10Native(src, src.position(), src.remaining(), stride, g.left, g.top, g.width, g.height,
                channels[0], black + den, dst)
        } catch (_: LinkageError) { false }
    }

    private external fun saverNative(src: ByteBuffer, offset: Int, remaining: Int,
        stride: Int, left: Int, top: Int, width: Int, height: Int, red: Int,
        levels: IntArray, dst: ByteBuffer, packed: Boolean): Boolean

    private external fun packed10Native(src: ByteBuffer, offset: Int, remaining: Int,
        stride: Int, left: Int, top: Int, width: Int, height: Int, red: Int,
        levels: IntArray, dst: ByteBuffer): Boolean

    private external fun linearNative(src: ByteBuffer, offset: Int, remaining: Int,
        stride: Int, left: Int, top: Int, width: Int, height: Int, red: Int,
        levels: IntArray, dst: ByteBuffer): Boolean
}
