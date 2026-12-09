package com.craxiom.networksurvey.ui.common

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.craxiom.networksurvey.R

/** The most digits an MCC or MNC has. */
private const val PLMN_PART_DIGITS = 3
private val MCC_RANGE = 100..999
private val MNC_RANGE = 0..999

/**
 * What the user typed in a pair of [PlmnFields], and whether each part failed the range check.
 * Range checks run on [validate] (on confirm), so a field is not marked wrong while it is typed.
 */
@Stable
class PlmnInput(initialMcc: String, initialMnc: String) {
    var mcc by mutableStateOf(initialMcc)
        private set
    var mnc by mutableStateOf(initialMnc)
        private set
    var mccError by mutableStateOf(false)
        private set
    var mncError by mutableStateOf(false)
        private set

    /** True when both parts have something in them. */
    val isFilled: Boolean get() = mcc.isNotBlank() && mnc.isNotBlank()

    fun onMccChange(text: String) {
        mcc = text.filter { it.isDigit() }.take(PLMN_PART_DIGITS)
        mccError = false
    }

    fun onMncChange(text: String) {
        mnc = text.filter { it.isDigit() }.take(PLMN_PART_DIGITS)
        mncError = false
    }

    /** @return True when the MCC is 100 to 999 and the MNC 0 to 999; otherwise marks the wrong parts. */
    fun validate(): Boolean {
        mccError = mcc.toIntOrNull()?.let { it in MCC_RANGE } != true
        mncError = mnc.toIntOrNull()?.let { it in MNC_RANGE } != true
        return !mccError && !mncError
    }
}

/** @return A [PlmnInput] that starts with [mcc] and [mnc] and lives as long as the caller. */
@Composable
fun rememberPlmnInput(mcc: String = "", mnc: String = ""): PlmnInput = remember { PlmnInput(mcc, mnc) }

/**
 * The MCC and MNC side by side, digits only, with the allowed range under a part that failed
 * [PlmnInput.validate].
 *
 * @param enabled False to show a network that cannot be changed here (when editing its entry).
 */
@Composable
fun PlmnFields(input: PlmnInput, enabled: Boolean = true) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        PlmnPartField(
            value = input.mcc,
            onValueChange = input::onMccChange,
            label = stringResource(R.string.provider_color_mcc_hint),
            error = if (input.mccError) stringResource(R.string.provider_color_mcc_range) else null,
            enabled = enabled,
            modifier = Modifier.weight(1f),
        )
        PlmnPartField(
            value = input.mnc,
            onValueChange = input::onMncChange,
            label = stringResource(R.string.provider_color_mnc_hint),
            error = if (input.mncError) stringResource(R.string.provider_color_mnc_range) else null,
            enabled = enabled,
            modifier = Modifier.weight(1f),
        )
    }
}

@Composable
private fun PlmnPartField(
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
    error: String?,
    enabled: Boolean,
    modifier: Modifier,
) {
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        label = { Text(label) },
        singleLine = true,
        enabled = enabled,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
        isError = error != null,
        supportingText = error?.let { { Text(it) } },
        textStyle = LocalTextStyle.current.copy(fontFamily = FontFamily.Monospace),
        modifier = modifier,
    )
}
