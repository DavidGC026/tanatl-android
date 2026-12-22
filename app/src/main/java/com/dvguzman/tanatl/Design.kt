package com.dvguzman.tanatl

import android.content.Context
import android.annotation.SuppressLint
import android.graphics.*
import android.graphics.drawable.*
import android.text.TextUtils
import android.view.*
import android.widget.*
import androidx.core.graphics.PathParser
import java.io.File
import java.text.SimpleDateFormat
import java.util.*
import kotlin.math.roundToInt

const val MATCH = ViewGroup.LayoutParams.MATCH_PARENT
const val WRAP = ViewGroup.LayoutParams.WRAP_CONTENT

object Dvg {
    val base = Color.rgb(16, 14, 14)
    val rail = Color.rgb(23, 20, 20)
    val card = Color.rgb(34, 29, 28)
    val line = Color.rgb(65, 53, 47)
    val ivory = Color.rgb(255, 247, 230)
    val soft = Color.rgb(216, 203, 182)
    val muted = Color.rgb(190, 173, 157)
    val gold = Color.rgb(231, 198, 106)
    val wine = Color.rgb(77, 28, 33)
    val red = Color.rgb(166, 27, 36)
    val danger = Color.rgb(255, 152, 145)
    val ring = Color.rgb(255, 227, 151)
}

enum class Glyph(val data: String) {
    CLOUD("M7 18H18A4.5 4.5 0 0 0 18.6 9A7 7 0 0 0 5.2 9.2A4.5 4.5 0 0 0 7 18Z"),
    TERMINAL("M4 5H20V19H4ZM8 9L11 12L8 15M13 15H16"),
    TV("M3 4H21V17H3ZM8 21H16M12 17V21"),
    SERVER("M3 3H21V10H3ZM3 14H21V21H3ZM7 6.5H9M7 17.5H9M17 6.5H17.1M17 17.5H17.1"),
    ADD("M12 4V20M4 12H20"),
    DOWNLOAD("M12 3V15L7 10M12 15L17 10M4 16V21H20V16"),
    UPLOAD("M12 16V4L7 9M12 4L17 9M4 16V21H20V16"),
    HOME("M3 10L12 3L21 10V20Q21 21 20 21H15V14H9V21H4Q3 21 3 20Z"),
    FOLDER("M3 6Q3 4 5 4H10L13 7H19Q21 7 21 9V18Q21 20 19 20H5Q3 20 3 18Z M3 10H21"),
    STAR("M12 2L15 8.5L22 9.5L17 14.5L18.2 21.5L12 18L5.8 21.5L7 14.5L2 9.5L9 8.5Z"),
    BIN("M3 6H21M9 6V3H15V6M5 6L6 21H18L19 6M10 10V17M14 10V17"),
    SEARCH("M17 10A7 7 0 1 1 3 10A7 7 0 1 1 17 10M15 15L21 21"),
    BACK("M20 12H4M11 5L4 12L11 19"),
    NEXT("M9 5L16 12L9 19"),
    UP("M5 16L12 9L19 16"),
    DOWN("M5 9L12 16L19 9"),
    MORE("M12 5h.02M12 12h.02M12 19h.02"),
    GRID("M3 3H10V10H3ZM14 3H21V10H14ZM3 14H10V21H3ZM14 14H21V21H14Z"),
    LIST("M3 5H5M9 5H21M3 12H5M9 12H21M3 19H5M9 19H21"),
    SORT("M4 6H20M4 12H15M4 18H10"),
    NEW("M3 19V6Q3 4 5 4H10L13 7H19Q21 7 21 9V19Q21 20 19 20H5Q3 20 3 19M9 14H15M12 11V17"),
    DRIVE("M3 13L6 4H18L21 13V19H3ZM3 13H21M7 16H9M17 16h.1"),
    SETTINGS("M3 6H7M11 6H21M3 12H14M18 12H21M3 18H6M10 18H21M7 6A2 2 0 1 0 11 6A2 2 0 1 0 7 6M14 12A2 2 0 1 0 18 12A2 2 0 1 0 14 12M6 18A2 2 0 1 0 10 18A2 2 0 1 0 6 18"),
    HISTORY("M3 6V11H8M3 11A9 9 0 1 1 5 18M12 7V12L16 14"),
    CHECK("M4 12L9 17L20 6"),
    CLOSE("M5 5L19 19M19 5L5 19"),
    SELECT("M3 4H17V8M17 15V20H3V4M8 11L12 15L21 6"),
    COPY("M8 8H21V21H8ZM4 16H3V3H16V4"),
    MOVE("M3 12H21M15 6L21 12L15 18M3 7V17"),
    PASTE("M8 5H5Q4 5 4 7V21H20V7Q20 5 19 5H16M8 3H16V8H8ZM8 13H16M8 17H13"),
    EDIT("M4 16L17 3L21 7L8 20L3 21ZM14 6L18 10"),
    INFO("M21 12A9 9 0 1 1 3 12A9 9 0 1 1 21 12M12 11V17M12 7V7.5"),
    SHARE("M8 12A3 3 0 1 1 2 12A3 3 0 1 1 8 12M22 5A3 3 0 1 1 16 5A3 3 0 1 1 22 5M22 19A3 3 0 1 1 16 19A3 3 0 1 1 22 19M8 11L16 6M8 13L16 18"),
    OPEN("M4 4H10M4 4V20H20V14M11 13L21 3M13 3H21V11"),
    REFRESH("M20 9A8.5 8.5 0 1 0 20 16M20 4V9H15"),
    IMPORT("M12 3V15M7 10L12 15L17 10M3 16V21H21V16"),
    SHIELD("M12 2L21 6V11Q21 18 12 22Q3 18 3 11V6ZM8 12L11 15L16 9"),
    EYE_OFF("M3 3L21 21M9 5Q16 3 22 12L19.5 15M15 19Q8 21 2 12L5 8M9 10A3 3 0 0 0 14 15"),
    PANEL("M3 4H21V20H3ZM14 4V20"),
    EYE("M2 12Q12 -3 22 12Q12 27 2 12ZM15 12A3 3 0 1 1 9 12A3 3 0 1 1 15 12"),
    PLAY("M6 3L21 12L6 21Z"),
    PAUSE("M7 4V20M17 4V20")
}

@SuppressLint("ViewConstructor") // All icons are constructed from the typed path table.
class LineIcon(context: Context, glyph: Glyph, color: Int) : View(context) {
    private val path = PathParser.createPathFromPathData(glyph.data)
    private val pen = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        this.color = color
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
        strokeWidth = if (glyph == Glyph.MORE) 3.5f else 1.85f
    }
    override fun onDraw(canvas: Canvas) {
        canvas.scale(width / 24f, height / 24f)
        canvas.drawPath(path, pen)
    }
}

fun Context.dp(value: Int) = (resources.displayMetrics.density * value).roundToInt()
fun Context.row(vertical: Boolean = false) = LinearLayout(this).apply {
    orientation = if (vertical) LinearLayout.VERTICAL else LinearLayout.HORIZONTAL
    gravity = if (vertical) Gravity.START else Gravity.CENTER_VERTICAL
}
fun Context.col() = row(true)
fun View.pad(x: Int, y: Int = x) = setPadding(context.dp(x), context.dp(y), context.dp(x), context.dp(y))
fun LinearLayout.put(view: View, w: Int = WRAP, h: Int = WRAP, weight: Float = 0f, margin: Int = 0) {
    addView(view, LinearLayout.LayoutParams(w, h, weight).apply { setMargins(margin, margin, margin, margin) })
}
fun LinearLayout.gap(d: Int) = put(Space(context), context.dp(d), context.dp(d))
fun LinearLayout.spring() = put(Space(context), 0, 0, 1f)
fun Context.label(value: CharSequence, size: Int, color: Int = Dvg.ivory, bold: Boolean = false, lines: Int = 1) =
    TextView(this).apply {
        text = value
        textSize = size.toFloat()
        setTextColor(color)
        typeface = Typeface.create(if (bold) "sans-serif-medium" else "sans-serif", Typeface.NORMAL)
        maxLines = lines
        ellipsize = TextUtils.TruncateAt.END
        includeFontPadding = false
        gravity = Gravity.CENTER_VERTICAL
    }
fun Context.picture(res: Int) = ImageView(this).apply {
    scaleType = ImageView.ScaleType.FIT_CENTER
    setImageResource(res)
}
fun Context.surface(color: Int, radius: Int = 12, border: Int = 0, stroke: Int = 1): GradientDrawable =
    GradientDrawable().apply {
        setColor(color)
        cornerRadius = dp(radius).toFloat()
        if (border != 0) setStroke(dp(stroke), border)
    }

fun Context.states(fill: Int = 0, radius: Int = 12, border: Int = 0, focus: Int = Dvg.wine) =
    StateListDrawable().apply {
        addState(intArrayOf(android.R.attr.state_pressed), surface(Dvg.red, radius, Dvg.ring, 2))
        addState(intArrayOf(android.R.attr.state_focused), surface(focus, radius, Dvg.ring, 2))
        addState(intArrayOf(android.R.attr.state_hovered), surface(Dvg.wine, radius, Dvg.gold))
        addState(intArrayOf(), surface(fill, radius, border))
    }

fun <V : View> V.action(name: String, backgroundStyle: Drawable = context.states(), click: () -> Unit): V = apply {
    isFocusable = true
    isClickable = true
    defaultFocusHighlightEnabled = false
    contentDescription = name
    background = backgroundStyle
    setOnClickListener { click() }
}

fun Context.control(glyph: Glyph, title: String, text: Boolean = false, tint: Int = Dvg.ivory,
                    fill: Int = 0, click: () -> Unit) = row().apply {
    gravity = Gravity.CENTER
    minimumWidth = dp(48)
    minimumHeight = dp(48)
    pad(if (text) 13 else 0, 6)
    put(LineIcon(context, glyph, tint), dp(22), dp(22))
    if (text) {
        gap(9)
        put(label(title, 15, tint, true))
    }
    action(title, states(fill), click)
}

fun folderIcon(file: File) = when (file.name.lowercase(Locale.ROOT)) {
    "download","descargas","downloads" -> R.drawable.folder_downloads
    "pictures","dcim","imágenes","camera" -> R.drawable.folder_pictures
    "movies","videos" -> R.drawable.folder_videos
    "music","música" -> R.drawable.folder_music
    "documents","documentos" -> R.drawable.folder_documents
    "code","src","proyectos" -> R.drawable.folder_code
    else -> R.drawable.folder
}

fun Entry.icon() = kind.iconFor(file)
fun Kind.iconFor(file: File) = when (this) {
    Kind.DIRECTORY -> folderIcon(file)
    Kind.IMAGE -> R.drawable.file_image
    Kind.VIDEO -> R.drawable.file_video
    Kind.AUDIO -> R.drawable.file_audio
    Kind.PDF -> R.drawable.file_pdf
    Kind.TEXT -> R.drawable.file_text
    Kind.CODE -> R.drawable.file_code
    Kind.ARCHIVE -> R.drawable.file_archive
    Kind.APK -> R.drawable.file_executable
    Kind.DOC -> R.drawable.file_document
    Kind.TABLE -> R.drawable.file_spreadsheet
    Kind.SLIDES -> R.drawable.file_presentation
    else -> R.drawable.file
}

val spanish: Locale = Locale.forLanguageTag("es-MX")
fun bytes(amount: Long): String {
    var value = amount.toDouble()
    val units = arrayOf("B", "KB", "MB", "GB", "TB", "PB")
    var unit = 0
    while (unit < units.lastIndex && value >= 1000) { value /= 1000; unit++ }
    return String.format(spanish, if (unit == 0 || value >= 100) "%.0f %s" else "%.1f %s", value, units[unit])
}
fun count(n: Int) = if (n == 1) "1 elemento" else "$n elementos"
fun whenText(ms: Long): String {
    val now = Calendar.getInstance()
    val date = Calendar.getInstance().apply { timeInMillis = ms }
    fun sameDay() = now.get(Calendar.YEAR) == date.get(Calendar.YEAR) && now.get(Calendar.DAY_OF_YEAR) == date.get(Calendar.DAY_OF_YEAR)
    val today = sameDay()
    now.add(Calendar.DATE, -1)
    val format = when {
        today -> "'Hoy,' HH:mm"
        sameDay() -> "'Ayer,' HH:mm"
        else -> "d MMM yyyy"
    }
    return SimpleDateFormat(format, spanish).format(Date(ms))
}
