package mihon.feature.profile

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import mihon.i18n.fork.R as ForkR

@Composable
fun ProfilePinDialog(
    onDismiss: () -> Unit,
    onVerifyPin: (String) -> ProfileConfig?,
    onUnlocked: (ProfileConfig) -> Unit,
) {
    val scope = rememberCoroutineScope()
    var pin by remember { mutableStateOf("") }
    var errorMessage by remember { mutableStateOf<String?>(null) }
    var isVerifying by remember { mutableStateOf(false) }
    val invalidPinText = stringResource(ForkR.string.profile_pin_invalid)

    fun submitPin() {
        if (isVerifying || pin.length < MIN_PROFILE_PIN_LENGTH) {
            if (!isVerifying) errorMessage = invalidPinText
            return
        }
        isVerifying = true
        errorMessage = null
        val candidate = pin
        scope.launch {
            val matched = withContext(Dispatchers.Default) {
                onVerifyPin(candidate)
            }
            isVerifying = false
            if (matched != null) {
                onUnlocked(matched)
            } else {
                pin = ""
                errorMessage = invalidPinText
            }
        }
    }

    AlertDialog(
        onDismissRequest = { if (!isVerifying) onDismiss() },
        title = { Text(stringResource(ForkR.string.profile_pin_dialog_title)) },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth(),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(
                    text = stringResource(ForkR.string.profile_pin_dialog_subtitle),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )

                val dotCount = maxOf(MIN_PROFILE_PIN_LENGTH, pin.length)
                Row(
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    repeat(dotCount) { index ->
                        val filled = index < pin.length
                        Box(
                            modifier = Modifier
                                .size(12.dp)
                                .clip(CircleShape)
                                .background(
                                    if (filled) {
                                        MaterialTheme.colorScheme.primary
                                    } else {
                                        MaterialTheme.colorScheme.surface
                                    },
                                )
                                .border(
                                    width = 1.5.dp,
                                    color = if (filled) {
                                        MaterialTheme.colorScheme.primary
                                    } else {
                                        MaterialTheme.colorScheme.outline
                                    },
                                    shape = CircleShape,
                                ),
                        )
                    }
                }

                if (isVerifying) {
                    CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
                } else if (errorMessage != null) {
                    Text(
                        text = errorMessage.orEmpty(),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                } else {
                    Spacer(modifier = Modifier.height(18.dp))
                }

                val rows = listOf(
                    listOf("1", "2", "3"),
                    listOf("4", "5", "6"),
                    listOf("7", "8", "9"),
                )
                rows.forEach { rowDigits ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        rowDigits.forEach { digit ->
                            FilledTonalButton(
                                onClick = {
                                    if (!isVerifying && pin.length < MAX_PROFILE_PIN_LENGTH) {
                                        pin += digit
                                        errorMessage = null
                                    }
                                },
                                modifier = Modifier.weight(1f),
                                enabled = !isVerifying,
                            ) {
                                Text(digit, style = MaterialTheme.typography.titleMedium)
                            }
                        }
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    TextButton(
                        onClick = {
                            pin = ""
                            errorMessage = null
                        },
                        modifier = Modifier.weight(1f),
                        enabled = !isVerifying,
                    ) {
                        Text(stringResource(ForkR.string.profile_pin_clear))
                    }
                    FilledTonalButton(
                        onClick = {
                            if (!isVerifying && pin.length < MAX_PROFILE_PIN_LENGTH) {
                                pin += "0"
                                errorMessage = null
                            }
                        },
                        modifier = Modifier.weight(1f),
                        enabled = !isVerifying,
                    ) {
                        Text("0", style = MaterialTheme.typography.titleMedium)
                    }
                    Button(
                        onClick = ::submitPin,
                        modifier = Modifier.weight(1f),
                        enabled = !isVerifying && pin.length >= MIN_PROFILE_PIN_LENGTH,
                    ) {
                        Text(stringResource(ForkR.string.profile_pin_ok))
                    }
                }
            }
        },
        confirmButton = {},
        dismissButton = {
            TextButton(onClick = onDismiss, enabled = !isVerifying) {
                Text(stringResource(ForkR.string.sync_cancel))
            }
        },
    )
}
