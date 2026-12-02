package com.example.ui.screens.call

import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.CallEnd
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.example.data.SipUriUtils
import com.example.data.preferences.CallScreenConfig
import com.example.sip.ActiveCallSession
import com.example.ui.theme.VoiphoneCallRed
import com.example.ui.theme.VoiphoneGreen
import com.example.ui.viewmodel.VoiphoneViewModel

@Composable
fun IncomingCallScreen(
    session: ActiveCallSession,
    viewModel: VoiphoneViewModel,
    modifier: Modifier = Modifier
) {
    BackHandler {
        // User must explicitly answer or decline the call
    }

    val screenConfig by viewModel.callScreenConfig.collectAsState()

    val identity = SipUriUtils.buildIdentity(
        rawName = session.remoteName,
        rawNumberOrUri = session.remoteNumber.ifBlank { session.remoteSipUri },
        accountName = session.accountName
    )

    val customBgColor = try {
        Color(android.graphics.Color.parseColor(screenConfig.solidColorHex))
    } catch (_: Throwable) {
        Color(0xFF050709)
    }

    val accentColor = try {
        Color(android.graphics.Color.parseColor(screenConfig.accentColorHex))
    } catch (_: Throwable) {
        VoiphoneGreen
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .then(
                when (screenConfig.backgroundType) {
                    "Gradient" -> Modifier.background(CallScreenConfig.getGradientBrush(screenConfig.gradientId))
                    "Solid" -> Modifier.background(customBgColor)
                    else -> Modifier.background(Color.Black)
                }
            )
            .statusBarsPadding()
            .navigationBarsPadding()
    ) {
        // Optional Custom Gallery Image Background
        if (screenConfig.backgroundType == "Image" && !screenConfig.customImageUri.isNullOrBlank()) {
            AsyncImage(
                model = Uri.parse(screenConfig.customImageUri),
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize()
            )
            // Dark scrim overlay for legibility
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(
                        Brush.verticalGradient(
                            listOf(
                                Color.Black.copy(alpha = 0.55f),
                                Color.Black.copy(alpha = 0.85f)
                            )
                        )
                    )
            )
        }

        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 24.dp, vertical = 36.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.SpaceBetween
        ) {
            // 1. Top Bar / Status Header
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.padding(top = 12.dp)
            ) {
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = Color.White.copy(alpha = 0.12f)
                ) {
                    Text(
                        text = "INCOMING CALL",
                        color = Color.White.copy(alpha = 0.9f),
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = 1.2.sp,
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 5.dp)
                    )
                }

                if (screenConfig.showAccountBanner && session.accountName.isNotBlank()) {
                    Text(
                        text = "via ${session.accountName}",
                        color = accentColor,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }

            // 2. Middle Section: Dynamic OEM-Styled Avatar & Clean Caller ID
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(20.dp)
            ) {
                // Adaptive Avatar based on OEM preset style
                val initial = identity.displayName.take(1).uppercase().ifBlank { "?" }
                val avatarColor = try {
                    Color(android.graphics.Color.parseColor(identity.avatarColorHex))
                } catch (_: Throwable) {
                    accentColor
                }

                when (screenConfig.avatarStyle) {
                    "GlowCircle" -> {
                        // Vivo Glowing Ring Style
                        Box(
                            modifier = Modifier
                                .size(118.dp)
                                .border(3.dp, accentColor.copy(alpha = 0.8f), CircleShape)
                                .padding(6.dp)
                                .clip(CircleShape)
                                .background(avatarColor),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = initial,
                                color = Color.White,
                                fontSize = 46.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }
                    "SquareRound" -> {
                        // Samsung One UI / OPPO Squircle Style
                        Box(
                            modifier = Modifier
                                .size(110.dp)
                                .clip(RoundedCornerShape(32.dp))
                                .background(avatarColor),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = initial,
                                color = Color.White,
                                fontSize = 44.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }
                    "Minimal" -> {
                        // Minimal Modern Clean Style
                        Box(
                            modifier = Modifier
                                .size(72.dp)
                                .border(1.5.dp, Color.White.copy(alpha = 0.4f), CircleShape)
                                .clip(CircleShape)
                                .background(Color.White.copy(alpha = 0.1f)),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = initial,
                                color = Color.White,
                                fontSize = 28.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                    }
                    else -> {
                        // Standard Large Circle (Pixel / Motorola)
                        Box(
                            modifier = Modifier
                                .size(110.dp)
                                .clip(CircleShape)
                                .background(avatarColor),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = initial,
                                color = Color.White,
                                fontSize = 44.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }
                }

                // Caller Identity (No duplicated lines, clean primary & secondary)
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text(
                        text = identity.displayName,
                        color = Color.White,
                        fontSize = 28.sp,
                        fontWeight = FontWeight.Bold,
                        textAlign = TextAlign.Center
                    )

                    if (identity.displayNumber.isNotBlank() && identity.displayNumber != identity.displayName) {
                        Text(
                            text = identity.displayNumber,
                            color = Color.White.copy(alpha = 0.75f),
                            fontSize = 18.sp,
                            fontWeight = FontWeight.Normal,
                            textAlign = TextAlign.Center
                        )
                    }

                    if (screenConfig.showSipUri && session.remoteSipUri.isNotBlank()) {
                        Text(
                            text = session.remoteSipUri,
                            color = Color.White.copy(alpha = 0.5f),
                            fontSize = 12.sp,
                            textAlign = TextAlign.Center
                        )
                    }
                }
            }

            // 3. Bottom Section: Decline & Answer Action Buttons
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 24.dp, vertical = 20.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                // Decline Button
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    if (screenConfig.buttonShape == "Pill") {
                        Button(
                            onClick = { viewModel.rejectCall() },
                            colors = ButtonDefaults.buttonColors(containerColor = VoiphoneCallRed),
                            shape = RoundedCornerShape(28.dp),
                            modifier = Modifier
                                .height(56.dp)
                                .widthIn(min = 120.dp)
                                .testTag("decline_call_button")
                        ) {
                            Icon(Icons.Default.CallEnd, contentDescription = "Decline", tint = Color.White)
                            Spacer(Modifier.width(8.dp))
                            Text("Decline", fontWeight = FontWeight.SemiBold)
                        }
                    } else if (screenConfig.buttonShape == "RoundedSquare") {
                        IconButton(
                            onClick = { viewModel.rejectCall() },
                            modifier = Modifier
                                .size(72.dp)
                                .clip(RoundedCornerShape(22.dp))
                                .background(VoiphoneCallRed)
                                .testTag("decline_call_button")
                        ) {
                            Icon(Icons.Default.CallEnd, contentDescription = "Decline", tint = Color.White, modifier = Modifier.size(34.dp))
                        }
                    } else {
                        IconButton(
                            onClick = { viewModel.rejectCall() },
                            modifier = Modifier
                                .size(76.dp)
                                .clip(CircleShape)
                                .background(VoiphoneCallRed)
                                .testTag("decline_call_button")
                        ) {
                            Icon(Icons.Default.CallEnd, contentDescription = "Decline", tint = Color.White, modifier = Modifier.size(36.dp))
                        }
                    }
                    if (screenConfig.buttonShape != "Pill") {
                        Text(
                            text = "Decline",
                            color = Color.White.copy(alpha = 0.8f),
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Medium
                        )
                    }
                }

                // Answer Button
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    if (screenConfig.buttonShape == "Pill") {
                        Button(
                            onClick = { viewModel.answerCall() },
                            colors = ButtonDefaults.buttonColors(containerColor = VoiphoneGreen),
                            shape = RoundedCornerShape(28.dp),
                            modifier = Modifier
                                .height(56.dp)
                                .widthIn(min = 120.dp)
                                .testTag("answer_call_button")
                        ) {
                            Icon(Icons.Default.Call, contentDescription = "Answer", tint = Color.White)
                            Spacer(Modifier.width(8.dp))
                            Text("Answer", fontWeight = FontWeight.SemiBold)
                        }
                    } else if (screenConfig.buttonShape == "RoundedSquare") {
                        IconButton(
                            onClick = { viewModel.answerCall() },
                            modifier = Modifier
                                .size(72.dp)
                                .clip(RoundedCornerShape(22.dp))
                                .background(VoiphoneGreen)
                                .testTag("answer_call_button")
                        ) {
                            Icon(Icons.Default.Call, contentDescription = "Answer", tint = Color.White, modifier = Modifier.size(34.dp))
                        }
                    } else {
                        IconButton(
                            onClick = { viewModel.answerCall() },
                            modifier = Modifier
                                .size(76.dp)
                                .clip(CircleShape)
                                .background(VoiphoneGreen)
                                .testTag("answer_call_button")
                        ) {
                            Icon(Icons.Default.Call, contentDescription = "Answer", tint = Color.White, modifier = Modifier.size(36.dp))
                        }
                    }
                    if (screenConfig.buttonShape != "Pill") {
                        Text(
                            text = "Answer",
                            color = Color.White.copy(alpha = 0.8f),
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Medium
                        )
                    }
                }
            }
        }
    }
}
