package org.lineageos.pcnetwork.ui

import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.Save
import androidx.compose.material.icons.outlined.Upload
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import org.lineageos.pcnetwork.R

/** Download and upload in KB/s (empty is no limit) and the save button; [onSave] gets 0 for an empty field. */
@Composable
fun LimitForm(downKBps: Int, upKBps: Int, onSave: (Int, Int) -> Unit) {
    val context = LocalContext.current
    var down by remember(downKBps) { mutableStateOf(toFieldText(downKBps)) }
    var up by remember(upKBps) { mutableStateOf(toFieldText(upKBps)) }
    val savedText = stringResource(R.string.limit_saved)

    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        LimitField(stringResource(R.string.limit_download), down, Icons.Outlined.Download, Modifier.weight(1f)) { down = it }
        LimitField(stringResource(R.string.limit_upload), up, Icons.Outlined.Upload, Modifier.weight(1f)) { up = it }
    }
    Row(Modifier.fillMaxWidth().padding(top = 16.dp), horizontalArrangement = Arrangement.End, verticalAlignment = Alignment.CenterVertically) {
        FilledTonalButton(
            onClick = {
                onSave(down.toIntOrNull() ?: 0, up.toIntOrNull() ?: 0)
                Toast.makeText(context, savedText, Toast.LENGTH_SHORT).show()
            },
            contentPadding = ButtonDefaults.ButtonWithIconContentPadding,
        ) {
            Icon(Icons.Outlined.Save, contentDescription = null, modifier = Modifier.size(ButtonDefaults.IconSize))
            Text(stringResource(R.string.limit_save), Modifier.padding(start = ButtonDefaults.IconSpacing))
        }
    }
}

private fun toFieldText(kBps: Int): String = kBps.takeIf { it > 0 }?.toString().orEmpty()

@Composable
private fun LimitField(label: String, value: String, icon: ImageVector, modifier: Modifier, onChange: (String) -> Unit) {
    OutlinedTextField(
        value = value,
        onValueChange = { onChange(it.filter(Char::isDigit).take(7)) },
        label = { Text(label) },
        leadingIcon = { Icon(icon, contentDescription = null) },
        singleLine = true,
        shape = MaterialTheme.shapes.large,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
        modifier = modifier,
    )
}
