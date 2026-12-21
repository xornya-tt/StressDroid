package com.example.stress

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.MatrixCursor
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.OpenableColumns
import java.io.File
import java.io.FileOutputStream
import java.util.Locale

/** Draws the result card and stores it as a PNG in the app cache. */
object ResultImage {
    const val FILE = "stressdroid_result.png"
    private const val W = 1080

    fun save(ctx: Context, r: BenchReport, device: String, gpu: String, date: String): Uri {
        val rowH = if (r.throttle) 520 else 190
        val bmp = Bitmap.createBitmap(W, 520 + rowH * r.tests.size + 80, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        c.drawColor(0xFF101318.toInt())
        fun text(t: String, x: Float, y: Float, size: Float, color: Int, bold: Boolean = false) {
            p.style = Paint.Style.FILL; p.color = color; p.textSize = size
            p.typeface = if (bold) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
            c.drawText(t, x, y, p)
        }
        text("StressDroid", 60f, 100f, 52f, Ui.TEXT, true)
        text(device.take(44), 60f, 162f, 34f, Ui.MUTED)
        text(gpu.take(52), 60f, 208f, 30f, Ui.MUTED)
        text(if (r.throttle) "${r.stability}%" else r.total.toString(), 60f, 390f, 170f, Ui.ACCENT, true)
        val what = if (r.throttle) "стабильность" + (if (r.partial) " (тест остановлен раньше)" else "") else "баллов"
        text("$what  ·  ${r.width}x${r.height}  ·  $date", 60f, 455f, 30f, Ui.MUTED)
        var y = 520f
        for (t in r.tests) {
            text(t.title, 60f, y + 40f, 40f, Ui.TEXT, true)
            text("%.1f FPS".format(Locale.US, t.fps), 800f, y + 40f, 40f, Ui.TEXT, true)
            GraphView.draw(c, p, t.series, t.series.size, 60f, y + 62f, W - 120f, rowH - 100f, 24f)
            y += rowH
        }
        FileOutputStream(File(ctx.cacheDir, FILE)).use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
        bmp.recycle()
        return Uri.parse("content://${ctx.packageName}.result/$FILE")
    }
}

/** Read-only access to that one PNG, for the app the user shares it with. */
class ResultProvider : ContentProvider() {
    private fun file() = File(context!!.cacheDir, ResultImage.FILE)
    override fun onCreate() = true
    override fun getType(uri: Uri) = "image/png"

    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor =
        ParcelFileDescriptor.open(file(), ParcelFileDescriptor.MODE_READ_ONLY)

    override fun query(uri: Uri, projection: Array<out String>?, selection: String?,
                       selectionArgs: Array<out String>?, sortOrder: String?): Cursor {
        val cols: Array<String> = projection?.map { it }?.toTypedArray()
            ?: arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE)
        val cursor = MatrixCursor(cols)
        cursor.addRow(cols.map<String, Any?> {
            when (it) {
                OpenableColumns.DISPLAY_NAME -> ResultImage.FILE
                OpenableColumns.SIZE -> file().length()
                else -> null
            }
        }.toTypedArray())
        return cursor
    }

    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?) = 0
    override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?) = 0
}
