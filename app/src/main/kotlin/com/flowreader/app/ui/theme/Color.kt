package com.flowreader.app.ui.theme

import androidx.compose.ui.graphics.Color

/**
 * FlowReader palette — ARCHITECTURE.md §6, tokens copied verbatim from the preview.
 */
val OrangeAccent = Color(0xFFFF7A45)      // primary accent
val OrangeAccentDark = Color(0xFFE85C1F)   // pressed / darker accent
val SoftBackground = Color(0xFFFFF3ED)     // accent-soft: current-paragraph bg
val AccentInk = Color(0xFFB4532A)          // text on accent-soft
val PureWhite = Color(0xFFFFFFFF)          // surface
val AppBg = Color(0xFFF2F2F4)              // preview's desktop page backdrop
// outside the phone; the native app background is PureWhite (see Theme.kt).
val Surface2 = Color(0xFFF7F7F8)           // mini cards, chips, chart blocks
val Surface3 = Color(0xFFEFEFEF)           // progress tracks, table header
val InkText = Color(0xFF17171A)            // primary text / hero card bg
val Ink2 = Color(0xFF6F6F78)               // secondary text
val Ink3 = Color(0xFF9A9AA3)               // tertiary text, unread focus units
val LineColor = Color(0xFFECECF0)          // borders, dividers
val GreenToken = Color(0xFF0E9F6E)         // defined in preview; no visible use

// Night (eye-care) palette — warm paper
val WarmPaper = Color(0xFFF5EFE0)          // night surface (defining colour)
val NightBg = Color(0xFFEADFC6)            // night app background
val NightSurface2 = Color(0xFFEFE5CC)
val NightSurface3 = Color(0xFFE2D3AF)
val NightInkText = Color(0xFF3B332A)
val NightInk2 = Color(0xFF7C705C)
val NightInk3 = Color(0xFFA79A80)
val NightLine = Color(0xFFDECFAC)
val NightAccentSoft = Color(0xFFFBEEDC)
val NightRaised = Color(0xFFFBF6E9)        // tab bar / top bar / dock in night
val NightHero = Color(0xFF4A3F30)          // hero card in night

// Backwards-compatible aliases used by the scaffold
val MutedText = Ink2
val CardBorder = LineColor
