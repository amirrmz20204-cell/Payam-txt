package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.BugReport
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.DarkMode
import androidx.compose.material.icons.filled.DeleteForever
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.VerifiedUser
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.core.crypto.SignalEngineProvider
import com.example.core.identity.LocalIdentity
import com.example.core.repository.SelfTestReport
import com.example.core.storage.LocalCrashLogEntity
import com.example.core.storage.SecuritySettings
import com.example.ui.components.PanicWipeChip
import com.example.ui.theme.JetBrainsMonoFamily

@Composable
fun SecurityCenterScreen(
    identity: LocalIdentity?,
    settings: SecuritySettings,
    crashLogs: List<LocalCrashLogEntity>,
    panicTapCount: Int,
    selfTestReport: SelfTestReport?,
    isRunningSelfTest: Boolean,
    onRamOnlyToggle: (Boolean) -> Unit,
    onCrashOptInToggle: (Boolean) -> Unit,
    onDarkThemeToggle: (Boolean) -> Unit,
    onPanicTap: () -> Unit,
    onRunSelfTest: () -> Unit,
    onClearCrashLogs: () -> Unit,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Text(
            text = "مرکز امنیت و مدل تهدید",
            style = MaterialTheme.typography.headlineMedium,
            color = MaterialTheme.colorScheme.onBackground
        )

        // Identity summary card
        if (identity != null) {
            Card(
                shape = RoundedCornerShape(20.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
            ) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Filled.VerifiedUser, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("هویت محلی شما", style = MaterialTheme.typography.titleMedium)
                    }
                    Text(
                        text = identity.humanTag,
                        fontFamily = JetBrainsMonoFamily,
                        fontSize = 18.sp,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.primary
                    )
                    Text(
                        text = "شناسه کوتاه: ${identity.shortId} • موتور سیگنال: ${if (SignalEngineProvider.isNativeLibSignalActive) "libsignal-android (بومی)" else "Noise XX / BouncyCastle (محیط JVM)"}",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }

        // Emergency Wipe Card
        Card(
            shape = RoundedCornerShape(20.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.7f)),
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.55f))
        ) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                        Icon(Icons.Filled.DeleteForever, contentDescription = null, tint = MaterialTheme.colorScheme.error)
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("پاک‌سازی اضطراری (سه لمس)", style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.error)
                    }
                    PanicWipeChip(tapCount = panicTapCount, onTap = onPanicTap)
                }
                Text(
                    text = "با سه بار لمس متوالی، کلید اصلی Android Keystore، پایگاه‌داده SQLCipher، تمام پیام‌ها، جلسات Signal/Noise و رله‌ها فوراً نابود می‌شوند.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurface
                )
            }
        }

        // Toggles: RAM-Only, Dark Theme, Local Crash Logs
        Card(
            shape = RoundedCornerShape(20.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
        ) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                ToggleRow(
                    icon = Icons.Filled.Memory,
                    title = "حالت فقط رم (RAM-Only)",
                    subtitle = "تاریخچه گفتگوها هرگز روی دیسک یا حافظه فلش نوشته نمی‌شود.",
                    checked = settings.ramOnlyMode,
                    onCheckedChange = onRamOnlyToggle,
                    testTag = "ram_only_switch"
                )
                ToggleRow(
                    icon = Icons.Filled.DarkMode,
                    title = "پوسته تیره شب تهران (Obsidian)",
                    subtitle = "کنتراست بهینه و مصرف باتری کمتر در صفحه‌های OLED",
                    checked = settings.darkTheme,
                    onCheckedChange = onDarkThemeToggle,
                    testTag = "dark_theme_switch"
                )
                ToggleRow(
                    icon = Icons.Filled.BugReport,
                    title = "گزارش خرابی محلی (اختیاری)",
                    subtitle = "فقط روی دستگاه ذخیره می‌شود؛ بدون هیچ آپلود یا سرویس خارجی.",
                    checked = settings.localCrashReportingOptIn,
                    onCheckedChange = onCrashOptInToggle,
                    testTag = "local_crash_switch"
                )
            }
        }

        // Live On-Device Cryptographic Self-Test
        Card(
            shape = RoundedCornerShape(20.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
        ) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Filled.Security, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("خودآزمایی رمزنگاری محلی (لوپ‌بک)", style = MaterialTheme.typography.titleMedium)
                }
                Text(
                    text = "اجرای واقعی دست‌دهی Noise XX، قطعه‌بندی ۷ گامی BLE، پاکت NIP-17/NIP-44 v2، رد امضای جعلی، ضدتکرار و Argon2id روی همین دستگاه.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Button(
                    onClick = onRunSelfTest,
                    enabled = !isRunningSelfTest,
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.primary),
                    modifier = Modifier.fillMaxWidth().height(48.dp).testTag("run_selftest_button")
                ) {
                    if (isRunningSelfTest) {
                        CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp, color = MaterialTheme.colorScheme.onPrimary)
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("در حال اجرای آزمون…")
                    } else {
                        Text("اجرای خودآزمایی کامل رمزنگاری")
                    }
                }
                selfTestReport?.let { r ->
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = MaterialTheme.colorScheme.surfaceVariant,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            CheckLine("Noise XX (X25519 + ChaCha20-Poly1305)", r.noiseXxOk)
                            CheckLine("قطعه‌بندی و رله ۷ گامی BLE (${r.bleFragmentsCount} قطعه)", r.bleFragmentationOk)
                            CheckLine("پاکت NIP-17 / NIP-44 v2 + BIP-340", r.nostrNip17Ok)
                            CheckLine("رد بسته دستکاری‌شده توسط رله", r.tamperedSigDropped)
                            CheckLine("محافظت در برابر تکرار (Replay Guard)", r.replayDropped)
                            CheckLine("کانال رمزدار Argon2id + AES-256-GCM", r.argon2AesGcmOk)
                            Text(
                                text = "زمان اجرا: ${r.latencyMs} میلی‌ثانیه",
                                fontFamily = JetBrainsMonoFamily,
                                fontSize = 11.sp,
                                color = MaterialTheme.colorScheme.primary
                            )
                        }
                    }
                }
            }
        }

        // Concise Threat Model Note (explicitly requested deliverable #4)
        Card(
            shape = RoundedCornerShape(20.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
        ) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Filled.Shield, contentDescription = null, tint = MaterialTheme.colorScheme.secondary)
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("مدل تهدید (Threat Model)", style = MaterialTheme.typography.titleMedium)
                }
                Text("محافظت می‌کند در برابر:", fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
                Text(
                    text = "• ناظر غیرفعال شبکه (شنود بسته‌ها، متادیتای فرستنده با NIP-17 و Noise XX)\n• رله مخرب یا دستکاری‌شده (رد فوری با امضای BIP-340 و AEAD)\n• توقیف گوشی قفل‌شده (پایگاه‌داده SQLCipher کلیدگذاری‌شده با Android Keystore)\n• حملات تکرار و ردیابی بلندمدت (ReplayGuard و شناسه‌های موقت ناحیه ژئوهش)",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Text("محافظت نمی‌کند در برابر:", fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.error)
                Text(
                    text = "• سیستم‌عامل به خطر افتاده یا بدافزار دارای دسترسی Root/کی‌لاگر\n• افشای اجباری کلید یا رمز عبور تحت فشار فیزیکی\n• تحلیل زمانی و حجمی گسترده در سطح کل کشور در صورت خاموش بودن Tor",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }

        // Local crash logs viewer (only if any)
        if (crashLogs.isNotEmpty()) {
            Card(
                shape = RoundedCornerShape(20.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
            ) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("گزارش‌های خرابی محلی (${crashLogs.size})", style = MaterialTheme.typography.titleMedium)
                        OutlinedButton(onClick = onClearCrashLogs) { Text("پاک کردن") }
                    }
                    crashLogs.take(5).forEach { log ->
                        Text(
                            text = "${log.component}: ${log.summary}",
                            fontFamily = JetBrainsMonoFamily,
                            fontSize = 11.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }
        Spacer(modifier = Modifier.height(16.dp))
    }
}

@Composable
private fun ToggleRow(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    testTag: String
) {
    Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(22.dp))
        Spacer(modifier = Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            Text(subtitle, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(checked = checked, onCheckedChange = onCheckedChange, modifier = Modifier.testTag(testTag))
    }
}

@Composable
private fun CheckLine(label: String, passed: Boolean) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Icon(
            imageVector = if (passed) Icons.Filled.CheckCircle else Icons.Filled.ErrorOutline,
            contentDescription = null,
            tint = if (passed) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
            modifier = Modifier.size(16.dp)
        )
        Text(label, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurface)
    }
}
