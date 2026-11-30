package app.rose

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.view.View
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.random.Random

enum class Emotion { NEUTRAL, HAPPY, SAD, SURPRISED, ANGRY, THINKING }
enum class Mode { IDLE, LISTENING, THINKING, SPEAKING }

/** وجه روز: عينان مربعتان مستديرتان + فم منحني، كلها تتحرك بسلاسة نحو "وضعية" الهدف. */
class FaceView(context: Context) : View(context) {

    @Volatile private var emotion = Emotion.NEUTRAL
    @Volatile private var mode = Mode.IDLE
    @Volatile private var ext = 0f   // مستوى الفم القادم من الصوت
    @Volatile private var mic = 0f   // مستوى الميكروفون

    fun setEmotion(e: Emotion) { emotion = e }
    fun setMode(m: Mode) { mode = m }
    fun setMouthLevel(v: Float) { ext = v.coerceIn(0f, 1f) }
    fun setMicLevel(v: Float) { mic = v.coerceIn(0f, 1f) }

    private companion object {
        const val EW = 0; const val EH = 1; const val TILT = 2; const val LX = 3
        const val LY = 4; const val SM = 5; const val MW = 6; const val OPEN = 7
        val COLOR = 0xFF86D7FF.toInt()
        // عرض العين، ارتفاعها، ميلها، نظرة س، نظرة ص، الابتسامة، عرض الفم، فتح الفم
        val POSES = mapOf(
            Emotion.NEUTRAL to floatArrayOf(1f, 1f, 0f, 0f, 0f, .35f, 1f, 0f),
            Emotion.HAPPY to floatArrayOf(1.05f, .6f, 0f, 0f, 0f, .95f, 1.2f, 0f),
            Emotion.SAD to floatArrayOf(.95f, .95f, 12f, 0f, .5f, -.5f, .8f, 0f),
            Emotion.SURPRISED to floatArrayOf(1.1f, 1.25f, 0f, 0f, -.2f, 0f, .5f, .55f),
            Emotion.ANGRY to floatArrayOf(1.05f, .7f, -14f, 0f, .1f, -.25f, .9f, 0f),
            Emotion.THINKING to floatArrayOf(.95f, .95f, 0f, .7f, -1f, 0f, .55f, 0f)
        )
        val LISTEN = floatArrayOf(1.08f, 1.1f, 0f, 0f, 0f, .3f, 1f, 0f)
    }

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val path = Path()
    private val rect = RectF()
    private val cur = POSES.getValue(Emotion.NEUTRAL).copyOf()
    private var last = 0L
    private var t = 0f
    private var openNow = 0f
    private var blinkT = -1f
    private var nextBlink = 3f

    override fun onDraw(canvas: Canvas) {
        val now = System.nanoTime()
        val dt = if (last == 0L) 0.016f else ((now - last) / 1e9f).coerceAtMost(0.05f)
        last = now; t += dt

        val m = mode; val e = emotion
        val listening = m == Mode.LISTENING && e == Emotion.NEUTRAL
        val tgt = when {
            m == Mode.THINKING -> POSES.getValue(Emotion.THINKING)
            listening -> LISTEN
            else -> POSES.getValue(e)
        }.copyOf()
        if (listening) {
            tgt[LX] = sin(t * 1.3f) * .55f
            tgt[EW] *= 1f + mic * .2f; tgt[EH] *= 1f + mic * .2f
        } else if (m == Mode.IDLE) {
            tgt[LX] += sin(t * .5f) * .15f
            tgt[EH] *= 1f + .02f * sin(t * 1.7f)
        }
        val k = 1f - exp(-dt * 11f)
        for (i in 0 until 8) cur[i] += (tgt[i] - cur[i]) * k

        // مزامنة الفم مع الصوت
        ext *= exp(-dt * 7f)
        val want = max(cur[OPEN], if (m == Mode.SPEAKING) ext else 0f)
        openNow += (want - openNow) * (1f - exp(-dt * (if (want > openNow) 32f else 16f)))

        // رمش
        if (blinkT < 0f) {
            nextBlink -= dt
            if (nextBlink <= 0f) blinkT = 0f
        } else {
            blinkT += dt / 0.16f
            if (blinkT >= 1f) { blinkT = -1f; nextBlink = 2.5f + Random.nextFloat() * 3f }
        }
        val blink = if (blinkT < 0f) 1f else 1f - 0.92f * sin(PI.toFloat() * blinkT)

        val h = height.toFloat(); val cx = width / 2f
        canvas.drawColor(Color.BLACK)
        val ew = .17f * h * cur[EW]
        val eh = .17f * h * cur[EH] * blink
        val gap = .2f * h
        val ey = .46f * h + cur[LY] * .04f * h
        val dx = cur[LX] * .035f * h
        eye(canvas, cx - gap + dx, ey, ew, eh, -cur[TILT])
        eye(canvas, cx + gap + dx, ey, ew, eh, cur[TILT])
        mouth(canvas, cx + dx * .5f, .61f * h + cur[LY] * .02f * h, h)
        postInvalidateOnAnimation()
    }

    private fun eye(c: Canvas, x: Float, y: Float, w: Float, hh: Float, rot: Float) {
        c.save(); c.rotate(rot, x, y)
        val r = min(w, hh) * .3f
        paint.style = Paint.Style.FILL; paint.color = COLOR
        for (i in 3 downTo 1) {          // توهج
            val g = i * .014f * height
            paint.alpha = 20
            rect.set(x - w / 2 - g, y - hh / 2 - g, x + w / 2 + g, y + hh / 2 + g)
            c.drawRoundRect(rect, r + g, r + g, paint)
        }
        paint.alpha = 255
        rect.set(x - w / 2, y - hh / 2, x + w / 2, y + hh / 2)
        c.drawRoundRect(rect, r, r, paint)
        c.restore()
    }

    private fun mouth(c: Canvas, cx: Float, my: Float, h: Float) {
        val half = .115f * h * cur[MW]
        val x0 = cx - half; val x1 = cx + half
        val d = cur[SM] * .045f * h            // انحناء المنتصف (موجب = ابتسامة)
        val o = openNow * .13f * h             // مقدار فتح الفم
        path.reset()
        path.moveTo(x0, my)
        path.quadTo(cx, my + 2 * d, x1, my)
        path.quadTo(cx, 2 * (my + d + o) - my, x0, my)
        path.close()
        paint.style = Paint.Style.STROKE
        paint.strokeCap = Paint.Cap.ROUND; paint.strokeJoin = Paint.Join.ROUND
        paint.color = COLOR
        for (i in 3 downTo 1) {
            paint.strokeWidth = .024f * h + i * .02f * h
            paint.alpha = 18
            c.drawPath(path, paint)
        }
        if (o > 2f) {
            paint.style = Paint.Style.FILL; paint.color = Color.BLACK
            c.drawPath(path, paint)
        }
        paint.style = Paint.Style.STROKE; paint.color = COLOR
        paint.strokeWidth = .024f * h; paint.alpha = 255
        c.drawPath(path, paint)
    }
}
