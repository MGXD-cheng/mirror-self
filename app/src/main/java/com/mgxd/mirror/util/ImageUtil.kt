package com.mgxd.mirror.util

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.util.Base64
import java.io.ByteArrayOutputStream
import java.io.File

/**
 * 图片处理：选中的图片先压缩落到应用私有目录，再按需转 base64 发给视觉模型。
 */
object ImageUtil {

    private const val MAX_SIDE = 1024
    private const val QUALITY = 80

    /**
     * 把 [uri] 指向的图片压缩后存到 `filesDir/chat_images/`。
     * @return 本地文件路径；失败返回 null
     */
    fun copyCompressed(context: Context, uri: Uri): String? {
        return try {
            val input = context.contentResolver.openInputStream(uri) ?: return null
            val original = input.use { BitmapFactory.decodeStream(it) } ?: return null
            val scaled = scaleDown(original)

            val dir = File(context.filesDir, "chat_images").apply { if (!exists()) mkdirs() }
            val file = File(dir, "img-${System.currentTimeMillis()}.jpg")
            file.outputStream().use { out ->
                scaled.compress(Bitmap.CompressFormat.JPEG, QUALITY, out)
            }
            if (scaled !== original) scaled.recycle()
            original.recycle()
            file.absolutePath
        } catch (e: Exception) {
            null
        }
    }

    /** 读取本地图片并转 base64（用于视觉模型请求）；文件不存在返回 null */
    fun toBase64(path: String): String? {
        if (path.isBlank()) return null
        val file = File(path)
        if (!file.exists()) return null
        return try {
            val bytes = file.readBytes()
            Base64.encodeToString(bytes, Base64.NO_WRAP)
        } catch (e: Exception) {
            null
        }
    }

    /** 加载缩略图位图（气泡展示用） */
    fun loadBitmap(path: String, maxSide: Int = 720): Bitmap? {
        if (path.isBlank()) return null
        val file = File(path)
        if (!file.exists()) return null
        return try {
            val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(path, opts)
            var sample = 1
            while (opts.outWidth / sample > maxSide || opts.outHeight / sample > maxSide) {
                sample *= 2
            }
            BitmapFactory.decodeFile(path, BitmapFactory.Options().apply { inSampleSize = sample })
        } catch (e: Exception) {
            null
        }
    }

    private fun scaleDown(src: Bitmap): Bitmap {
        val maxSide = maxOf(src.width, src.height)
        if (maxSide <= MAX_SIDE) return src
        val ratio = MAX_SIDE.toFloat() / maxSide
        return Bitmap.createScaledBitmap(
            src,
            (src.width * ratio).toInt().coerceAtLeast(1),
            (src.height * ratio).toInt().coerceAtLeast(1),
            true
        )
    }

    /** 清理超过 [days] 天的聊天图片（避免占用空间） */
    fun cleanOldImages(context: Context, days: Int = 30) {
        try {
            val dir = File(context.filesDir, "chat_images")
            if (!dir.exists()) return
            val deadline = System.currentTimeMillis() - days * 24L * 3600 * 1000
            dir.listFiles()?.forEach { f ->
                if (f.lastModified() < deadline) f.delete()
            }
        } catch (e: Exception) {
            // 忽略清理失败
        }
    }
}