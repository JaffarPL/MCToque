package app.toque.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.view.View

/** Une note en cinq étoiles, remplies à la fraction près (4,5 : la dernière à moitié). */
class Stars(context: Context, private val size: Int) : View(context) {
    private val on = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Ui.ACCENT_INK }
    private val off = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Ui.STROKE }
    private val path = Path()

    var value = 0.0
        set(v) {
            field = v.coerceIn(0.0, COUNT.toDouble())
            invalidate()
        }

    init {
        // Contours nets sur Android 6, comme pour Icon.
        setLayerType(LAYER_TYPE_SOFTWARE, null)
        val r = size / 2f
        for (n in 0 until COUNT) for (i in 0 until 10) {
            val a = Math.toRadians((-90 + i * 36).toDouble())
            val d = if (i % 2 == 0) r else r * 0.45f
            val x = n * step + r + (d * Math.cos(a)).toFloat()
            val y = r * 1.05f + (d * Math.sin(a)).toFloat()
            if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
            if (i == 9) path.close()
        }
    }

    private val step: Float get() = size * 1.15f

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) =
        setMeasuredDimension(Math.ceil((step * (COUNT - 1) + size).toDouble()).toInt(), size)

    override fun onDraw(canvas: Canvas) {
        canvas.drawPath(path, off)
        val whole = Math.floor(value).toInt()
        canvas.clipRect(0f, 0f, whole * step + ((value - whole) * size).toFloat(), height.toFloat())
        canvas.drawPath(path, on)
    }

    private companion object { const val COUNT = 5 }
}
