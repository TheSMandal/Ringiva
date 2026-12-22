package app.netlify.ringiva.ui.screens.about

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.widget.Toast
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.netlify.ringiva.BuildConfig
import app.netlify.ringiva.DeveloperConfig
import app.netlify.ringiva.R
import app.netlify.ringiva.ui.components.SocialFacebookIcon
import app.netlify.ringiva.ui.components.SocialGithubIcon
import app.netlify.ringiva.ui.components.SocialInstagramIcon
import app.netlify.ringiva.ui.components.SocialThreadsIcon
import app.netlify.ringiva.ui.components.SocialXIcon
import app.netlify.ringiva.ui.components.RingivaLogo
import app.netlify.ringiva.ui.theme.VivoCallGreen
import app.netlify.ringiva.ui.theme.RingivaGreen
import androidx.compose.foundation.BorderStroke
import app.netlify.ringiva.ui.theme.SteelBorder

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AboutScreen(
    onBack: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current

    fun openUrl(url: String) {
        try {
            val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url))
            context.startActivity(intent)
        } catch (_: Exception) {
            Toast.makeText(context, "Could not open this link", Toast.LENGTH_SHORT).show()
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("About Ringiva", fontWeight = FontWeight.Bold) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                }
            )
        },
        modifier = modifier.fillMaxSize()
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(horizontal = 16.dp)
                .verticalScroll(rememberScrollState()),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            Spacer(Modifier.height(8.dp))

            // Logo & Brand Header (72dp #6 logo)
            RingivaLogo(size = 72.dp)

            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Text(
                    text = DeveloperConfig.APP_NAME,
                    style = MaterialTheme.typography.headlineMedium,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Text(
                    text = DeveloperConfig.APP_TAGLINE,
                    style = MaterialTheme.typography.bodyMedium,
                    color = RingivaGreen,
                    fontWeight = FontWeight.SemiBold
                )
                Text(
                    text = "Made with care by ${DeveloperConfig.DEVELOPER_NAME}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            // Developer Card
            Card(
                shape = RoundedCornerShape(12.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                border = BorderStroke(1.dp, SteelBorder),
                elevation = CardDefaults.cardElevation(defaultElevation = 0.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(18.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Text(
                        text = "ABOUT THE DEVELOPER",
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = 1.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )

                    // Developer photo: 96dp circular portrait, 3dp green ring.
                    Image(
                        painter = painterResource(id = R.drawable.dev_photo),
                        contentDescription = DeveloperConfig.DEVELOPER_NAME,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier
                            .size(96.dp)
                            .clip(CircleShape)
                            .border(3.dp, VivoCallGreen, CircleShape)
                    )

                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(
                            text = DeveloperConfig.DEVELOPER_NAME,
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = DeveloperConfig.DEVELOPER_HANDLE,
                            style = MaterialTheme.typography.bodySmall,
                            color = RingivaGreen,
                            fontWeight = FontWeight.Medium
                        )
                        Text(
                            text = DeveloperConfig.DEVELOPER_EMAIL,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }

                    Text(
                        text = DeveloperConfig.APP_DESCRIPTION,
                        style = MaterialTheme.typography.bodySmall,
                        textAlign = TextAlign.Center,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )

                    HorizontalDivider(color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.2f))

                    // Six tappable social rows with brand icons + handles.
                    // The Email Support button is gone — the email stays as
                    // text under the name above.
                    Text(
                        text = "Official Developer Links",
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface
                    )

                    val socialLinks = listOf(
                        SocialLink(
                            name = "Facebook",
                            handle = "@TheSamimMandal",
                            icon = SocialFacebookIcon,
                            iconTint = Color.Unspecified,
                            url = DeveloperConfig.FACEBOOK_URL
                        ),
                        SocialLink(
                            name = "Instagram",
                            handle = "@TheSamimMandal",
                            icon = SocialInstagramIcon,
                            iconTint = Color.Unspecified,
                            url = DeveloperConfig.INSTAGRAM_URL
                        ),
                        SocialLink(
                            name = "Twitter",
                            handle = "@TheSamimMandal",
                            icon = SocialXIcon,
                            iconTint = MaterialTheme.colorScheme.onSurface,
                            url = DeveloperConfig.TWITTER_X_URL
                        ),
                        SocialLink(
                            name = "Threads",
                            handle = "@TheSamimMandal",
                            icon = SocialThreadsIcon,
                            iconTint = MaterialTheme.colorScheme.onSurface,
                            url = DeveloperConfig.THREADS_URL
                        ),
                        SocialLink(
                            name = "GitHub",
                            handle = "@TheSamimMandal",
                            icon = SocialGithubIcon,
                            iconTint = MaterialTheme.colorScheme.onSurface,
                            url = DeveloperConfig.GITHUB_URL
                        ),
                        SocialLink(
                            name = "GitHub (2nd account)",
                            handle = "@Thesmandal",
                            icon = SocialGithubIcon,
                            iconTint = MaterialTheme.colorScheme.onSurface,
                            url = DeveloperConfig.GITHUB2_URL
                        )
                    )

                    Column(modifier = Modifier.fillMaxWidth()) {
                        socialLinks.forEachIndexed { index, link ->
                            SocialLinkRow(
                                link = link,
                                onClick = { openUrl(link.url) }
                            )
                            if (index < socialLinks.lastIndex) {
                                HorizontalDivider(
                                    color = MaterialTheme.colorScheme.outline,
                                    thickness = 1.dp
                                )
                            }
                        }
                    }
                }
            }

            // Technical Architecture & Version Card
            Card(
                shape = RoundedCornerShape(12.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                border = BorderStroke(1.dp, SteelBorder),
                elevation = CardDefaults.cardElevation(defaultElevation = 0.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = "Build & System Specifications",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold
                    )
                    SpecRow("Application Version", BuildConfig.VERSION_NAME)
                    SpecRow("Build Number", BuildConfig.VERSION_CODE.toString())
                    SpecRow("Android API Level", "API ${Build.VERSION.SDK_INT} (${Build.VERSION.RELEASE})")
                    SpecRow("SIP Engine Architecture", DeveloperConfig.SIP_ENGINE_NAME)
                    SpecRow("License", "GPL-3.0")
                    SpecRow("Digest Authentication", "RFC 2617 / RFC 3261")
                    SpecRow("NAT Diagnostics", "RFC 5389 STUN")
                    SpecRow("Credential Storage", "Android Keystore AES-GCM")
                    SpecRow("Copyright", DeveloperConfig.COPYRIGHT)
                }
            }

            Spacer(Modifier.height(16.dp))
        }
    }
}

private data class SocialLink(
    val name: String,
    val handle: String,
    val icon: ImageVector,
    val iconTint: Color,
    val url: String
)

/**
 * One social row: 38dp tinted icon tile, 22dp brand icon, name bold
 * 15sp, handle 13sp muted, chevron "›" at the right.
 */
@Composable
private fun SocialLinkRow(
    link: SocialLink,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clickable { onClick() }
            .padding(vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Box(
            modifier = Modifier
                .size(38.dp)
                .background(
                    VivoCallGreen.copy(alpha = 0.12f),
                    RoundedCornerShape(10.dp)
                ),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = link.icon,
                contentDescription = null,
                tint = link.iconTint,
                modifier = Modifier.size(22.dp)
            )
        }
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            Text(
                text = link.name,
                fontSize = 15.sp,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface
            )
            Text(
                text = link.handle,
                fontSize = 13.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        Text(
            text = "›",
            fontSize = 20.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

@Composable
private fun SpecRow(label: String, value: String) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(text = label, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(text = value, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurface)
    }
}
