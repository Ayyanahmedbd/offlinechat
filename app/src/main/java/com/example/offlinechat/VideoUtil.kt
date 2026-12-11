package com.example.offlinechat

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageFormat
import android.graphics.Matrix
import android.graphics.Rect
import android.graphics.YuvImage
import androidx.camera.core.ImageProxy
import java.io.ByteArrayOutputStream

object VideoUtil {
    // payload = [rotation/90][jpeg bytes]
    fun encode(img: ImageProxy, quality: Int): ByteArray? {
        return try {
            val w = img.width
            val h = img.height
            val nv21 = toNv21(img)
            val bos = ByteArrayOutputStream()
            YuvImage(nv21, ImageFormat.NV21, w, h, null)
                .compressToJpeg(Rect(0, 0, w, h), quality, bos)
            val jpeg = bos.toByteArray()
            val payload = ByteArray(jpeg.size + 1)
            payload[0] = (img.imageInfo.rotationDegrees / 90).toByte()
            System.arraycopy(jpeg, 0, payload, 1, jpeg.size)
            payload
        } catch (e: Exception) {
            null
        }
    }

    fun decode(p: ByteArray): Bitmap? {
        if (p.size < 2) return null
        return try {
            val bmp = BitmapFactory.decodeByteArray(p, 1, p.size - 1) ?: return null
            val rot = p[0].toInt() * 90
            if (rot == 0) {
                bmp
            } else {
                val m = Matrix()
                m.postRotate(rot.toFloat())
                Bitmap.createBitmap(bmp, 0, 0, bmp.width, bmp.height, m, true)
            }
        } catch (e: Exception) {
            null
        }
    }

    private fun toNv21(img: ImageProxy): ByteArray {
        val w = img.width
        val h = img.height
        val yP = img.planes[0]
        val uP = img.planes[1]
        val vP = img.planes[2]
        val out = ByteArray(w * h * 3 / 2)
        val yBuf = yP.buffer
        var pos = 0
        for (row in 0 until h) {
            yBuf.position(row * yP.rowStride)
            yBuf.get(out, pos, w)
            pos += w
        }
        val uBuf = uP.buffer
        val vBuf = vP.buffer
        for (row in 0 until h / 2) {
            for (col in 0 until w / 2) {
                val ui = row * uP.rowStride + col * uP.pixelStride
                val vi = row * vP.rowStride + col * vP.pixelStride
                out[pos++] = vBuf.get(vi)
                out[pos++] = uBuf.get(ui)
            }
        }
        return out
    }
}

object Mulaw {
    fun encode(sample: Int): Byte {
        val bias = 0x84
        val clip = 32635
        var s = sample
        var sign = 0
        if (s < 0) {
            s = -s
            sign = 0x80
        }
        if (s > clip) s = clip
        s += bias
        var exp = 7
        var mask = 0x4000
        while (exp > 0 && (s and mask) == 0) {
            exp--
            mask = mask shr 1
        }
        val mant = (s shr (exp + 3)) and 0x0F
        return (sign or (exp shl 4) or mant).inv().toByte()
    }

    fun decode(u: Byte): Int {
        val x = u.toInt().inv() and 0xFF
        val sign = x and 0x80
        val exp = (x shr 4) and 0x07
        val mant = x and 0x0F
        var sample = ((mant shl 3) + 0x84) shl exp
        sample -= 0x84
        return if (sign != 0) -sample else sample
    }
}
