package app.netlify.ringiva.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import app.netlify.ringiva.ui.theme.SteelGreenDark
import app.netlify.ringiva.ui.theme.SteelGreenTint

/**
 * Shared 40dp tinted icon circle used by every Settings row — the main
 * list and every sub-page. FIX 4: no empty placeholder circles anywhere
 * in Settings — every circle carries a real, appropriate icon.
 *
 * Colours are the same in both modes, exactly as in the preview
 * (.setrow .ic: #DCFCE7 background + #16A34A glyph): the light-green
 * tint circle keeps the dark-green glyph readable in dark mode too.
 * A dark glyph on a dark circle is never used. Callers that need a
 * different tint (e.g. the red Blocked Numbers rows) pass
 * backgroundColor / iconTint.
 */
@Composable
fun SettingsIconCircle(
    icon: ImageVector,
    contentDescription: String? = null,
    modifier: Modifier = Modifier,
    backgroundColor: Color = SteelGreenTint,
    iconTint: Color = SteelGreenDark
) {
    Box(
        modifier = modifier
            .size(40.dp)
            .background(backgroundColor, CircleShape),
        contentAlignment = Alignment.Center
    ) {
        Icon(
            imageVector = icon,
            contentDescription = contentDescription,
            tint = iconTint,
            modifier = Modifier.size(24.dp)
        )
    }
}
