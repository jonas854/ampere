package com.ampere.app.feature.dashboard

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.ampere.app.core.AppGraph
import com.ampere.app.core.data.AmpereSettings
import com.ampere.app.core.model.BatterySnapshot
import com.ampere.app.core.model.ChargeProtocol
import com.ampere.app.core.model.ChargeSpeed
import com.ampere.app.core.model.ChargeStatus
import com.ampere.app.core.util.Fmt
import com.ampere.app.ui.components.AmpereMonogram
import com.ampere.app.ui.components.Badge
import com.ampere.app.ui.components.ChargeRing
import com.ampere.app.ui.components.DetailRow
import com.ampere.app.ui.components.GlassCard
import com.ampere.app.ui.components.SectionLabel
import com.ampere.app.ui.components.StatTile
import com.ampere.app.ui.theme.AmpereText
import com.ampere.app.ui.theme.AmperePalette
import kotlinx.coroutines.flow.Flow

@Composable
fun DashboardRoute(graph: AppGraph, settings: AmpereSettings) {
    val telemetry = graph.telemetry
    val flow: Flow<BatterySnapshot> = remember(telemetry, settings.sampleIntervalMs) {
        telemetry.stream(intervalMs = settings.sampleIntervalMs.toLong())
    }
    val snapshot by flow.collectAsStateWithLifecycle(initialValue = BatterySnapshot())
    DashboardScreen(snapshot, settings)
}

@Composable
fun DashboardScreen(snapshot: BatterySnapshot, settings: AmpereSettings = AmpereSettings()) {
    val colors = AmperePalette.colors
    val accent = speedColor(snapshot.speed, snapshot.status)

    Box(
        Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .background(
                Brush.verticalGradient(
                    listOf(accent.copy(alpha = if (colors.isDark) 0.13f else 0.07f), Color.Transparent),
                ),
            ),
    ) {
        Column(
            Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .windowInsetsPadding(WindowInsets.systemBars)
                .padding(horizontal = 18.dp),
        ) {
            Spacer(Modifier.height(8.dp))
            Header(snapshot, accent)
            Spacer(Modifier.height(10.dp))
            HeroRing(snapshot, accent)
            Spacer(Modifier.height(18.dp))
            LiveStats(snapshot, accent, settings)
            Spacer(Modifier.height(12.dp))
            ChargerCard(snapshot, accent)
            Spacer(Modifier.height(12.dp))
            HealthCard(snapshot)
            Spacer(Modifier.height(110.dp))
        }
    }
}

@Composable
private fun Header(snapshot: BatterySnapshot, accent: Color) {
    Row(
        Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            AmpereMonogram()
            Spacer(Modifier.width(10.dp))
            Column {
                Text(
                    "Ampere",
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onBackground,
                )
                Text(
                    statusLine(snapshot),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        Badge(snapshot.speed.label, accent)
    }
}

private fun statusLine(s: BatterySnapshot): String = when (s.status) {
    ChargeStatus.CHARGING -> "Carregando via ${s.plug.label.lowercase()}"
    ChargeStatus.FULL -> "Carga completa"
    ChargeStatus.NOT_CHARGING -> "Conectado, sem carregar"
    ChargeStatus.DISCHARGING -> "Na bateria"
    ChargeStatus.UNKNOWN -> "Lendo a bateria…"
}

@Composable
private fun HeroRing(snapshot: BatterySnapshot, accent: Color) {
    val level by animateFloatAsState(
        targetValue = snapshot.levelPercent / 100f,
        animationSpec = tween(900),
        label = "level",
    )
    val animatedAccent by animateColorAsState(accent, tween(700), label = "accent")

    val current = snapshot.currentMa
    val speedFraction = ((snapshot.inputPowerW ?: snapshot.batteryPowerW ?: 0f) / 45f)
        .coerceIn(0f, 1f)

    Box(
        Modifier.fillMaxWidth().aspectRatio(1.32f),
        contentAlignment = Alignment.TopCenter,
    ) {
        ChargeRing(
            level = level,
            accent = animatedAccent,
            animate = snapshot.isCharging,
            chargeSpeedFraction = speedFraction,
            modifier = Modifier
                .fillMaxWidth(0.86f)
                .aspectRatio(1f),
        ) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Row(verticalAlignment = Alignment.Bottom) {
                    Text(
                        text = Fmt.current(current, showSign = true) ?: "—",
                        style = AmpereText.hero,
                        color = MaterialTheme.colorScheme.onBackground,
                    )
                    Text(
                        text = Fmt.currentUnit(current),
                        style = AmpereText.unit,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(bottom = 14.dp, start = 4.dp),
                    )
                }
                Spacer(Modifier.height(2.dp))
                Text(
                    text = listOfNotNull(
                        Fmt.watts(snapshot.batteryPowerW)?.let { "$it W" },
                        buildString {
                            append(Fmt.level(snapshot.levelPrecise, snapshot.levelPercent))
                            append('%')
                            if (snapshot.levelIsEstimated) append(" (estimado)")
                        },
                    ).joinToString("  ·  "),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun LiveStats(snapshot: BatterySnapshot, accent: Color, settings: AmpereSettings) {
    val colors = AmperePalette.colors
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            StatTile(
                label = if (snapshot.levelIsEstimated) "Nível (estimado)" else "Nível da bateria",
                value = Fmt.level(snapshot.levelPrecise, snapshot.levelPercent),
                unit = "%",
                accent = accent,
                modifier = Modifier.weight(1f),
            )
            StatTile(
                label = "Saúde",
                value = snapshot.healthPercent?.toString(),
                unit = "%",
                accent = snapshot.healthPercent?.let { healthColor(it, colors) } ?: accent,
                modifier = Modifier.weight(1f),
            )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            StatTile(
                label = "Ampereagem",
                value = Fmt.volts(snapshot.voltageV),
                unit = "V",
                accent = accent,
                modifier = Modifier.weight(1f),
            )
            StatTile(
                label = "Temperatura",
                value = Fmt.temperature(snapshot.temperatureC, settings.useFahrenheit),
                unit = Fmt.temperatureUnit(settings.useFahrenheit),
                accent = tempColor(snapshot.temperatureC, colors),
                modifier = Modifier.weight(1f),
            )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            StatTile(
                label = "Potência da bateria",
                value = Fmt.watts(snapshot.batteryPowerW),
                unit = "W",
                accent = accent,
                modifier = Modifier.weight(1f),
            )
            StatTile(
                label = "Carga restante",
                value = Fmt.mah(snapshot.chargeCounterMah),
                unit = "mAh",
                accent = accent,
                modifier = Modifier.weight(1f),
            )
        }
    }
}

@Composable
private fun ChargerCard(snapshot: BatterySnapshot, accent: Color) {
    if (!snapshot.status.isCharging && snapshot.chargerAmpereageV == null) return

    GlassCard(accent = accent) {
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            SectionLabel("Carregador")
            if (snapshot.protocol != ChargeProtocol.UNKNOWN) {
                Badge(snapshot.protocol.label, accent)
            }
        }
        Spacer(Modifier.height(6.dp))
        DetailRow("Ampereagem de entrada", Fmt.volts(snapshot.chargerAmpereageV)?.let { "$it V" })
        DetailRow("Corrente de entrada", Fmt.current(snapshot.chargerCurrentMa)?.let {
            "$it ${Fmt.currentUnit(snapshot.chargerCurrentMa)}"
        })
        DetailRow(
            "Potência de entrada",
            Fmt.watts(snapshot.inputPowerW)?.let { "$it W" },
            valueColor = accent,
        )
        DetailRow("Fonte", snapshot.plug.label)
    }
}

@Composable
private fun HealthCard(snapshot: BatterySnapshot) {
    val colors = AmperePalette.colors
    GlassCard {
        SectionLabel("Saúde da bateria")
        Spacer(Modifier.height(6.dp))
        DetailRow(
            "Capacidade atual",
            Fmt.mah(snapshot.fullCapacityMah)?.let { "$it mAh" },
        )
        DetailRow(
            "Capacidade de projeto",
            Fmt.mah(snapshot.designCapacityMah)?.let { "$it mAh" },
        )
        DetailRow(
            "Saúde",
            snapshot.healthPercent?.let { "$it%" },
            valueColor = snapshot.healthPercent?.let { healthColor(it, colors) },
        )
        DetailRow("Ciclos de carga", snapshot.cycleCount?.toString())
        DetailRow("Condição", snapshot.health.label)
        DetailRow("Tecnologia", snapshot.technology)
    }
}

@Composable
private fun speedColor(speed: ChargeSpeed, status: ChargeStatus): Color {
    val c = AmperePalette.colors
    if (!status.isCharging) return c.drain
    return when (speed) {
        ChargeSpeed.NONE -> c.trickle
        ChargeSpeed.TRICKLE -> c.trickle
        ChargeSpeed.SLOW -> c.slow
        ChargeSpeed.NORMAL -> c.normal
        ChargeSpeed.FAST -> c.fast
        ChargeSpeed.ULTRA -> c.ultra
    }
}

private fun tempColor(celsius: Float?, c: com.ampere.app.ui.theme.AmpereColors): Color = when {
    celsius == null -> c.tempMild
    celsius < 15f -> c.tempCold
    celsius < 35f -> c.tempMild
    celsius < 41f -> c.tempWarm
    else -> c.tempHot
}

private fun healthColor(percent: Int, c: com.ampere.app.ui.theme.AmpereColors): Color = when {
    percent >= 85 -> c.good
    percent >= 70 -> c.warn
    else -> c.danger
}
