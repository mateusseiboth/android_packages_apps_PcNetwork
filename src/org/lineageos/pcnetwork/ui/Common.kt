package org.lineageos.pcnetwork.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.Drawable
import android.text.format.Formatter
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import org.lineageos.pcnetwork.AppCatalog
import org.lineageos.pcnetwork.AppEntry
import org.lineageos.pcnetwork.R
import org.lineageos.pcnetwork.core.AppRule

private const val ICON_PIXELS = 96

fun formatBytes(context: Context, bytes: Long): String = Formatter.formatShortFileSize(context, bytes)

/** The second line of an entry: the apps of a shared group, or the package name. */
fun describeEntry(entry: AppEntry): String = entry.members.joinToString(", ").ifEmpty { entry.packageName }

/** The app's icon from the package manager, or its first letter on a tonal circle. */
@Composable
fun AppIcon(catalog: AppCatalog, packageName: String, label: String, size: Dp = 40.dp) {
    val bitmap = remember(packageName) { catalog.findIcon(packageName)?.let(::drawToBitmap)?.asImageBitmap() }
    AppAvatar(bitmap, label, size)
}

private fun drawToBitmap(drawable: Drawable): Bitmap =
    Bitmap.createBitmap(ICON_PIXELS, ICON_PIXELS, Bitmap.Config.ARGB_8888).also { bitmap ->
        drawable.setBounds(0, 0, ICON_PIXELS, ICON_PIXELS)
        drawable.draw(Canvas(bitmap))
    }

/** A switch row: its icon on a tonal tile (red while on), the title and hint, the switch. The whole row toggles. */
@Composable
fun SwitchRow(title: String, hint: String?, icon: ImageVector, isOn: Boolean, onChange: (Boolean) -> Unit) {
    HoverRow(onClick = { onChange(!isOn) }, padding = PaddingValues(horizontal = 12.dp, vertical = 8.dp)) {
        IconTile(icon, Accent.ERROR.takeIf { isOn } ?: Accent.NEUTRAL, size = 40.dp, shape = RoundedCornerShape(12.dp))
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            hint?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        }
        Switch(checked = isOn, onCheckedChange = onChange)
    }
}

/** The switches of [rule]; each change goes to [onChange] as a new rule. */
@Composable
fun ToggleList(rule: AppRule, onChange: (AppRule) -> Unit) {
    TOGGLES.forEach { toggle ->
        SwitchRow(
            title = stringResource(toggle.titleRes),
            hint = toggle.hintRes?.let { stringResource(it) },
            icon = toggle.icon,
            isOn = toggle.isOn(rule),
            onChange = { onChange(toggle.withValue(rule, it)) },
        )
    }
}

/** True when [rule] blocks a network or the background, or limits the bandwidth. */
fun isRestricted(rule: AppRule): Boolean = TOGGLES.any { it.isOn(rule) } || rule.hasLimit

/** "Wi-Fi, VPN" for what [rule] blocks, or the open/limited summary. */
@Composable
fun summarizeRule(rule: AppRule): String {
    val blocked = TOGGLES.filter { it.isOn(rule) }.map { stringResource(it.shortRes) }
    val parts = listOfNotNull(
        blocked.takeIf { it.isNotEmpty() }?.let { stringResource(R.string.summary_blocked, it.joinToString(", ")) },
        stringResource(R.string.summary_limited).takeIf { rule.hasLimit },
    )
    return parts.joinToString(". ").ifEmpty { stringResource(R.string.summary_open) }
}

/** The accent of a rule's summary: a block is an error, a limit is tertiary, no restriction is neutral. */
fun accentOf(rule: AppRule): Accent = listOf(
    TOGGLES.any { it.isOn(rule) } to Accent.ERROR,
    rule.hasLimit to Accent.TERTIARY,
).firstOrNull { it.first }?.second ?: Accent.NEUTRAL

/** "1.2 MB/s". */
@Composable
fun formatRate(context: Context, bytesPerSecond: Long): String =
    stringResource(R.string.rate_per_second, formatBytes(context, bytesPerSecond))

/** The last [capacity] values as sparkline points, newest on the right, scaled to the largest one. */
fun buildTrendPoints(values: List<Long>, capacity: Int): List<Offset> {
    val visible = values.takeLast(capacity)
    val top = (visible.maxOrNull() ?: 0L).coerceAtLeast(1L).toFloat()
    val firstSlot = capacity - visible.size
    val lastSlot = (capacity - 1).coerceAtLeast(1).toFloat()
    return visible.mapIndexed { index, value -> Offset((firstSlot + index) / lastSlot, 1f - value / top * TREND_HEADROOM) }
}

/** The highest value reaches 90% of the sparkline's height, so its line is not cut at the top. */
private const val TREND_HEADROOM = 0.9f
