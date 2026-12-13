package com.example.ui.components

import android.graphics.Bitmap
import android.graphics.Color as AndroidColor
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.example.data.models.VaultSecretPayload
import com.example.features.authenticator.OtpAuthUriParser
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

object QrCodePayloadFormatter {

    fun formatWifiQrPayload(wifi: VaultSecretPayload.WifiNetwork): String {
        val rawSec = wifi.securityType.trim().uppercase()
        val qrAuth = when {
            rawSec.contains("WEP") -> "WEP"
            rawSec.contains("OPEN") || rawSec.contains("NONE") || wifi.password.isEmpty() -> "nopass"
            else -> "WPA"
        }
        val escapedSsid = escapeWifiComponent(wifi.networkName)
        val escapedPass = escapeWifiComponent(wifi.password)
        return if (qrAuth == "nopass") {
            "WIFI:T:nopass;S:$escapedSsid;;"
        } else {
            "WIFI:T:$qrAuth;S:$escapedSsid;P:$escapedPass;;"
        }
    }

    fun formatOtpAuthUri(account: VaultSecretPayload.AuthenticatorAccount): String =
        OtpAuthUriParser.toUriString(account)

    fun generateMatrix(payload: String, sizePx: Int = 512): BooleanArray {
        val hints = mapOf(
            EncodeHintType.MARGIN to 2,
            EncodeHintType.CHARACTER_SET to "UTF-8"
        )
        val bitMatrix = QRCodeWriter().encode(payload, BarcodeFormat.QR_CODE, sizePx, sizePx, hints)
        val w = bitMatrix.width
        val h = bitMatrix.height
        val out = BooleanArray(w * h)
        for (y in 0 until h) {
            val rowOffset = y * w
            for (x in 0 until w) {
                out[rowOffset + x] = bitMatrix.get(x, y)
            }
        }
        return out
    }

    private fun escapeWifiComponent(value: String): String {
        return buildString(value.length) {
            value.forEach { ch ->
                if (ch == '\\' || ch == ';' || ch == ',' || ch == ':' || ch == '"') {
                    append('\\')
                }
                append(ch)
            }
        }
    }
}

@Composable
fun QrCodeDialog(
    title: String,
    subtitle: String,
    payload: String,
    warningNote: String,
    onDismiss: () -> Unit
) {
    var qrBitmap by remember(payload) { mutableStateOf<ImageBitmap?>(null) }

    LaunchedEffect(payload) {
        qrBitmap = withContext(Dispatchers.Default) {
            val size = 560
            val hints = mapOf(
                EncodeHintType.MARGIN to 2,
                EncodeHintType.CHARACTER_SET to "UTF-8"
            )
            val matrix = QRCodeWriter().encode(payload, BarcodeFormat.QR_CODE, size, size, hints)
            val w = matrix.width
            val h = matrix.height
            val pixels = IntArray(w * h) { idx ->
                val x = idx % w
                val y = idx / w
                if (matrix.get(x, y)) AndroidColor.BLACK else AndroidColor.WHITE
            }
            Bitmap.createBitmap(pixels, w, h, Bitmap.Config.ARGB_8888).asImageBitmap()
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth(),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center
                )
                Box(
                    modifier = Modifier
                        .size(236.dp)
                        .background(Color.White, MaterialTheme.shapes.medium)
                        .padding(12.dp),
                    contentAlignment = Alignment.Center
                ) {
                    val bmp = qrBitmap
                    if (bmp != null) {
                        Image(
                            bitmap = bmp,
                            contentDescription = "$title QR code",
                            modifier = Modifier.size(212.dp)
                        )
                    } else {
                        CircularProgressIndicator()
                    }
                }
                Text(
                    text = warningNote,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.error,
                    textAlign = TextAlign.Center
                )
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text("Close")
            }
        }
    )
}
