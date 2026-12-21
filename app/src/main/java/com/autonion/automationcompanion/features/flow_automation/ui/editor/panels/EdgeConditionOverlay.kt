package com.autonion.automationcompanion.features.flow_automation.ui.editor.panels

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import com.autonion.automationcompanion.ui.components.*
import androidx.compose.ui.res.stringResource
import androidx.annotation.StringRes
import com.autonion.automationcompanion.R
import androidx.compose.foundation.selection.selectable
import androidx.compose.ui.Alignment
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.autonion.automationcompanion.features.flow_automation.model.*
import com.autonion.automationcompanion.features.flow_automation.ui.editor.canvas.FlowEditorColors
import com.autonion.automationcompanion.features.flow_automation.ui.editor.canvas.flowEditorColors

private enum class ConditionType(@StringRes val label: Int) {
    NONE(R.string.flow_edge_success),
    IF_IMAGE(R.string.flow_edge_found),
    IF_NOT_IMAGE(R.string.flow_edge_missing),
    WAIT(R.string.flow_edge_wait),
    IF_TEXT(R.string.flow_edge_contains),
    IF_NOT_TEXT(R.string.flow_edge_not_contains),
    IF_EQUALS(R.string.flow_edge_equal),
    IF_NOT_EQUALS(R.string.flow_edge_not_equal),
    RETRY(R.string.flow_edge_retry),
    ELSE(R.string.flow_edge_else),
    STOP(R.string.flow_edge_stop),
    FAILURE(R.string.flow_edge_failure)
}

private fun FlowEdge.typeFor(source: FlowNode): ConditionType {
    // Original recordings stored a miss as an unqualified failure connection.
    if (isFailurePath && condition !is EdgeCondition.IfNotImageFound) {
        return if (source.isRecordedInteraction() && source.conditionTarget != null) ConditionType.IF_NOT_IMAGE
            else ConditionType.FAILURE
    }
    return when (condition) {
        null, EdgeCondition.Always -> ConditionType.NONE
        is EdgeCondition.WaitSeconds -> ConditionType.WAIT
        is EdgeCondition.IfTextContains -> ConditionType.IF_TEXT
        is EdgeCondition.IfNotTextContains -> ConditionType.IF_NOT_TEXT
        is EdgeCondition.IfContextEquals -> ConditionType.IF_EQUALS
        is EdgeCondition.IfNotContextEquals -> ConditionType.IF_NOT_EQUALS
        is EdgeCondition.IfImageFound -> ConditionType.IF_IMAGE
        is EdgeCondition.IfNotImageFound -> ConditionType.IF_NOT_IMAGE
        is EdgeCondition.Retry -> ConditionType.RETRY
        EdgeCondition.Else -> ConditionType.ELSE
        EdgeCondition.StopExecution -> ConditionType.STOP
    }
}

/** Commit both the condition and the port in one undoable edit. */
@Composable
fun EdgeConditionOverlay(
    graph: FlowGraph,
    edge: FlowEdge,
    onUpdateEdge: (FlowEdge) -> Unit,
    onDeleteEdge: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier
) {
    val source = graph.nodeById(edge.fromNodeId) ?: return
    val destination = graph.nodeById(edge.toNodeId) ?: return
    val colors = flowEditorColors()
    val original = edge.typeFor(source)
    val condition = edge.condition
    val resultKey = graph.resultKey(source)
    val localOutcome = source.conditionTarget != null || source is VisualTriggerNode || source is ScreenMLNode
    val recovery = edge.isFailurePath && graph.recoveryReturn(destination, source.id) != null
    var type by rememberSaveable(edge.id) { mutableStateOf(original) }
    var key by rememberSaveable(edge.id) {
        mutableStateOf(when (condition) {
            is EdgeCondition.IfTextContains -> condition.contextKey
            is EdgeCondition.IfNotTextContains -> condition.contextKey
            is EdgeCondition.IfContextEquals -> condition.key
            is EdgeCondition.IfNotContextEquals -> condition.key
            is EdgeCondition.IfImageFound -> condition.contextKey
            is EdgeCondition.IfNotImageFound -> condition.contextKey
            else -> if (localOutcome) resultKey else "ml_result"
        })
    }
    var value by rememberSaveable(edge.id) {
        mutableStateOf(when (condition) {
            is EdgeCondition.IfTextContains -> condition.substring
            is EdgeCondition.IfNotTextContains -> condition.substring
            is EdgeCondition.IfContextEquals -> condition.value
            is EdgeCondition.IfNotContextEquals -> condition.value
            else -> ""
        })
    }
    var seconds by rememberSaveable(edge.id) { mutableStateOf((condition as? EdgeCondition.WaitSeconds)?.seconds?.toString() ?: "2") }
    var retries by rememberSaveable(edge.id) { mutableStateOf((condition as? EdgeCondition.Retry)?.maxAttempts?.toString() ?: "3") }
    var delay by rememberSaveable(edge.id) { mutableStateOf((condition as? EdgeCondition.Retry)?.delayMs?.toString() ?: "2000") }
    val compareText = type in setOf(ConditionType.IF_TEXT, ConditionType.IF_NOT_TEXT, ConditionType.IF_EQUALS, ConditionType.IF_NOT_EQUALS)
    val checkResult = type == ConditionType.IF_IMAGE || type == ConditionType.IF_NOT_IMAGE
    val bound = checkResult && localOutcome && (source.isRecordedInteraction() || original != type || key == resultKey || edge.isFailurePath)
    val output = if (bound) resultKey else key
    val selected = when (type) {
        ConditionType.NONE -> null
        ConditionType.WAIT -> EdgeCondition.WaitSeconds(seconds.toFloatOrNull() ?: 0f)
        ConditionType.IF_TEXT -> EdgeCondition.IfTextContains(key, value)
        ConditionType.IF_NOT_TEXT -> EdgeCondition.IfNotTextContains(key, value)
        ConditionType.IF_EQUALS -> EdgeCondition.IfContextEquals(key, value)
        ConditionType.IF_NOT_EQUALS -> EdgeCondition.IfNotContextEquals(key, value)
        ConditionType.IF_IMAGE -> EdgeCondition.IfImageFound(output)
        ConditionType.IF_NOT_IMAGE -> EdgeCondition.IfNotImageFound(output)
        ConditionType.RETRY -> EdgeCondition.Retry(retries.toIntOrNull() ?: 0, delay.toLongOrNull() ?: -1)
        ConditionType.ELSE -> EdgeCondition.Else
        ConditionType.STOP -> EdgeCondition.StopExecution
        ConditionType.FAILURE -> condition
    }
    val draft = edge.copy(condition = selected, isFailurePath = type == ConditionType.FAILURE ||
        type == ConditionType.IF_NOT_IMAGE && bound)
    val warning = when {
        type == ConditionType.RETRY && source.isRecordedInteraction() -> stringResource(R.string.flow_edge_use_missing)
        selected is EdgeCondition.WaitSeconds && (!selected.seconds.isFinite() || selected.seconds <= 0) -> stringResource(R.string.flow_edge_positive_wait)
        selected is EdgeCondition.Retry && (selected.maxAttempts <= 0 || selected.delayMs < 0) -> stringResource(R.string.flow_edge_positive_count)
        (compareText || checkResult) && output.isBlank() -> stringResource(R.string.flow_edge_enter_key)
        compareText && value.isEmpty() -> stringResource(R.string.flow_edge_enter_text)
        else -> graph.withEdge(draft).branchWarning(source)
    }
    Card(
        modifier = modifier.fillMaxWidth().heightIn(max = LocalConfiguration.current.screenHeightDp.dp * 0.65f),
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(containerColor = panels.sheet),
        border = BorderStroke(1.dp, colors.panelText.copy(alpha = 0.08f))
    ) {
        Column(Modifier.padding(20.dp).verticalScroll(rememberScrollState())) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.flow_edge_title), Modifier.weight(1f), color = colors.panelText, fontWeight = FontWeight.Bold, fontSize = 18.sp)
                TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel), color = colors.panelDimText) }
                TextButton(enabled = warning == null, onClick = {
                    if (draft != edge) onUpdateEdge(draft)
                    onDismiss()
                }) { Text(stringResource(R.string.flow_edge_done)) }
            }
            Text("${source.label} → ${destination.label}", color = colors.panelText)
            warning?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            if (recovery) {
                Text(stringResource(R.string.flow_edge_recovery), color = colors.panelDimText)
            }
            if (type == ConditionType.IF_NOT_IMAGE && bound) {
                Text(stringResource(R.string.flow_edge_missing_explainer), color = colors.panelDimText)
            }
            if (compareText || checkResult && !bound) {
                ConditionField(key, stringResource(R.string.flow_edge_key), { key = it })
            }
            if (compareText) ConditionField(value, stringResource(R.string.flow_edge_text), { value = it })
            if (type == ConditionType.WAIT) ConditionField(seconds, stringResource(R.string.flow_edge_seconds), { seconds = it }, KeyboardType.Decimal)
            if (type == ConditionType.RETRY) {
                ConditionField(retries, stringResource(R.string.flow_edge_retries), { retries = it }, KeyboardType.Number)
                ConditionField(delay, stringResource(R.string.flow_edge_retry_delay), { delay = it }, KeyboardType.Number)
            }
            ConditionType.entries.forEach { candidate ->
                if (recovery && candidate != original) return@forEach
                if (candidate == ConditionType.FAILURE && original != candidate) return@forEach
                if (candidate == ConditionType.RETRY && source.isRecordedInteraction() && candidate != original) return@forEach
                Row(
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
                        .selectable(type == candidate, role = Role.RadioButton) { type = candidate },
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    RadioButton(selected = type == candidate, onClick = null,
                        colors = RadioButtonDefaults.colors(selectedColor = colors.accentTeal, unselectedColor = colors.panelDimText))
                    Text(stringResource(candidate.label), Modifier.padding(start = 12.dp), color = colors.panelText)
                }
            }
            Button(
                onClick = onDeleteEdge, modifier = Modifier.fillMaxWidth(),
                colors = ButtonDefaults.buttonColors(containerColor = if (isSystemInDarkTheme()) Color(0xFF5A1A1A) else Color(0xFFFFEBEE)),
                shape = RoundedCornerShape(12.dp)
            ) {
                Text(stringResource(R.string.flow_edge_delete), color = Color(0xFFEF5350), fontWeight = FontWeight.SemiBold)
            }
        }
    }
}

@Composable
private fun ConditionField(value: String, label: String, change: (String) -> Unit, keyboard: KeyboardType = KeyboardType.Text) {
    OutlinedTextField(
        value = value,
        onValueChange = change,
        label = { Text(label) },
        modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = keyboard, imeAction = ImeAction.Done),
        colors = flowTextFieldColors()
    )
}

@Composable
private fun flowTextFieldColors(editorColors: FlowEditorColors = flowEditorColors()) = OutlinedTextFieldDefaults.colors(
    focusedTextColor = editorColors.panelText,
    unfocusedTextColor = editorColors.panelText.copy(alpha = 0.85f),
    focusedBorderColor = editorColors.accentTeal,
    unfocusedBorderColor = editorColors.panelText.copy(alpha = 0.25f),
    focusedLabelColor = editorColors.accentTealText,
    unfocusedLabelColor = editorColors.panelDimText,
    cursorColor = editorColors.accentTeal
)
