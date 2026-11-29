package com.example.myapplication.pw27.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.slideInVertically
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.myapplication.pw27.release.BuildInfo
import com.example.myapplication.pw27.release.ReadinessItem
import com.example.myapplication.pw27.release.SmokeResult
import com.example.myapplication.pw27.viewmodel.ReleaseUiState
import com.example.myapplication.pw27.viewmodel.ReleaseViewModel
import com.example.myapplication.ui.common.AdaptivePanels
import com.example.myapplication.ui.common.InfoRow
import com.example.myapplication.ui.common.MessageBanner
import com.example.myapplication.ui.common.ScreenTitle
import com.example.myapplication.ui.common.SectionCard
import com.example.myapplication.ui.common.StatusBadge
import com.example.myapplication.ui.common.Tone
import com.example.myapplication.ui.common.formatBytes

/** Екран ПЗ 27: параметри встановленої збірки, готовність до Google Play і самоперевірка функцій. */
@Composable
fun ReleaseScreen(viewModel: ReleaseViewModel = viewModel()) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    AdaptivePanels(
        main = {
            ScreenTitle("Реліз", "Збірка, підпис, оптимізація та перевірка роботи")
            state.build?.let { BuildCard(it) }
            ReadinessCard(state.readiness)
        },
        side = { SmokeCard(state, viewModel::runSmokeTests) },
    )
}

@Composable
private fun BuildCard(b: BuildInfo) {
    SectionCard(title = "Встановлена збірка", modifier = Modifier.testTag("build_card")) {
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            StatusBadge(b.flavor, if (b.flavor == "demo") Tone.WARN else Tone.GOOD)
            StatusBadge(b.buildType, if (b.buildType == "release") Tone.GOOD else Tone.WARN)
            StatusBadge(if (b.obfuscated) "R8" else "без R8", if (b.obfuscated) Tone.GOOD else Tone.NEUTRAL)
        }
        InfoRow("Пакет", b.applicationId)
        InfoRow("Версія", "${b.versionName} (${b.versionCode})")
        InfoRow("Розмір APK", formatBytes(b.apkBytes))
        InfoRow("Клас-маркер", b.probeClass.substringAfterLast('.').let { if (b.obfuscated) "${b.probeClass} (обфусковано)" else it })
        InfoRow("Встановлено через", b.installer)
        InfoRow("Пристрій", b.device)
        InfoRow("Система", b.android)
        HorizontalDivider()
        Text("Сертифікат підпису", style = MaterialTheme.typography.labelLarge)
        Text(b.certSubject, style = MaterialTheme.typography.bodySmall)
        Text("Дійсний до ${b.certValidTo}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(
            "SHA-256: ${b.certSha256}",
            style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace, fontSize = 10.sp),
            modifier = Modifier.testTag("cert_sha"),
        )
    }
}

@Composable
private fun ReadinessCard(items: List<ReadinessItem>) {
    SectionCard(title = "Готовність до публікації (${items.count { it.passed }}/${items.size})") {
        items.forEach { item ->
            Row(verticalAlignment = Alignment.Top, modifier = Modifier.fillMaxWidth()) {
                Text(if (item.passed) "✓" else "✗", color = if (item.passed) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error, fontWeight = FontWeight.Bold, modifier = Modifier.width(22.dp))
                Column(Modifier.weight(1f)) {
                    Text(item.title, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                    Text(item.detail, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
}

@Composable
private fun SmokeCard(state: ReleaseUiState, onRun: () -> Unit) {
    SectionCard(title = "Самоперевірка ключових функцій") {
        Text("Виконується всередині встановленого APK, тому виявляє помилки, які спричиняє R8 лише в release", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Button(onClick = onRun, enabled = !state.running, modifier = Modifier.testTag("btn_smoke")) { Text(if (state.results.isEmpty()) "Запустити перевірку" else "Повторити") }
        if (state.running) LinearProgressIndicator(progress = { state.results.size / state.total.toFloat() }, modifier = Modifier.fillMaxWidth())
        state.results.forEach { r -> ResultRow(r) }
        if (state.finished) {
            MessageBanner(
                "Пройдено ${state.passed} з ${state.total} за ${state.totalMillis} мс",
                if (state.passed == state.total) Tone.GOOD else Tone.BAD,
                Modifier.testTag("smoke_summary"),
            )
        }
    }
}

@Composable
private fun ResultRow(r: SmokeResult) {
    AnimatedVisibility(visible = true, enter = fadeIn() + slideInVertically()) {
        Row(Modifier.fillMaxWidth().padding(vertical = 2.dp), verticalAlignment = Alignment.Top) {
            Text(if (r.passed) "✓" else "✗", color = if (r.passed) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error, fontWeight = FontWeight.Bold, modifier = Modifier.width(22.dp))
            Column(Modifier.weight(1f)) {
                Text("${r.check.lesson} · ${r.check.title}", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                Text(r.detail, style = MaterialTheme.typography.labelSmall, color = if (r.passed) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.error)
            }
            Text("${r.millis} мс", style = MaterialTheme.typography.labelSmall)
        }
    }
}
