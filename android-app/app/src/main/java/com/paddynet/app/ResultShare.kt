package com.paddynet.app

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Typeface
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.annotation.RequiresApi
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.core.content.res.ResourcesCompat
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** "Share" turns the result into one picture (photo + disease + confidence); "Save photo" keeps the leaf photo in the gallery. */
object ResultShare {

    private const val WIDTH = 1080
    private const val PHOTO_HEIGHT = 810
    private const val PANEL_HEIGHT = 380
    private const val PAD = 64f

    /** Draws the share picture. Colours follow the app's current light or dark theme. */
    fun compose(context: Context, photo: Bitmap?, index: Int, confidence: Float, timestamp: Long): Bitmap {
        val out = Bitmap.createBitmap(WIDTH, PHOTO_HEIGHT + PANEL_HEIGHT, Bitmap.Config.ARGB_8888)
        val c = Canvas(out)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        val color = DiseaseInfo.color(context, index)

        // Photo, centre-cropped to 4:3
        c.drawColor(ContextCompat.getColor(context, R.color.pn_surface_high))
        if (photo != null) {
            val scale = maxOf(WIDTH / photo.width.toFloat(), PHOTO_HEIGHT / photo.height.toFloat())
            val w = (WIDTH / scale).toInt()
            val h = (PHOTO_HEIGHT / scale).toInt()
            val left = (photo.width - w) / 2
            val top = (photo.height - h) / 2
            c.drawBitmap(photo, Rect(left, top, left + w, top + h), Rect(0, 0, WIDTH, PHOTO_HEIGHT), paint)
        }

        // Result panel in the disease's colours, like the card on screen
        paint.color = DiseaseInfo.tint(context, index)
        c.drawRect(0f, PHOTO_HEIGHT.toFloat(), WIDTH.toFloat(), (PHOTO_HEIGHT + PANEL_HEIGHT).toFloat(), paint)
        // Soft rounded edge between photo and panel
        c.drawRoundRect(RectF(0f, PHOTO_HEIGHT - 28f, WIDTH.toFloat(), PHOTO_HEIGHT + 28f), 28f, 28f, paint)
        paint.color = color
        c.drawRect(0f, PHOTO_HEIGHT.toFloat(), 14f, (PHOTO_HEIGHT + PANEL_HEIGHT).toFloat(), paint)

        val bold = ResourcesCompat.getFont(context, R.font.nunito_bold) ?: Typeface.DEFAULT_BOLD
        val extraBold = ResourcesCompat.getFont(context, R.font.nunito_extrabold) ?: Typeface.DEFAULT_BOLD
        val maxWidth = WIDTH - 2 * PAD
        var y = PHOTO_HEIGHT + 80f

        paint.typeface = extraBold
        paint.textSize = 34f
        paint.color = color
        val kicker = context.getString(
            if (index == DiseaseInfo.NORMAL_INDEX) R.string.healthy_label else R.string.detected_label
        )
        c.drawText(kicker.uppercase(Locale.getDefault()), PAD, y, paint)

        y += 86f
        paint.textSize = 76f
        paint.color = ContextCompat.getColor(context, R.color.pn_on_surface)
        val name = DiseaseInfo.name(context, index)
        while (paint.measureText(name) > maxWidth && paint.textSize > 40f) paint.textSize -= 2f
        c.drawText(name, PAD, y, paint)

        y += 62f
        paint.typeface = bold
        paint.textSize = 38f
        paint.color = color
        val percent = context.getString(R.string.confidence_short, confidence * 100)
        c.drawText(percent, PAD, y, paint)
        val percentWidth = paint.measureText(percent)
        paint.color = ContextCompat.getColor(context, R.color.pn_on_surface_variant)
        val date = SimpleDateFormat("d MMM yyyy, h:mm a", Locale.getDefault()).format(Date(timestamp))
        c.drawText("  ·  $date", PAD + percentWidth, y, paint)

        // Footer: logo + wordmark
        val footerY = PHOTO_HEIGHT + PANEL_HEIGHT - 52f
        val logo = ContextCompat.getDrawable(context, R.drawable.ic_logo)
        val logoSize = 52
        logo?.setBounds(PAD.toInt(), (footerY - 40).toInt(), PAD.toInt() + logoSize, (footerY - 40).toInt() + logoSize)
        logo?.draw(c)
        paint.typeface = extraBold
        paint.textSize = 36f
        paint.color = ContextCompat.getColor(context, R.color.pn_wordmark_text)
        val wordX = PAD + logoSize + 14f
        c.drawText("Paddy", wordX, footerY, paint)
        val paddyWidth = paint.measureText("Paddy")
        paint.color = ContextCompat.getColor(context, R.color.pn_wordmark_accent)
        c.drawText("Net", wordX + paddyWidth, footerY, paint)

        paint.typeface = bold
        paint.textSize = 26f
        paint.color = ContextCompat.getColor(context, R.color.pn_on_surface_variant)
        val note = context.getString(R.string.share_note)
        c.drawText(note, WIDTH - PAD - paint.measureText(note), footerY, paint)
        return out
    }

    /** Opens the Android share sheet (WhatsApp, Telegram, etc.) with the picture. */
    fun share(context: Context, picture: Bitmap, text: String) {
        val dir = File(context.cacheDir, "shared").apply { mkdirs() }
        val file = File(dir, "paddynet_result.jpg")
        file.outputStream().use { picture.compress(Bitmap.CompressFormat.JPEG, 92, it) }
        val uri = FileProvider.getUriForFile(context, context.packageName + ".fileprovider", file)
        val send = Intent(Intent.ACTION_SEND)
            .setType("image/jpeg")
            .putExtra(Intent.EXTRA_STREAM, uri)
            .putExtra(Intent.EXTRA_TEXT, text)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        context.startActivity(Intent.createChooser(send, context.getString(R.string.share_result)))
    }

    /** Saving into Pictures/PaddyNet needs no permission on Android 10 and newer. */
    fun canSavePhoto(): Boolean = Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q

    /** Copies the original leaf photo into Pictures/PaddyNet. Returns false if it failed. */
    @RequiresApi(Build.VERSION_CODES.Q)
    fun savePhoto(context: Context, imagePath: String, timestamp: Long): Boolean = runCatching {
        val source = File(imagePath)
        if (!source.exists()) return false
        val name = "PaddyNet_" + SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date(timestamp)) + ".jpg"
        val values = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, name)
            put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
            put(MediaStore.Images.Media.RELATIVE_PATH, Environment.DIRECTORY_PICTURES + "/PaddyNet")
            put(MediaStore.Images.Media.IS_PENDING, 1)
        }
        val resolver = context.contentResolver
        val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values) ?: return false
        try {
            resolver.openOutputStream(uri)?.use { out -> source.inputStream().use { it.copyTo(out) } }
                ?: error("Could not open gallery file")
            values.clear()
            values.put(MediaStore.Images.Media.IS_PENDING, 0)
            resolver.update(uri, values, null, null)
        } catch (e: Exception) {
            resolver.delete(uri, null, null)
            throw e
        }
        true
    }.getOrDefault(false)
}
