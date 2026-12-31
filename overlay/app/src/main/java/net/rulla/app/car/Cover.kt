// SPDX-License-Identifier: GPL-3.0-or-later
package net.rulla.app.car

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF
import androidx.core.graphics.PathParser

/** The picture of a song for the car: 16:9, as a film. */
internal object Cover {
    private const val WIDTH = 1280
    private const val HEIGHT = 720
    private const val SIDE = 560
    private const val SMALL_WIDTH = 64
    private const val SMALL_HEIGHT = 36
    private val DARK = 0xFF121212.toInt()

    /** The mark of Rulla, on a square of 24. */
    private const val SQUARE =
        "M5.28 0.48H18.72C21.37 0.48 23.52 2.63 23.52 5.28V18.72C23.52 21.37 21.37 23.52 18.72 23.52H5.28C2.63 23.52 " +
            "0.48 21.37 0.48 18.72V5.28C0.48 2.63 2.63 0.48 5.28 0.48Z"
    private const val MARK =
        "M8.64 3.94L17.28 9.12L8.64 14.3Z M9.36 15.72a2.52 2.52 0 1 0 0.01 0Z M9.36 16.92a1.32 1.32 0 1 1 -0.01 0Z " +
            "M13.2 19.44H18.24V20.64H13.2Z"

    /** The cover, sharp in the middle, on a blurred and darkened copy of itself. */
    fun of(image: Bitmap): Bitmap {
        val out = Bitmap.createBitmap(WIDTH, HEIGHT, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        val smooth = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
        // a blur without a library: small, three passes of a box, and large again in two steps
        val width = minOf(image.width, image.height * 16 / 9)
        val height = width * 9 / 16
        var part = Bitmap.createBitmap(image, (image.width - width) / 2, (image.height - height) / 2, width, height)
        // by halves: one large step down takes single points and leaves hard edges
        while (part.width >= 2 * SMALL_WIDTH && part.height >= 2 * SMALL_HEIGHT) {
            part = Bitmap.createScaledBitmap(part, part.width / 2, part.height / 2, true)
        }
        // a copy that can be written, also if the size does not change
        val small = Bitmap.createScaledBitmap(part, SMALL_WIDTH, SMALL_HEIGHT, true).copy(Bitmap.Config.ARGB_8888, true)
        val points = IntArray(SMALL_WIDTH * SMALL_HEIGHT)
        small.getPixels(points, 0, SMALL_WIDTH, 0, 0, SMALL_WIDTH, SMALL_HEIGHT)
        Blur.box(points, SMALL_WIDTH, SMALL_HEIGHT, 3, 3)
        small.setPixels(points, 0, SMALL_WIDTH, 0, 0, SMALL_WIDTH, SMALL_HEIGHT)
        val soft = Bitmap.createScaledBitmap(small, 320, 180, true)
        canvas.drawBitmap(soft, null, Rect(0, 0, WIDTH, HEIGHT), smooth)
        canvas.drawColor(0xA0000000.toInt())
        val scale = minOf(SIDE.toFloat() / image.height, (WIDTH - 80f) / image.width)
        val w = image.width * scale
        val h = image.height * scale
        canvas.drawBitmap(image, null, RectF((WIDTH - w) / 2, (HEIGHT - h) / 2, (WIDTH + w) / 2, (HEIGHT + h) / 2), smooth)
        return out
    }

    /** For a song without a cover. */
    fun plain(): Bitmap {
        val out = Bitmap.createBitmap(WIDTH, HEIGHT, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        canvas.drawColor(DARK)
        canvas.translate((WIDTH - 240) / 2f, (HEIGHT - 240) / 2f)
        canvas.scale(10f, 10f)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        paint.color = 0xFFBE1E3C.toInt()
        draw(canvas, SQUARE, paint)
        paint.color = 0xFFFFFFFF.toInt()
        draw(canvas, MARK, paint)
        return out
    }

    private fun draw(canvas: Canvas, path: String, paint: Paint) {
        val shape: Path = PathParser.createPathFromPathData(path)
        canvas.drawPath(shape, paint)
    }
}
