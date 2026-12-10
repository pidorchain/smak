package com.example.smakclient

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

@Composable
fun SmakTheme(content: @Composable () -> Unit) {
    val colors = if (isSystemInDarkTheme()) {
        darkColorScheme(
            primary = Color(0xFFF28B82),
            background = Color(0xFF1F1F1F),
            surface = Color(0xFF1F1F1F),
            surfaceVariant = Color(0xFF303134)
        )
    } else {
        lightColorScheme(
            primary = Color(0xFFC5221F),
            background = Color.White,
            surface = Color.White,
            surfaceVariant = Color(0xFFEAF1FB)
        )
    }
    MaterialTheme(colorScheme = colors, content = content)
}
