package com.desertcomm.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import kotlin.math.abs

@Composable
internal fun FarloStatusTicks(statusBadge: String, onImage: Boolean = false) {
    if (statusBadge.isEmpty()) return
    val isRead = statusBadge == "✓✓R"
    val display = if (isRead) "✓✓" else statusBadge
    val color = when {
        isRead -> Color(0xFF34D399)
        onImage -> Color.White.copy(alpha = 0.88f)
        else -> MaterialTheme.colorScheme.outline
    }
    Text(
        text = display,
        style = MaterialTheme.typography.labelSmall,
        fontWeight = if (isRead) FontWeight.Bold else FontWeight.Normal,
        color = color
    )
}

private val AvatarGradients = listOf(
    listOf(Color(0xFF4FACFE), Color(0xFF00F2FE)),
    listOf(Color(0xFF43E97B), Color(0xFF38F9D7)),
    listOf(Color(0xFFFA709A), Color(0xFFFEE140)),
    listOf(Color(0xFF667EEA), Color(0xFF764BA2)),
    listOf(Color(0xFFF093FB), Color(0xFFF5576C)),
    listOf(Color(0xFF30CFD0), Color(0xFF330867))
)

internal fun avatarBrushFor(id: String): Brush =
    Brush.linearGradient(AvatarGradients[abs(id.hashCode()) % AvatarGradients.size])
