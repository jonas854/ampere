package com.ampere.app.feature

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import com.ampere.app.core.AppGraph
import com.ampere.app.core.data.AmpereSettings
import com.ampere.app.feature.boost.BoostRoute
import com.ampere.app.feature.dashboard.DashboardRoute
import com.ampere.app.feature.freezer.FreezerRoute
import com.ampere.app.feature.history.HistoryRoute
import com.ampere.app.feature.settings.SettingsRoute
import com.ampere.app.ui.components.AmpereIcons
import com.ampere.app.ui.theme.AmpereText
import com.ampere.app.ui.theme.AmperePalette

enum class AmpereTab(val label: String, val icon: ImageVector) {
    POWER("Energia", AmpereIcons.Bolt),
    HISTORY("Histórico", AmpereIcons.Pulse),
    BOOST("Impulso", AmpereIcons.Boost),
    APPS("Apps", AmpereIcons.Snowflake),
    SETTINGS("Configurações", AmpereIcons.Sliders),
}

/**
 * The app shell.
 *
 * Five flat destinations with no nesting, so a saved tab index carries the whole
 * navigation state and a NavHost would only add indirection.
 */
@Composable
fun AmpereRoot(
    graph: AppGraph,
    settings: AmpereSettings,
    initialTab: AmpereTab = AmpereTab.POWER,
    autoBoost: Boolean = false,
    /** Bumped on every incoming launch intent so a repeat tap still navigates. */
    navRequest: Int = 0,
) {
    var tab by rememberSaveable { mutableStateOf(initialTab) }

    LaunchedEffect(navRequest) {
        if (navRequest > 0) tab = initialTab
    }

    Box(
        Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background),
    ) {
        when (tab) {
            AmpereTab.POWER -> DashboardRoute(graph, settings)
            AmpereTab.HISTORY -> HistoryRoute(graph)
            AmpereTab.BOOST -> BoostRoute(graph, autoStart = autoBoost)
            AmpereTab.APPS -> FreezerRoute(graph)
            AmpereTab.SETTINGS -> SettingsRoute(graph)
        }

        AmpereBottomBar(
            selected = tab,
            onSelect = { tab = it },
            modifier = Modifier.align(Alignment.BottomCenter),
        )
    }
}

@Composable
private fun AmpereBottomBar(
    selected: AmpereTab,
    onSelect: (AmpereTab) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = AmperePalette.colors

    Box(
        modifier = modifier
            .fillMaxWidth()
            .background(
                Brush.verticalGradient(
                    listOf(
                        Color.Transparent,
                        MaterialTheme.colorScheme.background.copy(alpha = 0.85f),
                        MaterialTheme.colorScheme.background,
                    ),
                ),
            )
            .windowInsetsPadding(WindowInsets.navigationBars)
            .padding(horizontal = 14.dp, vertical = 10.dp),
    ) {
        Row(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(24.dp))
                .background(colors.glass)
                .padding(vertical = 6.dp),
            horizontalArrangement = Arrangement.SpaceEvenly,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            AmpereTab.entries.forEach { entry ->
                TabItem(
                    tab = entry,
                    selected = entry == selected,
                    onClick = { onSelect(entry) },
                )
            }
        }
    }
}

@Composable
private fun TabItem(tab: AmpereTab, selected: Boolean, onClick: () -> Unit) {
    val scale by animateFloatAsState(
        targetValue = if (selected) 1f else 0.9f,
        animationSpec = spring(dampingRatio = 0.55f),
        label = "tabScale",
    )
    val tint = if (selected) {
        MaterialTheme.colorScheme.primary
    } else {
        MaterialTheme.colorScheme.onSurfaceVariant
    }
    val interaction = remember { MutableInteractionSource() }

    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier
            .clip(RoundedCornerShape(16.dp))
            .clickable(
                interactionSource = interaction,
                indication = null,
                onClick = onClick,
            )
            .padding(horizontal = 12.dp, vertical = 6.dp),
    ) {
        Icon(
            imageVector = tab.icon,
            contentDescription = tab.label,
            tint = tint,
            modifier = Modifier
                .size(22.dp)
                .scale(scale)
                .alpha(if (selected) 1f else 0.75f),
        )
        Spacer(Modifier.height(3.dp))
        AnimatedVisibility(visible = selected, enter = fadeIn(), exit = fadeOut()) {
            Text(tab.label, style = AmpereText.caption, color = tint)
        }
    }
}
