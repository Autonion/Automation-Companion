package com.autonion.automationcompanion.features.flow_automation.recorder

import com.autonion.automationcompanion.R
import android.os.Build
import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.layout.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.res.painterResource
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.mapSaver
import com.autonion.automationcompanion.features.semantic_automation.ui.rememberModelSetupLauncher
import com.autonion.automationcompanion.features.flow_automation.model.InputNode
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.autonion.automationcompanion.features.flow_automation.model.ScreenMLNode
import com.autonion.automationcompanion.features.flow_automation.model.VisualTriggerNode
import com.autonion.automationcompanion.AccessibilityRouter
import com.autonion.automationcompanion.features.flow_automation.ui.editor.FlowEditorViewModel
import com.autonion.automationcompanion.features.flow_automation.ui.editor.FlowEditorScreen
import com.autonion.automationcompanion.features.flow_automation.ui.editor.panels.installedLaunchApps
import androidx.lifecycle.viewmodel.compose.viewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive

@Composable
internal fun GuidedFlowEditor(prompt: String, onBack: () -> Unit) {
    val editor: FlowEditorViewModel = viewModel()
    LaunchedEffect(editor) { editor.initialize("new") }
    FlowEditorScreen(viewModel = editor, initialRecorderPrompt = prompt, onBack = onBack)
}

@Composable
internal fun RecorderSetup(editor: FlowEditorViewModel, initialPrompt: String, replaceId: String?, dismiss: () -> Unit) {
    val activity = LocalActivity.current ?: return
    val state by editor.state.collectAsState()
    val graph = state.graph
    val start = graph.findStartNode() ?: return
    val apps = remember { installedLaunchApps(activity, assisted = true) }
    val labels = remember(apps) { apps.map { it.appName to it.packageName } }
    var prompt by rememberSaveable { mutableStateOf(initialPrompt) }
    val previous = replaceId?.let(graph::nodeById)
    val selector = (previous as? ScreenMLNode)?.recordedSelector ?: (previous as? InputNode)?.recordedField
    val visual = previous as? VisualTriggerNode
    var pkg by rememberSaveable { mutableStateOf(selector?.packageName ?: (previous as? ScreenMLNode)?.recordedTextSource?.packageName ?: visual?.assistedPackage ?: visual?.recordedImage?.packageName
        ?: RecorderHints.packageFor(prompt, labels) ?: start.appPackageName.orEmpty()) }
    var hint by rememberSaveable { mutableStateOf(selector?.title ?: RecorderHints.control(prompt)) }
    var picking by rememberSaveable { mutableStateOf(false) }
    var search by rememberSaveable { mutableStateOf("") }
    val ends = graph.reachableNodes().filter { graph.hasOpenSuccessPort(it.id) }
    var anchor by rememberSaveable { mutableStateOf(replaceId ?: ends.singleOrNull()?.id) }
    var error by rememberSaveable { mutableStateOf("") }
    var modelRevision by remember { mutableIntStateOf(0) }
    var chosenModel by remember(modelRevision) { mutableStateOf<RecorderModel?>(null) }
    val model = chosenModel ?: remember(activity, modelRevision) { RecorderModel.selected(activity) }
    var switchMenu by remember { mutableStateOf(false) }
    var question by remember(prompt) { mutableStateOf<OpeningQuestion?>(null) }
    var answer by rememberSaveable(prompt) { mutableStateOf("") }
    var reviewNote by rememberSaveable { mutableStateOf("") }
    var draftRecipient by rememberSaveable { mutableStateOf("") }
    var reading by remember { mutableStateOf<Job?>(null) }
    val scope = rememberCoroutineScope()
    var manual by rememberSaveable { mutableStateOf(replaceId != null) }
    // The reviewed provider is session-only. Require a fresh review after activity recreation.
    var reviewed by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var editProposal by rememberSaveable { mutableStateOf(false) }
    var targetLines by rememberSaveable { mutableStateOf("") }
    var messaging by rememberSaveable { mutableStateOf(false) }
    var chatOnly by rememberSaveable { mutableStateOf(false) }
    val messageOptions = remember(prompt, pkg) {
        messageInstructions(prompt, apps.firstOrNull { it.packageName == pkg }?.appName)
    }
    var searchIntent by rememberSaveable { mutableStateOf("") }
    var resultRule by rememberSaveable { mutableStateOf(ResultRule.ANY) }
    var query by rememberSaveable { mutableStateOf("") }
    var steps by rememberSaveable(stateSaver = Saver<List<GuideStep>, String>(
        save = { Json.encodeToString(it) }, restore = { Json.decodeFromString(it) }
    )) { mutableStateOf(emptyList()) }
    val destinations = rememberSaveable(saver = mapSaver(
        save = { map: androidx.compose.runtime.snapshots.SnapshotStateMap<String, String> -> map.toMap() },
        restore = { values -> mutableStateMapOf<String, String>().apply { values.forEach { (key, value) -> put(key, value as String) } } }
    )) { mutableStateMapOf<String, String>() }
    var pickDestination by rememberSaveable { mutableStateOf<String?>(null) }
    var messageText by rememberSaveable { mutableStateOf("") }
    var interval by rememberSaveable { mutableStateOf("") }
    var repeats by rememberSaveable { mutableStateOf("1") }
    val seconds = interval.toDoubleOrNull()
    val count = repeats.toIntOrNull()
    val validMessage = messageText.isNotBlank() && count != null && count >= 0 &&
        (count == 1 || (seconds != null && seconds.isFinite() && seconds >= 0.001 && seconds < Long.MAX_VALUE / 1000.0))
    val guided = model != null && !manual
    val targets = targetLines.lines().map(String::trim).filter(String::isNotEmpty)
    val choosing = !guided || reviewed
    val sensitive = if (guided && reviewed) RecorderScope.controls(targets, steps).filter(RecorderScope::sensitive) else emptyList()
    var confirmed by remember(prompt, pkg, targets, steps, reviewed, editProposal) { mutableStateOf(false) }
    val connected by AccessibilityRouter.isConnected.collectAsState()
    val name = apps.firstOrNull { it.packageName == pkg }?.appName ?: pkg
    val available = Build.VERSION.SDK_INT >= 34
    val openModelSetup = rememberModelSetupLauncher {
        modelRevision++
        reviewed = false
        manual = replaceId != null
        error = ""
    }
    if (!available) {
        AlertDialog(onDismissRequest = dismiss, title = { Text(activity.getString(R.string.flow_recorder_recording_unavailable)) },
            text = { Text(activity.getString(R.string.flow_recorder_recording_needs_android_14_or_later)) },
            confirmButton = { TextButton(onClick = dismiss) { Text(activity.getString(R.string.flow_recorder_return_to_flow_builder)) } })
        return
    }
    val noModelIntro = model == null && !manual && replaceId == null
    val consent = remember(model, manual) { RecorderConsent() }
    val showOption: @Composable () -> Unit = {
        ShowOnScreenOption(connected, !busy && anchor != null) {
            val assistant = model.takeUnless { manual }
            consent.request(true, assistant) {
                try {
                    check(assistant == null || RecorderModel.configured(activity, assistant.mode) == assistant) {
                        "Assistant settings changed. Choose the destination again."
                    }
                    val partial = listOf(prompt, answer).filter(String::isNotBlank).joinToString(" · ")
                    editor.beginRecording(activity, null, partial, requireNotNull(anchor), false, assistant)
                    dismiss()
                } catch (e: Exception) { error = e.message ?: "Could not start the orb." }
            }
        }
    }
    RecorderSheet(
        dismiss = dismiss,
        reviewing = reviewed,
        manual = manual,
        busy = busy,
        pickingModel = switchMenu,
        content = content@{
            if (switchMenu) {
                val options = remember(modelRevision) { RecorderModel.available(activity) }
                RecorderModels(model, options,
                    settings = { switchMenu = false; openModelSetup() },
                    select = { next ->
                        switchMenu = false
                        if (RecorderModel.configured(activity, next.mode) == next) {
                            chosenModel = next
                            error = ""
                        } else error = "Assistant settings changed. Choose the destination again."
                    },
                    cancel = { switchMenu = false })
                return@content
            }
            if (noModelIntro) {
                if (prompt.isNotBlank()) RecorderNote(prompt)
                RecorderAction("Connect assistant", true) { switchMenu = true }
                RecorderDivider()
                showOption()
                RecorderNote(activity.getString(R.string.flow_recorder_connect_an_assistant_for_suggestions_or))
            } else Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (guided && (!reviewed || editProposal)) RecorderPrompt(prompt, !busy, model,
                    if (!reviewed) ({ switchMenu = true }) else null) {
                    prompt = it
                    reviewed = false
                    error = ""
                }
                if (guided) {
                    if (!reviewed) {
                        RecorderPrivacy(if (model.endpoint.isEmpty()) "Your description stays on this device."
                            else "Ask may send your description and answers to ${model.destination} to suggest steps. Leave out private information.")
                        if (busy) {
                            LinearProgressIndicator(Modifier.fillMaxWidth())
                            Text(activity.getString(R.string.flow_recorder_im_reading_your_request))
                            TextButton(onClick = {
                                reading?.cancel()
                                reading = null
                                busy = false
                                error = "Cancelled. Your request is still here."
                            }) { Text("Cancel request") }
                        } else if (question != null) {
                            val current = requireNotNull(question)
                            Text(current.question, style = MaterialTheme.typography.titleMedium)
                            if (current.repeatCount) {
                                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                    val unlimited = answer.equals("Until stopped", true)
                                    OutlinedTextField(if (unlimited) "" else answer, { answer = it; error = "" },
                                        Modifier.weight(1f), singleLine = true, label = { Text("Count") })
                                    FilterChip(selected = unlimited, onClick = {
                                        answer = if (unlimited) "" else "Until stopped"
                                        error = ""
                                    }, label = { Text("Until stopped") })
                                }
                            } else OutlinedTextField(answer, { answer = it; error = "" }, singleLine = true,
                                label = { Text("Your answer") })
                            Text("This answer is handled on this device.")
                        } else if (error.isNotEmpty()) {
                            TextButton(onClick = { switchMenu = true }) { Text("Switch assistant") }
                        }
                    } else Text(if (pkg.isEmpty()) "Which installed app did you mean?" else if (graph.nodes.size > 1) "Open $name and continue from the selected step?" else "Open $name and set it as the Start of this flow?")
                }
                if (guided && reviewed && steps.isNotEmpty()) {
                    steps.forEachIndexed { index, step ->
                        Surface(shape = RoundedCornerShape(14.dp), color = MaterialTheme.colorScheme.surfaceContainerHigh) {
                            Row(Modifier.fillMaxWidth().padding(12.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                Text((index + 1).toString(), color = MaterialTheme.colorScheme.primary,
                                    style = MaterialTheme.typography.titleSmall)
                                Text(step.description, style = MaterialTheme.typography.bodyMedium)
                            }
                        }
                        if (editProposal) {
                            val numeric = step.action == GuideAction.WAIT || step.action == GuideAction.REPEAT
                            if (numeric || step.value.isNotEmpty() || step.action == GuideAction.INPUT_TEXT) {
                                OutlinedTextField(
                                    value = if (numeric) step.amount.takeIf { it >= 0 }?.toString().orEmpty() else step.value,
                                    onValueChange = { value ->
                                        val updated = if (numeric) step.copy(amount = value.toIntOrNull() ?: -1) else step.copy(value = value)
                                        steps = steps.toMutableList().apply { set(index, updated) }
                                    },
                                    label = { Text(when (step.action) {
                                        GuideAction.WAIT -> activity.getString(R.string.flow_recorder_seconds)
                                        GuideAction.REPEAT -> activity.getString(R.string.flow_recorder_repeat_count_0_runs_until_stopped)
                                        else -> activity.getString(R.string.flow_recorder_step_value)
                                    }) }
                                )
                            }
                            Row {
                                if (index > 0) TextButton(onClick = {
                                    steps = steps.toMutableList().apply { add(index - 1, removeAt(index)) }
                                }) { Text(activity.getString(R.string.flow_recorder_move_up)) }
                                if (index < steps.lastIndex) TextButton(onClick = {
                                    steps = steps.toMutableList().apply { add(index + 1, removeAt(index)) }
                                }) { Text(activity.getString(R.string.flow_recorder_move_down)) }
                                if (steps.size > 1) TextButton(onClick = {
                                    steps = steps.filterIndexed { i, _ -> i != index }
                                    pickDestination = null
                                }) { Text(activity.getString(R.string.flow_recorder_remove)) }
                            }
                        }
                    }
                    for (alias in steps.filter { it.action == GuideAction.OPEN_APP }.map { it.value }.distinct()) {
                        val selectedApp = apps.find { it.packageName == destinations[alias] }
                        TextButton(onClick = { pickDestination = alias; search = "" }) {
                            Text(selectedApp?.let { "$alias → ${it.appName}" } ?: "Choose installed app for $alias")
                        }
                    }
                    pickDestination?.let { alias ->
                        OutlinedTextField(search, { search = it }, label = { Text(activity.getString(R.string.flow_recorder_find_destination_app)) })
                        apps.filter { it.appName.contains(search, true) }.forEach { item ->
                            TextButton(onClick = { destinations[alias] = item.packageName; pickDestination = null }) {
                                Text("${item.appName} · ${item.packageName}")
                            }
                        }
                    }
                    Text(activity.getString(R.string.flow_recorder_you_approve_each_step_on_screen))
                } else if (guided && reviewed && chatOnly) {
                    Text("I’ll ask you to confirm the chat with ${messageOptions.recipient}. You can add an unsent draft afterwards.")
                } else if (guided && reviewed && messaging) {
                    Text(if (messageOptions.draftOnly) "I’ll help you choose the chat and enter a draft. The flow will stop before Send."
                        else "I’ll help you choose the chat, message field and Send button.")
                    OutlinedTextField(messageText, { messageText = it }, label = { Text(activity.getString(R.string.flow_recorder_message_to_enter)) })
                    if (!messageOptions.draftOnly) {
                        OutlinedTextField(repeats, { repeats = it }, label = { Text(activity.getString(R.string.flow_recorder_number_of_sends_0_runs_until)) }, singleLine = true)
                        if (count == null || count == 0) FilterChip(selected = count == 0,
                            onClick = { repeats = if (count == 0) "" else "0" }, label = { Text("Until stopped") })
                    }
                    if (count != 1) OutlinedTextField(interval, { interval = it },
                        label = { Text(activity.getString(R.string.flow_recorder_pause_between_messages_seconds)) }, singleLine = true)
                    if (count != 1) Text("The interval includes time spent entering the message. Slow apps may take longer.")
                    if (count == null) Text(activity.getString(R.string.flow_recorder_how_many_messages_should_the_saved))
                } else if (guided && reviewed && searchIntent.isNotEmpty()) {
                    if (query.isBlank()) Text(if (searchIntent == "play") "What would you like to play on $name?" else "What should I search for in $name?")
                    OutlinedTextField(query, { query = it }, label = { Text(activity.getString(R.string.flow_recorder_search_query)) }, singleLine = true)
                    Text(if (searchIntent == "play") "I’ll find Search, enter this query, and ask which result to play."
                        else if (searchIntent == "select") "I’ll submit the search and ask which result to open."
                        else "I’ll find the search field and help you submit this query.")
                    if (resultRule != ResultRule.ANY) Text(resultRule.instruction)
                } else if (guided && reviewed && targets.isNotEmpty() && !editProposal) {
                    Surface(shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.primaryContainer) {
                        Row(Modifier.fillMaxWidth().padding(14.dp), verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            Icon(painterResource(R.drawable.flow_element), null, tint = MaterialTheme.colorScheme.primary)
                            Column {
                                Text(if (targets.size == 1) "Control to find" else "Find in order",
                                    style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                                Text(targets.joinToString(" → "), style = MaterialTheme.typography.titleMedium)
                            }
                        }
                    }
                }
                if (guided && reviewed && reviewNote.isNotBlank()) Text(reviewNote)
                if (guided && reviewed && draftRecipient.isNotBlank()) Text("Confirm the chat with $draftRecipient before entering the draft.")
                if (sensitive.isNotEmpty()) {
                    Text("Review the selection before continuing. These controls can affect multiple items or remove data.",
                        color = MaterialTheme.colorScheme.error)
                    Row {
                        Checkbox(checked = confirmed, onCheckedChange = { confirmed = it })
                        Text("Include these controls in $name after review · " + sensitive.joinToString(" → "))
                    }
                }
                if (choosing && pkg.isNotEmpty() && RecorderCorrections.has(activity, pkg)) TextButton(onClick = {
                    RecorderCorrections.clear(activity, pkg)
                    error = "Remembered controls cleared for $name."
                }) { Text("Forget remembered controls for $name") }
                if (guided && reviewed) TextButton(onClick = { editProposal = !editProposal; picking = false }) {
                    Text(if (editProposal) activity.getString(R.string.flow_recorder_done_editing) else activity.getString(R.string.flow_recorder_edit_proposed_steps))
                }
                if (!guided && replaceId == null && prompt.isNotBlank()) TextButton(onClick = {
                    pkg = RecorderHints.packageFor(prompt, labels).orEmpty()
                    hint = RecorderHints.control(prompt)
                    picking = pkg.isEmpty()
                }) { Text(activity.getString(R.string.flow_recorder_suggest_app_and_control)) }
                if (replaceId == null && (!guided || (reviewed && editProposal))) TextButton(onClick = { picking = !picking; search = "" }) {
                    Text(if (pkg.isBlank()) activity.getString(R.string.flow_recorder_choose_installed_app) else "Change app · $name")
                }
                if (choosing && picking) {
                    OutlinedTextField(search, { search = it }, label = { Text(activity.getString(R.string.flow_recorder_search_installed_apps)) })
                    for (app in apps.filter { it.appName.contains(search,true) || it.packageName.contains(search,true) }) {
                        TextButton(onClick = { pkg = app.packageName; picking = false }) { Text("${app.appName} · ${app.packageName}") }
                    }
                }
                if (guided && reviewed && editProposal && steps.isEmpty() && !messaging && !chatOnly && searchIntent.isEmpty()) {
                    OutlinedTextField(targetLines, { targetLines = it }, label = { Text(activity.getString(R.string.flow_recorder_controls_to_find_in_order)) })
                    if (targets.isEmpty()) Text(activity.getString(R.string.flow_recorder_ill_record_the_app_launch))
                } else if (!guided) OutlinedTextField(hint, { hint = it }, label = { Text(activity.getString(R.string.flow_recorder_control_to_find)) }, singleLine = true)
                if (choosing && pkg.isNotEmpty() && start.appPackageName != null && start.appPackageName != pkg) {
                    Text(if (graph.nodes.size > 1) "The flow will open $name at the selected endpoint."
                        else "Opening this app replaces the current Start app (${start.appPackageName}).")
                }
            }
            if (choosing && replaceId != null) Text("Replace ${graph.nodeById(replaceId)?.label}")
            else if (choosing && !noModelIntro && ends.size == 1 && graph.nodes.size > 1)
                Text("Add after ${ends.single().label}")
            else if (ends.size != 1) {
                Text(if (ends.isEmpty()) "Add a reachable endpoint in Flow Builder before recording." else "Add steps after")
                ends.forEach { end ->
                    TextButton(onClick = { anchor = end.id }) { Text((if (anchor == end.id) "✓ " else "") + end.label) }
                }
            }
            if (choosing && !noModelIntro && !picking && pickDestination == null) {
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                RecorderNote(activity.getString(R.string.flow_recorder_accessibility_reads_visible_labels_ids_and))
                if (guided && messaging) RecorderNote(activity.getString(R.string.flow_recorder_the_flow_stores_your_approved_chat))
                if (guided) {
                    RecorderNote(if (model.endpoint.isBlank()) "The assistant searches for controls on this device."
                        else "${model.name} at ${model.destination} may receive target names, labels, roles, positions, view and parent IDs, your words and the step type. These can include personal data. Images stay on this device.")
                }
            }
            if (error.isNotEmpty()) Text(error, color = MaterialTheme.colorScheme.error)
        },
        confirm = {
            if (switchMenu || busy) return@RecorderSheet
            if (guided && !reviewed) RecorderAction(when {
                question != null -> "Review answer"
                error.isNotEmpty() -> "Retry"
                else -> activity.getString(R.string.flow_recorder_ask_assistant)
            }, enabled = prompt.isNotBlank() && (question == null || answer.isNotBlank())) {
                consent.request(false, model) {
                    busy = true
                    error = ""
                    switchMenu = false
                    reading = scope.launch(start = kotlinx.coroutines.CoroutineStart.LAZY) {
                        try {
                            val namedPackage = RecorderHints.packageFor(prompt, labels)
                            val namedApp = labels.firstOrNull { it.second == namedPackage }?.first
                            val request = try {
                                question?.answer(answer) ?: RecorderAssistant { system, input ->
                                    model.reply(activity, system, input, sessionChoice = chosenModel != null)
                                }.interpret(prompt, namedApp)
                            } catch (missing: MissingSearchQuery) {
                                // Keep the original app and action. The reply belongs in the editable query field.
                                RecorderRequest(missing.app, emptyList(), true, missing.intent, query = "")
                            }
                            coroutineContext.ensureActive()
                            question = null
                            answer = ""
                            reviewNote = request.reviewNote
                            draftRecipient = request.draftRecipient
                            steps = request.steps
                            destinations.clear()
                            pickDestination = null
                            for (step in steps.filter { it.action == GuideAction.OPEN_APP }) {
                                val target = labels.singleOrNull { it.first.equals(step.value, true) }?.second
                                    ?: RecorderHints.packageFor(step.value, labels)
                                if (target != null) destinations[step.value] = target
                            }
                            messaging = request.intent == "message"
                            chatOnly = request.intent == "chat" && namedApp != null &&
                                prompt.opensChatOnly(namedApp, messageInstructions(prompt, namedApp).recipient)
                            searchIntent = request.intent.takeIf { it in setOf("search", "play", "select") }.orEmpty()
                            resultRule = request.resultRule
                            query = request.query.orEmpty()
                            if (messaging) {
                                messageText = request.messageText.orEmpty()
                                interval = messageOptions.seconds
                                repeats = messageOptions.count
                            }
                            pkg = namedPackage?.takeIf { namedApp?.contains(request.app, ignoreCase = true) == true }
                                ?: labels.singleOrNull { it.first.equals(request.app, true) }?.second
                                ?: RecorderHints.packageFor(request.app, labels)
                                // A model can shorten the app name even when the user typed its full installed label.
                                ?: RecorderHints.packageFor(prompt, labels.filter { it.first.contains(request.app, true) }).orEmpty()
                            picking = pkg.isEmpty()
                            if (picking) search = request.app
                            targetLines = request.targets.joinToString("\n")
                            editProposal = picking
                            reviewed = true
                        } catch (next: OpeningQuestion) {
                            question = next
                            answer = ""
                        } catch (e: CancellationException) { throw e }
                        catch (e: Exception) { error = e.message ?: activity.getString(R.string.flow_recorder_the_assistant_is_unavailable) }
                        finally {
                            if (reading === coroutineContext[Job]) { busy = false; reading = null }
                        }
                    }
                    reading?.start()
                }
            }
            else if (!noModelIntro) RecorderAction(when {
                !connected -> activity.getString(R.string.flow_recorder_enable_accessibility)
                pkg.isBlank() -> "Choose an installed app"
                guided && (messaging || chatOnly) -> "Yes, open $name and choose a chat"
                guided && steps.isNotEmpty() -> "Yes, open $name and review steps"
                guided && searchIntent.isNotEmpty() -> "Yes, open $name and find Search"
                guided && targets.isNotEmpty() -> "Yes, open $name and find ${targets.first()}"
                guided -> "Yes, open $name"
                graph.nodes.size > 1 -> "Open $name and continue"
                else -> "Allow · open $name and set as Start"
            }, enabled = anchor != null && pkg.isNotEmpty() && !picking &&
                (sensitive.isEmpty() || confirmed) &&
                (!guided || (steps.filter { it.action == GuideAction.OPEN_APP }.all { it.value in destinations } &&
                    pickDestination == null && targets.size <= 12 && targets.all { it.length <= 120 } && (!messaging || validMessage) &&
                    (searchIntent.isEmpty() || query.trim().length in 1..200))), onClick = {
                consent.request(true, model.takeIf { guided }) {
                    try {
                        if (guided) {
                            check(RecorderModel.configured(activity, model.mode) == model) { "Assistant settings changed. Review the destination again." }
                            RecorderScope.check(prompt, RecorderScope.controls(targets, steps))
                        }
                        if (guided && steps.isNotEmpty()) RecorderRequest(name, emptyList(), true, steps = steps).checkedPlan()
                        editor.beginRecording(activity, pkg, hint.trim(), requireNotNull(anchor), replaceId != null,
                            model.takeIf { guided }, targets, if (guided && chatOnly)
                                MessageRecording("", 1, 0, draftOnly = true, recipient = messageOptions.recipient)
                            else if (guided && messaging)
                                MessageRecording(messageText, requireNotNull(count), if (count == 1) 0L else (requireNotNull(seconds) * 1000).toLong(),
                                    messageOptions.draftOnly, draftRecipient.ifBlank { messageOptions.recipient }) else null,
                            if (guided && searchIntent.isNotEmpty()) SearchRecording(query.trim(), searchIntent == "play", searchIntent != "search", resultRule) else null,
                            if (guided) steps else emptyList(), destinations.toMap())
                        dismiss()
                    } catch (e: Exception) { error = e.message ?: "Could not open the selected app." }
                }
            })
        },
        alternatives = {
            if (switchMenu) return@RecorderSheet
            if (replaceId == null && (!reviewed || editProposal) && !noModelIntro && !busy) {
                RecorderDivider()
                showOption()
            }
            if (replaceId == null && !busy && !reviewed && (model != null || noModelIntro || manual)) {
                TextButton(modifier = Modifier.align(Alignment.CenterHorizontally), onClick = {
                    manual = !manual
                    picking = manual && pkg.isBlank()
                    search = ""
                    error = ""
                }) { Text(if (manual) "Back to assistant" else "Choose an app manually") }
            }
        }
    )
    RecorderConsentDialog(consent, connected)
}
