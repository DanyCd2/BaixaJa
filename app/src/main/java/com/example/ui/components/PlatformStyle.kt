package com.example.ui.components

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AlternateEmail
import androidx.compose.material.icons.outlined.Forum
import androidx.compose.material.icons.outlined.Language
import androidx.compose.material.icons.outlined.MusicNote
import androidx.compose.material.icons.outlined.PhotoCamera
import androidx.compose.material.icons.outlined.PlayCircle
import androidx.compose.material.icons.outlined.Public
import androidx.compose.material.icons.outlined.Send
import androidx.compose.material.icons.outlined.VideoLibrary
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import com.example.domain.model.SupportedPlatform

fun SupportedPlatform.iconVector(): ImageVector {
    return when (this) {
        SupportedPlatform.INSTAGRAM -> Icons.Outlined.PhotoCamera
        SupportedPlatform.TIKTOK -> Icons.Outlined.MusicNote
        SupportedPlatform.FACEBOOK -> Icons.Outlined.Public
        SupportedPlatform.X -> Icons.Outlined.AlternateEmail
        SupportedPlatform.REDDIT -> Icons.Outlined.Forum
        SupportedPlatform.VIMEO -> Icons.Outlined.VideoLibrary
        SupportedPlatform.TELEGRAM -> Icons.Outlined.Send
        SupportedPlatform.YOUTUBE -> Icons.Outlined.PlayCircle
        SupportedPlatform.OTHER -> Icons.Outlined.Language
    }
}

@Composable
fun SupportedPlatform.accentTint(): Color {
    return when (this) {
        SupportedPlatform.INSTAGRAM,
        SupportedPlatform.YOUTUBE,
        SupportedPlatform.REDDIT,
        -> MaterialTheme.colorScheme.tertiary
        SupportedPlatform.TELEGRAM,
        SupportedPlatform.VIMEO,
        SupportedPlatform.TIKTOK,
        -> MaterialTheme.colorScheme.secondary
        SupportedPlatform.FACEBOOK,
        SupportedPlatform.X,
        SupportedPlatform.OTHER,
        -> MaterialTheme.colorScheme.primary
    }
}
