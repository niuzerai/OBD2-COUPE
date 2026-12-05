package com.coupeobd

import android.content.Context
import android.content.res.Configuration
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatDelegate

/** Session partagée : survit au changement de thème / rotation de l'écran. */
object AppState {
    var session: ObdSession? = null
}

object Prefs {
    val WINDOWS = longArrayOf(10_000, 30_000, 60_000, 600_000)
    val WINDOW_LABELS = arrayOf("10 secondes", "30 secondes", "1 minute", "10 minutes")
    val THEME_LABELS = arrayOf("Automatique (comme le téléphone)", "Clair", "Sombre")

    private fun p(c: Context) = c.getSharedPreferences("coupeobd", Context.MODE_PRIVATE)
    fun theme(c: Context) = p(c).getInt("theme", 0)
    fun setTheme(c: Context, v: Int) = p(c).edit().putInt("theme", v).apply()
    fun windowIdx(c: Context) = p(c).getInt("window", 1)
    fun setWindowIdx(c: Context, v: Int) = p(c).edit().putInt("window", v).apply()
    fun windowMs(c: Context) = WINDOWS[windowIdx(c)]
    fun keepScreen(c: Context) = p(c).getBoolean("keep_screen", true)
    fun setKeepScreen(c: Context, v: Boolean) = p(c).edit().putBoolean("keep_screen", v).apply()
    val SPEED_LABELS = arrayOf(
        "Complète : toutes les valeurs à chaque tour (plus lent)",
        "Équilibrée (conseillé)",
        "Rapide : priorité aux valeurs affichées"
    )
    fun speedMode(c: Context) = p(c).getInt("speed", 1)
    fun setSpeedMode(c: Context, v: Int) = p(c).edit().putInt("speed", v).apply()
    fun batching(c: Context) = p(c).getBoolean("batching", true)
    fun setBatching(c: Context, v: Boolean) = p(c).edit().putBoolean("batching", v).apply()
    val ORIENT_LABELS = arrayOf("Automatique", "Portrait", "Paysage")
    fun orientation(c: Context) = p(c).getInt("orientation", 0)
    fun setOrientation(c: Context, v: Int) = p(c).edit().putInt("orientation", v).apply()
    fun carMode(c: Context) = p(c).getBoolean("car_mode", false)
    fun setCarMode(c: Context, v: Boolean) = p(c).edit().putBoolean("car_mode", v).apply()
    fun tab(c: Context) = p(c).getInt("graph_tab", 0)
    fun setTab(c: Context, v: Int) = p(c).edit().putInt("graph_tab", v).apply()
    fun order(c: Context, tab: Int): List<String> =
        (p(c).getString("order_$tab", "") ?: "").split(",").filter { it.isNotEmpty() }
    fun setOrder(c: Context, tab: Int, l: List<String>) = p(c).edit().putString("order_$tab", l.joinToString(",")).apply()
    fun lastMac(c: Context): String? = p(c).getString("last_mac", null)
    fun setLastMac(c: Context, v: String) = p(c).edit().putString("last_mac", v).apply()
    fun custom(c: Context): List<String> =
        (p(c).getString("custom", "SPEED,RPM,COOLANT_TEMP,THROTTLE_POS") ?: "").split(",").filter { it.isNotEmpty() }
    fun setCustom(c: Context, l: List<String>) = p(c).edit().putString("custom", l.joinToString(",")).apply()
    fun nightMode(c: Context) = when (theme(c)) {
        1 -> AppCompatDelegate.MODE_NIGHT_NO
        2 -> AppCompatDelegate.MODE_NIGHT_YES
        else -> AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM
    }
}

/** Couleurs : style néon sombre ou version claire, selon le mode jour/nuit. */
object Pal {
    var dark = true
    private fun c(d: String, l: String): Int = Color.parseColor(if (dark) d else l)
    val bg: Int get() = c("#0b0220", "#f6f2ff")
    val panel: Int get() = c("#150834", "#ffffff")
    val edge: Int get() = c("#3a1c71", "#d8ccf5")
    val text: Int get() = c("#efe6ff", "#1d1033")
    val dim: Int get() = c("#9a86c9", "#6b5f8a")
    val cyan: Int get() = c("#01cdfe", "#0891b2")
    val pink: Int get() = c("#ff71ce", "#d6249f")
    val violet: Int get() = c("#b967ff", "#7c3aed")
    val ok: Int get() = c("#05ffa1", "#059669")
    val warn: Int get() = c("#fffb96", "#b45309")
    val bad: Int get() = c("#ff2e63", "#dc2626")
    fun series(i: Int): Int = intArrayOf(cyan, pink, ok, violet, warn)[i % 5]
    fun update(ctx: Context) {
        dark = (ctx.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES
    }
}

fun Context.dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()
fun Context.spPx(v: Float): Float = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, v, resources.displayMetrics)

fun Context.label(s: String, size: Float = 14f, color: Int = Pal.text, bold: Boolean = false): TextView =
    TextView(this).apply {
        text = s
        textSize = size
        setTextColor(color)
        if (bold) typeface = Typeface.DEFAULT_BOLD
    }

fun Context.box(accent: Int = Pal.edge, fill: Int = Pal.panel): GradientDrawable =
    GradientDrawable().apply {
        cornerRadius = dp(14).toFloat()
        setColor(fill)
        setStroke(dp(2), accent)
    }

fun Context.button(s: String, accent: Int = Pal.cyan, selected: Boolean = false, onClick: () -> Unit): Button =
    Button(this).apply {
        text = s
        isAllCaps = false
        setTextColor(if (selected) Pal.bg else accent)
        background = box(accent, if (selected) accent else Pal.panel)
        setPadding(dp(12), dp(8), dp(12), dp(8))
        setOnClickListener { onClick() }
    }

/** Arrondi d'affichage : peu de décimales pour les grandes valeurs. */
fun niceValue(s: String): String {
    val v = s.toDoubleOrNull() ?: return s
    return when {
        Math.abs(v) >= 1000 -> String.format("%.0f", v)
        Math.abs(v) >= 10 -> String.format("%.1f", v)
        else -> String.format("%.2f", v)
    }
}

fun windowLabel(ms: Long): String = if (ms >= 60_000) "${ms / 60_000} min" else "${ms / 1000} s"

/** Courbe des dernières secondes / minutes d'une valeur. */
class ChartView(ctx: Context) : View(ctx) {
    var pts: List<Pair<Long, Double>> = emptyList()
    var windowMs = 30_000L
    var color = Color.CYAN
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = ctx.dp(2).toFloat()
        strokeJoin = Paint.Join.ROUND
    }
    private val grid = Paint().apply { strokeWidth = 1f }
    private val txt = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = ctx.spPx(10f) }
    private val path = Path()

    private fun axis(v: Double) = if (Math.abs(v) >= 100) String.format("%.0f", v) else String.format("%.1f", v)

    override fun onDraw(c: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        val left = context.dp(38).toFloat()
        val right = w - context.dp(6)
        val top = context.dp(6).toFloat()
        val bottom = h - context.dp(16)
        grid.color = Pal.edge
        txt.color = Pal.dim
        for (i in 0..2) {
            val y = top + (bottom - top) * i / 2
            c.drawLine(left, y, right, y, grid)
        }
        txt.textAlign = Paint.Align.LEFT
        c.drawText("-" + windowLabel(windowMs), left, h - context.dp(3), txt)
        txt.textAlign = Paint.Align.RIGHT
        c.drawText("maintenant", right, h - context.dp(3), txt)

        val now = System.currentTimeMillis()
        val t0 = now - windowMs
        val vis = pts.filter { it.first >= t0 }
        if (vis.isEmpty()) {
            txt.textAlign = Paint.Align.CENTER
            c.drawText("pas de données", (left + right) / 2, (top + bottom) / 2, txt)
            return
        }
        var lo = vis.minOf { it.second }
        var hi = vis.maxOf { it.second }
        if (hi - lo < 1e-9) { lo -= 1; hi += 1 } else { val pad = (hi - lo) * 0.1; lo -= pad; hi += pad }
        txt.textAlign = Paint.Align.RIGHT
        c.drawText(axis(hi), left - context.dp(4), top + txt.textSize * 0.8f, txt)
        c.drawText(axis(lo), left - context.dp(4), bottom, txt)

        line.color = color
        path.reset()
        var prev = -1L
        for (p in vis) {
            val x = left + (p.first - t0).toFloat() / windowMs * (right - left)
            val y = (bottom - (p.second - lo) / (hi - lo) * (bottom - top)).toFloat()
            if (prev < 0 || p.first - prev > 45_000) path.moveTo(x, y) else path.lineTo(x, y)
            prev = p.first
        }
        c.drawPath(path, line)
        val last = vis.last()
        val lx = left + (last.first - t0).toFloat() / windowMs * (right - left)
        val ly = (bottom - (last.second - lo) / (hi - lo) * (bottom - top)).toFloat()
        line.style = Paint.Style.FILL
        c.drawCircle(lx, ly, context.dp(3).toFloat(), line)
        line.style = Paint.Style.STROKE
    }
}

/** Un bloc : nom + valeur instantanée en gros, courbe qui remplit la place disponible. */
class SignalBlock(
    ctx: Context, val name: String, title: String, private val unit: String, color: Int, val isText: Boolean
) : LinearLayout(ctx) {
    private val titleView = ctx.label(title, 12f, Pal.dim, true).apply {
        maxLines = 2
        ellipsize = android.text.TextUtils.TruncateAt.END
    }
    private val value = ctx.label("--", 22f, color, true).apply { maxLines = 1 }
    private val chart = ChartView(ctx)

    init {
        orientation = VERTICAL
        background = ctx.box()
        setPadding(ctx.dp(10), ctx.dp(6), ctx.dp(10), ctx.dp(6))
        chart.color = color
        val head = LinearLayout(ctx).apply { gravity = Gravity.CENTER_VERTICAL }
        head.addView(titleView, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
        head.addView(value)
        addView(head)
        if (!isText) addView(chart, LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f))
    }

    /** Surbrillance pendant un glisser-déposer. */
    fun highlight(on: Boolean) {
        background = context.box(if (on) Pal.pink else Pal.edge)
    }

    fun update(shown: String?, pts: List<Pair<Long, Double>>, windowMs: Long) {
        val txt = when {
            shown.isNullOrEmpty() -> "--"
            isText -> shown
            else -> niceValue(shown) + " " + unit
        }
        value.text = txt
        val minPx = context.spPx(12f)
        val maxPx = context.spPx(if (isText) 18f else 34f)
        val byHeight = if (height > 0) height * 0.2f else maxPx
        val byWidth = if (width > 0) width * 0.62f / Math.max(4f, txt.length * 0.6f) else maxPx
        value.setTextSize(TypedValue.COMPLEX_UNIT_PX, Math.max(minPx, Math.min(maxPx, Math.min(byHeight, byWidth))))
        titleView.setTextSize(TypedValue.COMPLEX_UNIT_PX,
            Math.max(context.spPx(10f), Math.min(context.spPx(14f), if (height > 0) height * 0.075f else context.spPx(12f))))
        if (!isText) {
            chart.pts = pts
            chart.windowMs = windowMs
            chart.invalidate()
        }
    }
}
