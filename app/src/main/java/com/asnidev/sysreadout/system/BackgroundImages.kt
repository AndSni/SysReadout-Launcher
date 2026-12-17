package com.asnidev.sysreadout.system

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.ExifInterface
import android.net.Uri
import android.util.Log
import com.asnidev.sysreadout.data.PageBackground
import java.io.File
import java.util.UUID
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * The pictures behind home pages: copies of picked images in filesDir/backgrounds,
 * cropped and scaled to the screen. Android's backup leaves the folder out.
 * All functions read or write files: call them off the main thread.
 */
object BackgroundImages {

    private const val TAG = "BackgroundImages"
    private const val DIR = "backgrounds"

    /** No screen needs more; it bounds what a picked image can make us allocate. */
    private const val MAX_SIDE = 4096
    private const val MAX_DECODED_PIXELS = 8_000_000L
    private const val MAX_SOURCE_BYTES = 64L * 1024 * 1024
    private const val MAX_SOURCE_SIDE = 60_000

    private fun dir(context: Context) = File(context.filesDir, DIR)

    /**
     * Copies the image at [uri], center-cropped to the shape of a [width] by [height]
     * screen and no larger than it. Returns the new file's name, or null if the
     * image can't be used.
     */
    fun import(context: Context, uri: Uri, width: Int, height: Int): String? = try {
        save(context, uri, width.coerceIn(1, MAX_SIDE), height.coerceIn(1, MAX_SIDE))
    } catch (e: Exception) {
        Log.w(TAG, "couldn't import the image", e)
        null
    } catch (e: OutOfMemoryError) {
        Log.w(TAG, "image too big", e)
        null
    }

    /**
     * One private copy of the picked image. The size check and the decode then see
     * the same bytes, whatever the app that serves [uri] sends the next time.
     */
    private fun copy(context: Context, uri: Uri, into: File): Boolean =
        context.contentResolver.openInputStream(uri)?.use { input ->
            into.outputStream().use { output ->
                val buffer = ByteArray(64 * 1024)
                var total = 0L
                while (true) {
                    val n = input.read(buffer)
                    if (n < 0) break
                    total += n
                    if (total > MAX_SOURCE_BYTES) return false
                    output.write(buffer, 0, n)
                }
                true
            }
        } ?: false

    private fun save(context: Context, uri: Uri, width: Int, height: Int): String? {
        val original = File(dir(context).apply { mkdirs() }, "source-${UUID.randomUUID()}.tmp")
        return try {
            if (copy(context, uri, original)) convert(context, original, width, height) else null
        } finally {
            original.delete()
        }
    }

    private fun convert(context: Context, original: File, width: Int, height: Int): String? {
        fun open() = original.inputStream()
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        open().use { BitmapFactory.decodeStream(it, null, bounds) }
        val w = bounds.outWidth
        val h = bounds.outHeight
        if (w !in 1..MAX_SOURCE_SIDE || h !in 1..MAX_SOURCE_SIDE) return null

        // Missing or broken EXIF means the pixels are upright already.
        val orientation = runCatching {
            open().use { ExifInterface(it).getAttributeInt(ExifInterface.TAG_ORIENTATION, 1) }
        }.getOrDefault(1)
        val turned = orientation in 5..8
        // The screen's shape as the stored pixels see it: a centered crop stays centered when turned.
        val tw = if (turned) height else width
        val th = if (turned) width else height

        val options = BitmapFactory.Options().apply { inSampleSize = sampleSize(w, h, tw, th, MAX_DECODED_PIXELS) }
        val source = open().use { BitmapFactory.decodeStream(it, null, options) } ?: return null
        val (cw, ch) = cropSize(source.width, source.height, tw, th)
        val scale = min(1f, max(tw.toFloat() / cw, th.toFloat() / ch))
        val matrix = Matrix().apply {
            setScale(scale, scale)
            when (orientation) {
                ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> postScale(-1f, 1f)
                ExifInterface.ORIENTATION_ROTATE_180 -> postRotate(180f)
                ExifInterface.ORIENTATION_FLIP_VERTICAL -> postScale(1f, -1f)
                ExifInterface.ORIENTATION_TRANSPOSE -> { postRotate(90f); postScale(-1f, 1f) }
                ExifInterface.ORIENTATION_ROTATE_90 -> postRotate(90f)
                ExifInterface.ORIENTATION_TRANSVERSE -> { postRotate(270f); postScale(-1f, 1f) }
                ExifInterface.ORIENTATION_ROTATE_270 -> postRotate(270f)
            }
        }
        val result = Bitmap.createBitmap(source, (source.width - cw) / 2, (source.height - ch) / 2, cw, ch, matrix, true)
        if (result !== source) source.recycle()

        val folder = dir(context)
        val name = "bg-${UUID.randomUUID()}.jpg"
        val temp = File(folder, "$name.tmp")
        val written = try {
            temp.outputStream().use { result.compress(Bitmap.CompressFormat.JPEG, 92, it) } &&
                temp.renameTo(File(folder, name))
        } finally {
            temp.delete()
            result.recycle()
        }
        return if (written) name else null
    }

    /** The saved image, or null if it is missing or broken. [sample] above 1 gives a smaller copy. */
    fun load(context: Context, name: String, sample: Int = 1): Bitmap? {
        if (!PageBackground.isFileName(name)) return null
        val file = File(dir(context), name)
        if (!file.isFile) return null
        return try {
            BitmapFactory.decodeFile(file.path, BitmapFactory.Options().apply { inSampleSize = sample })
        } catch (e: OutOfMemoryError) {
            Log.w(TAG, "no memory for the background", e)
            null
        }
    }

    /** Deletes every file that no page uses. */
    fun prune(context: Context, keep: Set<String>) {
        dir(context).listFiles()?.filter { it.name !in keep }?.forEach { it.delete() }
    }

    /** The largest centered part of a [w] by [h] image with the shape of [tw] by [th]. */
    internal fun cropSize(w: Int, h: Int, tw: Int, th: Int): Pair<Int, Int> =
        if (w.toLong() * th > h.toLong() * tw) {
            (h.toFloat() * tw / th).roundToInt().coerceIn(1, w) to h
        } else {
            w to (w.toFloat() * th / tw).roundToInt().coerceIn(1, h)
        }

    /**
     * The power of two to decode at: as small as possible while the crop still
     * covers the target, and smaller still if the whole image would be over [maxPixels].
     */
    internal fun sampleSize(w: Int, h: Int, tw: Int, th: Int, maxPixels: Long): Int {
        val (cw, ch) = cropSize(w, h, tw, th)
        var sample = 1
        while (cw / (sample * 2) >= tw && ch / (sample * 2) >= th) sample *= 2
        while (w.toLong() * h / (sample.toLong() * sample) > maxPixels) sample *= 2
        return sample
    }
}
