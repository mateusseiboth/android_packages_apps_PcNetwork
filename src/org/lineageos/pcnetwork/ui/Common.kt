package org.lineageos.pcnetwork.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.Drawable
import android.text.format.Formatter
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import org.lineageos.pcnetwork.AppCatalog
import org.lineageos.pcnetwork.R
import org.lineageos.pcnetwork.core.AppRule

private const val ICON_PIXELS = 96

fun formatBytes(context: Context, bytes: Long): String = Formatter.formatShortFileSize(context, bytes)

@Composable
fun AppIcon(catalog: AppCatalog, packageName: String, size: Int = 40) {
    val bitmap = remember(packageName) { catalog.findIcon(packageName)?.let(::drawToBitmap) }
    bitmap?.let { Image(it.asImageBitmap(), contentDescription = null, modifier = Modifier.size(size.dp)) }
}

private fun drawToBitmap(drawable: Drawable): Bitmap =
    Bitmap.createBitmap(ICON_PIXELS, ICON_PIXELS, Bitmap.Config.ARGB_8888).also { bitmap ->
        drawable.setBounds(0, 0, ICON_PIXELS, ICON_PIXELS)
        drawable.draw(Canvas(bitmap))
    }

private val PANEL_SHAPE = RoundedCornerShape(16.dp)
private val PAGE_MAX_WIDTH = 880.dp

/** A page's frame: centered, with a readable maximum width so a wide window is not one stretched column. */
@Composable
fun PageFrame(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    Box(modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        Column(Modifier.widthIn(max = PAGE_MAX_WIDTH).fillMaxSize().padding(horizontal = 16.dp), content = content)
    }
}

/** A [PageFrame] that scrolls, for pages made of section cards. */
@Composable
fun ScrollPage(content: @Composable ColumnScope.() -> Unit) {
    Box(Modifier.fillMaxSize().verticalScroll(rememberScrollState()), contentAlignment = Alignment.TopCenter) {
        Column(Modifier.widthIn(max = PAGE_MAX_WIDTH).fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), content = content)
    }
}

/** The rounded white-ish panel of the Files app: [content] sits on it, over the window's container color. */
@Composable
fun Panel(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    Surface(modifier.fillMaxWidth(), shape = PANEL_SHAPE, color = MaterialTheme.colorScheme.surface) {
        Column(content = content)
    }
}

/** A titled section: the title above, the rows on a [Panel]. */
@Composable
fun SectionCard(title: String, content: @Composable ColumnScope.() -> Unit) {
    SectionTitle(title)
    Panel { Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp), content = content) }
}

@Composable
fun SectionTitle(text: String, start: Dp = 8.dp) {
    Text(
        text,
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(start = start, top = 20.dp, bottom = 8.dp),
    )
}

/** Nothing to list: an icon and one line, centered. */
@Composable
fun EmptyNote(icon: ImageVector, text: String, padding: Dp = 32.dp) {
    Column(Modifier.fillMaxWidth().padding(padding), horizontalAlignment = Alignment.CenterHorizontally) {
        Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.outline, modifier = Modifier.size(48.dp))
        Spacer(Modifier.height(8.dp))
        Text(text, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
fun SwitchRow(title: String, hint: String?, isOn: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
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
            isOn = toggle.isOn(rule),
            onChange = { onChange(toggle.withValue(rule, it)) },
        )
    }
}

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
