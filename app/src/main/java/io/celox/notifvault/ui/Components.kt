package io.celox.notifvault.ui

import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle
import androidx.compose.material3.MaterialTheme
import io.celox.notifvault.util.findMatches
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Groups
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.celox.notifvault.ui.theme.springPressed

/**
 * Circular identity avatar: a deterministic solid color from [name] with either the
 * group glyph or the person's initials. We have no real profile pictures
 * (notifications don't carry them), so a stable colored monogram is the cleanest
 * recognizable stand-in. The foreground is picked by luminance so it stays legible
 * on every palette color and in both light and dark themes.
 */
@Composable
fun Avatar(name: String, isGroup: Boolean, size: Dp = 48.dp) {
    val color = identityColor(name)
    val onColor = if (color.luminance() > 0.5f) Color.Black else Color.White
    Box(
        modifier = Modifier
            .size(size)
            .clip(CircleShape)
            .background(color),
        contentAlignment = Alignment.Center
    ) {
        if (isGroup) {
            Icon(Icons.Default.Groups, contentDescription = null, tint = onColor)
        } else {
            Text(
                text = initials(name),
                color = onColor,
                fontWeight = FontWeight.Bold,
                fontSize = (size.value * 0.36f).sp
            )
        }
    }
}

/**
 * Clickable with spring-physics press feedback: the element sinks on press and springs back on
 * the theme's fast spatial spring, keeping the standard ripple. Use on whole-row / card targets
 * where a plain ripple feels flat.
 */
@Composable
fun Modifier.clickableScale(scaleTo: Float = 0.97f, onClick: () -> Unit): Modifier {
    val interaction = remember { MutableInteractionSource() }
    return this
        .springPressed(interaction, scaleTo)
        .clickable(interactionSource = interaction, indication = ripple(), onClick = onClick)
}

/** How a search hit looks in a list row: bold + accent color. */
@Composable
internal fun hitStyle() = SpanStyle(color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold)

/** Apply [style] to the substring(s) of [text] matching [query] (case-insensitive). */
internal fun highlight(text: String, query: String, style: SpanStyle): AnnotatedString {
    val ranges = findMatches(text, query)
    if (ranges.isEmpty()) return AnnotatedString(text)
    return buildAnnotatedString {
        var i = 0
        for (r in ranges) {
            append(text.substring(i, r.first))
            withStyle(style) { append(text.substring(r.first, r.last + 1)) }
            i = r.last + 1
        }
        append(text.substring(i))
    }
}
