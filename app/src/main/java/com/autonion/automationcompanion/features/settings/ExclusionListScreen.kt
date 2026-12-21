package com.autonion.automationcompanion.features.settings

import android.app.Activity
import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.autonion.automationcompanion.automation.actions.ui.AppPickerActivity
import com.autonion.automationcompanion.core.settings.ExclusionManager
import com.autonion.automationcompanion.ui.components.*
import androidx.compose.foundation.Image
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.filled.RemoveCircleOutline
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.sp
import androidx.core.graphics.drawable.toBitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ExclusionListScreen(onBack: () -> Unit) {
    AuroraBackground { ExclusionContent(onBack) }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ExclusionContent(onBack: (() -> Unit)?) {
    val context = LocalContext.current
    val excludedPackages by ExclusionManager.excludedPackages.collectAsState()
    val isStrictMode by ExclusionManager.isStrictMode.collectAsState()
    val isBankingMode by ExclusionManager.isBankingMode.collectAsState()

    val appPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            val packageName = result.data?.getStringExtra("selected_package_name")
            if (packageName != null) {
                ExclusionManager.addPackage(context, packageName)
            }
        }
    }


    val choose = { appPickerLauncher.launch(Intent(context, AppPickerActivity::class.java)) }
    var confirming by remember { mutableStateOf(false) }
    Box(Modifier.fillMaxSize()) {
        PanelPage("Excluded apps", onBack) {
            Text("Automation pauses while an excluded app is open.", color = panels.sub,
                fontSize = 15.sp, lineHeight = 21.sp, modifier = Modifier.padding(bottom = 18.dp))
            AppPanel {
                if (excludedPackages.isEmpty()) {
                    Column(Modifier.fillMaxWidth().padding(20.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                        HomeIcon(HomeGlyph.Shield, Modifier.size(44.dp))
                        Text("No apps excluded", Modifier.padding(vertical = 8.dp), color = panels.ink,
                            fontWeight = FontWeight.Bold, fontSize = 17.sp)
                        Text("Choose an app to pause automation while you use it.", color = panels.sub,
                            textAlign = TextAlign.Center, fontSize = 14.sp)
                        TextButton(onClick = choose) { Text("Choose apps", color = panels.soft) }
                    }
                } else {
                    val count = excludedPackages.size
                    PanelRow(null, if (count == 1) "1 excluded app" else "$count excluded apps") {
                        TextButton(onClick = choose) {
                            Icon(Icons.Default.Add, null, tint = panels.soft)
                            Text("Add", color = panels.soft)
                        }
                    }
                    for (pkg in excludedPackages.sorted()) key(pkg) {
                        ExcludedAppItem(pkg) { ExclusionManager.removePackage(context, pkg) }
                    }
                }
            }
            PanelTitle("Additional controls")
            AppPanel {
                ServiceOption("Strict security mode", isStrictMode,
                    "Opening an excluded app turns off Autonion’s Accessibility service. Turn it back on in Android settings to resume.") {
                    if (it) confirming = true else ExclusionManager.setStrictMode(false)
                }
                HorizontalDivider(Modifier.padding(horizontal = 16.dp), color = panels.edge)
                ServiceOption("Banking mode", isBankingMode,
                    "Turn off the Accessibility service for all apps. Turn this mode off before you re-enable the service in Android settings.") {
                    ExclusionManager.setBankingMode(context, it)
                }
            }
        }
    }
    if (confirming) {
        ModalBottomSheet(onDismissRequest = { confirming = false }, containerColor = panels.sheet,
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
            Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 22.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)) {
                HomeIcon(HomeGlyph.Shield, Modifier.size(42.dp))
                Text("Turn on strict security mode?", fontSize = 22.sp, fontWeight = FontWeight.Bold, color = panels.ink)
                Text("Each time you open an excluded app, Autonion will turn off its Accessibility service for all apps.", color = panels.sub)
                Text("You’ll need to turn it back on in Android settings to resume automation.",
                    fontWeight = FontWeight.SemiBold, color = panels.ink)
                Row(Modifier.fillMaxWidth().padding(bottom = 20.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    TextButton({ confirming = false }, Modifier.weight(1f)) { Text("Cancel", color = panels.soft) }
                    PanelButton("Turn on", { ExclusionManager.setStrictMode(true); confirming = false }, Modifier.weight(1.3f))
                }
            }
        }
    }
}

@Composable
private fun ServiceOption(label: String, enabled: Boolean, help: String, change: (Boolean) -> Unit) {
    Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(label, Modifier.weight(1f), color = panels.ink, fontWeight = FontWeight.Bold)
            Switch(enabled, change, Modifier.semantics { contentDescription = label })
        }
        Text(help, fontSize = 14.sp, lineHeight = 20.sp, color = panels.sub)
    }
}

@Composable
fun ExcludedAppItem(packageName: String, onDelete: () -> Unit) {
    val pm = LocalContext.current.packageManager
    val info by produceState<Pair<String, androidx.compose.ui.graphics.ImageBitmap>?>(null, packageName) {
        value = withContext(Dispatchers.IO) {
            try {
                val app = pm.getApplicationInfo(packageName, 0)
                app.loadLabel(pm).toString() to app.loadIcon(pm).toBitmap(96, 96).asImageBitmap()
            } catch (_: android.content.pm.PackageManager.NameNotFoundException) { null }
        }
    }
    val name = info?.first ?: packageName
    PanelRow(null, name, packageName.takeUnless { it == name }, divider = true, leading = {
        info?.second?.let { Image(it, null, Modifier.size(36.dp)) } ?: HomeIcon(HomeGlyph.Apps, Modifier.size(36.dp))
    }) {
        IconButton(onDelete) { Icon(Icons.Default.RemoveCircleOutline, "Remove $name", tint = panels.soft) }
    }
}
