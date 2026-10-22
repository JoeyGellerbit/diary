package com.localdiary.app.images

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import androidx.exifinterface.media.ExifInterface
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.util.UUID
import kotlinx.coroutines.sync.Mutex

class ImageStore(private val directory: File, private val availableSpace: () -> Long = { directory.usableSpace }) {
    val mutex = Mutex()
    private val pending = mutableMapOf<String, String>()

    init { check(directory.isDirectory || directory.mkdirs()) { "无法建立图片目录" } }

    fun file(name: String): File {
        require(name.matches(Regex("[0-9a-f-]{36}\\.image"))) { "无效图片文件名" }
        return File(directory, name)
    }

    fun import(owner: String, openSource: () -> InputStream): String {
        val name = "${UUID.randomUUID()}.image"
        val target = file(name)
        val temporary = File(directory, "$name.pending")
        try {
            openSource().use { input ->
                val expectedSize = runCatching { input.available().toLong() }.getOrDefault(0L)
                if (availableSpace() < expectedSize + 1024 * 1024) throw IOException("手机可用空间不足")
                FileOutputStream(temporary).use { output ->
                    input.copyTo(output)
                    output.fd.sync()
                }
            }
            if (availableSpace() < 1024 * 1024) throw IOException("手机可用空间不足")
            validate(temporary)
            if (!temporary.renameTo(target)) throw IOException("无法保存图片副本")
            pending[name] = owner
            return name
        } finally {
            temporary.delete()
        }
    }

    private fun validate(file: File) {
        val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.path, options)
        if (options.outMimeType !in setOf("image/jpeg", "image/png", "image/webp") || options.outWidth <= 0 || options.outHeight <= 0) {
            throw IOException("请选择可读取的 JPEG、PNG 或静态 WebP 图片")
        }
        if (options.outMimeType == "image/webp") {
            val header = ByteArray(21)
            val count = file.inputStream().use { it.read(header) }
            if (count == header.size && String(header, 12, 4, Charsets.US_ASCII) == "VP8X" && header[20].toInt() and 2 != 0) {
                throw IOException("首版暂不支持动态 WebP 图片")
            }
        }
        decode(file, 512).recycle()
    }

    fun committed(names: Set<String>) { names.forEach(pending::remove) }

    fun release(owner: String) { pending.entries.removeAll { it.value == owner } }

    fun reconcile(references: Set<String>) {
        directory.listFiles()?.forEach { candidate ->
            if (candidate.isFile && candidate.name !in references && candidate.name !in pending) candidate.delete()
        }
    }

    fun decode(name: String, maxDimension: Int = 1600): Bitmap = decode(file(name), maxDimension)

    private fun decode(file: File, maxDimension: Int): Bitmap {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.path, bounds)
        var sample = 1
        while (maxOf(bounds.outWidth, bounds.outHeight) / sample > maxDimension) sample *= 2
        val bitmap = BitmapFactory.decodeFile(file.path, BitmapFactory.Options().apply { inSampleSize = sample })
            ?: throw IOException("图片无法读取")
        val orientation = ExifInterface(file).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)
        val matrix = Matrix().apply {
            when (orientation) {
                ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> setScale(-1f, 1f)
                ExifInterface.ORIENTATION_ROTATE_180 -> setRotate(180f)
                ExifInterface.ORIENTATION_FLIP_VERTICAL -> setScale(1f, -1f)
                ExifInterface.ORIENTATION_TRANSPOSE -> { setRotate(90f); postScale(-1f, 1f) }
                ExifInterface.ORIENTATION_ROTATE_90 -> setRotate(90f)
                ExifInterface.ORIENTATION_TRANSVERSE -> { setRotate(-90f); postScale(-1f, 1f) }
                ExifInterface.ORIENTATION_ROTATE_270 -> setRotate(-90f)
            }
        }
        if (matrix.isIdentity) return bitmap
        return Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true).also {
            if (it !== bitmap) bitmap.recycle()
        }
    }
}
