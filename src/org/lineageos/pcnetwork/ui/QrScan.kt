package org.lineageos.pcnetwork.ui

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.compose.CameraXViewfinder
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.core.SurfaceRequest
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.lifecycle.awaitInstance
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.QrCodeScanner
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.google.zxing.BarcodeFormat
import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.LuminanceSource
import com.google.zxing.PlanarYUVLuminanceSource
import com.google.zxing.RGBLuminanceSource
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.qrcode.QRCodeReader
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.asExecutor
import kotlinx.coroutines.awaitCancellation
import org.lineageos.pcnetwork.R
import org.lineageos.pcnetwork.vpn.TunnelConfigs

/** A QR code's text, from a picture or a camera frame (zxing). */
object QrReader {
    private const val MAX_SIDE = 2000
    private val HINTS = mapOf(
        DecodeHintType.TRY_HARDER to true,
        DecodeHintType.POSSIBLE_FORMATS to listOf(BarcodeFormat.QR_CODE),
    )

    /** The code in the image at [uri] (a screenshot, a photo), or null. Reads the file: never on the main thread. */
    fun decodeImage(context: Context, uri: Uri): String? =
        runCatching { ImageDecoder.decodeBitmap(ImageDecoder.createSource(context.contentResolver, uri)) { decoder, info, _ ->
            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            decoder.setTargetSampleSize(maxOf(1, maxOf(info.size.width, info.size.height) / MAX_SIDE))
        } }.getOrNull()?.let(::decodeBitmap)

    /** The camera's frame: its luminance plane is all the reader needs. */
    fun decodeFrame(image: ImageProxy): String? {
        val plane = image.planes.firstOrNull() ?: return null
        val buffer = plane.buffer.duplicate()
        val bytes = ByteArray(buffer.remaining()).also { buffer.get(it) }
        return decode(PlanarYUVLuminanceSource(bytes, plane.rowStride, image.height, 0, 0, image.width, image.height, false))
    }

    private fun decodeBitmap(bitmap: Bitmap): String? {
        val pixels = IntArray(bitmap.width * bitmap.height)
        bitmap.getPixels(pixels, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
        return decode(RGBLuminanceSource(bitmap.width, bitmap.height, pixels))
    }

    private fun decode(source: LuminanceSource): String? =
        runCatching { QRCodeReader().decode(BinaryBitmap(HybridBinarizer(source)), HINTS).text }.getOrNull()
}

/**
 * The camera looks for a WireGuard QR code (the tunnel's wg-quick text) and hands its text to [onFound]; the
 * person can also pick an image of the code instead ([onChooseImage]).
 */
@Composable
fun QrScanDialog(onFound: (String) -> Unit, onChooseImage: () -> Unit, onDismiss: () -> Unit) {
    val context = LocalContext.current
    var isAllowed by remember { mutableStateOf(context.checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { isAllowed = it }
    AlertDialog(
        onDismissRequest = onDismiss,
        icon = { Icon(Icons.Outlined.QrCodeScanner, contentDescription = null) },
        title = { Text(stringResource(R.string.vpn_scan_qr)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(stringResource(R.string.vpn_scan_hint.takeIf { isAllowed } ?: R.string.vpn_camera_permission))
                if (isAllowed) CameraFinder(onFound)
                if (!isAllowed) {
                    FilledTonalButton(onClick = { permission.launch(Manifest.permission.CAMERA) }) { Text(stringResource(R.string.vpn_camera_allow)) }
                }
            }
        },
        confirmButton = { TextButton(onClick = onChooseImage) { Text(stringResource(R.string.vpn_scan_image)) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}

// The first camera there is (a laptop's webcam faces the person), a preview and an analysis of its frames.
@Composable
private fun CameraFinder(onFound: (String) -> Unit) {
    val context = LocalContext.current
    val owner = LocalLifecycleOwner.current
    val latest by rememberUpdatedState(onFound)
    var request by remember { mutableStateOf<SurfaceRequest?>(null) }
    var isFailed by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        val provider = runCatching { ProcessCameraProvider.awaitInstance(context) }.getOrNull()
        if (provider == null) {
            isFailed = true
            return@LaunchedEffect
        }
        try {
            runCatching { bindCamera(provider, owner, { request = it }) { text -> context.mainExecutor.execute { latest(text) } } }
                .onFailure { isFailed = true }
            awaitCancellation()
        } finally {
            provider.unbindAll()
            request = null
        }
    }
    Box(
        Modifier.widthIn(max = 420.dp).fillMaxWidth().aspectRatio(4f / 3f).clip(RoundedCornerShape(16.dp)).background(Color.Black),
        contentAlignment = Alignment.Center,
    ) {
        request?.let { CameraXViewfinder(it, Modifier.fillMaxSize()) }
        if (isFailed) Text(stringResource(R.string.vpn_camera_failed), Modifier.padding(24.dp), color = Color.White, style = MaterialTheme.typography.bodyMedium)
    }
}

// Only a code that reads as a WireGuard configuration ends the scan, and only once.
private fun bindCamera(provider: ProcessCameraProvider, owner: LifecycleOwner, onRequest: (SurfaceRequest) -> Unit, onFound: (String) -> Unit) {
    val isFound = AtomicBoolean(false)
    val preview = Preview.Builder().build().apply { setSurfaceProvider { onRequest(it) } }
    val analysis = ImageAnalysis.Builder().setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST).build().apply {
        setAnalyzer(Dispatchers.Default.asExecutor()) { image ->
            val text = image.use { QrReader.decodeFrame(it) }
            text?.takeIf { TunnelConfigs.parse(it) != null && isFound.compareAndSet(false, true) }?.let(onFound)
        }
    }
    val selector = CameraSelector.Builder().addCameraFilter { cameras -> cameras.take(1) }.build()
    provider.unbindAll()
    provider.bindToLifecycle(owner, selector, preview, analysis)
}
