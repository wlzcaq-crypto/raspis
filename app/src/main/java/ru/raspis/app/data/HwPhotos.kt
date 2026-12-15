package ru.raspis.app.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.net.Uri
import androidx.exifinterface.media.ExifInterface
import java.io.File
import java.util.UUID

/** Фото к домашке: хранятся в filesDir/hw_photos, сжатыми до 1600px (JPEG). */
object HwPhotos {
    private const val MAX_SIDE = 1600

    fun dir(ctx: Context) = File(ctx.applicationContext.filesDir, "hw_photos").apply { mkdirs() }

    fun file(ctx: Context, name: String) = File(dir(ctx), name)

    /** Копирует картинку (галерея / камера) к себе, возвращает имя файла или null. */
    fun import(ctx: Context, uri: Uri): String? = runCatching {
        val cr = ctx.contentResolver
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        cr.openInputStream(uri)!!.use { BitmapFactory.decodeStream(it, null, bounds) }
        var sample = 1
        while (maxOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= MAX_SIDE) sample *= 2
        var bmp = cr.openInputStream(uri)!!.use {
            BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = sample })
        } ?: return null
        val rotation = runCatching {
            cr.openInputStream(uri)!!.use { ExifInterface(it).rotationDegrees }
        }.getOrDefault(0)
        val scale = MAX_SIDE.toFloat() / maxOf(bmp.width, bmp.height)
        if (rotation != 0 || scale < 1f) {
            val m = Matrix().apply {
                if (scale < 1f) postScale(scale, scale)
                if (rotation != 0) postRotate(rotation.toFloat())
            }
            val r = Bitmap.createBitmap(bmp, 0, 0, bmp.width, bmp.height, m, true)
            if (r !== bmp) bmp.recycle()
            bmp = r
        }
        val name = "${UUID.randomUUID()}.jpg"
        file(ctx, name).outputStream().use { bmp.compress(Bitmap.CompressFormat.JPEG, 85, it) }
        bmp.recycle()
        name
    }.getOrNull()

    /** Уменьшенная копия для превью. */
    fun thumbnail(ctx: Context, name: String, size: Int): Bitmap? = runCatching {
        val f = file(ctx, name)
        val b = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(f.path, b)
        var sample = 1
        while (minOf(b.outWidth, b.outHeight) / (sample * 2) >= size) sample *= 2
        BitmapFactory.decodeFile(f.path, BitmapFactory.Options().apply { inSampleSize = sample })
    }.getOrNull()

    fun delete(ctx: Context, names: Collection<String>) {
        names.forEach { runCatching { file(ctx, it).delete() } }
    }

    /** Удаляет файлы, на которые не ссылается ни одно ДЗ. */
    fun cleanup(ctx: Context, data: AppData) {
        val used = data.homework.flatMap { it.photos }.toSet()
        val cutoff = System.currentTimeMillis() - 10 * 60_000 // не трогаем только что добавленные
        dir(ctx).listFiles()?.forEach { f ->
            if (f.name !in used && f.lastModified() < cutoff) f.delete()
        }
    }
}
