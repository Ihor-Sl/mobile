package com.example.myapplication.host

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.PrimaryScrollableTabRow
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.compose.ui.unit.dp
import com.example.myapplication.BuildConfig
import com.example.myapplication.pw21.ui.PowerFlowScreen
import com.example.myapplication.pw22.ui.JournalScreen
import com.example.myapplication.pw23.ui.DocumentsScreen
import com.example.myapplication.pw24.ui.ReportScreen
import com.example.myapplication.pw25.ui.AutonomyScreen
import com.example.myapplication.pw26.ui.ResourceMonitorScreen
import com.example.myapplication.pw27.ui.ReleaseScreen
import com.example.myapplication.ui.common.MessageBanner
import com.example.myapplication.ui.common.Tone

/**
 * Кореневий екран: вкладки практичних занять зверху та вміст обраного заняття під ними.
 * Сім вкладок не вміщуються в ширину телефона, тому рядок вкладок прокручується.
 * Обрана вкладка зберігається через rememberSaveable і не губиться при повороті екрана.
 */
@Composable
fun PracticeHost(initial: PracticeWork = PracticeWork.PW21) {
    var selected by rememberSaveable { mutableStateOf(initial) }

    Scaffold(
        // testTag доступні uiautomator як resource-id — для сценаріїв перевірки release-збірки (ПЗ 27)
        modifier = Modifier.fillMaxSize().semantics { testTagsAsResourceId = true },
        topBar = {
            Surface(color = MaterialTheme.colorScheme.surface, tonalElevation = 2.dp) {
                Column(Modifier.fillMaxWidth().statusBarsPadding()) {
                    PracticeTabs(selected = selected, onSelectedChange = { selected = it })
                    Text(
                        text = selected.title,
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp)
                    )
                    // ПЗ 27: демонстраційний варіант збірки (product flavor «demo») позначається банером
                    if (BuildConfig.DEMO) {
                        MessageBanner("Демонстраційна версія: PDF-звіти мають водяний знак", Tone.WARN, Modifier.padding(horizontal = 12.dp, vertical = 4.dp))
                    }
                }
            }
        }
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .padding(innerPadding)
                .consumeWindowInsets(innerPadding)
                // Форми не мають ховатися під клавіатурою
                .imePadding()
                .fillMaxSize()
        ) {
            // Відображаємо екран, що відповідає обраному практичному заняттю
            when (selected) {
                PracticeWork.PW21 -> PowerFlowScreen()
                PracticeWork.PW22 -> JournalScreen()
                PracticeWork.PW23 -> DocumentsScreen()
                PracticeWork.PW24 -> ReportScreen()
                PracticeWork.PW25 -> AutonomyScreen()
                PracticeWork.PW26 -> ResourceMonitorScreen()
                PracticeWork.PW27 -> ReleaseScreen()
            }
        }
    }
}

/** Прокручуваний рядок вкладок ПЗ 21 … ПЗ 27. */
@Composable
fun PracticeTabs(
    selected: PracticeWork,
    onSelectedChange: (PracticeWork) -> Unit,
    modifier: Modifier = Modifier,
) {
    PrimaryScrollableTabRow(
        selectedTabIndex = selected.ordinal,
        modifier = modifier.fillMaxWidth(),
        edgePadding = 8.dp,
    ) {
        PracticeWork.entries.forEach { item ->
            Tab(
                selected = item == selected,
                onClick = { onSelectedChange(item) },
                text = { Text(item.label) },
                modifier = Modifier.testTag("tab_${item.name}"),
            )
        }
    }
}
