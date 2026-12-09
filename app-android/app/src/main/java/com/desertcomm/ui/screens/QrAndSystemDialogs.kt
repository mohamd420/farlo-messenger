package com.desertcomm.ui.screens

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import android.widget.Toast
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.desertcomm.BleManager
import com.desertcomm.core.ChatRepository
import com.desertcomm.core.QrHelper
import com.desertcomm.ui.SadaStrings

@Composable
internal fun QrSourceDialog(
    onDismiss: () -> Unit,
    onScanCamera: () -> Unit,
    onImportImage: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(SadaStrings.tr("إضافة عبر QR", "Add via QR")) },
        text = { Text(SadaStrings.tr("اختر مسح الرمز بالكاميرا أو استيراد صورة بطاقة QR من الاستوديو.", "Scan with camera or import a QR card image from gallery.")) },
        confirmButton = { Button(onClick = onScanCamera) { Text(SadaStrings.tr("مسح بالكاميرا", "Camera")) } },
        dismissButton = { OutlinedButton(onClick = onImportImage) { Text(SadaStrings.tr("استيراد من صورة", "From Image")) } }
    )
}

@Composable
internal fun MyQrDialog(
    context: Context,
    myId: String,
    onDismiss: () -> Unit
) {
    val code = ChatRepository.getShareableContactCode()
    val qrBmp = remember(code) { QrHelper.generateQrBitmap(code, 600) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(SadaStrings.tr("بطاقة QR الخاصة بك", "Your QR Card")) },
        text = {
            Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.fillMaxWidth()) {
                Text(myId, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
                Spacer(Modifier.height(10.dp))
                if (qrBmp != null) {
                    Surface(color = Color.White, shape = RoundedCornerShape(16.dp), shadowElevation = 4.dp) {
                        Image(bitmap = qrBmp.asImageBitmap(), contentDescription = "QR", modifier = Modifier.size(220.dp).padding(10.dp))
                    }
                }
                Spacer(Modifier.height(8.dp))
                Text(SadaStrings.tr("امسح هذا الرمز لإضافة هاتفك بمفتاحه الفريد", "Scan this QR code to add your device and public key"), style = MaterialTheme.typography.bodySmall)
                Spacer(Modifier.height(10.dp))
                OutlinedButton(onClick = {
                    val ok = QrHelper.shareQrImage(context, myId, code)
                    if (!ok) Toast.makeText(context, SadaStrings.tr("تعذّرت مشاركة صورة QR", "Failed to share QR image"), Toast.LENGTH_SHORT).show()
                }) { Text(SadaStrings.tr("مشاركة البطاقة كصورة", "Share QR as Image")) }
            }
        },
        confirmButton = {
            Button(onClick = {
                val cm = context.getSystemService(ClipboardManager::class.java)
                cm?.setPrimaryClip(ClipData.newPlainText("DesertCommID", code))
                BleManager.setStatus(SadaStrings.tr("تم نسخ كودك الفريد", "Copied your Farlo ID"))
                onDismiss()
            }) { Text(SadaStrings.tr("نسخ الكود", "Copy Code")) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(SadaStrings.current().close) } }
    )
}

@Composable
internal fun BatteryOptimizationDialog(
    context: Context,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(SadaStrings.tr("تفعيل وصول الرسائل بالخلفية", "Enable Background Delivery")) },
        text = { Text(SadaStrings.tr("لكي تصلك الرسائل والإشعارات فوراً حتى عند إغلاق الشاشة أو التطبيق، اسمح لتطبيق فارلو بالعمل بدون قيود البطارية.", "To receive messages reliably when the screen is off, allow Farlo to run without battery restrictions.")) },
        confirmButton = {
            Button(onClick = {
                onDismiss()
                runCatching {
                    val intent = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS).apply {
                        data = Uri.parse("package:${context.packageName}")
                    }
                    context.startActivity(intent)
                }
            }) { Text(SadaStrings.tr("تفعيل الآن", "Enable Now")) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(SadaStrings.tr("لاحقاً", "Later")) } }
    )
}
