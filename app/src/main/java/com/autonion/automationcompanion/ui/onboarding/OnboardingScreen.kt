package com.autonion.automationcompanion.ui.onboarding

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.Info
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.center
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.autonion.automationcompanion.R
import com.autonion.automationcompanion.core.onboarding.OnboardingPreferences
import com.autonion.automationcompanion.ui.AutomationRoutes
import com.autonion.automationcompanion.ui.components.AppPanel
import com.autonion.automationcompanion.ui.components.AuroraBackground
import com.autonion.automationcompanion.ui.components.FeatureArt
import com.autonion.automationcompanion.ui.components.HomeGlyph
import com.autonion.automationcompanion.ui.components.HomeIcon
import com.autonion.automationcompanion.ui.components.PanelRow
import com.autonion.automationcompanion.ui.components.Panes
import com.autonion.automationcompanion.ui.components.Workspace
import com.autonion.automationcompanion.ui.components.WorkspaceGlyph
import com.autonion.automationcompanion.ui.components.WorkspaceIcon
import com.autonion.automationcompanion.ui.components.panels
import com.autonion.automationcompanion.ui.theme.KeyPurple
import kotlinx.coroutines.launch

private val PrimaryFill = Brush.horizontalGradient(listOf(Color(0xFF6446C2), Color(0xFF495CB4)))
private val brandViolet: Color
    @Composable get() = if (isSystemInDarkTheme()) Color(0xFFC4B7FF) else KeyPurple

private val ActionShape = RoundedCornerShape(14.dp)

@Composable
fun OnboardingScreen(
    onComplete: () -> Unit,
    onNavigateToRoute: (String) -> Unit
) {
    val pager = rememberPagerState(pageCount = { 3 })
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val preferences = remember(context) { OnboardingPreferences.getInstance(context) }

    fun finish(route: String? = null) {
        preferences.hasCompletedOnboarding = true
        if (route == null) onComplete() else onNavigateToRoute(route)
    }

    AuroraBackground {
        Workspace(Modifier.fillMaxSize().safeDrawingPadding()) { space ->
            val folded = space.first != null
            val pages: @Composable () -> Unit = {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Column(Modifier.widthIn(max = 480.dp).fillMaxSize()) {
                        if (!folded) StepHeader(pager.currentPage, pager.pageCount)
                        HorizontalPager(state = pager, modifier = Modifier.weight(1f).fillMaxWidth()) { page ->
                            when (page) {
                                0 -> WelcomePage(animateLogo = pager.currentPage == 0, showLogo = !folded) {
                                    finish(AutomationRoutes.RESTORE)
                                }
                                1 -> AIOverviewPage()
                                2 -> QuickStartPage(onPick = { finish(it) })
                            }
                        }
                        val nextPage = pager.currentPage + 1
                        OnboardingFooter(
                            page = pager.currentPage,
                            onNext = { scope.launch { pager.animateScrollToPage(nextPage) } },
                            onFinish = { finish() }
                        )
                    }
                }
            }
            if (!folded) pages() else space.Panes(main = {
                Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally) {
                    Box(Modifier.widthIn(max = 480.dp)) { StepHeader(pager.currentPage, pager.pageCount) }
                    Box(Modifier.weight(1f).fillMaxWidth(), Alignment.Center) {
                        when (pager.currentPage) {
                            0 -> WelcomeLogo(animate = true)
                            1 -> FeatureArt(HomeGlyph.Chat)
                            else -> FeatureArt(HomeGlyph.Flow)
                        }
                    }
                }
            }, detail = pages)
        }
    }
}

@Composable
private fun StepHeader(page: Int, pageCount: Int) {
    Column(Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, top = 16.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Image(painterResource(R.drawable.autonion_logo), null, Modifier.size(28.dp))
            Spacer(Modifier.width(8.dp))
            Text(stringResource(R.string.app_name), modifier = Modifier.weight(1f), color = MaterialTheme.colorScheme.onSurface, fontWeight = FontWeight.Bold, fontSize = 16.sp)
            Spacer(Modifier.width(8.dp))
            Text("Step ${page + 1} of $pageCount", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 12.sp)
        }
        Spacer(Modifier.height(14.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
            repeat(pageCount) { index ->
                Spacer(
                    Modifier.weight(1f).height(3.dp)
                        .background(if (index <= page) brandViolet else MaterialTheme.colorScheme.outlineVariant, CircleShape)
                )
            }
        }
    }
}

@Composable
private fun WelcomeLogo(animate: Boolean) {
    val haloStrength = if (isSystemInDarkTheme()) 1f else 0.4f
    val pulse = if (animate) {
        rememberInfiniteTransition(label = "Welcome halo").animateFloat(
            initialValue = 0f,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(tween(2400, easing = FastOutSlowInEasing), RepeatMode.Reverse),
            label = "Halo intensity"
        )
    } else null
    Image(
        painter = painterResource(R.drawable.autonion_logo),
        contentDescription = null,
        modifier = Modifier.size(96.dp).drawWithCache {
            val radius = size.minDimension * 0.80f
            val halo = Brush.radialGradient(
                0f to Color(0xFF6255EA),
                0.52f to Color(0xFF7865F6),
                0.74f to Color(0x667D63F2),
                1f to Color(0x007D63F2),
                center = size.center,
                radius = radius
            )
            onDrawBehind {
                val phase = pulse?.value ?: 0.5f
                scale(0.93f + 0.12f * phase) {
                    drawCircle(halo, radius, alpha = (0.34f + 0.26f * phase) * haloStrength)
                }
            }
        }
    )
}

@Composable
private fun WelcomePage(animateLogo: Boolean, showLogo: Boolean, onRestore: () -> Unit) {
    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        if (showLogo) WelcomeLogo(animateLogo)
        Spacer(Modifier.height(12.dp))
        PageHeading("Welcome to Autonion", centered = true)
        Spacer(Modifier.height(7.dp))
        PageSummary("Replay taps and swipes on your phone, and send commands to your connected PC.", centered = true)
        Spacer(Modifier.height(12.dp))
        TextButton(onClick = onRestore) {
            HomeIcon(HomeGlyph.Backup, Modifier.size(22.dp))
            Spacer(Modifier.width(8.dp))
            Text("Restore from a backup", color = brandViolet, fontWeight = FontWeight.SemiBold)
        }
    }
}

@Composable
private fun PageHeading(text: String, centered: Boolean = false) {
    Text(
        text, modifier = Modifier.fillMaxWidth().semantics { heading() },
        color = MaterialTheme.colorScheme.onSurface, fontSize = 32.sp, lineHeight = 38.sp, letterSpacing = (-1).sp,
        fontWeight = FontWeight.Bold, textAlign = if (centered) TextAlign.Center else TextAlign.Start
    )
}

@Composable
private fun PageSummary(text: String, centered: Boolean = false) {
    Text(
        text, modifier = Modifier.fillMaxWidth(), color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 15.sp, lineHeight = 21.sp, letterSpacing = 0.sp,
        textAlign = if (centered) TextAlign.Center else TextAlign.Start
    )
}

@Composable
private fun ToolPage(title: String, summary: String, content: @Composable ColumnScope.() -> Unit) {
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp, vertical = 23.dp)
    ) {
        PageHeading(title)
        Spacer(Modifier.height(7.dp))
        PageSummary(summary)
        Spacer(Modifier.height(23.dp))
        content()
    }
}

@Composable
private fun AIOverviewPage() {
    ToolPage(
        "Where your AI runs",
        "Browse feature FAQs offline. Connect a model to ask questions and run simple commands."
    ) {
        val colors = MaterialTheme.colorScheme
        AppPanel {
            Column(Modifier.fillMaxWidth().background(panels.tint).padding(14.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    HomeIcon(HomeGlyph.Chat, Modifier.size(32.dp))
                    Spacer(Modifier.width(8.dp))
                    Text("Omni-Chat", Modifier.weight(1f), color = panels.ink, fontWeight = FontWeight.SemiBold, fontSize = 16.sp)
                    Text("Example", color = panels.sub, fontSize = 11.sp)
                }
                Spacer(Modifier.height(10.dp))
                ChatBubble("How do I replay a swipe?", Modifier.align(Alignment.End), colors.primaryContainer, colors.onPrimaryContainer)
                Spacer(Modifier.height(6.dp))
                ChatBubble(
                    "In Gesture Recording, add a swipe, save the preset, then replay it.",
                    Modifier.padding(end = 28.dp), colors.surfaceContainerHighest, colors.onSurface
                )
            }
            PanelRow(HomeGlyph.Device, "On this device", "Run a small model on your phone.")
            PanelRow(HomeGlyph.Devices, "Ollama on desktop",
                "Use a local model through your paired Autonion Agent.", divider = true)
            PanelRow(HomeGlyph.Cloud, "Cloud API",
                "Send prompts to the provider you choose.", divider = true)
        }
        Spacer(Modifier.height(14.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Default.Info, null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(7.dp))
            Text("Set up a model later in Omni-Chat settings.", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 12.sp, lineHeight = 17.sp)
        }
    }
}

@Composable
private fun ChatBubble(text: String, modifier: Modifier, background: Color, contentColor: Color) {
    Text(
        text, modifier.background(background, RoundedCornerShape(10.dp)).padding(horizontal = 10.dp, vertical = 7.dp),
        color = contentColor, fontSize = 12.sp, lineHeight = 17.sp
    )
}

@Composable
private fun QuickStartPage(onPick: (String) -> Unit) {
    ToolPage("Pick your first tool", "Try a tool now, or explore the options on Home.") {
        AppPanel {
            PanelRow(HomeGlyph.Gesture, "Gesture Recording", "Record and replay taps and swipes.",
                onClick = { onPick(AutomationRoutes.GESTURE) })
            PanelRow(HomeGlyph.Flow, "Flow Builder", "Link actions in a visual editor.",
                onClick = { onPick(AutomationRoutes.FLOW_BUILDER) }, divider = true)
            PanelRow(null, "Record with assistance", "Review steps with Trace in Flow Builder on Android 11 or later.",
                onClick = { onPick(AutomationRoutes.SEMANTIC_AUTOMATION) }, divider = true,
                leading = { WorkspaceIcon(WorkspaceGlyph.Trace, Modifier.size(30.dp)) })
            PanelRow(HomeGlyph.Devices, "Cross-Device Sync", "Send commands to your PC.",
                onClick = { onPick(AutomationRoutes.CROSS_DEVICE) }, divider = true)
        }
    }
}

@Composable
private fun OnboardingFooter(page: Int, onNext: () -> Unit, onFinish: () -> Unit) {
    Column(
        Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        if (page == 2) {
            OutlinedButton(
                onClick = onFinish, modifier = Modifier.fillMaxWidth().heightIn(min = 50.dp), shape = ActionShape,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                colors = ButtonDefaults.outlinedButtonColors(containerColor = MaterialTheme.colorScheme.surface, contentColor = MaterialTheme.colorScheme.onSurface)
            ) { Text("Go to home") }
        } else {
            Button(
                onClick = onNext, modifier = Modifier.fillMaxWidth().heightIn(min = 50.dp).background(PrimaryFill, ActionShape),
                shape = ActionShape, colors = ButtonDefaults.buttonColors(containerColor = Color.Transparent, contentColor = Color.White)
            ) {
                Text(if (page == 0) "Get Started" else "Continue", fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.width(8.dp))
                Icon(Icons.AutoMirrored.Filled.ArrowForward, null, Modifier.size(18.dp))
            }
            TextButton(onClick = onFinish) { Text("Skip onboarding", color = MaterialTheme.colorScheme.onSurfaceVariant) }
        }
    }
}
