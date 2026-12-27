package com.autonion.automationcompanion.ui.components

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

@Composable
internal fun GettingStartedCard(
    inline: Boolean,
    isAIConnected: Boolean,
    onConnectAI: () -> Unit,
    onCreateAutomation: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier
) {
    AppPanel(modifier, tinted = true) {
        Row(
            Modifier.fillMaxWidth().heightIn(min = if (inline) 54.dp else 50.dp).padding(start = 15.dp, end = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            HomeIcon(HomeGlyph.Book, Modifier.size(30.dp))
            Text("Getting started", Modifier.weight(1f).semantics { heading() },
                fontSize = 15.sp, lineHeight = 20.sp, fontWeight = FontWeight.SemiBold, color = panels.ink)
            if (inline) GettingStartedActions(isAIConnected, onCreateAutomation, onConnectAI)
            IconButton(onClick = onDismiss) {
                Icon(Icons.Default.Close, "Dismiss getting started", Modifier.size(20.dp), tint = panels.sub)
            }
        }
        if (!inline) GettingStartedActions(isAIConnected, onCreateAutomation, onConnectAI,
            Modifier.fillMaxWidth().padding(start = 14.dp, end = 12.dp, bottom = 10.dp))
    }
}

@Composable
private fun GettingStartedActions(
    isAIConnected: Boolean,
    onCreateAutomation: () -> Unit,
    onConnectAI: () -> Unit,
    modifier: Modifier = Modifier
) {
    FlowRow(modifier, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        FilledTonalButton(
            onClick = onCreateAutomation,
            shape = RoundedCornerShape(14.dp),
            colors = ButtonDefaults.filledTonalButtonColors(
                containerColor = panels.soft.copy(alpha = .14f), contentColor = panels.soft
            ),
            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp)
        ) {
            Text("Record a gesture", fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.width(6.dp))
            Icon(Icons.AutoMirrored.Filled.ArrowForward, null, Modifier.size(16.dp))
        }
        if (!isAIConnected) {
            TextButton(
                onClick = onConnectAI,
                contentPadding = PaddingValues(horizontal = 4.dp, vertical = 8.dp)
            ) {
                Text("Set up AI (optional)", fontSize = 13.sp, color = panels.sub)
            }
        }
    }
}
