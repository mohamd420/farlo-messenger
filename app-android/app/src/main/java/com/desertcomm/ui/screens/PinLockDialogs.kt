package com.desertcomm.ui.screens

import android.content.Context
import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.desertcomm.BleManager
import com.desertcomm.security.HardwareKeystore
import com.desertcomm.ui.SadaStrings

@Composable
internal fun SetPinDialog(
    context: Context,
    onDismiss: () -> Unit,
    onPinEnabled: () -> Unit
) {
    var newPinInput by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(SadaStrings.tr("تعيين رمز قفل التطبيق", "Set App Lock PIN")) },
        text = {
            OutlinedTextField(
                value = newPinInput,
                onValueChange = { if (it.length <= 6 && it.all { ch -> ch.isDigit() }) newPinInput = it },
                label = { Text(SadaStrings.tr("أدخل 4 إلى 6 أرقام", "Enter 4 to 6 digits")) },
                visualTransformation = PasswordVisualTransformation(),
                singleLine = true
            )
        },
        confirmButton = {
            Button(onClick = {
                if (newPinInput.length >= 4) {
                    HardwareKeystore.setAppLockPin(context, newPinInput)
                    newPinInput = ""
                    onPinEnabled()
                    BleManager.setStatus(SadaStrings.tr("تم تفعيل قفل التطبيق بنجاح", "App Lock enabled"))
                }
            }) { Text(SadaStrings.tr("حفظ", "Save")) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(SadaStrings.current().cancel) } }
    )
}

@Composable
internal fun DisablePinDialog(
    context: Context,
    onDismiss: () -> Unit,
    onPinDisabled: () -> Unit
) {
    var disablePinInput by remember { mutableStateOf("") }
    var disablePinErr by remember { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(SadaStrings.tr("تأكيد إيقاف قفل التطبيق", "Confirm Disable App Lock")) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = disablePinInput,
                    onValueChange = {
                        if (it.length <= 6 && it.all { ch -> ch.isDigit() }) {
                            disablePinInput = it
                            disablePinErr = false
                        }
                    },
                    label = { Text(SadaStrings.tr("أدخل الرمز الحالي", "Enter current PIN")) },
                    visualTransformation = PasswordVisualTransformation(),
                    singleLine = true,
                    isError = disablePinErr
                )
                if (disablePinErr) Text(SadaStrings.current().wrongPin, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
            }
        },
        confirmButton = {
            Button(onClick = {
                val remMs = HardwareKeystore.getPinLockoutRemainingMs(context)
                if (remMs > 0L) {
                    val waitSec = ((remMs + 999L) / 1000L).coerceAtLeast(1L)
                    Toast.makeText(context, SadaStrings.tr("انتظر $waitSec ثانية", "Wait ${waitSec}s"), Toast.LENGTH_SHORT).show()
                    disablePinInput = ""
                    return@Button
                }
                if (HardwareKeystore.verifyAppLockPin(context, disablePinInput)) {
                    HardwareKeystore.resetPinFailures(context)
                    HardwareKeystore.setAppLockPin(context, null)
                    onPinDisabled()
                    BleManager.setStatus(SadaStrings.tr("تم إيقاف قفل التطبيق", "App Lock disabled"))
                } else {
                    HardwareKeystore.recordPinFailure(context)
                    disablePinErr = true
                    disablePinInput = ""
                }
            }) { Text(SadaStrings.tr("تأكيد", "Confirm")) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(SadaStrings.current().cancel) } }
    )
}
