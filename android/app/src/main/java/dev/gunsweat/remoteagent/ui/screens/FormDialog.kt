package dev.gunsweat.remoteagent.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import dev.gunsweat.remoteagent.data.FormField
import dev.gunsweat.remoteagent.data.FormInfo
import dev.gunsweat.remoteagent.ui.theme.AppIcons
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull

/**
 * Renders an OpenCode `question` form (string, number, integer, boolean and multiselect fields)
 * as a native form. Returns a typed answer object through [onSubmit].
 */
@Composable
fun FormDialog(
    form: FormInfo,
    submitting: Boolean,
    onDismiss: () -> Unit,
    onSubmit: (JsonObject) -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    val visibleFields = remember(form.id, form.fields) { form.fields.filter { !it.hidden } }
    val values = remember(form.id) {
        mutableStateMapOf<String, JsonElement>().apply {
            visibleFields.forEach { field ->
                val initial: JsonElement = when (field.type) {
                    "boolean" -> field.defaultValue ?: JsonPrimitive(false)
                    "multiselect" -> field.defaultValue ?: JsonArray(emptyList())
                    else -> field.defaultValue ?: JsonPrimitive("")
                }
                put(field.key, initial)
            }
        }
    }
    var error by remember(form.id) { mutableStateOf<String?>(null) }

    fun submit() {
        val answer = LinkedHashMap<String, JsonElement>()
        for (field in visibleFields) {
            val raw = values[field.key] ?: JsonPrimitive("")
            val name = field.title ?: field.key
            when (field.type) {
                "boolean" -> answer[field.key] = JsonPrimitive((raw as? JsonPrimitive)?.booleanOrNull ?: false)
                "multiselect" -> {
                    val selected = (raw as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull } ?: emptyList()
                    if (field.required && selected.isEmpty()) {
                        error = "\"$name\" needs at least one selection."
                        return
                    }
                    answer[field.key] = JsonArray(selected.map { JsonPrimitive(it) })
                }
                "number", "integer" -> {
                    val text = (raw as? JsonPrimitive)?.contentOrNull.orEmpty().trim()
                    if (text.isEmpty()) {
                        if (field.required) {
                            error = "\"$name\" is required."
                            return
                        }
                        continue
                    }
                    val number = text.toDoubleOrNull()
                    if (number == null || !number.isFinite() || (field.type == "integer" && number % 1.0 != 0.0)) {
                        error = "\"$name\" must be a valid ${if (field.type == "integer") "whole number" else "number"}."
                        return
                    }
                    answer[field.key] = JsonPrimitive(if (field.type == "integer") number.toLong() else number)
                }
                else -> {
                    val text = (raw as? JsonPrimitive)?.contentOrNull.orEmpty().trim()
                    if (field.required && text.isEmpty()) {
                        error = "\"$name\" is required."
                        return
                    }
                    if (text.isNotEmpty()) answer[field.key] = JsonPrimitive(text)
                }
            }
        }
        error = null
        onSubmit(JsonObject(answer))
    }

    Dialog(
        onDismissRequest = { if (!submitting) onDismiss() },
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 24.dp)
                .widthIn(max = 560.dp)
                .heightIn(max = 760.dp)
                .imePadding(),
            shape = RoundedCornerShape(24.dp),
            color = scheme.surface,
            border = BorderStroke(1.dp, scheme.outlineVariant),
            tonalElevation = 2.dp,
        ) {
            Column(modifier = Modifier.padding(top = 18.dp)) {
                Row(modifier = Modifier.padding(horizontal = 18.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        modifier = Modifier.size(38.dp).clip(RoundedCornerShape(12.dp)).background(scheme.secondaryContainer),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(AppIcons.Lightbulb, contentDescription = null, tint = scheme.secondary, modifier = Modifier.size(19.dp))
                    }
                    Spacer(Modifier.width(10.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text("The agent has a question", style = MaterialTheme.typography.labelMedium, color = scheme.onSurfaceVariant)
                        Text(
                            text = form.title.ifBlank { "A few details needed" },
                            style = MaterialTheme.typography.titleLarge,
                            color = scheme.onSurface,
                        )
                    }
                    IconButton(onClick = { if (!submitting) onDismiss() }, enabled = !submitting) {
                        Icon(Icons.Default.Close, contentDescription = "Dismiss", tint = scheme.onSurfaceVariant)
                    }
                }
                Spacer(Modifier.height(12.dp))
                Column(
                    modifier = Modifier
                        .weight(1f, fill = false)
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = 18.dp),
                    verticalArrangement = Arrangement.spacedBy(18.dp),
                ) {
                    visibleFields.forEach { field ->
                        FormFieldView(
                            field = field,
                            value = values[field.key] ?: JsonPrimitive(""),
                            onChange = { values[field.key] = it },
                        )
                    }
                }
                if (error != null) {
                    Text(
                        text = error.orEmpty(),
                        modifier = Modifier.padding(horizontal = 18.dp, vertical = 8.dp),
                        style = MaterialTheme.typography.bodySmall,
                        color = scheme.error,
                    )
                }
                Spacer(Modifier.height(10.dp))
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 12.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    OutlinedButton(
                        onClick = onDismiss,
                        enabled = !submitting,
                        modifier = Modifier.weight(1f).height(48.dp),
                        shape = RoundedCornerShape(13.dp),
                    ) { Text("Cancel") }
                    Button(
                        onClick = { submit() },
                        enabled = !submitting,
                        modifier = Modifier.weight(1.3f).height(48.dp),
                        shape = RoundedCornerShape(13.dp),
                    ) {
                        if (submitting) {
                            androidx.compose.material3.CircularProgressIndicator(
                                modifier = Modifier.size(16.dp),
                                strokeWidth = 2.dp,
                                color = scheme.onPrimary,
                            )
                            Spacer(Modifier.width(8.dp))
                        }
                        Text(if (submitting) "Sending…" else "Send answer")
                    }
                }
            }
        }
    }
}

@Composable
private fun FormFieldView(field: FormField, value: JsonElement, onChange: (JsonElement) -> Unit) {
    val scheme = MaterialTheme.colorScheme
    val label = field.title?.takeIf { it.isNotBlank() } ?: field.key.replace('_', ' ').replaceFirstChar { it.uppercase() }
    Column(verticalArrangement = Arrangement.spacedBy(7.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(label, style = MaterialTheme.typography.titleMedium, color = scheme.onSurface)
            if (field.required) {
                Text(" *", style = MaterialTheme.typography.titleMedium, color = scheme.error)
            }
        }
        field.description?.takeIf { it.isNotBlank() }?.let {
            Text(it, style = MaterialTheme.typography.bodySmall, color = scheme.onSurfaceVariant)
        }
        when (field.type) {
            "boolean" -> {
                val checked = (value as? JsonPrimitive)?.booleanOrNull ?: false
                Surface(
                    modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickable { onChange(JsonPrimitive(!checked)) },
                    shape = RoundedCornerShape(12.dp),
                    color = scheme.surfaceContainerLow,
                    border = BorderStroke(1.dp, scheme.outlineVariant),
                ) {
                    Row(modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(if (checked) "Yes" else "No", style = MaterialTheme.typography.bodyMedium, color = scheme.onSurface, modifier = Modifier.weight(1f))
                        Switch(checked = checked, onCheckedChange = { onChange(JsonPrimitive(it)) })
                    }
                }
            }
            "multiselect" -> {
                val selected = (value as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }?.toSet() ?: emptySet()
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    field.options.forEach { option ->
                        val isOn = option.value in selected
                        Surface(
                            modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickable {
                                val next = if (isOn) selected - option.value else selected + option.value
                                onChange(buildJsonArray { next.forEach { add(JsonPrimitive(it)) } })
                            },
                            shape = RoundedCornerShape(12.dp),
                            color = if (isOn) scheme.primary.copy(alpha = 0.09f) else scheme.surfaceContainerLow,
                            border = BorderStroke(1.dp, if (isOn) scheme.primary.copy(alpha = 0.5f) else scheme.outlineVariant),
                        ) {
                            Row(modifier = Modifier.padding(horizontal = 11.dp, vertical = 9.dp), verticalAlignment = Alignment.CenterVertically) {
                                Box(
                                    modifier = Modifier
                                        .size(19.dp)
                                        .clip(RoundedCornerShape(5.dp))
                                        .background(if (isOn) scheme.primary else Color.Transparent)
                                        .border(1.dp, if (isOn) scheme.primary else scheme.outline, RoundedCornerShape(5.dp)),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    if (isOn) Icon(Icons.Default.Check, contentDescription = null, tint = scheme.onPrimary, modifier = Modifier.size(14.dp))
                                }
                                Spacer(Modifier.width(10.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(option.label, style = MaterialTheme.typography.bodyMedium, color = scheme.onSurface)
                                    option.description?.takeIf { it.isNotBlank() }?.let {
                                        Text(it, style = MaterialTheme.typography.labelSmall, color = scheme.onSurfaceVariant)
                                    }
                                }
                            }
                        }
                    }
                }
            }
            else -> {
                val options = field.options
                if (options.isNotEmpty()) {
                    val current = (value as? JsonPrimitive)?.contentOrNull.orEmpty()
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        options.forEach { option ->
                            val selected = current == option.value
                            Surface(
                                modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickable { onChange(JsonPrimitive(option.value)) },
                                shape = RoundedCornerShape(12.dp),
                                color = if (selected) scheme.primary.copy(alpha = 0.09f) else scheme.surfaceContainerLow,
                                border = BorderStroke(1.dp, if (selected) scheme.primary.copy(alpha = 0.5f) else scheme.outlineVariant),
                            ) {
                                Row(modifier = Modifier.padding(horizontal = 11.dp, vertical = 9.dp), verticalAlignment = Alignment.CenterVertically) {
                                    Box(
                                        modifier = Modifier
                                            .size(19.dp)
                                            .clip(CircleShape)
                                            .border(1.5.dp, if (selected) scheme.primary else scheme.outline, CircleShape),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        if (selected) Box(modifier = Modifier.size(9.dp).clip(CircleShape).background(scheme.primary))
                                    }
                                    Spacer(Modifier.width(10.dp))
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(option.label, style = MaterialTheme.typography.bodyMedium, color = scheme.onSurface)
                                        option.description?.takeIf { it.isNotBlank() }?.let {
                                            Text(it, style = MaterialTheme.typography.labelSmall, color = scheme.onSurfaceVariant)
                                        }
                                    }
                                }
                            }
                        }
                        if (field.custom) {
                            val isCustom = current.isNotEmpty() && options.none { it.value == current }
                            OutlinedTextField(
                                value = if (isCustom) current else "",
                                onValueChange = { onChange(JsonPrimitive(it)) },
                                modifier = Modifier.fillMaxWidth(),
                                placeholder = { Text("Something else…") },
                                singleLine = true,
                                shape = RoundedCornerShape(12.dp),
                                textStyle = MaterialTheme.typography.bodyMedium,
                            )
                        }
                    }
                } else {
                    val text = (value as? JsonPrimitive)?.contentOrNull.orEmpty()
                    val numeric = field.type == "number" || field.type == "integer"
                    OutlinedTextField(
                        value = text,
                        onValueChange = { onChange(JsonPrimitive(it)) },
                        modifier = Modifier.fillMaxWidth(),
                        placeholder = { Text(field.placeholder ?: if (numeric) "Enter a number" else "Type your answer") },
                        singleLine = true,
                        shape = RoundedCornerShape(12.dp),
                        textStyle = MaterialTheme.typography.bodyMedium,
                        keyboardOptions = KeyboardOptions(
                            keyboardType = when (field.type) {
                                "number" -> KeyboardType.Decimal
                                "integer" -> KeyboardType.Number
                                else -> KeyboardType.Text
                            },
                        ),
                    )
                }
            }
        }
    }
}
