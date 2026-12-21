package com.autonion.automationcompanion

import androidx.compose.ui.geometry.Size
import com.autonion.automationcompanion.automation.actions.models.ConfiguredAction
import com.autonion.automationcompanion.features.cross_device_automation.data.InMemoryRuleRepository
import com.autonion.automationcompanion.features.cross_device_automation.domain.RuleCondition
import com.autonion.automationcompanion.features.cross_device_automation.domain.activeDesktopTrigger
import com.autonion.automationcompanion.features.cross_device_automation.presentation.desktopRule
import com.autonion.automationcompanion.features.cross_device_automation.presentation.toConfiguredAction
import com.autonion.automationcompanion.features.flow_automation.model.*
import com.autonion.automationcompanion.features.flow_automation.ui.editor.canvas.frame
import com.autonion.automationcompanion.features.flow_automation.ui.editor.canvas.openingFrame
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class WorkspaceBehaviorTest {
    @Test fun editsAndDisablingReplaceTheSameTrigger() = runBlocking {
        val repository = InMemoryRuleRepository()
        val actions = listOf(ConfiguredAction.Audio(3, 5, 2), ConfiguredAction.Brightness(144),
            ConfiguredAction.Dnd(true), ConfiguredAction.NotificationAction("Meeting", "Started"),
            ConfiguredAction.AutoRotate(false), ConfiguredAction.ScreenTimeout(60000),
            ConfiguredAction.BatterySaver(true), ConfiguredAction.KeepScreenAwake(true))
        val first = desktopRule(null, "Meetings", "Meeting", "", actions, true)
        assertEquals(actions, first.actions.map { it.toConfiguredAction() })
        assertEquals(RuleCondition.PayloadContains("category", "meeting"), first.conditions.single())
        repository.addRule(first)
        val edited = desktopRule(first, "Reading", "Custom", " docs.example.org ", actions, false)
        repository.addRule(edited)
        val current = repository.getAllRules().first().single()
        assertEquals(first.id, current.id)
        assertEquals(RuleCondition.PayloadContains("url", "docs.example.org"), current.conditions.single())
        assertFalse(current.activeDesktopTrigger)
        assertTrue(current.copy(isEnabled = true).activeDesktopTrigger)
    }

    @Test fun incompleteActionsCannotBeSaved() {
        assertTrue(runCatching { desktopRule(null, "Rule", "Custom", " ",
            listOf(ConfiguredAction.Dnd(true)), true) }.isFailure)
        assertTrue(runCatching { desktopRule(null, "Rule", "Work", "",
            listOf(ConfiguredAction.Brightness(150), ConfiguredAction.SendSms("", "")), true) }.isFailure)
    }

    @Test fun shortScreensOpenOnTheSelectedNodeAndStillOfferAnOverview() {
        val selected = DelayNode(position = NodePosition(420f, 2580f))
        val graph = FlowGraph(name = "Long", nodes = listOf(StartNode(), selected))
        val size = Size(694f, 176f)
        val fit = graph.frame(size, 1f)
        val initial = graph.openingFrame(size, 1f, fit, selected.id)
        assertTrue(initial.zoom > fit.zoom)
        val y = initial.offset.y + selected.position.y * initial.zoom
        assertTrue(y >= 0 && y + NodeDimensions.HEIGHT * initial.zoom <= size.height)
        assertTrue(fit.offset.y + (selected.position.y + NodeDimensions.HEIGHT) * fit.zoom <= size.height)
    }

    @Test fun framingAccountsForThePaneAndNegativeGraphCoordinates() {
        val graph = FlowGraph(name = "Preview", nodes = listOf(
            StartNode(position = NodePosition(-300f, -200f)), DelayNode(position = NodePosition(520f, 935f))))
        for (size in listOf(Size(320f, 360f), Size(720f, 1380f), Size(1560f, 750f))) {
            val frame = graph.frame(size, 2f)
            for (node in graph.nodes) {
                val x = frame.offset.x + node.position.x * frame.zoom
                val y = frame.offset.y + node.position.y * frame.zoom
                assertTrue(x >= 0 && y >= 0)
                assertTrue(x + NodeDimensions.WIDTH * frame.zoom <= size.width)
                assertTrue(y + NodeDimensions.HEIGHT * frame.zoom <= size.height)
            }
        }
    }

    @Test fun recoveryChangesPreserveTheTimedLoopAndRouteBeforeTheDefaultEdge() {
        val target = VisualTriggerNode(templateImagePath = "test")
        val after = DelayNode()
        val success = FlowEdge(fromNodeId = target.id, toNodeId = after.id)
        val graph = FlowGraph(name = "Test", nodes = listOf(target, after), edges = listOf(success))
            .addBranch(target, AssistedBranch(DelayNode(), recheck = true, intervalMs = 3000L))
        val limited = graph.configureRecovery(target, "app", RecoveryAction.SwipeDown, 4)
        assertEquals(4, limited.recoveryOptions(target)?.retries)
        assertEquals(3000L, limited.recoveryOptions(target)?.loop?.delayBetweenMs)
        val forever = limited.configureRecovery(target, "app", RecoveryAction.SwipeDown, null)
        assertEquals(0, forever.recoveryOptions(target)?.loop?.repeatCount)
        assertEquals(3000L, forever.recoveryOptions(target)?.loop?.delayBetweenMs)
        assertEquals(RecoveryAction.SwipeDown, forever.recoveryOptions(target)?.action)
        assertTrue(forever.outgoingEdges(target.id).first().isFailurePath)
        assertTrue(success in forever.edges)
        val once = forever.configureRecovery(target, "app", RecoveryAction.Wait, 0)
        assertEquals(0, once.recoveryOptions(target)?.retries)
        assertEquals(3, once.nodes.size)
        assertEquals(2, once.edges.size)
    }

    @Test fun sharedRecoveryIsLeftForTheCanvas() {
        val target = VisualTriggerNode()
        val other = DelayNode()
        val graph = FlowGraph(name = "Test", nodes = listOf(target, other))
            .configureRecovery(target, "app", RecoveryAction.SwipeUp, null)
        val body = requireNotNull(graph.recoveryOptions(target)).body
        val shared = graph.withEdge(FlowEdge(fromNodeId = other.id, toNodeId = body.id))
        assertNull(shared.recoveryOptions(target))
    }
}
