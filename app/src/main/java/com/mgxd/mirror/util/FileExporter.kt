package com.mgxd.mirror.util

import android.content.ContentValues
import android.content.Context
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.util.Log
import java.io.File
import java.io.IOException

/**
 * 文件导出工具（三重降级，保证**任何系统版本**都能写成功）。
 *
 * 1. Android 10+：走 MediaStore 写公共 `Download/`（无需权限）
 * 2. Android 9 及以下：先试公共 `Download/`（需要 WRITE_EXTERNAL_STORAGE）
 * 3. 以上都失败：退回**应用专属外部目录**（免权限，一定能写）
 *    `/sdcard/Android/data/<包名>/files/Download/`
 *
 * 说明：早期版本会把文件塞进 `Download/MirrorSelf/` 子目录，
 * 用户反馈"找不到"，现在**一律直接放 Download 根目录**。
 *
 * 返回的字符串是**实际保存位置**，直接展示给用户即可。
 */
object FileExporter {

    private const val TAG = "FileExporter"

    /** 文本导出 */
    fun saveToDownloads(context: Context, fileName: String, content: String): String =
        saveBytesToDownloads(context, fileName, content.toByteArray(Charsets.UTF_8))

    /** 二进制导出（数据库备份等）@return 人类可读的保存位置 */
    fun saveBytesToDownloads(context: Context, fileName: String, bytes: ByteArray): String {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            try {
                return saveViaMediaStore(context, fileName, bytes)
            } catch (e: Exception) {
                Log.w(TAG, "MediaStore 写入失败，改用应用目录", e)
            }
        } else {
            // 旧系统：公共目录需要权限，有权限就用，没有就降级
            try {
                val publicDir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
                if (publicDir.exists() || publicDir.mkdirs()) {
                    val file = File(publicDir, fileName)
                    file.writeBytes(bytes)
                    return file.absolutePath
                }
            } catch (e: Exception) {
                Log.w(TAG, "公共 Download 不可写，改用应用目录", e)
            }
        }
        return saveToAppDir(context, fileName, bytes)
    }

    /** Android 10+ 的 MediaStore 写入（落在 Download 根目录） */
    private fun saveViaMediaStore(context: Context, fileName: String, bytes: ByteArray): String {
        val resolver = context.contentResolver
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, fileName)
            put(MediaStore.MediaColumns.MIME_TYPE, mimeOf(fileName))
            put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS)
        }
        val collection = MediaStore.Downloads.EXTERNAL_CONTENT_URI
        val uri = resolver.insert(collection, values)
            ?: throw IOException("无法创建 MediaStore 记录")
        resolver.openOutputStream(uri)?.use { out ->
            out.write(bytes)
        } ?: throw IOException("无法打开输出流")
        return "Download/$fileName"
    }

    /** 兜底：应用专属外部目录（免权限，所有版本可用） */
    private fun saveToAppDir(context: Context, fileName: String, bytes: ByteArray): String {
        val base = context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS)
            ?: File(context.filesDir, "downloads")
        if (!base.exists()) base.mkdirs()
        val file = File(base, fileName)
        file.writeBytes(bytes)
        return file.absolutePath
    }

    private fun mimeOf(fileName: String): String = when {
        fileName.endsWith(".json") -> "application/json"
        fileName.endsWith(".txt") -> "text/plain"
        else -> "application/octet-stream"
    }
}
