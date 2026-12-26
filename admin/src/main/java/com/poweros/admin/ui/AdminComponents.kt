package com.poweros.admin.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

@Composable
fun AdminSectionCard(
    modifier: Modifier = Modifier,
    borderColor: Color = AdminColors.SurfaceBorder,
    containerColor: Color = AdminColors.SurfaceDark,
    content: @Composable ColumnScope.() -> Unit
) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp),
        color = containerColor,
        border = BorderStroke(1.dp, borderColor),
        tonalElevation = 1.dp
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
            content = content
        )
    }
}

@Composable
fun ChannelPill(channel: String, modifier: Modifier = Modifier) {
    val isStable = channel.equals("stable", ignoreCase = true)
    Surface(
        modifier = modifier,
        color = if (isStable) AdminColors.EmeraldSoft else AdminColors.AmberSoft,
        border = BorderStroke(1.dp, if (isStable) AdminColors.Emerald.copy(alpha = 0.45f) else AdminColors.Amber.copy(alpha = 0.45f)),
        shape = RoundedCornerShape(8.dp)
    ) {
        Text(
            text = channel.uppercase(),
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
            style = MaterialTheme.typography.labelSmall,
            color = if (isStable) AdminColors.Emerald else AdminColors.Amber
        )
    }
}

@Composable
fun StatusPill(label: String, color: Color, containerColor: Color, modifier: Modifier = Modifier) {
    Surface(
        modifier = modifier,
        color = containerColor,
        border = BorderStroke(1.dp, color.copy(alpha = 0.4f)),
        shape = RoundedCornerShape(8.dp)
    ) {
        Text(
            text = label,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
            style = MaterialTheme.typography.labelSmall,
            color = color
        )
    }
}

@Composable
fun KpiTile(
    label: String,
    value: String,
    accent: Color,
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(14.dp),
        color = AdminColors.SurfaceElevated,
        border = BorderStroke(1.dp, AdminColors.SurfaceBorder)
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
            horizontalAlignment = Alignment.Start
        ) {
            Text(
                text = value,
                style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.ExtraBold),
                color = accent
            )
            Spacer(modifier = Modifier.height(2.dp))
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = AdminColors.TextMuted
            )
        }
    }
}
