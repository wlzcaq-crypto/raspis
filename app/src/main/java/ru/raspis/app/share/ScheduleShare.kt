package ru.raspis.app.share

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.net.Uri
import android.util.Base64
import com.google.zxing.BarcodeFormat
import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.EncodeHintType
import com.google.zxing.MultiFormatReader
import com.google.zxing.RGBLuminanceSource
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.qrcode.QRCodeWriter
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel
import kotlinx.serialization.json.Json
import ru.raspis.app.data.Schedule
import java.io.ByteArrayOutputStream
import java.util.zip.Deflater
import java.util.zip.Inflater

/**
 * Обмен расписанием без сервера: только уроки, кабинеты и звонки → сжатый текстовый код и QR.
 * Домашка, оценки и заметки не передаются.
 */
object ScheduleShare {
    private const val PREFIX = "ZVONOK1:"
    private val json = Json { ignoreUnknownKeys = true }
    private val CODE = Regex("ZVONOK1:([A-Za-z0-9_-]{20,})")

    fun encode(s: Schedule): String {
        val raw = json.encodeToString(Schedule.serializer(), s.normalized()).toByteArray()
        val d = Deflater(Deflater.BEST_COMPRESSION, true).apply { setInput(raw); finish() }
        val out = ByteArrayOutputStream()
        val buf = ByteArray(4096)
        while (!d.finished()) out.write(buf, 0, d.deflate(buf))
        d.end()
        return PREFIX + Base64.encodeToString(out.toByteArray(), Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)
    }

    /** Находит код в любом тексте (например, в пересланном сообщении). */
    fun decode(text: String): Schedule? {
        val m = CODE.find(text.replace(Regex("\\s"), "")) ?: return null
        return runCatching {
            val bytes = Base64.decode(m.groupValues[1], Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)
            val inf = Inflater(true).apply { setInput(bytes) }
            val out = ByteArrayOutputStream()
            val buf = ByteArray(4096)
            while (!inf.finished()) {
                val n = inf.inflate(buf)
                if (n == 0 && (inf.needsInput() || inf.needsDictionary())) break
                out.write(buf, 0, n)
            }
            inf.end()
            json.decodeFromString(Schedule.serializer(), out.toString("UTF-8")).normalized()
        }.getOrNull()?.takeIf { it.bells.isNotEmpty() }
    }

    fun shareText(code: String, title: String) =
        "Расписание «$title» для приложения «Звонок».\n" +
            "Открой «Звонок» → Настройки → Расписание → «Вставить код» (код из сообщения подставится сам).\n\n$code"

    fun qr(code: String, size: Int = 720): Bitmap {
        val hints = mapOf(EncodeHintType.ERROR_CORRECTION to ErrorCorrectionLevel.L, EncodeHintType.MARGIN to 2)
        val m = QRCodeWriter().encode(code, BarcodeFormat.QR_CODE, size, size, hints)
        val px = IntArray(size * size) { i -> if (m[i % size, i / size]) Color.BLACK else Color.WHITE }
        return Bitmap.createBitmap(px, size, size, Bitmap.Config.ARGB_8888)
    }

    /** Читает QR с картинки (скриншот или фото). */
    fun readQr(ctx: Context, uri: Uri): String? = runCatching {
        val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        ctx.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, opts) }
        var sample = 1
        while (maxOf(opts.outWidth, opts.outHeight) / sample > 2000) sample *= 2
        val bmp = ctx.contentResolver.openInputStream(uri)?.use {
            BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = sample })
        } ?: return null
        val px = IntArray(bmp.width * bmp.height)
        bmp.getPixels(px, 0, bmp.width, 0, 0, bmp.width, bmp.height)
        val src = RGBLuminanceSource(bmp.width, bmp.height, px)
        val hints = mapOf(DecodeHintType.TRY_HARDER to true, DecodeHintType.POSSIBLE_FORMATS to listOf(BarcodeFormat.QR_CODE))
        MultiFormatReader().decode(BinaryBitmap(HybridBinarizer(src)), hints).text
    }.getOrNull()
}
