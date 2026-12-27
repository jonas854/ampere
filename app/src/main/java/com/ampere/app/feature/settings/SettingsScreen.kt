package com.ampere.app.feature.settings

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.provider.Settings
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.ampere.app.BuildConfig
import com.ampere.app.R
import com.ampere.app.core.AppGraph
import com.ampere.app.core.battery.CalibrationMode
import com.ampere.app.core.battery.DiagnosticEntry
import com.ampere.app.core.battery.TelemetryDiagnostics
import com.ampere.app.core.data.AmpereSettings
import com.ampere.app.core.privileged.SelfGrantStage
import com.ampere.app.service.MonitorService
import com.ampere.app.ui.components.AmpereMonogram
import com.ampere.app.ui.components.GlassCard
import com.ampere.app.ui.components.SectionLabel
import com.ampere.app.ui.theme.AmpereText
import com.ampere.app.ui.theme.AmperePalette
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

@Composable
fun SettingsRoute(graph: AppGraph) {
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val settings by graph.prefs.settings.collectAsStateWithLifecycle(initialValue = AmpereSettings())
    val prefs = graph.prefs
    val privilegeState by graph.privilege.state.collectAsStateWithLifecycle()
    var selfGrants by remember { mutableStateOf(graph.privilege.selfGrantStates()) }
    var grantBusy by remember { mutableStateOf(false) }
    var grantMessage by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(Unit) {
        graph.privilege.refresh()
        selfGrants = graph.privilege.selfGrantStates()
    }
    // Returning from the Shizuku app (authorize there) or from system settings must
    // re-read the state; LaunchedEffect(Unit) alone kept showing the old "not
    // connected" even after the user had authorized everything.
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        scope.launch {
            graph.privilege.refresh()
            selfGrants = graph.privilege.selfGrantStates()
        }
    }
    val allSelfGranted = selfGrants.values.all { it }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .windowInsetsPadding(WindowInsets.systemBars)
            .padding(horizontal = 18.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            Spacer(Modifier.height(8.dp))
            Text(
                "Configurações",
                style = MaterialTheme.typography.headlineMedium,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onBackground,
            )
        }

        item {
            GlassCard {
                SectionLabel("Monitor ao vivo")
                Spacer(Modifier.height(4.dp))
                SettingSwitch(
                    "Mostrar notificação contínua",
                    "Uma leitura ao vivo de corrente, voltagem e temperatura na barra de notificações.",
                    settings.monitorEnabled,
                ) { on ->
                    scope.launch {
                        prefs.setMonitorEnabled(on)
                        if (on) MonitorService.start(context) else MonitorService.stop(context)
                    }
                }
                SettingSwitch(
                    "Somente enquanto carrega",
                    "Interrompe o serviço ao desconectar, sem consumir bateria.",
                    settings.monitorOnlyWhileCharging,
                ) { on -> scope.launch { prefs.setMonitorOnlyWhileCharging(on) } }
                SettingSlider(
                    title = "Taxa de atualização",
                    valueLabel = "${settings.sampleIntervalMs} ms",
                    value = settings.sampleIntervalMs.toFloat(),
                    range = 250f..5000f,
                    steps = 18,
                ) { v -> scope.launch { prefs.setSampleInterval(v.roundToInt()) } }
            }
        }

        item {
            GlassCard {
                SectionLabel("Alertas")
                Spacer(Modifier.height(4.dp))
                SettingSwitch(
                    "Carga completa",
                    "Avisa quando atingir 100%.",
                    settings.alertOnFull,
                ) { on -> scope.launch { prefs.setAlertOnFull(on) } }

                SettingSwitch(
                    "Alarme de limite de carga",
                    "Alerta em um nível definido. O Ampere não consegue parar o carregador — " +
                        "nenhum app Android consegue — então é um lembrete para desconectar.",
                    settings.chargeLimitEnabled,
                ) { on -> scope.launch { prefs.setChargeLimitEnabled(on) } }
                if (settings.chargeLimitEnabled) {
                    SettingSlider(
                        title = "Limite",
                        valueLabel = "${settings.chargeLimitPercent}%",
                        value = settings.chargeLimitPercent.toFloat(),
                        range = 50f..100f,
                        steps = 9,
                    ) { v -> scope.launch { prefs.setChargeLimitPercent(v.roundToInt()) } }
                }

                SettingSwitch(
                    "Superaquecimento",
                    "Avisa quando a bateria ficar perigosamente quente.",
                    settings.alertOnOverheat,
                ) { on -> scope.launch { prefs.setAlertOnOverheat(on) } }
                if (settings.alertOnOverheat) {
                    SettingSlider(
                        title = "Limiar",
                        valueLabel = "${settings.overheatThresholdC} °C",
                        value = settings.overheatThresholdC.toFloat(),
                        range = 35f..60f,
                        steps = 24,
                    ) { v -> scope.launch { prefs.setOverheatThreshold(v.roundToInt()) } }
                }

                SettingSwitch(
                    "Bateria fraca",
                    "Avisa antes de a bateria acabar.",
                    settings.alertOnLowBattery,
                ) { on -> scope.launch { prefs.setAlertOnLowBattery(on) } }
                if (settings.alertOnLowBattery) {
                    SettingSlider(
                        title = "Avisar em",
                        valueLabel = "${settings.lowBatteryPercent}%",
                        value = settings.lowBatteryPercent.toFloat(),
                        range = 5f..50f,
                        steps = 8,
                    ) { v -> scope.launch { prefs.setLowBatteryPercent(v.roundToInt()) } }
                }
            }
        }

        item {
            GlassCard {
                SectionLabel("Congelamento automático")
                Spacer(Modifier.height(4.dp))
                SettingSwitch(
                    "Congelar quando a tela estiver desligada",
                    "Para os apps selecionados depois que o celular fica ocioso por um tempo. " +
                        "Precisa do Shizuku (app opcional) e de um app escolhido na aba Apps.",
                    settings.freezeOnScreenOff,
                ) { on -> scope.launch { prefs.setFreezeOnScreenOff(on) } }
                if (settings.freezeOnScreenOff) {
                    SettingSlider(
                        title = "Aguardar antes de congelar",
                        valueLabel = "${settings.freezeDelayMinutes} min",
                        value = settings.freezeDelayMinutes.toFloat(),
                        range = 0f..60f,
                        steps = 11,
                    ) { v -> scope.launch { prefs.setFreezeDelayMinutes(v.roundToInt()) } }
                    SettingSwitch(
                        "Retomar ao desbloquear",
                        "Traz esses apps de volta para você não encontrá-los mortos depois. " +
                            "Somente os apps que o Ampere congelou automaticamente são retomados.",
                        settings.unfreezeOnUnlock,
                    ) { on -> scope.launch { prefs.setUnfreezeOnUnlock(on) } }
                }
            }
        }

        item {
            GlassCard {
                SectionLabel("O que o Impulso faz")
                Spacer(Modifier.height(4.dp))
                SettingSwitch(
                    "Parar apps selecionados",
                    "O principal fator: apps em segundo plano param de disputar energia.",
                    settings.boostFreezesApps,
                ) { on -> scope.launch { prefs.setBoostFreezesApps(on) } }
                SettingSwitch(
                    "Restringir trabalho em segundo plano",
                    "Move esses apps para o grupo restrito de espera para o sistema " +
                        "parar de atribuir tarefas a eles. Precisa do Shizuku.",
                    settings.boostRestrictsBuckets,
                ) { on -> scope.launch { prefs.setBoostRestrictsBuckets(on) } }
                SettingSwitch(
                    "Ativar Economia de bateria",
                    "Desativado por padrão: também limita o app que você está realmente usando, " +
                        "o que as pessoas tendem a culpar no celular.",
                    settings.boostEnablesBatterySaver,
                ) { on -> scope.launch { prefs.setBoostEnablesBatterySaver(on) } }
            }
        }

        item {
            GlassCard {
                SectionLabel("Tela")
                Spacer(Modifier.height(4.dp))
                SettingSwitch(
                    "Fahrenheit",
                    "Mostrar a temperatura em °F em vez de °C.",
                    settings.useFahrenheit,
                ) { on -> scope.launch { prefs.setUseFahrenheit(on) } }
                SettingSwitch(
                    "Cores Material You",
                    "Repinta o app a partir do seu papel de parede. Desativado por padrão porque as " +
                        "cores de velocidade de carga fazem parte da leitura.",
                    settings.dynamicColor,
                ) { on -> scope.launch { prefs.setDynamicColor(on) } }
                SettingSwitch(
                    "Manter a tela ligada",
                    "Útil ao acompanhar uma carga, mas a própria tela consome energia.",
                    settings.keepScreenOn,
                ) { on -> scope.launch { prefs.setKeepScreenOn(on) } }
            }
        }

        item {
            GlassCard {
                SectionLabel("Permissões e acesso")
                Spacer(Modifier.height(4.dp))
                ActionRow(
                    title = if (allSelfGranted) "Permissões únicas: concedidas"
                    else "Conceder permissões via Shizuku",
                    subtitle = grantMessage ?: if (allSelfGranted) {
                        "DUMP, Acesso ao uso e Economia de bateria já estão concedidos ao Ampere. " +
                            "Permanecem após reinicializar, sem precisar de computador."
                    } else if (privilegeState.shizukuPermission) {
                        "Usa a identidade shell do Shizuku para conceder ao próprio Ampere " +
                            "DUMP, Acesso ao uso e Economia de bateria — sem computador, uma vez só."
                    } else {
                        "Requer o Shizuku ativo e o Ampere autorizado nele (abaixo). Como alternativa, " +
                            "conceda pelo computador com os comandos em Histórico."
                    },
                    trailing = when {
                        grantBusy -> "…"
                        allSelfGranted -> "OK"
                        else -> "Conceder"
                    },
                ) {
                    if (!grantBusy && !allSelfGranted) {
                        grantBusy = true
                        grantMessage = "Pedindo ao Shizuku…"
                        scope.launch {
                            val result = graph.privilege.grantSelfViaShizuku()
                            selfGrants = graph.privilege.selfGrantStates()
                            grantBusy = false
                            val granted = result.perPermission.filterValues { it }.keys
                            val missing = result.perPermission.filterValues { !it }.keys
                            grantMessage = when (result.stage) {
                                SelfGrantStage.OK ->
                                    "Concedido: DUMP, Acesso ao uso e Economia de bateria. " +
                                        "Se algo não atualizar na hora, reabra o app."
                                SelfGrantStage.PARTIAL ->
                                    "Concedido agora: ${granted.joinToString { shortPermission(it) }}. " +
                                        "Faltou: ${missing.joinToString { shortPermission(it) }} " +
                                        "(veja o log AmpereShizuku)."
                                SelfGrantStage.NOT_RUNNING ->
                                    "O Shizuku não está em execução neste aparelho. Abra o app " +
                                        "Shizuku, inicie o serviço e tente de novo — ou use os " +
                                        "comandos via computador no Histórico."
                                SelfGrantStage.NOT_AUTHORIZED ->
                                    "O Ampere não está autorizado no Shizuku. Autorize na caixa " +
                                        "de diálogo do Shizuku (ou na lista de apps dele) e tente de novo."
                                SelfGrantStage.CONNECT_FAILED ->
                                    "O Shizuku está ativo, mas o Ampere não conseguiu conectar no " +
                                        "serviço dele. Feche e abra o Ampere e tente de novo. " +
                                        "Se repetir, envie o log: adb logcat -s AmpereShizuku"
                                SelfGrantStage.GRANT_FAILED ->
                                    "O Shizuku executou, mas o Android recusou as concessões " +
                                        "(veja o log AmpereShizuku) — ou use os comandos via computador."
                            }
                        }
                    }
                }
                ActionRow(
                    "Economia de bateria sem Shizuku",
                    "Alternativa via computador (toque para copiar): $SECURE_SETTINGS_GRANT",
                ) {
                    context.getSystemService(ClipboardManager::class.java)
                        ?.setPrimaryClip(ClipData.newPlainText("adb command", SECURE_SETTINGS_GRANT))
                }
                ActionRow(
                    "Shizuku (opcional)",
                    "Não é necessário para nada exceto Pausar, Desativar e restringir " +
                        "o trabalho em segundo plano — o Android reserva isso para ferramentas do sistema. Todo o resto " +
                        "no Ampere funciona sem ele.",
                ) { graph.privilege.openShizuku() }
                ActionRow(
                    "Acesso ao uso",
                    "Permite que o Ampere ordene os apps por quanto você realmente os usa.",
                ) {
                    runCatching {
                        context.startActivity(
                            Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS)
                                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                        )
                    }
                }
                ActionRow(
                    "Otimização de bateria",
                    "Isente o Ampere para o Android não encerrar o monitor ao vivo.",
                ) {
                    runCatching {
                        context.startActivity(
                            Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)
                                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                        )
                    }
                }
                ActionRow(
                    "Notificações",
                    "Necessário para a leitura ao vivo e todos os alertas.",
                ) {
                    runCatching {
                        context.startActivity(
                            Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                                .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
                                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                        )
                    }
                }
            }
        }

        item {
            GlassCard {
                SectionLabel("Capacidade da bateria")
                Spacer(Modifier.height(4.dp))
                Text(
                    "Necessário para a porcentagem decimal da bateria. Seu celular pode informar o nível " +
                        "somente como número inteiro, então o Ampere posiciona você dentro da " +
                        "porcentagem atual a partir do contador de carga (quando disponível) ou " +
                        "medindo quanto de carga passou — o que exige saber o tamanho da bateria.\n\n" +
                        "Insira o valor da ficha técnica do seu celular ou deixe em " +
                        "Automático e o Ampere calcula a partir de quanta carga passa " +
                        "entre dois passos de porcentagem inteira.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                SettingSlider(
                    title = "Capacidade",
                    valueLabel = if (settings.batteryCapacityMah <= 0) {
                        val learned = settings.learnedCapacityMah
                        if (learned > 0f) "Automático (${learned.roundToInt()} mAh)" else "Automático"
                    } else {
                        "${settings.batteryCapacityMah} mAh"
                    },
                    value = settings.batteryCapacityMah.toFloat(),
                    range = 0f..8000f,
                    steps = 79,
                ) { v ->
                    val mah = v.roundToInt().let { if (it < 500) 0 else it }
                    scope.launch { prefs.setBatteryCapacity(mah) }
                }
            }
        }

        item {
            GlassCard {
                SectionLabel("Calibração de corrente")
                Spacer(Modifier.height(4.dp))
                Text(
                    "O Android documenta o sensor de corrente como microamperes, positivo enquanto " +
                        "carrega, mas muitos fabricantes invertem o sinal ou " +
                        "informam miliampères. O Ampere descobre qual é observando leituras " +
                        "cuja direção ele já conhece. Corrija aqui se a " +
                        "leitura parecer errada.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(8.dp))
                CalibrationMode.entries.forEach { mode ->
                    ChoiceRow(
                        label = mode.readable(),
                        selected = settings.calibrationMode == mode,
                    ) { scope.launch { prefs.setCalibrationMode(mode) } }
                }
                Spacer(Modifier.height(6.dp))
                Text(
                    "Detectado: " + describeCalibration(settings),
                    style = AmpereText.caption,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }

        item { DataSourcesCard() }

        item {
            GlassCard {
                SectionLabel("Dados")
                Spacer(Modifier.height(4.dp))
                ActionRow("Limpar histórico", "Exclui todas as amostras e sessões registradas.") {
                    scope.launch { graph.history.clearAll() }
                }
            }
        }

        item {
            GlassCard {
                SectionLabel("Sobre")
                Spacer(Modifier.height(8.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    AmpereMonogram(size = 44.dp)
                    Spacer(Modifier.width(12.dp))
                    Column {
                        Text(
                            stringResource(R.string.app_name),
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                        Text(
                            "Versão ${BuildConfig.VERSION_NAME}",
                            style = AmpereText.caption,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                Spacer(Modifier.height(10.dp))
                Text(
                    "As leituras vêm da API de bateria do Android e, quando o kernel " +
                        "permite, diretamente de /sys/class/power_supply — é assim que " +
                        "o Ampere mostra a voltagem do carregador e o USB PD negociado ou " +
                        "o perfil Quick Charge. O que um aparelho não informa é mostrado " +
                        "como um traço, em vez de um zero inventado.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }

        item { Spacer(Modifier.height(100.dp)) }
    }
}

/**
 * What this specific phone is willing to report.
 *
 * Battery data availability differs enormously between manufacturers and fails silently —
 * Xiaomi's HyperOS, for instance, denies `/sys/class/power_supply` to every app including
 * the shell user, which alone removes charger voltage, USB PD detection, cycle count and
 * design capacity. Without this card the user just sees dashes and assumes the app is
 * broken.
 */
@Composable
private fun DataSourcesCard() {
    val context = LocalContext.current
    val colors = AmperePalette.colors
    var expanded by rememberSaveable { mutableStateOf(false) }

    val entries by produceState(initialValue = emptyList<DiagnosticEntry>()) {
        value = withContext(Dispatchers.IO) {
            runCatching { TelemetryDiagnostics(context).probe() }.getOrDefault(emptyList())
        }
    }

    GlassCard {
        Row(
            Modifier.fillMaxWidth().clickable { expanded = !expanded },
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                SectionLabel("Fontes de dados do aparelho")
                Spacer(Modifier.height(4.dp))
                val ok = entries.count { it.available }
                Text(
                    if (entries.isEmpty()) {
                        "Verificando…"
                    } else {
                        "$ok de ${entries.size} disponíveis neste aparelho. " +
                            "O que não está disponível aparece como um traço, não como um chute."
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Text(
                if (expanded) "Ocultar" else "Mostrar",
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.primary,
            )
        }

        if (expanded && entries.isNotEmpty()) {
            Spacer(Modifier.height(8.dp))
            entries.forEach { e ->
                Row(
                    Modifier.fillMaxWidth().padding(vertical = 4.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        e.name,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.weight(1f),
                    )
                    Text(
                        e.value ?: "unavailable",
                        style = AmpereText.caption,
                        color = if (e.available) colors.good else colors.danger,
                    )
                }
            }
        }
    }
}

@Composable
private fun SettingSwitch(
    title: String,
    subtitle: String,
    checked: Boolean,
    onChange: (Boolean) -> Unit,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .clickable { onChange(!checked) }
            .padding(vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                title,
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Text(
                subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Spacer(Modifier.width(10.dp))
        Switch(checked = checked, onCheckedChange = onChange)
    }
}

@Composable
private fun SettingSlider(
    title: String,
    valueLabel: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    steps: Int,
    onChange: (Float) -> Unit,
) {
    Column(Modifier.padding(vertical = 6.dp)) {
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                title,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                valueLabel,
                style = AmpereText.readoutSmall,
                color = MaterialTheme.colorScheme.primary,
            )
        }
        Slider(
            value = value.coerceIn(range.start, range.endInclusive),
            onValueChange = onChange,
            valueRange = range,
            steps = steps,
        )
    }
}

@Composable
private fun ActionRow(
    title: String,
    subtitle: String,
    trailing: String = "Abrir",
    onClick: () -> Unit,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                title,
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Text(
                subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Text(
            trailing,
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.primary,
        )
    }
}

@Composable
private fun ChoiceRow(label: String, selected: Boolean, onClick: () -> Unit) {
    val accent = MaterialTheme.colorScheme.primary
    Row(
        Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            if (selected) "●" else "○",
            color = if (selected) accent else MaterialTheme.colorScheme.outline,
        )
        Spacer(Modifier.width(10.dp))
        Text(
            label,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurface,
        )
    }
}

private fun CalibrationMode.readable(): String = when (this) {
    CalibrationMode.AUTO -> "Detectar automaticamente"
    CalibrationMode.MICRO_AMPS -> "Microamperes"
    CalibrationMode.MICRO_AMPS_INVERTED -> "Microamperes, sinal invertido"
    CalibrationMode.MILLI_AMPS -> "Miliamperes"
    CalibrationMode.MILLI_AMPS_INVERTED -> "Miliamperes, sinal invertido"
}

private fun describeCalibration(settings: AmpereSettings): String {
    val c = settings.calibration
    if (!c.confident) return "ainda aprendendo — conecte o carregador por alguns segundos"
    val units = if (c.milliAmpUnits) "milliamps" else "microamps"
    val sign = if (c.signFlipped) ", sinal invertido" else ""
    return "$units$sign"
}

private fun shortPermission(permission: String): String = when (permission) {
    "android.permission.DUMP" -> "DUMP"
    "android.permission.PACKAGE_USAGE_STATS" -> "Acesso ao uso"
    "android.permission.WRITE_SECURE_SETTINGS" -> "configurações seguras"
    else -> permission.substringAfterLast('.')
}

private const val SECURE_SETTINGS_GRANT =
    "adb shell pm grant com.ampere.app android.permission.WRITE_SECURE_SETTINGS"
