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
import android.view.ViewGroup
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
    fun earlyReturn(c: Context) = p(c).getBoolean("early_return", false)
    fun setEarlyReturn(c: Context, v: Boolean) = p(c).edit().putBoolean("early_return", v).apply()
    fun batching(c: Context) = p(c).getBoolean("batching", true)
    fun setBatching(c: Context, v: Boolean) = p(c).edit().putBoolean("batching", v).apply()
    val SCALES = floatArrayOf(0.8f, 1f, 1.25f, 1.5f)
    val SCALE_LABELS = arrayOf("Petite (80 %)", "Normale (100 %)", "Grande (125 %)", "Très grande (150 %)")
    fun uiScale(c: Context) = p(c).getInt("ui_scale", 1)
    fun setUiScale(c: Context, v: Int) = p(c).edit().putInt("ui_scale", v).apply()
    fun navBottom(c: Context) = p(c).getBoolean("nav_bottom", false)
    fun setNavBottom(c: Context, v: Boolean) = p(c).edit().putBoolean("nav_bottom", v).apply()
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
    var scale = 1f        // taille de l'interface (réglage)
    var compact = false   // écran très court (autoradio 1 DIN, paysage)
    private fun c(d: String, l: String): Int = Color.parseColor(if (dark) d else l)
    val bg: Int get() = c("#0b0220", "#f6f2ff")
    val panel: Int get() = c("#150834", "#ffffff")
    val edge: Int get() = c("#3a1c71", "#d8ccf5")
    val text: Int get() = c("#efe6ff", "#1d1033")
    val dim: Int get() = c("#9a86c9", "#5b5078")
    val cyan: Int get() = c("#01cdfe", "#0e7490")
    val pink: Int get() = c("#ff71ce", "#be1e8a")
    val violet: Int get() = c("#b967ff", "#6d28d9")
    val ok: Int get() = c("#05ffa1", "#047857")
    val warn: Int get() = c("#fffb96", "#92400e")
    val bad: Int get() = c("#ff2e63", "#b91c1c")
    fun series(i: Int): Int = intArrayOf(cyan, pink, ok, violet, warn)[i % 5]
    fun update(ctx: Context) {
        dark = (ctx.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES
    }
}

fun Context.dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()
fun Context.spPx(v: Float): Float = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, v, resources.displayMetrics)

fun Context.label(s: String, size: Float = 16f, color: Int = Pal.text, bold: Boolean = false): TextView =
    TextView(this).apply {
        text = s
        textSize = Math.max(size, 13f) * Pal.scale   // minimum lisible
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
        textSize = 15f * Pal.scale
        minHeight = dp(48)
        minWidth = dp(48)
        setPadding(dp(12), dp(if (Pal.compact) 4 else 8), dp(12), dp(if (Pal.compact) 4 else 8))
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
    private val txt = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = ctx.spPx(11f * Pal.scale) }
    private val path = Path()

    private fun axis(v: Double) = if (Math.abs(v) >= 100) String.format("%.0f", v) else String.format("%.1f", v)

    override fun onDraw(c: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        val left = context.dp(46).toFloat()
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

/** Réduit un texte d'une ligne pour qu'il tienne dans la largeur de son bouton. */
fun TextView.fitOneLine(maxSp: Float = 15f, minSp: Float = 8f) {
    val avail = width - compoundPaddingLeft - compoundPaddingRight
    if (avail <= 0 || text.isNullOrEmpty()) return
    maxLines = 1
    val p = Paint(paint)
    var px = context.spPx(maxSp * Pal.scale)
    p.textSize = px
    val need = p.measureText(text.toString())
    if (need > avail) px = px * avail / need
    px = Math.max(context.spPx(minSp * Pal.scale), px)
    if (Math.abs(textSize - px) > 0.5f) setTextSize(TypedValue.COMPLEX_UNIT_PX, px)
}

/** Choisit le libellé complet s'il tient en lisible (>= minSp), sinon le libellé court. */
fun TextView.setFitText(full: String, short: String, minSp: Float = 12f, maxSp: Float = 15f) {
    val avail = width - compoundPaddingLeft - compoundPaddingRight
    if (avail <= 0) {
        if (text.isNullOrEmpty()) text = full
        return
    }
    val p = Paint(paint)
    p.textSize = context.spPx(minSp * Pal.scale)
    val chosen = if (p.measureText(full) <= avail) full else short
    if (text.toString() != chosen) text = chosen
    fitOneLine(maxSp, minSp)
}

/** Limite la largeur du contenu (tablette portrait, écran étroit et haut, fenêtre large) et le centre. */
class MaxWidthLayout(ctx: Context, private val maxDp: Int) : android.widget.FrameLayout(ctx) {
    override fun onMeasure(ws: Int, hs: Int) {
        val max = context.dp(maxDp)
        val w = MeasureSpec.getSize(ws)
        super.onMeasure(if (w > max) MeasureSpec.makeMeasureSpec(max, MeasureSpec.EXACTLY) else ws, hs)
    }
}

/** Meilleure grille (lignes, colonnes) pour n cases dans une zone w x h : cases ni trop étirées, peu de cases vides. */
fun bestGrid(n: Int, w: Float, h: Float, gap: Float, target: Float): Pair<Int, Int> {
    var best = Pair(1, Math.max(1, n))
    var bestScore = Float.MAX_VALUE
    for (r in 1..Math.max(1, n)) {
        val c = Math.ceil(n.toDouble() / r).toInt()
        val cw = (w - gap * (c - 1)) / c
        val ch = (h - gap * (r - 1)) / r
        if (cw <= 0f || ch <= 0f) continue
        val score = Math.abs(Math.log((cw / ch / target).toDouble())).toFloat() + 0.12f * (r * c - n)
        if (score < bestScore) { bestScore = score; best = Pair(r, c) }
    }
    return best
}

/** Grille qui remplit toute la zone, quelle que soit sa forme (téléphone, tablette, autoradio 1 DIN...). */
class TileGrid(ctx: Context) : ViewGroup(ctx) {
    var gap = ctx.dp(12)
    var forceCols = 0
    var target = 2.0f
    var maxCellH = 0   // évite des cases trop étirées sur les écrans hauts

    private fun place(w: Int, h: Int, measure: Boolean) {
        val kids = (0 until childCount).map { getChildAt(it) }.filter { it.visibility != GONE }
        val n = kids.size
        if (n == 0 || w <= 0 || h <= 0) return
        val rows: Int
        val cols: Int
        if (forceCols > 0) {
            cols = forceCols
            rows = Math.ceil(n.toDouble() / cols).toInt()
        } else {
            val g = bestGrid(n, w.toFloat(), h.toFloat(), gap.toFloat(), target)
            rows = g.first
            cols = g.second
        }
        val chFull = (h - gap * (rows - 1)) / rows
        val ch = if (maxCellH > 0) Math.min(chFull, maxCellH) else chFull
        val top = (h - (ch * rows + gap * (rows - 1))) / 2
        for ((i, v) in kids.withIndex()) {
            val r = i / cols
            val c = i % cols
            val inRow = Math.min(cols, n - r * cols)
            val cw = (w - gap * (inRow - 1)) / inRow
            if (measure) {
                v.measure(MeasureSpec.makeMeasureSpec(cw, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(ch, MeasureSpec.EXACTLY))
            } else {
                val x = c * (cw + gap)
                val y = top + r * (ch + gap)
                v.layout(x, y, x + cw, y + ch)
            }
        }
    }

    override fun onMeasure(ws: Int, hs: Int) {
        val w = MeasureSpec.getSize(ws)
        val h = MeasureSpec.getSize(hs)
        setMeasuredDimension(w, h)
        place(w, h, true)
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        place(r - l, b - t, false)
    }
}

/** Grosse case de menu : les textes s'adaptent à la taille de la case. */
class MenuTile(ctx: Context, title: String, private val sub: String, accent: Int, onClick: (() -> Unit)?) : LinearLayout(ctx) {
    private val t = ctx.label(title, 20f, accent, true).apply { maxLines = 2 }
    private val s = ctx.label(sub, 13f, Pal.dim).apply { maxLines = 2 }

    init {
        orientation = VERTICAL
        gravity = Gravity.CENTER_VERTICAL
        background = ctx.box(accent)
        addView(t)
        addView(s)
        if (onClick != null) {
            contentDescription = "$title. $sub"
            isClickable = true
            setOnClickListener { onClick() }
        }
    }

    fun setTitle(text: String, color: Int) {
        t.text = text
        t.setTextColor(color)
        background = context.box(color)
        adapt(width, height)
    }

    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) {
        super.onSizeChanged(w, h, ow, oh)
        adapt(w, h)
    }

    private fun adapt(w: Int, h: Int) {
        if (w <= 0 || h <= 0) return
        val pad = (Math.min(w, h) * 0.12f).toInt()
        setPadding(pad, pad / 3, pad, pad / 3)
        val sp = context.spPx(1f) * Pal.scale
        var tpx = Math.max(sp * 16, Math.min(sp * 28, h * 0.24f))
        val p = Paint(t.paint)
        p.textSize = tpx
        val need = p.measureText(t.text.toString())
        val avail = (w - pad * 2).toFloat()
        if (need > avail * 1.8f) tpx = tpx * avail * 1.8f / need
        if (Math.abs(t.textSize - tpx) > 0.5f) t.setTextSize(TypedValue.COMPLEX_UNIT_PX, tpx)
        val spx = Math.max(sp * 13, Math.min(sp * 16, h * 0.11f))
        if (Math.abs(s.textSize - spx) > 0.5f) s.setTextSize(TypedValue.COMPLEX_UNIT_PX, spx)
        s.visibility = if (sub.isEmpty() || h < context.dp(84)) GONE else VISIBLE   // on cache le sous-titre plutôt que de le rendre illisible
    }
}

/** Un bloc : nom + valeur instantanée en gros ; courbe qui remplit la place (texte long : sur plusieurs lignes). */
class SignalBlock(
    ctx: Context, val name: String, title: String, private val unit: String, color: Int, val isText: Boolean
) : LinearLayout(ctx) {
    private val titleView = ctx.label(title, 12f, Pal.dim, true).apply {
        maxLines = 2
        ellipsize = android.text.TextUtils.TruncateAt.END
    }
    private val value = ctx.label("--", 22f, color, true).apply {
        if (isText) { maxLines = 4; gravity = Gravity.CENTER } else maxLines = 1
    }
    private val chart = ChartView(ctx)

    init {
        orientation = VERTICAL
        background = ctx.box()
        setPadding(ctx.dp(10), ctx.dp(6), ctx.dp(10), ctx.dp(6))
        chart.color = color
        if (isText) {
            addView(titleView)
            addView(value, LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f))
        } else {
            val head = LinearLayout(ctx).apply { gravity = Gravity.CENTER_VERTICAL }
            head.addView(titleView, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
            head.addView(value)
            addView(head)
            addView(chart, LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f))
        }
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
        val sp = context.spPx(1f) * Pal.scale
        if (isText) {
            val px = Math.max(sp * 12, Math.min(sp * 24, Math.min(height * 0.2f, width * 0.09f)))
            value.setTextSize(TypedValue.COMPLEX_UNIT_PX, px)
        } else {
            val byHeight = if (height > 0) height * 0.2f else sp * 34
            val byWidth = if (width > 0) width * 0.62f / Math.max(4f, txt.length * 0.6f) else sp * 34
            value.setTextSize(TypedValue.COMPLEX_UNIT_PX, Math.max(sp * 14, Math.min(sp * 34, Math.min(byHeight, byWidth))))
        }
        titleView.setTextSize(TypedValue.COMPLEX_UNIT_PX,
            Math.max(sp * 12, Math.min(sp * 14, if (height > 0) height * 0.075f else sp * 12)))
        if (!isText) {
            chart.pts = pts
            chart.windowMs = windowMs
            chart.invalidate()
        }
    }
}
