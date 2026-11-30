package com.example.ui.components

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.text.TextUtils
import android.util.Log
import android.widget.Toast
import androidx.core.content.FileProvider
import com.example.R
import com.example.model.AiIdentificationResult
import java.io.File
import java.io.FileOutputStream

private const val TAG = "ShareResult"

/** Tautan aplikasi di Google Play (dipakai di teks berbagi). */
fun playStoreLink(context: Context): String =
    "https://play.google.com/store/apps/details?id=${context.packageName}"

/**
 * Membagikan hasil identifikasi sebagai gambar kartu (4:5, cocok untuk WhatsApp/Instagram)
 * beserta teks singkat dan tautan Google Play. Setiap hasil yang dibagikan sekaligus jadi promosi.
 */
fun shareIdentificationResult(context: Context, result: AiIdentificationResult, photo: Bitmap?) {
    val text = buildString {
        append("🌿 ${result.commonName}")
        if (result.scientificName.isNotBlank() && result.scientificName != "-") append(" (${result.scientificName})")
        append("\n")
        result.toxicityWarning?.takeIf { it.isNotBlank() }?.let { append("⚠️ $it\n") }
        append("\nSaya kenali pakai aplikasi ${context.getString(R.string.app_name)}, gratis 3x sehari: ")
        append(playStoreLink(context))
    }
    val intent = Intent(Intent.ACTION_SEND).apply {
        putExtra(Intent.EXTRA_TEXT, text)
        type = "text/plain"
    }
    try {
        val card = renderResultCard(context, result, photo)
        val dir = File(context.cacheDir, "share").apply { mkdirs() }
        val file = File(dir, "hasil-identifikasi.png")
        FileOutputStream(file).use { card.compress(Bitmap.CompressFormat.PNG, 100, it) }
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
        intent.type = "image/png"
        intent.putExtra(Intent.EXTRA_STREAM, uri)
        intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    } catch (e: Exception) {
        // Gambar gagal dibuat: tetap bagikan teksnya saja.
        Log.w(TAG, "Could not render share card", e)
    }
    try {
        context.startActivity(
            Intent.createChooser(intent, "Bagikan hasil").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        )
    } catch (e: ActivityNotFoundException) {
        Toast.makeText(context, "Tidak ada aplikasi untuk berbagi.", Toast.LENGTH_SHORT).show()
    }
}

/** Menggambar kartu hasil 1080×1350. */
internal fun renderResultCard(context: Context, result: AiIdentificationResult, photo: Bitmap?): Bitmap {
    val w = 1080
    val h = 1350
    val pad = 72f
    val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
    val c = Canvas(out)

    // Latar hijau tua dengan gradasi.
    val bg = Paint().apply {
        shader = LinearGradient(0f, 0f, 0f, h.toFloat(), Color.parseColor("#1F5A3C"), Color.parseColor("#0F2A1D"), Shader.TileMode.CLAMP)
    }
    c.drawRect(0f, 0f, w.toFloat(), h.toFloat(), bg)

    // Foto tanaman (dipotong di tengah) dengan sudut membulat.
    val photoRect = RectF(pad, pad, w - pad, pad + 600f)
    if (photo != null) {
        val src = centerCropRect(photo.width, photo.height, photoRect.width() / photoRect.height())
        c.save()
        val clip = android.graphics.Path().apply { addRoundRect(photoRect, 48f, 48f, android.graphics.Path.Direction.CW) }
        c.clipPath(clip)
        c.drawBitmap(photo, src, photoRect, Paint(Paint.FILTER_BITMAP_FLAG))
        c.restore()
    } else {
        c.drawRoundRect(photoRect, 48f, 48f, Paint().apply { color = Color.parseColor("#2E7D32") })
    }

    var y = photoRect.bottom + 70f
    val name = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        textSize = 76f
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
    }
    y = drawText(c, result.commonName, name, pad, y, (w - 2 * pad).toInt(), maxLines = 2)

    if (result.scientificName.isNotBlank() && result.scientificName != "-") {
        val sci = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#B7F5C5")
            textSize = 44f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.ITALIC)
        }
        y = drawText(c, result.scientificName, sci, pad, y + 6f, (w - 2 * pad).toInt(), maxLines = 1)
    }

    val body = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#E5F2E8"); textSize = 36f }
    val warning = result.toxicityWarning?.takeIf { it.isNotBlank() }
    if (warning != null) {
        y = drawText(c, "⚠️ $warning", body.apply { color = Color.parseColor("#FECACA") }, pad, y + 28f, (w - 2 * pad).toInt(), maxLines = 2)
    } else if (result.description.isNotBlank()) {
        y = drawText(c, result.description, body, pad, y + 28f, (w - 2 * pad).toInt(), maxLines = 3)
    }

    // Kaki kartu: ikon + nama aplikasi + ajakan.
    val footerTop = h - pad - 120f
    BitmapFactory.decodeResource(context.resources, R.drawable.ic_app_foreground_img)?.let { icon ->
        c.drawBitmap(icon, null, RectF(pad, footerTop, pad + 120f, footerTop + 120f), Paint(Paint.FILTER_BITMAP_FLAG))
    }
    val brand = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        textSize = 44f
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
    }
    c.drawText(context.getString(R.string.app_name), pad + 150f, footerTop + 52f, brand)
    val cta = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#B7F5C5"); textSize = 32f }
    c.drawText("Foto tanaman, langsung tahu namanya · Google Play", pad + 150f, footerTop + 102f, cta)
    return out
}

private fun drawText(c: Canvas, text: String, paint: TextPaint, x: Float, y: Float, width: Int, maxLines: Int): Float {
    val layout = StaticLayout.Builder.obtain(text, 0, text.length, paint, width)
        .setAlignment(Layout.Alignment.ALIGN_NORMAL)
        .setMaxLines(maxLines)
        .setEllipsize(TextUtils.TruncateAt.END)
        .build()
    c.save()
    c.translate(x, y)
    layout.draw(c)
    c.restore()
    return y + layout.height
}

private fun centerCropRect(srcW: Int, srcH: Int, targetRatio: Float): Rect {
    val srcRatio = srcW.toFloat() / srcH
    return if (srcRatio > targetRatio) {
        val newW = (srcH * targetRatio).toInt()
        val left = (srcW - newW) / 2
        Rect(left, 0, left + newW, srcH)
    } else {
        val newH = (srcW / targetRatio).toInt()
        val top = (srcH - newH) / 2
        Rect(0, top, srcW, top + newH)
    }
}
