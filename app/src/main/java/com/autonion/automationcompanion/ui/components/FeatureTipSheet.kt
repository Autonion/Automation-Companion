@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
package com.autonion.automationcompanion.ui.components

import androidx.compose.animation.core.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PlayCircle
import androidx.compose.material.icons.filled.School
import androidx.compose.material3.*
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

private val SheetBg = Color(0xFF13161E)
private val CardGlass = Color(0xFF1E2234)
private val AccentPurple = Color(0xFF7C4DFF)
private val AccentBlue = Color(0xFF448AFF)

/**
 * A reusable first-visit tip bottom sheet shown when a user opens a
 * feature for the very first time.
 *
 * Design matches the app's dark glassmorphism aesthetic.
 *
 * @param title         Feature name displayed at the top
 * @param tips          List of tip strings. Text wrapped in ** ** is rendered bold + accented.
 * @param icon          Feature icon
 * @param youtubeLink   Optional YouTube tutorial URL
 * @param onDismiss     Called when "Got it" is tapped — caller should mark tip as seen
 * @param onShowWalkthrough  Optional — if provided, shows a "Show me how" button
 */
@Composable
internal fun FeatureTipSheet(
    title: String,
    tips: List<String>,
    icon: HomeGlyph,
    youtubeLink: String? = null,
    onDismiss: () -> Unit,
    onShowWalkthrough: (() -> Unit)? = null
) {
    val uriHandler = LocalUriHandler.current
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    val isDark = isSystemInDarkTheme()
    val sheetBg = if (isDark) SheetBg else MaterialTheme.colorScheme.surface
    val cardGlassColor = if (isDark) CardGlass else Color(0xFFF0F4FA)
    val textColor = if (isDark) Color.White else MaterialTheme.colorScheme.onSurface
    val secondaryTextColor = if (isDark) Color.White.copy(alpha = 0.5f) else MaterialTheme.colorScheme.onSurfaceVariant
    val dragHandleColor = if (isDark) Color.White.copy(alpha = 0.2f) else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.3f)
    val buttonBgColor = if (isDark) Color.White.copy(alpha = 0.1f) else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.08f)
    val buttonTextColor = if (isDark) Color.White else MaterialTheme.colorScheme.onSurface

    val fold = com.autonion.automationcompanion.ui.separatingFold()
    val tabletop = fold?.orientation == androidx.window.layout.FoldingFeature.Orientation.HORIZONTAL
    val tipsContent: @Composable () -> Unit = {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = if (fold != null) 16.dp else 24.dp)
                .padding(top = if (fold != null) 16.dp else 0.dp, bottom = if (fold != null) 16.dp else 32.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            // ── Icon ──
            if (!tabletop) AmbientMotionBox(Modifier.size(64.dp)) {
                val time by rememberAmbientTime(4000)
                HomeIcon(icon, Modifier.size(60.dp).align(Alignment.Center).graphicsLayer {
                    scaleX = .95f + .1f * ambientPulse(time, 2000)
                    scaleY = scaleX
                })
            }

            if (!tabletop) Spacer(modifier = Modifier.height(16.dp))

            // ── Title ──
            Text(
                text = title,
                color = textColor,
                fontSize = 20.sp,
                fontWeight = FontWeight.Bold,
                textAlign = TextAlign.Center
            )

            if (!tabletop) Spacer(modifier = Modifier.height(6.dp))

            if (!tabletop) Text(
                text = "Quick tips to get started",
                color = secondaryTextColor,
                fontSize = 13.sp,
                textAlign = TextAlign.Center
            )

            Spacer(modifier = Modifier.height(if (tabletop) 10.dp else 20.dp))

            // ── Tips List ──
            Surface(
                color = cardGlassColor,
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    tips.forEachIndexed { index, tip ->
                        TipRow(index = index + 1, text = tip, textColor = textColor)
                    }
                }
            }

            Spacer(modifier = Modifier.height(if (tabletop) 10.dp else 24.dp))

            // ── Action Buttons ──
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                // "Got it" button — always shown
                Button(
                    onClick = onDismiss,
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = buttonBgColor,
                        contentColor = buttonTextColor
                    ),
                    shape = RoundedCornerShape(14.dp)
                ) {
                    Text(
                        "Got it",
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 14.sp
                    )
                }

                // "Show me how" button — only if walkthrough is available
                if (onShowWalkthrough != null) {
                    Button(
                        onClick = {
                            onDismiss()
                            onShowWalkthrough()
                        },
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 48.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = Color.Transparent,
                            contentColor = Color.White
                        ),
                        shape = RoundedCornerShape(14.dp),
                        contentPadding = PaddingValues(0.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth().heightIn(min = 48.dp)
                                .background(
                                    Brush.horizontalGradient(
                                        listOf(AccentPurple, AccentBlue)
                                    ),
                                    RoundedCornerShape(14.dp)
                                ),
                            contentAlignment = Alignment.Center
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.Center
                            ) {
                                Icon(
                                    Icons.Default.School,
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp)
                                )
                                Spacer(Modifier.width(6.dp))
                                Text(
                                    "Show me how",
                                    fontWeight = FontWeight.SemiBold,
                                    fontSize = 14.sp
                                )
                            }
                        }
                    }
                }
            }

            // ── YouTube Tutorial Link ──
            if (youtubeLink != null) {
                Spacer(modifier = Modifier.height(12.dp))
                TextButton(
                    onClick = { uriHandler.openUri(youtubeLink) },
                    colors = ButtonDefaults.textButtonColors(
                        contentColor = secondaryTextColor
                    )
                ) {
                    Icon(
                        Icons.Default.PlayCircle,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                        tint = secondaryTextColor
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        "Watch Video Tutorial",
                        fontSize = 13.sp
                    )
                }
            }
        }
    }
    if (fold != null) {
        FoldDialog(fold, onDismiss, dismissOutside = true) {
            Surface(Modifier.padding(12.dp), shape = RoundedCornerShape(24.dp), color = sheetBg,
                contentColor = textColor, content = tipsContent)
        }
    } else ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = sheetBg,
        // Material 3 uses the sheet's content color to choose system bar icon contrast.
        contentColor = textColor,
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
        dragHandle = {
            Box(
                modifier = Modifier
                    .padding(top = 12.dp)
                    .width(40.dp)
                    .height(4.dp)
                    .clip(RoundedCornerShape(2.dp))
                    .background(dragHandleColor)
            )
        },
        tonalElevation = 0.dp
    ) {
        tipsContent()
    }
}

/**
 * A single numbered tip row.
 * Text wrapped in ** ** is rendered bold in the accent color.
 */
@Composable
private fun TipRow(index: Int, text: String, textColor: Color) {
    Row(
        verticalAlignment = Alignment.Top,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // Number badge
        Box(
            modifier = Modifier
                .size(24.dp)
                .clip(CircleShape)
                .background(AccentPurple.copy(alpha = 0.2f)),
            contentAlignment = Alignment.Center
        ) {
            Text(
                "$index",
                color = AccentPurple,
                fontSize = 12.sp,
                fontWeight = FontWeight.Bold
            )
        }

        // Tip text with bold parsing
        Text(
            text = parseBoldMarkdown(text, textColor),
            color = textColor.copy(alpha = 0.85f),
            fontSize = 14.sp,
            lineHeight = 20.sp,
            modifier = Modifier.weight(1f)
        )
    }
}

/**
 * Parses text with **bold** markers and returns an AnnotatedString
 * where bold segments are rendered in bold with the matching theme color.
 */
@Composable
private fun parseBoldMarkdown(text: String, boldColor: Color) = buildAnnotatedString {
    val regex = Regex("""\*\*(.+?)\*\*""")
    var lastIndex = 0

    regex.findAll(text).forEach { match ->
        // Append text before the match
        append(text.substring(lastIndex, match.range.first))
        // Append bold text
        withStyle(SpanStyle(fontWeight = FontWeight.Bold, color = boldColor)) {
            append(match.groupValues[1])
        }
        lastIndex = match.range.last + 1
    }
    // Append remaining text
    if (lastIndex < text.length) {
        append(text.substring(lastIndex))
    }
}
