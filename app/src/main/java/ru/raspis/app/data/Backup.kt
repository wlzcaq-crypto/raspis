package ru.raspis.app.data

import android.content.Context
import android.net.Uri
import java.io.ByteArrayInputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/** Бэкап в ZIP: data.json + фото домашки. Старые бэкапы (.json) тоже читаются. */
object Backup {
    fun export(ctx: Context, uri: Uri) {
        val json = Repo.exportJson(ctx)
        val photos = Repo.get(ctx).homework.flatMap { it.photos }.toSet()
        ctx.contentResolver.openOutputStream(uri, "wt")!!.use { out ->
            ZipOutputStream(out).use { z ->
                z.putNextEntry(ZipEntry("data.json")); z.write(json.toByteArray()); z.closeEntry()
                for (p in photos) {
                    val f = HwPhotos.file(ctx, p)
                    if (!f.exists()) continue
                    z.putNextEntry(ZipEntry("photos/$p")); f.inputStream().use { it.copyTo(z) }; z.closeEntry()
                }
            }
        }
    }

    /** null — успех, иначе текст ошибки. */
    fun import(ctx: Context, bytes: ByteArray): String? {
        if (bytes.size > 2 && bytes[0] == 'P'.code.toByte() && bytes[1] == 'K'.code.toByte()) {
            var json: String? = null
            ZipInputStream(ByteArrayInputStream(bytes)).use { z ->
                while (true) {
                    val e = z.nextEntry ?: break
                    val name = e.name
                    when {
                        name == "data.json" -> json = z.readBytes().decodeToString()
                        name.startsWith("photos/") && !name.contains("..") -> {
                            val fn = name.removePrefix("photos/")
                            if (fn.isNotBlank() && !fn.contains('/')) HwPhotos.file(ctx, fn).outputStream().use { z.copyTo(it) }
                        }
                    }
                }
            }
            return json?.let { Repo.importJson(ctx, it) } ?: "В архиве нет data.json"
        }
        return Repo.importJson(ctx, bytes.decodeToString())
    }
}
