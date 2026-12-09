package com.yamstack.viim.ui.design

import androidx.compose.ui.graphics.Color

/**
 * Palette « Harmattan » : lisibilité plein soleil (contraste >= 6:1) et tons du Sahel.
 * - `laterite` (#D9622B) est réservé à l'accent visuel (point « Viim. », soleil du hero), jamais aux statuts.
 * - `danger` (#C62828) est strictement réservé aux urgences et alertes.
 */
object ViimColors {
    val background = Color(0xFFFBF7F0)
    val sandBackground = background
    val cardSurface = Color(0xFFFFFFFF)
    val cardBorder = Color(0xFFEDE5D8)

    val text = Color(0xFF16202A)
    val ink = text
    val muted = Color(0xFF55606B)
    val slate = muted

    val indigo = Color(0xFF2F3A8F)
    val indigoDeep = Color(0xFF1F2766)
    val navy = indigo
    val blue = Color(0xFF3E4CA8)

    val laterite = Color(0xFFD9622B)
    val gold = Color(0xFFF5B700)
    val goldText = Color(0xFF8A5A00)

    val nereGreen = Color(0xFF1F7A5A)
    val green = nereGreen
    val success = nereGreen

    val warning = Color(0xFFF29B1D)
    val warningText = Color(0xFF9A5B00)

    val danger = Color(0xFFC62828)
    val red = danger

    val sponsoredSand = Color(0xFFF1ECE3)
}
