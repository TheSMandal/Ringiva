package app.netlify.ringiva.ui.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.netlify.ringiva.DeveloperConfig
import app.netlify.ringiva.data.entity.SipAccountEntity
import app.netlify.ringiva.ui.theme.VivoCallGreen

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RingivaTopBar(
    currentAccount: SipAccountEntity?,
    onAccountClick: () -> Unit,
    onReliableCenterClick: () -> Unit,
    onSettingsClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    // Vivo stock header (v15): 58dp, flat — NO bottom divider. The #6 logo
    // (48dp) and the title both open Settings; the "Registered" pill and
    // the green shield stay as before. No 3-dot menu anywhere.
    Row(
        modifier = modifier
            .fillMaxWidth()
            .statusBarsPadding()
            .height(58.dp)
            .padding(horizontal = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        RingivaLogo(
            size = 48.dp,
            showShadow = false,
            modifier = Modifier.clickable { onSettingsClick() }
        )
        Column(
            modifier = Modifier.clickable { onSettingsClick() }
        ) {
            Text(
                text = DeveloperConfig.APP_NAME,
                style = MaterialTheme.typography.titleMedium,
                fontSize = 20.sp,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface
            )
            Text(
                text = currentAccount?.accountName ?: "No SIP Account",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                fontSize = 11.sp
            )
        }

        Spacer(modifier = Modifier.weight(1f))

        // Account status badge with quick click
        Surface(
            shape = RoundedCornerShape(12.dp),
            color = MaterialTheme.colorScheme.surface,
            modifier = Modifier
                .clickable { onAccountClick() }
                .padding(end = 4.dp)
        ) {
            SipRegistrationBadge(
                status = currentAccount?.let {
                    if (it.isEnabled) it.status else "Disabled"
                } ?: "Disabled"
            )
        }

        IconButton(onClick = onReliableCenterClick) {
            Icon(
                imageVector = Icons.Default.Shield,
                contentDescription = "Reliable Incoming Center",
                tint = VivoCallGreen,
                modifier = Modifier.size(26.dp)
            )
        }
    }
}
