package com.example.ui.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.NotificationsActive
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.DeveloperConfig
import com.example.data.entity.SipAccountEntity
import com.example.ui.theme.SteelBorder
import com.example.ui.theme.SteelCallGreen

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun VoiphoneTopBar(
    currentAccount: SipAccountEntity?,
    onAccountClick: () -> Unit,
    onReliableCenterClick: () -> Unit,
    onSettingsClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    // Steel Pro header: transparent look (background colour) + a 1dp
    // SteelBorder bottom line. TopAppBar has no border param, so the
    // divider sits underneath in a Column.
    Column(modifier = modifier) {
        TopAppBar(
            title = {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    VoiphoneLogo(size = 48.dp, showShadow = false)
                    Column {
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
                }
            },
            actions = {
                // Account status badge with quick click
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = Color.Transparent,
                    modifier = Modifier
                        .clickable { onAccountClick() }
                        .padding(end = 4.dp)
                ) {
                    SipRegistrationBadge(status = currentAccount?.status ?: "Disabled")
                }

                IconButton(onClick = onReliableCenterClick) {
                    Icon(
                        imageVector = Icons.Default.Shield,
                        contentDescription = "Reliable Incoming Center",
                        tint = SteelCallGreen
                    )
                }
            },
            colors = TopAppBarDefaults.topAppBarColors(
                containerColor = MaterialTheme.colorScheme.background
            ),
            modifier = Modifier.fillMaxWidth()
        )
        HorizontalDivider(thickness = 1.dp, color = SteelBorder)
    }
}
