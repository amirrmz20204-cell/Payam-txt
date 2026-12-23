package com.example.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.BluetoothConnected
import androidx.compose.material.icons.filled.DeleteForever
import androidx.compose.material.icons.filled.Hub
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.core.storage.TransportKind
import com.example.core.storage.TransportMode
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

fun formatByteSizeFa(bytes: Long): String {
    return when {
        bytes < 1024L -> "$bytes بایت"
        bytes < 1024L * 1024L -> {
            val kb = bytes / 1024.0
            String.format(Locale.US, "%.1f کیلوبایت", kb)
        }
        else -> {
            val mb = bytes / (1024.0 * 1024.0)
            String.format(Locale.US, "%.2f مگابایت", mb)
        }
    }
}

fun formatTimeFa(epochMs: Long): String {
    val sdf = SimpleDateFormat("HH:mm", Locale.US)
    return sdf.format(Date(epochMs))
}

fun transportLabelFa(kind: TransportKind): String = when (kind) {
    TransportKind.BLE_MESH -> "بلوتوث مش"
    TransportKind.NOSTR_TOR -> "Nostr · Tor"
    TransportKind.NOSTR_DIRECT -> "Nostr مستقیم"
    TransportKind.LOCAL_SELF -> "ذخیره محلی"
}

fun transportModeLabelFa(mode: TransportMode): String = when (mode) {
    TransportMode.AUTO -> "خودکار"
    TransportMode.BLE_ONLY -> "بلوتوث مش"
    TransportMode.NOSTR_ONLY -> "Nostr"
}

/**
 * Deterministic geometric identicon Canvas derived from a peer's public key hex.
 * Lets users visually spot key changes alongside the 60-digit safety number.
 */
@Composable
fun KeyIdenticon(
    keyHex: String,
    size: Dp = 44.dp,
    modifier: Modifier = Modifier
) {
    val primary = MaterialTheme.colorScheme.primary
    val secondary = MaterialTheme.colorScheme.secondary
    val tertiary = MaterialTheme.colorScheme.tertiary
    val surfaceHigh = MaterialTheme.colorScheme.surfaceVariant

    Box(
        modifier = modifier
            .size(size)
            .clip(CircleShape)
            .background(surfaceHigh),
        contentAlignment = Alignment.Center
    ) {
        Canvas(modifier = Modifier.size(size * 0.85f)) {
            val bytes = keyHex.chunked(2).mapNotNull { it.toIntOrNull(16) }.ifEmpty { listOf(42, 17, 99, 200) }
            val cell = this.size.width / 5f
            val palette = listOf(primary, secondary, tertiary)
            for (row in 0 until 5) {
                for (col in 0 until 3) {
                    val idx = (row * 3 + col) % bytes.size
                    val v = bytes[idx]
                    if (v % 2 == 0) {
                        val color = palette[v % palette.size].copy(alpha = 0.85f)
                        drawCircle(
                            color = color,
                            radius = cell * 0.36f,
                            center = Offset(col * cell + cell / 2f, row * cell + cell / 2f)
                        )
                        if (col != 2) {
                            val mirrorCol = 4 - col
                            drawCircle(
                                color = color,
                                radius = cell * 0.36f,
                                center = Offset(mirrorCol * cell + cell / 2f, row * cell + cell / 2f)
                            )
                        }
                    }
                }
            }
        }
    }
}

/**
 * Emergency triple-tap wipe chip with progressive visual urgency (0/3 -> 1/3 -> 2/3 -> WIPE).
 */
@Composable
fun PanicWipeChip(
    tapCount: Int,
    onTap: () -> Unit,
    modifier: Modifier = Modifier
) {
    val bg by animateColorAsState(
        targetValue = if (tapCount > 0) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.errorContainer,
        label = "panic_bg"
    )
    val fg by animateColorAsState(
        targetValue = if (tapCount > 0) MaterialTheme.colorScheme.onError else MaterialTheme.colorScheme.error,
        label = "panic_fg"
    )
    Surface(
        shape = RoundedCornerShape(20.dp),
        color = bg,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.45f)),
        modifier = modifier
            .minimumInteractiveComponentSize()
            .height(36.dp)
            .clip(RoundedCornerShape(20.dp))
            .clickable(onClick = onTap)
            .testTag("panic_wipe_button")
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Icon(
                imageVector = Icons.Filled.DeleteForever,
                contentDescription = "پاک‌سازی اضطراری با سه بار لمس",
                tint = fg,
                modifier = Modifier.size(16.dp)
            )
            Text(
                text = if (tapCount == 0) "پاک‌سازی ۳×" else "تأیید $tapCount/۳",
                color = fg,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.Bold
            )
        }
    }
}

@Composable
fun TransportStatusPill(
    mode: TransportMode,
    torEnabled: Boolean,
    relaysConnected: Int,
    modifier: Modifier = Modifier
) {
    val isTorWarning = !torEnabled && mode != TransportMode.BLE_ONLY
    val tint = when {
        isTorWarning -> MaterialTheme.colorScheme.tertiary
        relaysConnected > 0 -> MaterialTheme.colorScheme.primary
        else -> MaterialTheme.colorScheme.secondary
    }
    val label = when {
        mode == TransportMode.BLE_ONLY -> "بلوتوث مش"
        relaysConnected > 0 && torEnabled -> "Nostr · Tor"
        relaysConnected > 0 -> "Nostr (بی‌Tor)"
        else -> "خودکار · مش"
    }
    Surface(
        shape = RoundedCornerShape(20.dp),
        color = tint.copy(alpha = 0.14f),
        border = BorderStroke(1.dp, tint.copy(alpha = 0.4f)),
        modifier = modifier
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                imageVector = when {
                    isTorWarning -> Icons.Filled.Warning
                    relaysConnected > 0 -> Icons.Filled.Shield
                    else -> Icons.Filled.BluetoothConnected
                },
                contentDescription = label,
                tint = tint,
                modifier = Modifier.size(14.dp)
            )
            Spacer(modifier = Modifier.width(5.dp))
            Text(
                text = label,
                color = tint,
                fontSize = 11.sp,
                fontWeight = FontWeight.SemiBold
            )
        }
    }
}

@Composable
fun EncryptionBadge(text: String, modifier: Modifier = Modifier) {
    Surface(
        shape = RoundedCornerShape(8.dp),
        color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.65f),
        modifier = modifier
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                imageVector = Icons.Filled.Lock,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(10.dp)
            )
            Spacer(modifier = Modifier.width(3.dp))
            Text(
                text = text,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.primary,
                maxLines = 1
            )
        }
    }
}

@Composable
fun SecurityPillarBadge(label: String, iconColor: Color = MaterialTheme.colorScheme.primary) {
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.78f),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.7f))
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                imageVector = Icons.Filled.Hub,
                contentDescription = null,
                tint = iconColor,
                modifier = Modifier.size(14.dp)
            )
            Spacer(modifier = Modifier.width(6.dp))
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurface
            )
        }
    }
}
