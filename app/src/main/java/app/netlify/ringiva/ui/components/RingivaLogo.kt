package app.netlify.ringiva.ui.components

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.netlify.ringiva.R

@Composable
fun RingivaLogo(
    modifier: Modifier = Modifier,
    size: Dp = 48.dp,
    showShadow: Boolean = true
) {
    Box(
        modifier = modifier
            .size(size)
            .then(if (showShadow) Modifier.shadow(4.dp, CircleShape) else Modifier)
            .clip(CircleShape),
        contentAlignment = Alignment.Center
    ) {
        Image(
            painter = painterResource(id = R.drawable.ringiva_logo),
            contentDescription = "Ringiva Official Logo",
            modifier = Modifier.fillMaxSize(),
            contentScale = ContentScale.Crop
        )
    }
}
