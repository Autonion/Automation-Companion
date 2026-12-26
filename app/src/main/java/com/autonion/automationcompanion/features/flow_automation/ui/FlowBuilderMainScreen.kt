package com.autonion.automationcompanion.features.flow_automation.ui

import com.autonion.automationcompanion.features.omni_chatbot.ui.LocalStartWalkthrough
import android.content.Context
import android.content.Intent
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.autonion.automationcompanion.core.onboarding.OnboardingPreferences
import com.autonion.automationcompanion.features.flow_automation.engine.FlowExecutionService
import com.autonion.automationcompanion.features.flow_automation.model.needsMediaProjection
import com.autonion.automationcompanion.features.flow_automation.model.validationErrors
import com.autonion.automationcompanion.features.flow_automation.ui.editor.FlowEditorScreen
import com.autonion.automationcompanion.features.flow_automation.ui.editor.FlowEditorViewModel
import com.autonion.automationcompanion.features.flow_automation.ui.list.FlowListScreen
import com.autonion.automationcompanion.features.flow_automation.ui.list.FlowListViewModel
import com.autonion.automationcompanion.ui.components.FeatureTipSheet
import com.autonion.automationcompanion.core.tutorials.Tutorial

private const val INNER_NAV_ANIM_DURATION = 250

/**
 * Main entry composable for the Flow Builder feature.
 * Manages internal navigation between the list and editor screens.
 */
@Composable
fun FlowBuilderMainScreen(
    onBack: () -> Unit
) {
    val navController = rememberNavController()
    val context = LocalContext.current

    // ── Intercept system back on the start destination ──
    // Without this, the nested NavHost tries to handle back first and tears down
    // its content before the outer NavHost's pop animation finishes, causing a
    // black flash (the dark canvas background is briefly visible).
    val navBackStackEntry by navController.currentBackStackEntryAsState()
    val isOnStartDestination = navBackStackEntry?.destination?.route == "flow_list"
    BackHandler(enabled = isOnStartDestination) {
        onBack()
    }

    // ── First-visit Feature Tip ──
    val onboardingPrefs = remember { OnboardingPreferences.getInstance(context) }
    var showTip by remember { mutableStateOf(!onboardingPrefs.hasTipBeenSeen("flow_builder")) }

    if (showTip) {
        val startWalkthrough = LocalStartWalkthrough.current
        FeatureTipSheet(
            title = "Flow Builder",
            tips = listOf(
                "Tap **+** to add action nodes to your automation flow",
                "Connect nodes by tapping an **output port** then the target node",
                "**Long-press** a node for options like duplicate, delete, or configure"
            ),
            icon = com.autonion.automationcompanion.ui.components.HomeGlyph.Flow,
            tutorial = Tutorial.FLOW_BUILDER,
            onShowWalkthrough = { startWalkthrough("flow_builder") },
            onDismiss = { onboardingPrefs.markTipSeen("flow_builder"); showTip = false }
        )
    }

    NavHost(
        navController = navController,
        startDestination = "flow_list",
        enterTransition = { fadeIn(animationSpec = tween(INNER_NAV_ANIM_DURATION)) },
        exitTransition = { fadeOut(animationSpec = tween(INNER_NAV_ANIM_DURATION)) },
        popEnterTransition = { fadeIn(animationSpec = tween(INNER_NAV_ANIM_DURATION)) },
        popExitTransition = { fadeOut(animationSpec = tween(INNER_NAV_ANIM_DURATION)) }
    ) {
        composable("flow_list") {
            val listViewModel: FlowListViewModel = viewModel()
            FlowListScreen(
                viewModel = listViewModel,
                onCreateNew = { navController.navigate("flow_editor/new") },
                onRecord = { navController.navigate("flow_editor/new?record=true") },
                onEditFlow = { flowId -> navController.navigate("flow_editor/$flowId") },
                onRunFlow = { flowId -> startFlowService(context, flowId) },
                onBack = onBack
            )
        }

        composable("flow_editor/{flowId}?record={record}", arguments = listOf(
            androidx.navigation.navArgument("record") { type = androidx.navigation.NavType.BoolType; defaultValue = false }
        )) { backStackEntry ->
            val flowId = backStackEntry.arguments?.getString("flowId") ?: "new"
            val editorViewModel: FlowEditorViewModel = viewModel()

            // Load or create
            LaunchedEffect(flowId) {
                editorViewModel.initialize(flowId)
            }

            FlowEditorScreen(
                viewModel = editorViewModel,
                initialRecorderPrompt = if (backStackEntry.arguments?.getBoolean("record") == true) "" else null,
                onBack = { navController.popBackStack() }
            )
        }
    }
}

private fun startFlowService(context: Context, flowId: String) {
    // Load the flow to check if it needs MediaProjection
    val repository = com.autonion.automationcompanion.features.flow_automation.data.FlowRepository(context)
    val graph = repository.load(flowId) ?: return
    graph.validationErrors().firstOrNull()?.let { error ->
        android.widget.Toast.makeText(context, error, android.widget.Toast.LENGTH_LONG).show()
        return
    }
    if (FlowExecutionService.activeRun.value != null) return
    val needsMediaProjection = graph.reachableNodes().any {
        it is com.autonion.automationcompanion.features.flow_automation.model.VisualTriggerNode ||
        (it is com.autonion.automationcompanion.features.flow_automation.model.ScreenMLNode && it.needsMediaProjection())
    }

    if (needsMediaProjection) {
        // Needs screen capture → go through FlowMediaProjectionActivity for permission
        val runIntent = Intent(context, FlowMediaProjectionActivity::class.java).apply {
            action = FlowMediaProjectionActivity.ACTION_RUN_FLOW
            putExtra(FlowMediaProjectionActivity.EXTRA_FLOW_ID, flowId)
        }
        context.startActivity(runIntent)
    } else {
        // No screen capture needed → start service directly
        FlowExecutionService.start(context, flowId)
    }
}
