package com.autonion.automationcompanion.core.ui

import android.content.Context
import android.content.res.Configuration

/** Shared by the Compose editors and service-owned Android windows. */
internal open class OverlayPalette(val dark: Boolean) {
    constructor(context: Context) : this(context.resources.configuration.uiMode and
        Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES)

    private fun tone(night: Int, day: Int) = (if (dark) night else day) or 0xFF000000.toInt()
    val ink = tone(0xF5F6FF, 0x191E35)
    val sub = tone(0xC5CBE0, 0x454F69)
    val dim = tone(0x9FAAC6, 0x606985)
    val base = tone(0x171B2B, 0xF9FAFF)
    val field = tone(0x2D344D, 0xE7EBF8)
    val line = tone(0x3B435C, 0xD5DBED)
    val edge = tone(0x505A79, 0xA7B4D3)
    val tint = tone(0x373659, 0xE5E2FF)
    val accent = tone(0xCDBAFF, 0x5B44AA)
    val blue = tone(0x9ADFFF, 0x23659B)
    val mint = tone(0x83E8CC, 0x08785F)
    val bad = tone(0xFFADA9, 0xB73143)
    val onBad = tone(0x42102A, 0xFFFFFF)
    val onPrimary = tone(0x1C1C42, 0xFFFFFF)
    val canvas = tone(0x0E1120, 0xF4F6FC)
    val primaryColors = intArrayOf(tone(0xB0DFFF, 0x4268B0), tone(0xC7AEFF, 0x6547A4))
    val panelColors = intArrayOf(tone(0x303651, 0xF0F6FF), tone(0x181D31, 0xFFFFFF), tone(0x1B1D32, 0xF3F1FF))
}
