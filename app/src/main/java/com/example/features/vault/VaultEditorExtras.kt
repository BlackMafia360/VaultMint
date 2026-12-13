package com.example.features.vault

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.example.data.models.CustomFieldEntry

@Composable
internal fun CustomFieldsEditorSection(
    fields: List<CustomFieldEntry>,
    onFieldsChange: (List<CustomFieldEntry>) -> Unit,
    onUserActivity: () -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        HorizontalDivider(Modifier.padding(vertical = 4.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text("Custom Fields", style = MaterialTheme.typography.titleSmall)
                Text(
                    "Store extra PINs, security answers, or custom metadata",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            OutlinedButton(
                onClick = {
                    onUserActivity()
                    onFieldsChange(fields + CustomFieldEntry(label = "", value = "", isHidden = false))
                },
                modifier = Modifier.testTag("editor_add_custom_field_button")
            ) {
                Icon(Icons.Outlined.Add, contentDescription = null)
                Spacer(Modifier.width(4.dp))
                Text("Add Field")
            }
        }

        fields.forEachIndexed { idx, entry ->
            Surface(
                shape = MaterialTheme.shapes.small,
                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(10.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedTextField(
                            value = entry.label,
                            onValueChange = { nextLabel ->
                                onUserActivity()
                                onFieldsChange(fields.mapIndexed { i, f -> if (i == idx) f.copy(label = nextLabel) else f })
                            },
                            label = { Text("Field Name") },
                            singleLine = true,
                            modifier = Modifier.weight(1f)
                        )
                        IconButton(
                            onClick = {
                                onUserActivity()
                                onFieldsChange(fields.filterIndexed { i, _ -> i != idx })
                            }
                        ) {
                            Icon(Icons.Outlined.DeleteOutline, contentDescription = "Remove custom field")
                        }
                    }
                    OutlinedTextField(
                        value = entry.value,
                        onValueChange = { nextVal ->
                            onUserActivity()
                            onFieldsChange(fields.mapIndexed { i, f -> if (i == idx) f.copy(value = nextVal) else f })
                        },
                        label = { Text("Value") },
                        modifier = Modifier.fillMaxWidth()
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            "Mask value (require reveal)",
                            style = MaterialTheme.typography.bodySmall
                        )
                        Switch(
                            checked = entry.isHidden,
                            onCheckedChange = { hidden ->
                                onUserActivity()
                                onFieldsChange(fields.mapIndexed { i, f -> if (i == idx) f.copy(isHidden = hidden) else f })
                            }
                        )
                    }
                }
            }
        }
    }
}
