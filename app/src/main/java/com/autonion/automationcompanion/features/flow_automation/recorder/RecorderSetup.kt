package com.autonion.automationcompanion.features.flow_automation.recorder

import android.content.Intent
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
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
    val apps = remember { installedLaunchApps(activity) }
    val labels = remember(apps) { apps.map { it.appName to it.packageName } }
    var prompt by rememberSaveable { mutableStateOf(initialPrompt) }
    val previous = replaceId?.let(graph::nodeById)
    val selector = (previous as? ScreenMLNode)?.recordedSelector
    val visual = previous as? VisualTriggerNode
    var pkg by rememberSaveable { mutableStateOf(selector?.packageName ?: visual?.assistedPackage ?: visual?.recordedImage?.packageName
        ?: RecorderHints.packageFor(prompt, labels) ?: start.appPackageName.orEmpty()) }
    var hint by rememberSaveable { mutableStateOf(selector?.title ?: RecorderHints.control(prompt)) }
    var picking by rememberSaveable { mutableStateOf(false) }
    var search by rememberSaveable { mutableStateOf("") }
    val ends = graph.reachableNodes().filter { graph.hasOpenSuccessPort(it.id) }
    var anchor by rememberSaveable { mutableStateOf(replaceId ?: ends.singleOrNull()?.id) }
    var error by rememberSaveable { mutableStateOf("") }
    val model = remember(activity) { RecorderModel.selected(activity) }
    val scope = rememberCoroutineScope()
    var manual by rememberSaveable { mutableStateOf(replaceId != null) }
    var reviewed by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var editProposal by remember { mutableStateOf(false) }
    var targetLines by remember { mutableStateOf("") }
    var messaging by remember { mutableStateOf(false) }
    var chatOnly by remember { mutableStateOf(false) }
    val messageOptions = remember(prompt, pkg) {
        messageInstructions(prompt, apps.firstOrNull { it.packageName == pkg }?.appName)
    }
    var searchIntent by remember { mutableStateOf("") }
    var query by remember { mutableStateOf("") }
    var steps by remember { mutableStateOf(emptyList<GuideStep>()) }
    val destinations = remember { mutableStateMapOf<String, String>() }
    var pickDestination by remember { mutableStateOf<String?>(null) }
    var messageText by remember { mutableStateOf("") }
    var interval by remember { mutableStateOf("") }
    var repeats by remember { mutableStateOf("1") }
    val seconds = interval.toDoubleOrNull()
    val count = repeats.toIntOrNull()
    val validMessage = messageText.isNotBlank() && count != null && count >= 0 &&
        (count == 1 || (seconds != null && seconds.isFinite() && seconds >= 0.001 && seconds < Long.MAX_VALUE / 1000.0))
    val guided = model != null && !manual
    val targets = targetLines.lines().map(String::trim).filter(String::isNotEmpty)
    val choosing = !guided || reviewed
    val connected by AccessibilityRouter.isConnected.collectAsState()
    val name = apps.firstOrNull { it.packageName == pkg }?.appName ?: pkg
    val available = Build.VERSION.SDK_INT >= 34
    AlertDialog(
        onDismissRequest = dismiss,
        title = { Text("Record with assistance") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (!reviewed || editProposal) OutlinedTextField(prompt, {
                    prompt = it
                    reviewed = false
                    error = ""
                }, enabled = !busy, label = { Text("Describe your flow") })
                if (guided) {
                    Text(if (reviewed) "Assistant connected · ${model.name}" else "Selected assistant · ${model.name}")
                    if (!reviewed) {
                        Text(if (model.endpoint.isEmpty()) "Your description will be interpreted on this device."
                            else "Ask connects to ${android.net.Uri.parse(model.endpoint).host ?: model.name} and sends your description.")
                        if (busy) Text("I’m reading your request…")
                    } else Text(if (pkg.isEmpty()) "Which installed app did you mean?" else "Open $name and set it as the Start of this flow?")
                } else if (model == null) Text("To get AI suggestions, connect a model in Omni-Chat’s AI settings. Manual recording is available.")
                if (guided && reviewed && steps.isNotEmpty()) {
                    steps.forEachIndexed { index, step -> Text("${index + 1}. ${step.description}") }
                    for (alias in steps.filter { it.action == GuideAction.OPEN_APP }.map { it.value }.distinct()) {
                        val selectedApp = apps.find { it.packageName == destinations[alias] }
                        TextButton(onClick = { pickDestination = alias; search = "" }) {
                            Text(selectedApp?.let { "$alias → ${it.appName}" } ?: "Choose installed app for $alias")
                        }
                    }
                    pickDestination?.let { alias ->
                        OutlinedTextField(search, { search = it }, label = { Text("Find destination app") })
                        apps.filter { it.appName.contains(search, true) }.forEach { item ->
                            TextButton(onClick = { destinations[alias] = item.packageName; pickDestination = null }) {
                                Text("${item.appName} · ${item.packageName}")
                            }
                        }
                    }
                    Text("You approve each step on screen. Text selected for transfer is read locally on each run.")
                } else if (guided && reviewed && chatOnly) {
                    Text("I’ll ask you to confirm the chat with ${messageOptions.recipient}. You can add an unsent draft afterwards.")
                } else if (guided && reviewed && messaging) {
                    Text(if (messageOptions.draftOnly) "I’ll help you choose the chat and enter a draft. The flow will stop before Send."
                        else "I’ll help you choose the chat, message field and Send button.")
                    OutlinedTextField(messageText, { messageText = it }, label = { Text("Message to enter") })
                    if (!messageOptions.draftOnly) OutlinedTextField(repeats, { repeats = it }, label = { Text("Number of sends (0 runs until stopped)") }, singleLine = true)
                    if (count != 1) OutlinedTextField(interval, { interval = it },
                        label = { Text("Pause between messages (seconds)") }, singleLine = true)
                    if (count == null) Text("How many messages should the saved flow send?")
                } else if (guided && reviewed && searchIntent.isNotEmpty()) {
                    OutlinedTextField(query, { query = it }, label = { Text("Search query") }, singleLine = true)
                    Text(if (searchIntent == "play") "I’ll find Search, enter this query, and ask which result to play."
                        else if (searchIntent == "select") "I’ll submit the search and ask which result to open."
                        else "I’ll find the search field and help you submit this query.")
                } else if (guided && reviewed && editProposal && targets.isNotEmpty()) Text(targets.joinToString(" → "))
                if (choosing) {
                    Text("Accessibility reads visible labels, IDs and roles from the chosen app. Screen Understanding shows a temporary snapshot on this device so you can select an element. Visual Trigger saves the screenshot and selected image regions with the flow.")
                    if (guided && messaging) Text("The flow stores your approved chat title and message. If the message box shows a prompt, Accessibility checks the focused editor’s text on this device before typing. It verifies the draft before sending. Controls you choose to remember stay on this device.")
                    if (guided) {
                        Text(if (model.endpoint.isBlank()) "The assistant searches for controls on this device."
                            else "Each search sends your target and a shortlist of control labels, roles, positions and view IDs (including parent IDs) to ${model.name} at ${android.net.Uri.parse(model.endpoint).host}. Labels can include personal information. Screenshots and crops stay on this device.")
                    }
                }
                if (choosing && pkg.isNotEmpty() && RecorderCorrections.has(activity, pkg)) TextButton(onClick = {
                    RecorderCorrections.clear(activity, pkg)
                    error = "Remembered controls cleared for $name."
                }) { Text("Forget remembered controls for $name") }
                if (guided && reviewed) TextButton(onClick = { editProposal = !editProposal; picking = false }) {
                    Text(if (editProposal) "Done editing" else "Edit proposed steps")
                }
                if (!busy && model != null && !reviewed) TextButton(onClick = {
                    manual = !manual
                    reviewed = false
                    error = ""
                }) { Text(if (manual) "Use ${model.name}" else "Choose manually") }
                if (!guided) TextButton(onClick = {
                    pkg = RecorderHints.packageFor(prompt, labels).orEmpty()
                    hint = RecorderHints.control(prompt)
                    picking = pkg.isEmpty()
                }) { Text("Suggest app and control") }
                if (!guided || (reviewed && editProposal)) TextButton(onClick = { picking = !picking; search = "" }) {
                    Text(if (pkg.isBlank()) "Choose installed app" else "Change app · $name")
                }
                if (choosing && picking) {
                    OutlinedTextField(search, { search = it }, label = { Text("Search installed apps") })
                    for (app in apps.filter { it.appName.contains(search,true) || it.packageName.contains(search,true) }) {
                        TextButton(onClick = { pkg = app.packageName; picking = false }) { Text("${app.appName} · ${app.packageName}") }
                    }
                }
                if (guided && reviewed && editProposal && !messaging && !chatOnly && searchIntent.isEmpty()) {
                    OutlinedTextField(targetLines, { targetLines = it }, label = { Text("Controls to find, in order") })
                    if (targets.isEmpty()) Text("I’ll record the app launch.")
                } else if (!guided) OutlinedTextField(hint, { hint = it }, label = { Text("Control to find") }, singleLine = true)
                if (choosing && replaceId != null) Text("Replace ${graph.nodeById(replaceId)?.label}")
                else if (choosing && ends.size == 1) Text("Add after ${ends.single().label}")
                else if (choosing) {
                    Text(if (ends.isEmpty()) "Add a reachable endpoint in Flow Builder before recording." else "Add steps after")
                    ends.forEach { end ->
                        TextButton(onClick = { anchor = end.id }) { Text((if (anchor == end.id) "✓ " else "") + end.label) }
                    }
                }
                if (choosing && pkg.isNotEmpty() && start.appPackageName != null && start.appPackageName != pkg) {
                    Text(if (graph.nodes.size > 1) "The flow will open $name at the selected endpoint."
                        else "Opening this app replaces the current Start app (${start.appPackageName}).")
                }
                if (!available) Text("Recording needs Android 14 or later to identify protected windows.")
                if (error.isNotEmpty()) Text(error, color = MaterialTheme.colorScheme.error)
            }
        },
        confirmButton = {
            if (guided && !reviewed) TextButton(enabled = available && !busy && prompt.isNotBlank(), onClick = {
                busy = true
                error = ""
                scope.launch {
                    try {
                        val namedPackage = RecorderHints.packageFor(prompt, labels)
                        val namedApp = labels.firstOrNull { it.second == namedPackage }?.first
                        val request = RecorderAssistant { system, input -> model.reply(activity, system, input) }.interpret(prompt, namedApp)
                        steps = request.steps
                        destinations.clear()
                        pickDestination = null
                        for (step in steps.filter { it.action == GuideAction.OPEN_APP }) {
                            labels.singleOrNull { it.first.equals(step.value, true) }?.let { destinations[step.value] = it.second }
                        }
                        messaging = request.intent == "message"
                        chatOnly = request.intent == "chat" && namedApp != null &&
                            prompt.opensChatOnly(namedApp, messageInstructions(prompt, namedApp).recipient)
                        searchIntent = request.intent.takeIf { it in setOf("search", "play", "select") }.orEmpty()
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
                    } catch (e: CancellationException) { throw e }
                    catch (e: Exception) { error = e.message ?: "The assistant is unavailable." }
                    finally { busy = false }
                }
            }) { Text("Ask assistant") }
            else TextButton(enabled = available && anchor != null && pkg.isNotEmpty() && !picking &&
                (!guided || (steps.filter { it.action == GuideAction.OPEN_APP }.all { it.value in destinations } &&
                    pickDestination == null && targets.size <= 12 && targets.all { it.length <= 120 } && (!messaging || validMessage) &&
                    (searchIntent.isEmpty() || query.trim().length in 1..200))), onClick = {
                if (!connected) activity.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
                else try {
                    editor.beginRecording(activity, pkg, hint.trim(), requireNotNull(anchor), replaceId != null,
                        model.takeIf { guided }, targets, if (guided && chatOnly)
                            MessageRecording("", 1, 0, draftOnly = true, recipient = messageOptions.recipient)
                        else if (guided && messaging)
                            MessageRecording(messageText, requireNotNull(count), if (count == 1) 0L else (requireNotNull(seconds) * 1000).toLong(),
                                messageOptions.draftOnly, messageOptions.recipient) else null,
                        if (guided && searchIntent.isNotEmpty()) SearchRecording(query.trim(), searchIntent == "play", searchIntent != "search") else null,
                        if (guided) steps else emptyList(), destinations.toMap())
                    dismiss()
                } catch (e: Exception) { error = e.message ?: "Could not open the selected app." }
            }) {
                Text(when {
                    !connected -> "Enable Accessibility"
                    guided && pkg.isBlank() -> "Choose an installed app"
                    guided && (messaging || chatOnly) -> "Yes, open $name and choose a chat"
                    guided && steps.isNotEmpty() -> "Yes, open $name and review steps"
                    guided && searchIntent.isNotEmpty() -> "Yes, open $name and find Search"
                    guided && targets.isNotEmpty() -> "Yes, open $name and find ${targets.first()}"
                    guided -> "Yes, open $name"
                    else -> "Allow · open $name and set as Start"
                })
            }
        },
        dismissButton = { TextButton(onClick = dismiss) { Text(if (guided && reviewed) "No, return to editor" else "Flow Builder") } }
    )
}
