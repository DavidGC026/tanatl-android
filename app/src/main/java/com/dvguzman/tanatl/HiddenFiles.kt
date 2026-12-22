package com.dvguzman.tanatl

import android.view.Gravity
import android.view.View
import androidx.core.content.edit

private const val HIDDEN_TOGGLE = "folder-visibility"
private const val SHOW_LABEL = "Mostrar archivos ocultos"
private const val HIDE_LABEL = "Dejar de mostrar archivos ocultos"

fun MainActivity.hiddenChoice() = Choice(
    if (hidden) Glyph.EYE_OFF else Glyph.EYE,
    if (hidden) HIDE_LABEL else SHOW_LABEL,
    if (hidden) Dvg.gold else Dvg.ivory
) { toggleHidden() }

fun MainActivity.toggleHidden() {
    val show = !hidden
    prefs.edit { putBoolean("hidden", show) }
    val data = listing
    if (data == null || (data.localFolder == null && data.remoteFolder == null)) {
        // Recursive search and recent documents must be collected again with the new scope.
        refresh()
        return
    }
    val next = data.copy(showHidden = show)
    if (session.selected.isNotEmpty()) session.selected.keys.retainAll(next.rows.map { it.file }.toSet())
    lastEntry = null
    route.position = 0
    route.offset = 0
    route.focus = if (currentFocus?.tag == HIDDEN_TOGGLE) HIDDEN_TOGGLE else null
    listing = next
    drawScreen(next)
}

internal fun hiddenQuantity(n: Int) = if (n == 1) "1 oculto" else "$n ocultos"

fun MainActivity.folderSummary(data: Listing, prefix: String = ""): View {
    val shown = data.rows.size + data.remoteItems.size
    val n = data.hiddenCount
    val total = prefix + if (data.onlyHidden) hiddenQuantity(n) else count(shown)
    if (n == 0 || data.onlyHidden) return label(total, 14, Dvg.soft, lines = 2)

    val on = data.showHidden
    val caption = if (on) "Ocultar de nuevo" else "Ver ${hiddenQuantity(n)}"
    val glyph = if (on) Glyph.EYE else Glyph.EYE_OFF
    val expanded = config.screenWidthDp >= 840 && config.fontScale < 1.3f
    val toggle = row().apply {
        minimumHeight = dp(48)
        pad(if (expanded) 12 else 7, 4)
        put(LineIcon(context, glyph, Dvg.gold),dp(20),dp(20))
        gap(if (expanded) 9 else 6)
        if (expanded) {
            put(label(caption,15,Dvg.gold,true))
        } else {
            put(col().apply {
                put(label(count(shown),12,Dvg.soft,lines=2),MATCH)
                gap(2)
                put(label(caption,14,Dvg.gold,true,2),MATCH)
            },0,WRAP,1f)
        }
        tag = HIDDEN_TOGGLE
        val button = if (on) HIDE_LABEL else SHOW_LABEL
        val description = "${count(shown)}. ${hiddenQuantity(n)}. $button"
        action(description,states(if (on) Dvg.wine else Dvg.card,12,if (on) Dvg.gold else Dvg.line)) {
            toggleHidden()
        }
    }
    return row().apply {
        gravity = Gravity.START or Gravity.CENTER_VERTICAL
        pad(0,4)
        if (expanded) {
            put(label(total,14,Dvg.soft,lines=2))
            gap(16)
            put(toggle)
        } else {
            put(toggle,0,WRAP,1f)
            gap(4)
        }
    }
}

fun MainActivity.revealHidden() = control(Glyph.EYE, SHOW_LABEL, true, Dvg.gold, Dvg.card) {
    toggleHidden()
}
