package com.lockin.studyguard.blocker

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.LaptopWindows
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.School
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.lockin.studyguard.LockInApplication
import com.lockin.studyguard.MainActivity
import com.lockin.studyguard.data.LockEngine
import com.lockin.studyguard.data.defaultMotivationQuotes
import com.lockin.studyguard.ui.theme.LockInBrandLogo
import com.lockin.studyguard.ui.theme.LockInTheme
import kotlinx.coroutines.delay

class BlockOverlayActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                goHome()
            }
        })

        renderFromIntent(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        renderFromIntent(intent)
    }

    private fun renderFromIntent(intent: Intent) {
        val appLabel = intent.getStringExtra(EXTRA_APP_LABEL).orEmpty().ifBlank { "Distracting App" }
        val lockLabel = intent.getStringExtra(EXTRA_LOCK_LABEL).orEmpty().ifBlank { "FOCUS LOCK" }
        val reason = intent.getStringExtra(EXTRA_REASON).orEmpty().ifBlank { "Blocked during active Focus Session" }
        val untilSec = intent.getLongExtra(EXTRA_UNTIL_SEC, 0L)
        val fromWindows = intent.getBooleanExtra(EXTRA_FROM_WINDOWS, false)

        val app = application as LockInApplication

        setContent {
            val state by app.repository.state.collectAsState()
            val quotes = state.customQuotes.ifEmpty { defaultMotivationQuotes() }
            LockInTheme(darkTheme = true) {
                ShieldOverlayScreen(
                    appLabel = appLabel,
                    lockLabel = lockLabel,
                    reason = reason,
                    untilSec = untilSec,
                    fromWindows = fromWindows,
                    quotes = quotes,
                    hasLastStudyApp = state.lastStudyAppPackage.isNotBlank(),
                    onReturnToStudy = {
                        val pkg = state.lastStudyAppPackage
                        if (pkg.isNotBlank()) {
                            val launch = packageManager.getLaunchIntentForPackage(pkg)
                            if (launch != null) {
                                launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                startActivity(launch)
                                finish()
                                return@ShieldOverlayScreen
                            }
                        }
                        goHome()
                    },
                    onOpenDashboard = {
                        val dash = Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        startActivity(dash)
                        finish()
                    },
                    onGoHome = { goHome() },
                    onExpired = { finish() },
                )
            }
        }
    }

    private fun goHome() {
        val home = Intent(Intent.ACTION_MAIN).apply {
            addCategory(Intent.CATEGORY_HOME)
            flags = Intent.FLAG_ACTIVITY_NEW_TASK
        }
        startActivity(home)
        finish()
    }

    companion object {
        const val EXTRA_PACKAGE = "extra_pkg"
        const val EXTRA_APP_LABEL = "extra_app_label"
        const val EXTRA_LOCK_LABEL = "extra_lock_label"
        const val EXTRA_REASON = "extra_reason"
        const val EXTRA_UNTIL_SEC = "extra_until_sec"
        const val EXTRA_FROM_WINDOWS = "extra_from_windows"
    }
}

@Composable
private fun ShieldOverlayScreen(
    appLabel: String,
    lockLabel: String,
    reason: String,
    untilSec: Long,
    fromWindows: Boolean,
    quotes: List<String>,
    hasLastStudyApp: Boolean,
    onReturnToStudy: () -> Unit,
    onOpenDashboard: () -> Unit,
    onGoHome: () -> Unit,
    onExpired: () -> Unit,
) {
    var nowSec by remember { mutableLongStateOf(LockEngine.nowEpochSec()) }
    var quoteVisible by remember { mutableStateOf(true) }
    var quoteIndex by remember { mutableIntStateOf((System.currentTimeMillis() % quotes.size).toInt()) }

    LaunchedEffect(untilSec) {
        while (true) {
            nowSec = LockEngine.nowEpochSec()
            if (untilSec > 0L && nowSec >= untilSec) {
                onExpired()
                break
            }
            delay(1000L)
        }
    }

    val remaining = (untilSec - nowSec).coerceAtLeast(0L)

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(
                Brush.radialGradient(
                    colors = listOf(Color(0xEB151824), Color(0xF50B0D14)),
                )
            )
            .padding(24.dp),
        contentAlignment = Alignment.Center,
    ) {
        Surface(
            modifier = Modifier
                .widthIn(max = 540.dp)
                .fillMaxWidth()
                .clip(RoundedCornerShape(32.dp))
                .border(1.dp, Color(0x22FFFFFF), RoundedCornerShape(32.dp)),
            color = Color(0xFF161A26),
            shape = RoundedCornerShape(32.dp),
            shadowElevation = 24.dp,
        ) {
            Column(
                modifier = Modifier.padding(horizontal = 32.dp, vertical = 32.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                LockInBrandLogo(size = 64.dp)

                Spacer(Modifier.height(16.dp))

                // Source badge (Windows Synced vs Tablet Rule)
                Row(
                    modifier = Modifier
                        .clip(CircleShape)
                        .background(if (fromWindows) Color(0xFF192D2A) else Color(0xFF301C2A))
                        .border(1.dp, Color(0x22FFFFFF), CircleShape)
                        .padding(horizontal = 14.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Icon(
                        imageVector = if (fromWindows) Icons.Rounded.LaptopWindows else Icons.Rounded.Shield,
                        contentDescription = null,
                        tint = if (fromWindows) Color(0xFF6EE7B7) else Color(0xFFF9A8D4),
                        modifier = Modifier.size(14.dp),
                    )
                    Text(
                        text = lockLabel,
                        color = Color.White,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = 0.6.sp,
                    )
                }

                Spacer(Modifier.height(16.dp))

                Text(
                    text = "$appLabel is Locked",
                    color = Color.White,
                    fontSize = 26.sp,
                    fontWeight = FontWeight.ExtraBold,
                    textAlign = TextAlign.Center,
                )

                Spacer(Modifier.height(6.dp))

                Text(
                    text = reason,
                    color = Color(0xFF98A2B3),
                    fontSize = 13.sp,
                    textAlign = TextAlign.Center,
                )

                Spacer(Modifier.height(22.dp))

                // Countdown pill
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(22.dp))
                        .background(Color(0xFF0E111A))
                        .border(1.dp, Color(0x18FFFFFF), RoundedCornerShape(22.dp))
                        .padding(horizontal = 28.dp, vertical = 14.dp),
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(
                            text = "UNLOCKS IN",
                            color = Color(0xFF98A2B3),
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Bold,
                            letterSpacing = 1.2.sp,
                        )
                        Spacer(Modifier.height(2.dp))
                        Text(
                            text = LockEngine.formatDuration(remaining),
                            color = Color(0xFFFF7A22),
                            fontSize = 30.sp,
                            fontWeight = FontWeight.ExtraBold,
                            style = androidx.compose.ui.text.TextStyle(fontFeatureSettings = "tnum"),
                        )
                    }
                }

                Spacer(Modifier.height(20.dp))

                // Motivation Quote box with Eye toggle & Next Quote (matches LockIn Windows Acrylic overlay!)
                if (quoteVisible) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(20.dp))
                            .background(Color(0xFF1F2435))
                            .border(1.dp, Color(0x16FFFFFF), RoundedCornerShape(20.dp))
                            .padding(horizontal = 18.dp, vertical = 14.dp),
                    ) {
                        Column {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    Icon(
                                        Icons.Rounded.AutoAwesome,
                                        contentDescription = null,
                                        tint = Color(0xFFFEE7A0),
                                        modifier = Modifier.size(14.dp),
                                    )
                                    Text(
                                        text = "FOCUS REMINDER",
                                        color = Color(0xFFFEE7A0),
                                        fontSize = 10.sp,
                                        fontWeight = FontWeight.Bold,
                                        letterSpacing = 0.8.sp,
                                    )
                                }
                                Row {
                                    IconButton(
                                        onClick = { quoteIndex = (quoteIndex + 1) % quotes.size },
                                        modifier = Modifier.size(28.dp),
                                    ) {
                                        Icon(
                                            Icons.Rounded.Refresh,
                                            contentDescription = "Next quote",
                                            tint = Color(0xFF98A2B3),
                                            modifier = Modifier.size(16.dp),
                                        )
                                    }
                                    IconButton(
                                        onClick = { quoteVisible = false },
                                        modifier = Modifier.size(28.dp),
                                    ) {
                                        Icon(
                                            Icons.Rounded.VisibilityOff,
                                            contentDescription = "Hide quote",
                                            tint = Color(0xFF98A2B3),
                                            modifier = Modifier.size(16.dp),
                                        )
                                    }
                                }
                            }
                            Spacer(Modifier.height(6.dp))
                            Text(
                                text = quotes[quoteIndex % quotes.size],
                                color = Color(0xFFF3F4F6),
                                fontSize = 13.sp,
                                lineHeight = 19.sp,
                                fontWeight = FontWeight.Medium,
                            )
                        }
                    }
                } else {
                    OutlinedButton(
                        onClick = { quoteVisible = true },
                        shape = CircleShape,
                    ) {
                        Icon(Icons.Rounded.Visibility, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.size(6.dp))
                        Text("Show Focus Quote", fontSize = 12.sp)
                    }
                }

                Spacer(Modifier.height(24.dp))

                // Action Buttons
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Button(
                        onClick = onReturnToStudy,
                        modifier = Modifier
                            .weight(1f)
                            .height(48.dp),
                        shape = CircleShape,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = Color.White,
                            contentColor = Color(0xFF11141C),
                        ),
                    ) {
                        Icon(
                            if (hasLastStudyApp) Icons.Rounded.School else Icons.Rounded.Home,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                        )
                        Spacer(Modifier.size(8.dp))
                        Text(
                            text = if (hasLastStudyApp) "Back to Study" else "Go Home",
                            fontWeight = FontWeight.Bold,
                            fontSize = 13.sp,
                        )
                    }

                    OutlinedButton(
                        onClick = onOpenDashboard,
                        modifier = Modifier.height(48.dp),
                        shape = CircleShape,
                    ) {
                        Text("LockIn", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                    }
                }
            }
        }
    }
}
