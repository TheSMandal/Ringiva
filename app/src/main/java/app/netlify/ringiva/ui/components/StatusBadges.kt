package app.netlify.ringiva.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Error
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.netlify.ringiva.sip.CallQualityRating
import app.netlify.ringiva.ui.theme.SteelGreenDark
import app.netlify.ringiva.ui.theme.SteelGreenTint
import app.netlify.ringiva.ui.theme.RingivaCallRed
import app.netlify.ringiva.ui.theme.RingivaGreen

@Composable
fun SipRegistrationBadge(
    status: String,
    modifier: Modifier = Modifier
) {
    val (bgColor, textColor, icon) = when (status) {
        "Registered" -> Triple(SteelGreenTint, SteelGreenDark, Icons.Default.CheckCircle)
        "Registering" -> Triple(Color(0xFF3B82F6).copy(alpha = 0.15f), Color(0xFF3B82F6), Icons.Default.Sync)
        "Registration Failed" -> Triple(RingivaCallRed.copy(alpha = 0.15f), RingivaCallRed, Icons.Default.Error)
        else -> Triple(Color.Gray.copy(alpha = 0.15f), Color.Gray, null)
    }

    Row(
        modifier = modifier
            .background(bgColor, RoundedCornerShape(999.dp))
            .padding(horizontal = 12.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        if (icon != null) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = textColor,
                modifier = Modifier.size(12.dp)
            )
        } else {
            Box(
                modifier = Modifier
                    .size(6.dp)
                    .background(textColor, CircleShape)
            )
        }
        Text(
            text = status,
            color = textColor,
            fontSize = 13.sp,
            fontWeight = FontWeight.Bold
        )
    }
}

@Composable
fun CallQualityBadge(
    rating: CallQualityRating,
    modifier: Modifier = Modifier
) {
    val (bgColor, textColor, label) = when (rating) {
        CallQualityRating.EXCELLENT -> Triple(RingivaGreen.copy(alpha = 0.15f), RingivaGreen, "Excellent")
        CallQualityRating.GOOD -> Triple(Color(0xFF10B981).copy(alpha = 0.15f), Color(0xFF10B981), "Good")
        CallQualityRating.FAIR -> Triple(Color(0xFFF59E0B).copy(alpha = 0.15f), Color(0xFFF59E0B), "Fair")
        CallQualityRating.POOR -> Triple(RingivaCallRed.copy(alpha = 0.15f), RingivaCallRed, "Poor")
        CallQualityRating.UNAVAILABLE -> Triple(Color.Gray.copy(alpha = 0.15f), Color.Gray, "Unavailable")
    }

    Row(
        modifier = modifier
            .background(bgColor, RoundedCornerShape(10.dp))
            .padding(horizontal = 8.dp, vertical = 3.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Box(
            modifier = Modifier
                .size(6.dp)
                .background(textColor, CircleShape)
        )
        Text(
            text = label,
            color = textColor,
            fontSize = 11.sp,
            fontWeight = FontWeight.Medium
        )
    }
}
