package dev.rasne.intactfolio.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import dev.rasne.intactfolio.R

val DOCUMENT_COLOR_SWATCHES = listOf(
    0x000000, // Siyah
    0x1565C0, // Lacivert / Mavi
    0xC62828, // Kırmızı
    0x2E7D32, // Yeşil
    0x546E7A  // Gri
)

fun colorRgbToHex(rgb: Int): String = "%06X".format(rgb and 0xFFFFFF)

fun parseHexColorRgb(hex: String?): Int {
    if (hex.isNullOrBlank()) return 0x000000
    return hex.trim().removePrefix("#").toIntOrNull(16)?.and(0xFFFFFF) ?: 0x000000
}

@Composable
fun CompactTextFormatRow(
    isBold: Boolean,
    onBoldChange: (Boolean) -> Unit,
    isItalic: Boolean,
    onItalicChange: (Boolean) -> Unit,
    selectedColorRgb: Int,
    onColorChange: (Int) -> Unit,
    modifier: Modifier = Modifier,
    isUnderline: Boolean? = null,
    onUnderlineChange: ((Boolean) -> Unit)? = null
) {
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            FilterChip(
                selected = isBold,
                onClick = { onBoldChange(!isBold) },
                label = {
                    Text(
                        text = stringResource(R.string.style_bold),
                        fontWeight = FontWeight.Bold,
                        style = MaterialTheme.typography.labelMedium
                    )
                }
            )
            FilterChip(
                selected = isItalic,
                onClick = { onItalicChange(!isItalic) },
                label = {
                    Text(
                        text = stringResource(R.string.style_italic),
                        fontStyle = FontStyle.Italic,
                        style = MaterialTheme.typography.labelMedium
                    )
                }
            )
            if (isUnderline != null && onUnderlineChange != null) {
                FilterChip(
                    selected = isUnderline,
                    onClick = { onUnderlineChange(!isUnderline) },
                    label = {
                        Text(
                            text = stringResource(R.string.style_underline),
                            textDecoration = TextDecoration.Underline,
                            style = MaterialTheme.typography.labelMedium
                        )
                    }
                )
            }
        }

        val swatchDescriptions = listOf(
            0x000000 to stringResource(R.string.color_black),
            0x1565C0 to stringResource(R.string.color_blue),
            0xC62828 to stringResource(R.string.color_red),
            0x2E7D32 to stringResource(R.string.color_green),
            0x546E7A to stringResource(R.string.color_gray)
        )
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = stringResource(R.string.label_text_color),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1
            )
            swatchDescriptions.forEach { (rgb, colorLabel) ->
                val isSelected = (selectedColorRgb and 0xFFFFFF) == (rgb and 0xFFFFFF)
                Box(
                    modifier = Modifier
                        .size(30.dp)
                        .clip(CircleShape)
                        .background(Color(0xFF000000L or (rgb.toLong() and 0xFFFFFFL)))
                        .border(
                            width = if (isSelected) 2.dp else 1.dp,
                            color = if (isSelected) {
                                MaterialTheme.colorScheme.primary
                            } else {
                                MaterialTheme.colorScheme.outlineVariant
                            },
                            shape = CircleShape
                        )
                        .semantics {
                            contentDescription = colorLabel
                            selected = isSelected
                        }
                        .clickable(role = Role.RadioButton) { onColorChange(rgb) },
                    contentAlignment = Alignment.Center
                ) {
                    if (isSelected) {
                        Icon(
                            imageVector = Icons.Default.Check,
                            contentDescription = null,
                            tint = Color.White,
                            modifier = Modifier.size(16.dp)
                        )
                    }
                }
            }
        }
    }
}

@Composable
fun CompactHorizontalAlignRow(
    selectedAlign: String?,
    onAlignSelected: (String?) -> Unit,
    allowDeselect: Boolean,
    modifier: Modifier = Modifier
) {
    val options = listOf(
        "left" to stringResource(R.string.cd_align_left),
        "center" to stringResource(R.string.cd_align_center),
        "right" to stringResource(R.string.cd_align_right)
    )
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Text(
            text = stringResource(R.string.label_alignment),
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            options.forEach { (key, label) ->
                val isSelected = selectedAlign == key
                FilterChip(
                    selected = isSelected,
                    onClick = {
                        onAlignSelected(if (isSelected && allowDeselect) null else key)
                    },
                    label = { Text(label, style = MaterialTheme.typography.labelMedium, maxLines = 1) }
                )
            }
        }
    }
}
