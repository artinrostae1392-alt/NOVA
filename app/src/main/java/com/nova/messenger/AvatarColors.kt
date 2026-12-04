package com.nova.messenger

import androidx.compose.ui.graphics.Color

/**
 * Stable color for generated initials avatars.
 * Keeps the same account visually recognizable across list and profile screens.
 */
fun avatarColor(name: String): Color {
    val palette = listOf(
        Color(0xFF5B8DEF),
        Color(0xFF8B78D6),
        Color(0xFF36A58A),
        Color(0xFFE09A4F),
        Color(0xFFD66C83),
        Color(0xFF4D9FB5),
        Color(0xFF7C9B55),
        Color(0xFFB078B8)
    )
    val index = (name.trim().lowercase().hashCode() and Int.MAX_VALUE) % palette.size
    return palette[index]
}
