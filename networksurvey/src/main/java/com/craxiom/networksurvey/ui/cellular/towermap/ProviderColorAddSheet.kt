package com.craxiom.networksurvey.ui.cellular.towermap

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.craxiom.networksurvey.R
import com.craxiom.networksurvey.ui.common.NsFormBottomSheet
import com.craxiom.networksurvey.ui.common.NsSectionLabel
import com.craxiom.networksurvey.ui.common.PlmnFields
import com.craxiom.networksurvey.ui.common.rememberPlmnInput
import com.craxiom.networksurvey.util.PlmnColorMapper

/**
 * Bottom sheet for adding a provider color override: MCC and MNC fields plus a palette grid. The
 * confirm button stays disabled until both fields are filled and a color is chosen; range
 * validation happens on confirm and keeps the sheet open with field errors when out of range.
 */
@Composable
fun ProviderColorAddSheet(
    onAdd: (mcc: String, mnc: String, paletteIndex: Int) -> Unit,
    onDismiss: () -> Unit
) {
    val plmn = rememberPlmnInput()
    var selectedIndex by remember { mutableIntStateOf(-1) }

    NsFormBottomSheet(
        title = stringResource(R.string.provider_color_add_title),
        confirmText = stringResource(R.string.provider_color_add_confirm),
        confirmEnabled = plmn.isFilled && selectedIndex >= 0,
        onConfirm = {
            if (plmn.validate()) {
                onAdd(plmn.mcc, plmn.mnc, selectedIndex)
                onDismiss()
            }
        },
        onDismiss = onDismiss
    ) {
        PlmnFields(plmn)
        Spacer(Modifier.height(16.dp))

        NsSectionLabel(text = stringResource(R.string.provider_color_sheet_color_label))
        Spacer(Modifier.height(8.dp))
        for (row in 0 until 4) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceEvenly
            ) {
                for (col in 0 until 4) {
                    val index = row * 4 + col
                    ProviderColorGridCell(
                        index = index,
                        isSelected = index == selectedIndex,
                        onClick = { selectedIndex = index }
                    )
                }
            }
        }
    }
}

/**
 * A single selectable palette cell in the color grid: the color dot with its name below, with a
 * highlight ring and bold label when selected.
 */
@Composable
private fun RowScope.ProviderColorGridCell(
    index: Int,
    isSelected: Boolean,
    onClick: () -> Unit
) {
    val color = PlmnColorMapper.getColorByIndex(index)
    val name = stringResource(PlmnColorMapper.PALETTE_NAMES[index])

    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier
            .weight(1f)
            .clickable(onClick = onClick)
            .padding(4.dp)
    ) {
        Box(
            modifier = Modifier
                .size(32.dp)
                .then(
                    if (isSelected) {
                        Modifier.background(
                            MaterialTheme.colorScheme.onSurface.copy(alpha = 0.2f),
                            CircleShape
                        )
                    } else {
                        Modifier
                    }
                )
                .padding(4.dp)
                .background(color, CircleShape)
        )
        Text(
            text = name,
            style = MaterialTheme.typography.labelSmall,
            fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Normal,
            maxLines = 1
        )
    }
}
