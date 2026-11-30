package ua.kpi.tv32.reservecontrol.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import ua.kpi.tv32.reservecontrol.domain.calc.Coverage
import ua.kpi.tv32.reservecontrol.domain.calc.Quality
import ua.kpi.tv32.reservecontrol.domain.calc.ResourceLevel
import ua.kpi.tv32.reservecontrol.domain.model.AlarmLevel
import ua.kpi.tv32.reservecontrol.domain.model.AlertCategory
import ua.kpi.tv32.reservecontrol.domain.model.OutageStatus
import ua.kpi.tv32.reservecontrol.domain.model.PowerStatus
import ua.kpi.tv32.reservecontrol.domain.model.Readiness
import ua.kpi.tv32.reservecontrol.domain.sensor.SensorLevel
import ua.kpi.tv32.reservecontrol.ui.icons.AppIcons
import ua.kpi.tv32.reservecontrol.ui.theme.LocalDarkTheme

/** Рівень стану, спільний для всіх екранів. */
enum class Tone { GOOD, WARN, BAD, NEUTRAL }

/** Кольори рівня (фон, текст) для світлої й темної теми. */
@Composable
fun Tone.colors(): Pair<Color, Color> {
    val dark = LocalDarkTheme.current
    return when (this) {
        Tone.GOOD -> if (dark) Color(0xFF1E3A26) to Color(0xFFA6DDB1) else Color(0xFFD7F2DD) to Color(0xFF1B5E20)
        Tone.WARN -> if (dark) Color(0xFF4A3500) to Color(0xFFFFD98A) else Color(0xFFFFEFC7) to Color(0xFF7A4F00)
        Tone.BAD -> if (dark) Color(0xFF5C1512) to Color(0xFFFFB4AB) else Color(0xFFFFDAD6) to Color(0xFF93000A)
        Tone.NEUTRAL -> MaterialTheme.colorScheme.surfaceVariant to MaterialTheme.colorScheme.onSurfaceVariant
    }
}

fun Readiness.tone() = when (this) {
    Readiness.READY -> Tone.GOOD
    Readiness.LIMITED -> Tone.WARN
    Readiness.CRITICAL -> Tone.BAD
}

fun PowerStatus.tone() = when (this) {
    PowerStatus.GRID -> Tone.GOOD
    PowerStatus.RESERVE -> Tone.WARN
    PowerStatus.SERVICE -> Tone.NEUTRAL
    PowerStatus.FAULT -> Tone.BAD
}

fun AlarmLevel.tone() = when (this) {
    AlarmLevel.NORMAL -> Tone.GOOD
    AlarmLevel.WARNING -> Tone.WARN
    AlarmLevel.CRITICAL -> Tone.BAD
}

fun Coverage.tone() = when (this) {
    Coverage.SECURED -> Tone.GOOD
    Coverage.AT_RISK -> Tone.WARN
    Coverage.SHORTAGE -> Tone.BAD
}

fun OutageStatus.tone() = when (this) {
    OutageStatus.OK -> Tone.GOOD
    OutageStatus.DELAYED -> Tone.WARN
    OutageStatus.FAILED -> Tone.BAD
}

fun Quality.tone() = when (this) {
    Quality.GOOD -> Tone.GOOD
    Quality.WARN -> Tone.WARN
    Quality.BAD -> Tone.BAD
}

fun SensorLevel.tone() = when (this) {
    SensorLevel.UNKNOWN -> Tone.NEUTRAL
    SensorLevel.NORMAL -> Tone.GOOD
    SensorLevel.WARNING -> Tone.WARN
    SensorLevel.ALARM -> Tone.BAD
}

fun ResourceLevel.tone() = when (this) {
    ResourceLevel.OK -> Tone.GOOD
    ResourceLevel.WARN -> Tone.WARN
    ResourceLevel.CRITICAL -> Tone.BAD
}

fun AlertCategory.tone() = when (this) {
    AlertCategory.ALARM -> Tone.BAD
    AlertCategory.WARNING -> Tone.WARN
    AlertCategory.REMINDER -> Tone.NEUTRAL
}

/** Екран із верхньою панеллю; [onBack] = null — екран верхнього рівня. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AppScreen(
    title: String,
    modifier: Modifier = Modifier,
    onBack: (() -> Unit)? = null,
    actions: @Composable RowScope.() -> Unit = {},
    floatingAction: @Composable () -> Unit = {},
    content: @Composable () -> Unit,
) {
    Scaffold(
        modifier = modifier,
        topBar = {
            TopAppBar(
                title = { Text(title, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                navigationIcon = {
                    if (onBack != null) IconButton(onClick = onBack) { Icon(AppIcons.Back, "Назад") }
                },
                actions = actions,
            )
        },
        floatingActionButton = floatingAction,
    ) { padding -> Box(Modifier.padding(padding).fillMaxSize()) { content() } }
}

@Composable
fun StatusBadge(text: String, tone: Tone, modifier: Modifier = Modifier) {
    val (bg, fg) = tone.colors()
    Surface(color = bg, contentColor = fg, shape = RoundedCornerShape(50), modifier = modifier) {
        Text(
            text,
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
        )
    }
}

@Composable
fun SectionCard(
    modifier: Modifier = Modifier,
    title: String? = null,
    action: (@Composable () -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    Card(
        modifier = modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
    ) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (title != null) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        title,
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.weight(1f),
                    )
                    action?.invoke()
                }
            }
            content()
        }
    }
}

@Composable
fun MetricTile(
    label: String,
    value: String,
    modifier: Modifier = Modifier,
    tone: Tone = Tone.NEUTRAL,
    selected: Boolean = false,
    onClick: (() -> Unit)? = null,
) {
    val (bg, fg) = tone.colors()
    val container by animateColorAsState(if (selected) MaterialTheme.colorScheme.primaryContainer else bg, label = "tile")
    val content by animateColorAsState(if (selected) MaterialTheme.colorScheme.onPrimaryContainer else fg, label = "tileText")
    Card(
        modifier = modifier.then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier),
        colors = CardDefaults.cardColors(containerColor = container, contentColor = content),
    ) {
        Column(Modifier.padding(horizontal = 12.dp, vertical = 10.dp)) {
            Text(label, style = MaterialTheme.typography.labelMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
                value,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
fun InfoRow(label: String, value: String, modifier: Modifier = Modifier, valueColor: Color = Color.Unspecified) {
    Row(modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(
            label,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f),
        )
        Text(
            value,
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.Medium,
            color = valueColor,
            textAlign = TextAlign.End,
        )
    }
}

@Composable
fun MessageBanner(text: String, tone: Tone, modifier: Modifier = Modifier, action: (@Composable () -> Unit)? = null) {
    val (bg, fg) = tone.colors()
    Row(
        modifier.fillMaxWidth().background(bg, RoundedCornerShape(12.dp)).padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(text, color = fg, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
        action?.invoke()
    }
}

/** Порожній стан списку з поясненням і необов'язковою дією. */
@Composable
fun EmptyState(
    icon: ImageVector,
    title: String,
    text: String,
    modifier: Modifier = Modifier,
    actionLabel: String? = null,
    onAction: () -> Unit = {},
) {
    Column(
        modifier.fillMaxWidth().padding(32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Icon(icon, null, Modifier.size(48.dp), tint = MaterialTheme.colorScheme.outline)
        Text(title, style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center)
        Text(
            text,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
        if (actionLabel != null) {
            Spacer(Modifier.height(4.dp))
            Button(onClick = onAction) { Text(actionLabel) }
        }
    }
}

@Composable
fun LoadingBox(modifier: Modifier = Modifier, text: String? = null) {
    Column(
        modifier.fillMaxWidth().padding(32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        CircularProgressIndicator(Modifier.testTag("loading"))
        if (text != null) Text(text, style = MaterialTheme.typography.bodyMedium, textAlign = TextAlign.Center)
    }
}

@Composable
fun ConfirmDialog(title: String, text: String, confirmLabel: String, onConfirm: () -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = { Text(text) },
        confirmButton = { TextButton(onClick = { onConfirm(); onDismiss() }) { Text(confirmLabel) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Скасувати") } },
    )
}

@Composable
fun ScrollColumn(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    Column(
        modifier.verticalScroll(rememberScrollState()).padding(top = 4.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
        content = content,
    )
}

/** Одна колонка на вузькому екрані, дві — у ландшафті та на планшеті. */
@Composable
fun AdaptivePanels(
    modifier: Modifier = Modifier,
    breakpoint: Dp = 640.dp,
    main: @Composable ColumnScope.() -> Unit,
    side: @Composable ColumnScope.() -> Unit,
) {
    BoxWithConstraints(modifier.fillMaxSize()) {
        if (maxWidth >= breakpoint) {
            Row(Modifier.fillMaxSize().padding(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                ScrollColumn(Modifier.weight(1.1f)) { main() }
                ScrollColumn(Modifier.weight(1f)) { side() }
            }
        } else {
            ScrollColumn(Modifier.fillMaxSize().padding(horizontal = 12.dp)) {
                main()
                side()
            }
        }
    }
}

/** Рядок списку з переходом. */
@Composable
fun NavRow(icon: ImageVector, title: String, subtitle: String, onClick: () -> Unit, modifier: Modifier = Modifier) {
    Row(
        modifier.fillMaxWidth().clickable(onClick = onClick).padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Icon(icon, null, tint = MaterialTheme.colorScheme.primary)
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Icon(AppIcons.Chevron, null, tint = MaterialTheme.colorScheme.outline)
    }
}
