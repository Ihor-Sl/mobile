package ua.kpi.tv32.reservecontrol.feature.sites

import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import ua.kpi.tv32.reservecontrol.core.text.fixed
import ua.kpi.tv32.reservecontrol.core.text.fmt
import ua.kpi.tv32.reservecontrol.core.time.TimeText
import ua.kpi.tv32.reservecontrol.domain.model.ReserveUnit
import ua.kpi.tv32.reservecontrol.domain.model.UnitKind
import ua.kpi.tv32.reservecontrol.ui.common.CollectMessages
import ua.kpi.tv32.reservecontrol.ui.common.LocalSession
import ua.kpi.tv32.reservecontrol.ui.common.containerViewModel
import ua.kpi.tv32.reservecontrol.ui.components.AdaptivePanels
import ua.kpi.tv32.reservecontrol.ui.components.AppScreen
import ua.kpi.tv32.reservecontrol.ui.components.ConfirmDialog
import ua.kpi.tv32.reservecontrol.ui.components.EmptyState
import ua.kpi.tv32.reservecontrol.ui.components.InfoRow
import ua.kpi.tv32.reservecontrol.ui.components.LoadingBox
import ua.kpi.tv32.reservecontrol.ui.components.MetricTile
import ua.kpi.tv32.reservecontrol.ui.components.NavRow
import ua.kpi.tv32.reservecontrol.ui.components.SectionCard
import ua.kpi.tv32.reservecontrol.ui.components.StatusBadge
import ua.kpi.tv32.reservecontrol.ui.components.SwitchRow
import ua.kpi.tv32.reservecontrol.ui.components.Tone
import ua.kpi.tv32.reservecontrol.ui.components.colors
import ua.kpi.tv32.reservecontrol.ui.components.tone
import ua.kpi.tv32.reservecontrol.ui.icons.AppIcons

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SiteDetailsScreen(
    id: String,
    onBack: () -> Unit,
    onEdit: () -> Unit,
    onMonitor: () -> Unit,
    onUnit: (Long) -> Unit,
    onDocuments: () -> Unit,
    onAutonomy: () -> Unit,
    onNewEvent: () -> Unit,
    viewModel: SiteDetailsViewModel = containerViewModel { SiteDetailsViewModel(id, it.sites, it.telemetry, it.journal, it.attachments) },
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val canOperate = LocalSession.current?.role?.canOperate == true
    val context = LocalContext.current
    var confirmDelete by rememberSaveable { mutableStateOf(false) }
    var refuel by remember { mutableStateOf<ReserveUnit?>(null) }
    CollectMessages(viewModel)
    LaunchedEffect(state.deleted) { if (state.deleted) onBack() }

    val site = state.site
    AppScreen(
        title = site?.facility?.name ?: "Об'єкт",
        onBack = onBack,
        actions = {
            if (canOperate && site != null) {
                IconButton(onClick = onEdit, modifier = Modifier.testTag("edit_site")) { Icon(AppIcons.Edit, "Редагувати") }
                IconButton(onClick = { confirmDelete = true }) { Icon(AppIcons.Delete, "Видалити") }
            }
        },
    ) {
        if (state.loading) {
            LoadingBox()
            return@AppScreen
        }
        if (site == null) {
            EmptyState(AppIcons.Building, "Об'єкт не знайдено", "Можливо, його видалено")
            return@AppScreen
        }
        val f = site.facility
        val a = state.assessment ?: return@AppScreen
        AdaptivePanels(
            main = {
                SectionCard {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        StatusBadge(f.status.label, f.status.tone())
                        StatusBadge(f.type.label, Tone.NEUTRAL)
                        StatusBadge("Черга ${f.queue}", Tone.NEUTRAL)
                        if (f.pendingSync) StatusBadge("Не синхронізовано", Tone.WARN)
                    }
                    Text(f.description.ifBlank { "Опис не вказано" }, style = MaterialTheme.typography.bodyMedium)
                    InfoRow("Адреса", f.address)
                    InfoRow("Категорія", f.category.label)
                    InfoRow("Навантаження", "${f.totalLoadKw.fmt()} кВт (критичне ${f.criticalLoadKw.fmt()})")
                    InfoRow("Оновлено", TimeText.dateTime(f.updatedAt))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = onMonitor, modifier = Modifier.weight(1f).testTag("open_monitor")) { Text("Моніторинг") }
                        OutlinedButton(
                            onClick = {
                                val uri = Uri.parse(
                                    "geo:${f.location.latitude},${f.location.longitude}?q=${f.location.latitude},${f.location.longitude}(${Uri.encode(f.name)})"
                                )
                                try {
                                    context.startActivity(Intent(Intent.ACTION_VIEW, uri))
                                } catch (e: ActivityNotFoundException) {
                                    // На пристрої немає застосунку з мапами
                                }
                            },
                            modifier = Modifier.weight(1f),
                        ) { Text("Маршрут") }
                    }
                }
                SectionCard(title = "Готовність резерву", action = { StatusBadge(a.readiness.label, a.readiness.tone()) }) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        MetricTile("Автономність", TimeText.hours(a.totalHours), Modifier.weight(1f), a.readiness.tone())
                        MetricTile("Норматив", "${a.requiredHours.fixed(0)} год", Modifier.weight(1f))
                    }
                    val (_, color) = a.readiness.tone().colors()
                    LinearProgressIndicator(
                        progress = { (a.totalHours / a.requiredHours).coerceIn(0.0, 1.0).toFloat() },
                        color = color,
                        trackColor = MaterialTheme.colorScheme.surfaceVariant,
                        modifier = Modifier.fillMaxWidth().height(8.dp),
                    )
                    InfoRow("Від ДГУ", TimeText.hours(a.gensetHours))
                    InfoRow("Від АКБ", TimeText.hours(a.batteryHours))
                    InfoRow("Розрахункове навантаження", "${a.loadKw.fmt()} кВт")
                    if (a.fuelRateLph > 0) InfoRow("Витрата палива", "${a.fuelRateLph.fmt()} л/год")
                    SwitchRow("Лише критичні споживачі", state.criticalOnly, viewModel::setCriticalOnly)
                    HorizontalDivider()
                    a.recommendations.forEach { Text("• $it", style = MaterialTheme.typography.bodyMedium) }
                    TextButton(onClick = onAutonomy) { Text("Відкрити калькулятор") }
                }
            },
            side = {
                SectionCard(title = "Резервні джерела", action = {
                    if (canOperate) IconButton(
                        onClick = { onUnit(0) },
                        modifier = Modifier.size(32.dp).testTag("add_unit"),
                    ) { Icon(AppIcons.Add, "Додати джерело") }
                }) {
                    if (site.units.isEmpty()) Text("Джерела не додано", style = MaterialTheme.typography.bodyMedium)
                    site.units.forEachIndexed { i, unit ->
                        if (i > 0) HorizontalDivider()
                        UnitBlock(
                            unit,
                            canOperate,
                            onEdit = { onUnit(unit.id) },
                            onRefuel = { refuel = unit },
                            onDelete = { viewModel.deleteUnit(unit) },
                        )
                    }
                }
                SectionCard(title = "Матеріали та історія") {
                    NavRow(
                        AppIcons.Folder,
                        "Фото й документи",
                        if (state.attachments == 0) "Файлів немає" else "Файлів: ${state.attachments}",
                        onDocuments,
                        Modifier.testTag("open_documents"),
                    )
                    HorizontalDivider()
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("Останні відключення", style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
                        if (canOperate) TextButton(onClick = onNewEvent) { Text("Додати") }
                    }
                    if (state.events.isEmpty()) Text("Записів немає", style = MaterialTheme.typography.bodyMedium)
                    state.events.forEach { e ->
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Column(Modifier.weight(1f)) {
                                Text("${TimeText.dateTime(e.startedAt)} · ${e.cause.label}", style = MaterialTheme.typography.bodyMedium)
                                Text(
                                    "${e.durationMin} хв · ${e.source.label} · ${e.loadKw.fmt()} кВт",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            StatusBadge(e.status.label, e.status.tone())
                        }
                    }
                }
            },
        )
    }
    if (confirmDelete && site != null) {
        ConfirmDialog(
            "Видалити об'єкт?",
            "«${site.facility.name}» буде видалено разом із джерелами, журналом, телеметрією та файлами.",
            "Видалити", viewModel::delete, { confirmDelete = false },
        )
    }
    refuel?.let { unit ->
        RefuelDialog(unit, onConfirm = { viewModel.refuel(unit, it); refuel = null }, onDismiss = { refuel = null })
    }
}

@Composable
private fun UnitBlock(unit: ReserveUnit, canOperate: Boolean, onEdit: () -> Unit, onRefuel: () -> Unit, onDelete: () -> Unit) {
    Column(Modifier.padding(vertical = 4.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("${unit.kind.label} ${unit.inventory}", style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
            if (canOperate) {
                IconButton(onClick = onEdit) { Icon(AppIcons.Edit, "Редагувати ${unit.inventory}") }
                IconButton(onClick = onDelete) { Icon(AppIcons.Delete, "Видалити ${unit.inventory}") }
            }
        }
        InfoRow("Потужність", "${unit.ratedKw.fmt()} кВт")
        if (unit.kind == UnitKind.GENSET) {
            val share = if (unit.tankL > 0) unit.fuelL / unit.tankL else 0.0
            InfoRow("Паливо", "${unit.fuelL.fmt(0)} з ${unit.tankL.fmt(0)} л (${(share * 100).fixed(0)} %)")
            LinearProgressIndicator(
                progress = { share.toFloat() },
                trackColor = MaterialTheme.colorScheme.surfaceVariant,
                modifier = Modifier.fillMaxWidth(),
            )
            InfoRow("Витрата при 100 %", "${unit.fullLoadLph.fmt()} л/год")
            if (canOperate) TextButton(onClick = onRefuel, enabled = unit.fuelL < unit.tankL) { Text("Заправити") }
        } else {
            InfoRow("Заряд", "${unit.socPercent.fmt(0)} % з ${unit.batteryKwh.fmt()} кВт·год")
            LinearProgressIndicator(
                progress = { (unit.socPercent / 100).toFloat() },
                trackColor = MaterialTheme.colorScheme.surfaceVariant,
                modifier = Modifier.fillMaxWidth(),
            )
            InfoRow("ККД інвертора", "${unit.efficiencyPercent.fmt()} %")
        }
        if (unit.servicedAt > 0) InfoRow("Останнє ТО", TimeText.date(unit.servicedAt))
        if (unit.engineerEmail.isNotBlank()) InfoRow("Відповідальний", unit.engineerEmail)
    }
}

@Composable
private fun RefuelDialog(unit: ReserveUnit, onConfirm: (Double) -> Unit, onDismiss: () -> Unit) {
    val free = (unit.tankL - unit.fuelL).coerceAtLeast(0.0)
    var liters by rememberSaveable { mutableStateOf(free.fmt(0)) }
    val value = ua.kpi.tv32.reservecontrol.core.text.parseNumber(liters)
    val error = when {
        value == null || value <= 0 -> "Введіть додатне число"
        value > free + 0.5 -> "У баку вільно лише ${free.fmt(0)} л"
        else -> null
    }
    androidx.compose.material3.AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Заправити ${unit.inventory}") },
        text = { ua.kpi.tv32.reservecontrol.ui.components.NumberField("Обсяг палива", liters, { liters = it }, unit = "л", error = error) },
        confirmButton = { TextButton(onClick = { onConfirm(value!!) }, enabled = error == null) { Text("Заправити") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Скасувати") } },
    )
}
