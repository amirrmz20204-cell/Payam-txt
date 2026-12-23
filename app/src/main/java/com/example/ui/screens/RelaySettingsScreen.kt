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
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.BluetoothConnected
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Hub
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.core.storage.RelayEntity
import com.example.core.storage.SecuritySettings
import com.example.core.storage.TransportMode
import com.example.core.transport.ble.BleMeshStatus
import com.example.core.transport.ble.MeshRoutingStats
import com.example.core.transport.nostr.NostrRelayStatus
import com.example.ui.components.transportModeLabelFa
import com.example.ui.theme.JetBrainsMonoFamily

@Composable
fun RelaySettingsScreen(
    settings: SecuritySettings,
    relays: List<RelayEntity>,
    relayStatuses: Map<String, NostrRelayStatus>,
    totalInvalidDropped: Long,
    bleStatus: BleMeshStatus,
    bleStats: MeshRoutingStats,
    onTransportModeChange: (TransportMode) -> Unit,
    onTorToggle: (Boolean) -> Unit,
    onMaxHopsChange: (Int) -> Unit,
    onGeohashToggle: (Boolean, String) -> Unit,
    onStartBleService: () -> Unit,
    onStopBleService: () -> Unit,
    onAddRelay: (url: String, label: String, onDone: (Boolean) -> Unit) -> Unit,
    onToggleRelay: (RelayEntity, Boolean) -> Unit,
    onDeleteRelay: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    var showTorDisableWarning by remember { mutableStateOf(false) }
    var showAddRelayDialog by remember { mutableStateOf(false) }
    var geohashDraft by remember(settings.geohashZone) { mutableStateOf(settings.geohashZone) }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Text(
            text = "شبکه، رله و انتقال دوگانه",
            style = MaterialTheme.typography.headlineMedium,
            color = MaterialTheme.colorScheme.onBackground
        )

        // Transport Toggle (BLE / Nostr / Auto)
        Card(
            shape = RoundedCornerShape(20.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
        ) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("حالت انتقال پیام", style = MaterialTheme.typography.titleMedium)
                SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                    TransportMode.entries.forEachIndexed { index, mode ->
                        SegmentedButton(
                            selected = settings.transportMode == mode,
                            onClick = { onTransportModeChange(mode) },
                            shape = SegmentedButtonDefaults.itemShape(index, TransportMode.entries.size),
                            modifier = Modifier.testTag("transport_mode_${mode.name.lowercase()}")
                        ) {
                            Text(transportModeLabelFa(mode), fontSize = 12.sp)
                        }
                    }
                }
                Text(
                    text = "در حالت خودکار یا Nostr، اگر هیچ رله‌ای قابل دسترسی نباشد، سیستم بدون افشای IP و به صورت بی‌صدا به بلوتوث مش برمی‌گردد.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }

        // Tor (Arti) Default-ON card
        Card(
            shape = RoundedCornerShape(20.dp),
            colors = CardDefaults.cardColors(
                containerColor = if (settings.torArtiEnabled) {
                    MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f)
                } else {
                    MaterialTheme.colorScheme.tertiaryContainer
                }
            ),
            border = BorderStroke(
                1.dp,
                if (settings.torArtiEnabled) MaterialTheme.colorScheme.primary.copy(alpha = 0.5f)
                else MaterialTheme.colorScheme.tertiary
            )
        ) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(16.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    imageVector = if (settings.torArtiEnabled) Icons.Filled.Shield else Icons.Filled.Warning,
                    contentDescription = null,
                    tint = if (settings.torArtiEnabled) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.tertiary,
                    modifier = Modifier.size(28.dp)
                )
                Spacer(modifier = Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = if (settings.torArtiEnabled) "Tor (Arti) فعال است — پیش‌فرض" else "هشدار: Tor غیرفعال است!",
                        style = MaterialTheme.typography.titleMedium
                    )
                    Text(
                        text = "پراکسی SOCKS5 روی ${settings.torSocksHost}:${settings.torSocksPort} — هرگز IP واقعی را مخفیانه فاش نمی‌کند.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Switch(
                    checked = settings.torArtiEnabled,
                    onCheckedChange = { wantOn ->
                        if (!wantOn) showTorDisableWarning = true else onTorToggle(true)
                    },
                    modifier = Modifier.testTag("tor_arti_switch")
                )
            }
        }

        // BLE Mesh Engine controls
        Card(
            shape = RoundedCornerShape(20.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
        ) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Filled.BluetoothConnected, contentDescription = null, tint = MaterialTheme.colorScheme.secondary)
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("انتقال A: بلوتوث مش کم‌مصرف", style = MaterialTheme.typography.titleMedium)
                    }
                    val statusLabel = when (bleStatus) {
                        is BleMeshStatus.Active -> "فعال (${bleStatus.connectedCount})"
                        BleMeshStatus.PermissionRequired -> "نیاز به مجوز"
                        BleMeshStatus.BluetoothDisabled -> "بلوتوث خاموش"
                        BleMeshStatus.HardwareUnavailable -> "بدون سخت‌افزار"
                        BleMeshStatus.Idle -> "متوقف"
                        is BleMeshStatus.Error -> "خطا"
                    }
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = MaterialTheme.colorScheme.secondary.copy(alpha = 0.16f)
                    ) {
                        Text(
                            statusLabel,
                            fontSize = 11.sp,
                            color = MaterialTheme.colorScheme.secondary,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                        )
                    }
                }

                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Button(
                        onClick = onStartBleService,
                        modifier = Modifier.weight(1f).testTag("ble_start_button")
                    ) { Text("شروع سرویس مش") }
                    OutlinedButton(
                        onClick = onStopBleService,
                        modifier = Modifier.weight(1f).testTag("ble_stop_button")
                    ) { Text("توقف") }
                }

                Text(
                    text = "حداکثر گام رله (TTL): ${settings.maxMeshHops} از ۷ گام",
                    style = MaterialTheme.typography.labelLarge
                )
                Slider(
                    value = settings.maxMeshHops.toFloat(),
                    onValueChange = { onMaxHopsChange(it.toInt()) },
                    valueRange = 1f..7f,
                    steps = 5
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("شناسه موقت ناحیه ژئوهش", style = MaterialTheme.typography.labelLarge)
                        Text(
                            "چرخش هر ۱۵ دقیقه بدون استفاده از کلید ثابت",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Switch(
                        checked = settings.ephemeralGeohashEnabled,
                        onCheckedChange = { onGeohashToggle(it, geohashDraft) }
                    )
                }

                // Local-only telemetry (zero plaintext!)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    MetricChip("ارسال", bleStats.packetsSent.toString())
                    MetricChip("رله‌شده", bleStats.packetsRelayed.toString())
                    MetricChip("تکراری حذف‌شده", bleStats.duplicatesDropped.toString())
                    MetricChip("جعل/خراب", (bleStats.staleOrCorruptDropped + totalInvalidDropped).toString())
                }
            }
        }

        // Dynamic Nostr Relay Pool (zero trust)
        Card(
            shape = RoundedCornerShape(20.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
        ) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Filled.Hub, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("انتقال B: رله‌های Nostr (غیرقابل اعتماد)", style = MaterialTheme.typography.titleMedium)
                    }
                    IconButton(
                        onClick = { showAddRelayDialog = true },
                        modifier = Modifier.testTag("add_relay_button")
                    ) {
                        Icon(Icons.Filled.Add, contentDescription = "افزودن رله")
                    }
                }

                relays.forEach { relay ->
                    val status = relayStatuses[relay.url]
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.7f),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(relay.label, style = MaterialTheme.typography.labelLarge)
                                Text(
                                    text = relay.url,
                                    fontFamily = JetBrainsMonoFamily,
                                    fontSize = 11.sp,
                                    color = MaterialTheme.colorScheme.primary
                                )
                                Text(
                                    text = when {
                                        status?.connected == true -> "متصل • ${status.latencyMs}ms • امضا نامعتبر: ${status.invalidSignaturesDropped}"
                                        !status?.lastError.isNullOrBlank() -> status!!.lastError
                                        relay.enabled -> "آماده اتصال / در انتظار Tor"
                                        else -> "غیرفعال"
                                    },
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            Switch(
                                checked = relay.enabled,
                                onCheckedChange = { onToggleRelay(relay, it) }
                            )
                            IconButton(onClick = { onDeleteRelay(relay.url) }) {
                                Icon(
                                    imageVector = Icons.Filled.Delete,
                                    contentDescription = "حذف رله",
                                    tint = MaterialTheme.colorScheme.error.copy(alpha = 0.8f),
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        }
                    }
                }
            }
        }
        Spacer(modifier = Modifier.height(16.dp))
    }

    if (showTorDisableWarning) {
        AlertDialog(
            onDismissRequest = { showTorDisableWarning = false },
            title = { Text("غیرفعال کردن Tor (Arti)؟") },
            text = {
                Text("بدون Tor، رله‌های Nostr و ناظر شبکه می‌توانند نشانی IP واقعی دستگاه شما و زمان اتصال را مشاهده کنند. آیا مطمئن هستید؟")
            },
            confirmButton = {
                Button(onClick = { showTorDisableWarning = false; onTorToggle(false) }) {
                    Text("بله، فقط موقتاً خاموش شود")
                }
            },
            dismissButton = {
                TextButton(onClick = { showTorDisableWarning = false }) { Text("نگه‌داشتن Tor روشن") }
            }
        )
    }

    if (showAddRelayDialog) {
        var url by remember { mutableStateOf("wss://") }
        var label by remember { mutableStateOf("") }
        var err by remember { mutableStateOf<String?>(null) }
        AlertDialog(
            onDismissRequest = { showAddRelayDialog = false },
            title = { Text("افزودن رله Nostr جدید") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = url,
                        onValueChange = { url = it; err = null },
                        label = { Text("آدرس wss:// یا .onion") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = label,
                        onValueChange = { label = it },
                        label = { Text("برچسب نمایشی") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    if (err != null) Text(err!!, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.labelMedium)
                }
            },
            confirmButton = {
                Button(onClick = {
                    onAddRelay(url, label) { ok ->
                        if (ok) showAddRelayDialog = false
                        else err = "فقط wss:// (یا ws:// برای .onion) مجاز است."
                    }
                }) { Text("افزودن") }
            },
            dismissButton = { TextButton(onClick = { showAddRelayDialog = false }) { Text("انصراف") } }
        )
    }
}

@Composable
private fun MetricChip(label: String, value: String) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(value, fontFamily = JetBrainsMonoFamily, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
        Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
