package com.localdiary.app.images

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapRegionDecoder
import android.graphics.Matrix
import android.graphics.Rect
import android.os.Build
import androidx.exifinterface.media.ExifInterface
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import java.util.UUID
import kotlinx.coroutines.sync.Mutex
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

class ImageStore(private val directory: File, private val availableSpace: () -> Long = { directory.usableSpace }) {
    val mutex = Mutex()
    private val pending = mutableMapOf<String, MutableMap<String, Int>>()
    private val workDirectory = File(directory, WORK_DIR_NAME)

    init { check(directory.isDirectory || directory.mkdirs()) { "无法建立图片目录" } }

    fun file(name: String): File {
        require(VALID_NAME_REGEX.matches(name)) { "无效图片文件名" }
        return File(directory, name)
    }

    fun isCanonicalName(name: String): Boolean = CANONICAL_NAME_REGEX.matches(name)

    fun import(owner: String, openSource: () -> InputStream): String {
        val token = UUID.randomUUID().toString()
        val sourceTemp = File(directory, "$token.import.pending")
        var optimizedTemp: File? = null
        try {
            openSource().use { input ->
                val expectedSize = runCatching { input.available().toLong() }.getOrDefault(0L)
                if (availableSpace() < expectedSize + MIN_FREE_BYTES) throw IOException("手机可用空间不足")
                FileOutputStream(sourceTemp).use { output ->
                    input.copyTo(output)
                    output.fd.sync()
                }
            }
            if (availableSpace() < MIN_FREE_BYTES) throw IOException("手机可用空间不足")
            val mime = validateSource(sourceTemp)
            val candidate = optimizeToTemp(sourceTemp, mime, directory, "$token.opt.pending")
            optimizedTemp = candidate.compressedFile
            val winner = candidate.winner
            if (availableSpace() < MIN_FREE_BYTES) throw IOException("手机可用空间不足")
            val finalName = "${sha256Hex(winner)}.image"
            val target = file(finalName)
            if (!isReadableTarget(target)) {
                if (availableSpace() < winner.length() + MIN_FREE_BYTES) throw IOException("手机可用空间不足")
                moveOrCopyFile(winner, target)
            }
            retainPending(finalName, owner)
            return finalName
        } finally {
            sourceTemp.delete()
            optimizedTemp?.delete()
        }
    }

    internal data class PreparedMigration(
        val oldName: String,
        val newName: String,
        val stagedFile: File,
        val sourceIsUnchanged: Boolean,
    )

    internal fun prepareMigration(oldName: String): PreparedMigration? {
        val source = file(oldName)
        if (!source.isFile) return null
        val sourceBytes = source.length()
        if (availableSpace() < sourceBytes + MIN_FREE_BYTES) return null
        if (!workDirectory.isDirectory && !workDirectory.mkdirs()) return null
        val token = UUID.randomUUID().toString()
        val sourceCopy = File(workDirectory, "$token.src")
        var compressedTemp: File? = null
        return try {
            source.copyTo(sourceCopy, overwrite = true)
            val mime = validateSource(sourceCopy)
            val candidate = optimizeToTemp(sourceCopy, mime, workDirectory, "$token.opt")
            compressedTemp = candidate.compressedFile
            val winner = candidate.winner
            val unchanged = winner === sourceCopy
            val finalName = "${sha256Hex(winner)}.image"
            val staged = File(workDirectory, "$token.ready")
            if (unchanged) {
                if (!staged.exists() && !sourceCopy.renameTo(staged)) {
                    sourceCopy.copyTo(staged, overwrite = true)
                }
            } else {
                if (!winner.renameTo(staged)) {
                    winner.copyTo(staged, overwrite = true)
                }
            }
            PreparedMigration(oldName, finalName, staged, unchanged)
        } catch (_: Exception) {
            null
        } catch (_: OutOfMemoryError) {
            null
        } finally {
            sourceCopy.delete()
            compressedTemp?.delete()
        }
    }

    internal fun installMigrationTarget(prepared: PreparedMigration): Boolean {
        val target = file(prepared.newName)
        if (isReadableTarget(target)) return true
        if (availableSpace() < prepared.stagedFile.length() + MIN_FREE_BYTES) return false
        return try {
            moveOrCopyFile(prepared.stagedFile, target)
            isReadableTarget(target)
        } catch (_: IOException) {
            false
        }
    }

    internal fun clearWorkDirectory() {
        workDirectory.listFiles()?.forEach { it.deleteRecursively() }
    }

    private data class OptimizeCandidate(val winner: File, val compressedFile: File?)

    private fun optimizeToTemp(source: File, mime: String, workDir: File, tempName: String): OptimizeCandidate {
        val info = sourceInfo(source)
        val (targetW, targetH, scale) = targetRawDimensions(info.width, info.height)
        val compressed = File(workDir, tempName)
        val produced = try {
            encodeWebp(source, info, targetW, targetH, compressed)
            validateDecoded(compressed)
            true
        } catch (error: IOException) {
            compressed.delete()
            if (availableSpace() < MIN_FREE_BYTES) throw error
            false
        } catch (_: OutOfMemoryError) {
            compressed.delete()
            false
        }
        if (!produced) return OptimizeCandidate(source, null)
        val sourceSize = source.length()
        val compressedSize = compressed.length()
        val alreadyNormalWebp = mime == "image/webp" && scale >= 1f && info.orientation == ExifInterface.ORIENTATION_NORMAL
        val shouldKeepCompressed = if (alreadyNormalWebp) {
            compressedSize < (sourceSize * WEBP_REENCODE_SAVING_PERCENT) / 100L
        } else {
            compressedSize in 1 until sourceSize
        }
        if (shouldKeepCompressed) return OptimizeCandidate(compressed, compressed)
        compressed.delete()
        return OptimizeCandidate(source, null)
    }

    fun sha256(name: String): String = sha256Hex(file(name))

    fun encodeWebpForBackup(name: String, tempDir: File, outputFileName: String): File {
        val source = file(name)
        if (!source.isFile) throw IOException("本地图片不存在: $name")
        if (!tempDir.isDirectory && !tempDir.mkdirs()) throw IOException("无法创建临时压缩目录")
        val info = sourceInfo(source)
        val longEdge = max(info.width, info.height)
        val (targetW, targetH) = if (longEdge > MAX_BACKUP_LONG_EDGE) {
            val scale = MAX_BACKUP_LONG_EDGE.toFloat() / longEdge
            (info.width * scale).roundToInt().coerceAtLeast(1) to (info.height * scale).roundToInt().coerceAtLeast(1)
        } else {
            info.width to info.height
        }
        val output = File(tempDir, outputFileName)
        try {
            encodeWebp(source, info, targetW, targetH, output, BACKUP_WEBP_QUALITY)
            return output
        } catch (error: Throwable) {
            output.delete()
            throw error
        }
    }

    private fun encodeWebp(
        source: File,
        info: SourceInfo,
        targetW: Int,
        targetH: Int,
        output: File,
        quality: Int = WEBP_QUALITY,
    ) {
        var sample = 1
        while (info.width / (sample * 2) >= targetW && info.height / (sample * 2) >= targetH) sample *= 2
        val decoded = BitmapFactory.decodeFile(source.path, BitmapFactory.Options().apply { inSampleSize = sample })
            ?: throw IOException("图片无法读取")
        var working = decoded
        try {
            if (working.width > targetW || working.height > targetH) {
                val scaled = Bitmap.createScaledBitmap(working, targetW, targetH, true)
                if (scaled !== working) {
                    working.recycle()
                    working = scaled
                }
            }
            working = orient(working, info.orientation)
            FileOutputStream(output).use { stream ->
                val format = lossyWebpFormat()
                if (!working.compress(format, quality, stream)) throw IOException("图片压缩失败")
                stream.flush()
                stream.fd.sync()
            }
        } finally {
            working.recycle()
        }
    }

    private fun validateSource(file: File): String {
        val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.path, options)
        val mime = options.outMimeType?.takeIf { it in SUPPORTED_MIME_TYPES }
        if (mime == null || options.outWidth <= 0 || options.outHeight <= 0) {
            throw IOException("请选择可读取的 JPEG、PNG 或静态 WebP 图片")
        }
        if (mime == "image/webp") {
            val header = ByteArray(21)
            val count = file.inputStream().use { it.read(header) }
            if (count == header.size && String(header, 12, 4, Charsets.US_ASCII) == "VP8X" && header[20].toInt() and 2 != 0) {
                throw IOException("首版暂不支持动态 WebP 图片")
            }
        }
        validateDecoded(file)
        return mime
    }

    private fun validateDecoded(file: File) {
        decode(file, VALIDATION_DECODE_MAX_DIM).recycle()
    }

    private fun isReadableTarget(target: File): Boolean = target.isFile && target.length() > 0 && runCatching {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(target.path, bounds)
        bounds.outMimeType in SUPPORTED_MIME_TYPES && bounds.outWidth > 0 && bounds.outHeight > 0
    }.getOrDefault(false)

    private fun moveOrCopyFile(source: File, target: File) {
        try {
            Files.move(source.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING)
        } catch (_: IOException) {
            val staged = File(target.parentFile, "${target.name}.stage")
            try {
                FileOutputStream(staged).use { out ->
                    source.inputStream().use { it.copyTo(out) }
                    out.fd.sync()
                }
                if (!staged.renameTo(target)) {
                    Files.move(staged.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING)
                }
            } finally {
                staged.delete()
            }
        }
    }

    private fun retainPending(name: String, owner: String) {
        val owners = pending.getOrPut(name) { mutableMapOf() }
        owners[owner] = (owners[owner] ?: 0) + 1
    }

    fun committed(names: Set<String>) {
        names.forEach(pending::remove)
    }

    fun release(owner: String) {
        val iterator = pending.entries.iterator()
        while (iterator.hasNext()) {
            val entry = iterator.next()
            entry.value.remove(owner)
            if (entry.value.isEmpty()) iterator.remove()
        }
    }

    fun release(owner: String, names: Collection<String>) {
        names.forEach { name ->
            val owners = pending[name] ?: return@forEach
            val remaining = (owners[owner] ?: 0) - 1
            if (remaining > 0) owners[owner] = remaining else owners.remove(owner)
            if (owners.isEmpty()) pending.remove(name)
        }
    }

    fun reconcile(references: Set<String>) {
        directory.listFiles()?.forEach { candidate ->
            if (candidate.isFile && candidate.name !in references && candidate.name !in pending) candidate.delete()
        }
    }

    fun decode(name: String, maxDimension: Int = 1600): Bitmap = decode(file(name), maxDimension)

    fun aspectRatio(name: String): Float {
        val source = sourceInfo(file(name))
        return if (source.swapsAxes) source.height.toFloat() / source.width else source.width.toFloat() / source.height
    }

    @Suppress("DEPRECATION")
    fun decodeForDisplay(name: String, width: Int, height: Int, crop: Boolean): Bitmap {
        require(width > 0 && height > 0)
        val file = file(name)
        val source = sourceInfo(file)
        val targetWidth = if (source.swapsAxes) height else width
        val targetHeight = if (source.swapsAxes) width else height
        val scale = if (crop) max(targetWidth.toFloat() / source.width, targetHeight.toFloat() / source.height)
            else min(targetWidth.toFloat() / source.width, targetHeight.toFloat() / source.height)
        val regionWidth = if (crop) (targetWidth / scale).roundToInt().coerceIn(1, source.width) else source.width
        val regionHeight = if (crop) (targetHeight / scale).roundToInt().coerceIn(1, source.height) else source.height
        val region = Rect((source.width - regionWidth) / 2, (source.height - regionHeight) / 2,
            (source.width + regionWidth) / 2, (source.height + regionHeight) / 2)
        val requiredWidth = if (crop) min(targetWidth, regionWidth).toFloat() else source.width * scale.coerceAtMost(1f)
        val requiredHeight = if (crop) min(targetHeight, regionHeight).toFloat() else source.height * scale.coerceAtMost(1f)
        var sample = 1
        while (regionWidth / (sample * 2) >= requiredWidth && regionHeight / (sample * 2) >= requiredHeight) sample *= 2
        val options = BitmapFactory.Options().apply { inSampleSize = sample }
        val bitmap = if (crop) {
            val decoder = BitmapRegionDecoder.newInstance(file.path, false) ?: throw IOException("图片无法读取")
            try { decoder.decodeRegion(region, options) } finally { decoder.recycle() }
        } else BitmapFactory.decodeFile(file.path, options)
        return orient(bitmap ?: throw IOException("图片无法读取"), source.orientation)
    }

    private data class SourceInfo(val width: Int, val height: Int, val orientation: Int) {
        val swapsAxes get() = orientation in setOf(ExifInterface.ORIENTATION_TRANSPOSE, ExifInterface.ORIENTATION_ROTATE_90,
            ExifInterface.ORIENTATION_TRANSVERSE, ExifInterface.ORIENTATION_ROTATE_270)
    }

    private fun sourceInfo(file: File): SourceInfo {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.path, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) throw IOException("图片无法读取")
        return SourceInfo(bounds.outWidth, bounds.outHeight,
            ExifInterface(file).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL))
    }

    private fun decode(file: File, maxDimension: Int): Bitmap {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.path, bounds)
        var sample = 1
        while (maxOf(bounds.outWidth, bounds.outHeight) / sample > maxDimension) sample *= 2
        val bitmap = BitmapFactory.decodeFile(file.path, BitmapFactory.Options().apply { inSampleSize = sample })
            ?: throw IOException("图片无法读取")
        return orient(bitmap, ExifInterface(file).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL))
    }

    private fun orient(bitmap: Bitmap, orientation: Int): Bitmap {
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

    private data class TargetSize(val width: Int, val height: Int, val scale: Float)

    private fun targetRawDimensions(width: Int, height: Int): TargetSize {
        val short = min(width, height)
        val long = max(width, height)
        val scale = when {
            long <= MAX_STANDARD_LONG_EDGE -> 1f
            short <= MAX_PRESERVED_SHORT_EDGE -> {
                if (long > MAX_EXTREME_LONG_EDGE) MAX_EXTREME_LONG_EDGE.toFloat() / long else 1f
            }
            else -> {
                val standardScale = MAX_STANDARD_LONG_EDGE.toFloat() / long
                if (short * standardScale >= MIN_STANDARD_SHORT_EDGE) standardScale
                else min(MAX_PRESERVED_SHORT_EDGE.toFloat() / short, MAX_PANORAMA_LONG_EDGE.toFloat() / long)
            }
        }
        if (scale >= 1f) return TargetSize(width, height, 1f)
        return TargetSize((width * scale).roundToInt().coerceAtLeast(1), (height * scale).roundToInt().coerceAtLeast(1), scale)
    }

    private fun sha256Hex(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { stream ->
            val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
            while (true) {
                val count = stream.read(buffer)
                if (count < 0) break
                digest.update(buffer, 0, count)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    private fun lossyWebpFormat(): Bitmap.CompressFormat = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
        Bitmap.CompressFormat.WEBP_LOSSY
    } else {
        @Suppress("DEPRECATION")
        Bitmap.CompressFormat.WEBP
    }

    companion object {
        private const val MIN_FREE_BYTES = 1024L * 1024L
        private const val MAX_STANDARD_LONG_EDGE = 2048
        private const val MAX_PRESERVED_SHORT_EDGE = 1440
        private const val MIN_STANDARD_SHORT_EDGE = 1080
        private const val MAX_PANORAMA_LONG_EDGE = 8192
        private const val MAX_EXTREME_LONG_EDGE = 12288
        private const val WEBP_QUALITY = 90
        private const val MAX_BACKUP_LONG_EDGE = 2048
        private const val BACKUP_WEBP_QUALITY = 82
        private const val WEBP_REENCODE_SAVING_PERCENT = 85L
        private const val VALIDATION_DECODE_MAX_DIM = 512
        private const val WORK_DIR_NAME = "migration-work"
        private val SUPPORTED_MIME_TYPES = setOf("image/jpeg", "image/png", "image/webp")
        private val VALID_NAME_REGEX = Regex("([0-9a-f-]{36}|[0-9a-f]{64})\\.image")
        private val CANONICAL_NAME_REGEX = Regex("[0-9a-f]{64}\\.image")
    }
}
