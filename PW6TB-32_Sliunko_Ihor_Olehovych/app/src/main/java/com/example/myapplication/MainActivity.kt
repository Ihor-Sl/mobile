package com.example.myapplication

import android.graphics.Color
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.myapplication.core.AppServices
import com.example.myapplication.host.PracticeHost
import com.example.myapplication.ui.theme.AppearanceSettings
import com.example.myapplication.ui.theme.MyApplicationTheme
import com.example.myapplication.ui.theme.isDark

/**
 * Точка входу застосунку «Система аварійного електропостачання» (варіант 18).
 *
 * Практична робота №6 складається із семи занять (ПЗ 21 … ПЗ 27); кожне виконано на
 * просунутому рівні та винесено в окремий пакет pw21 … pw27. Тема (ПЗ 26) читається з DataStore
 * і застосовується до всього застосунку одразу після зміни налаштувань.
 */
class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val settings = AppServices.settings(this)
        setContent {
            val appearance by settings.appearance.collectAsStateWithLifecycle(initialValue = AppearanceSettings())
            val dark = appearance.isDark()
            // Колір значків статус-бару відповідає вибраній темі застосунку, а не системній
            LaunchedEffect(dark) {
                val style = SystemBarStyle.auto(Color.TRANSPARENT, Color.TRANSPARENT) { dark }
                enableEdgeToEdge(statusBarStyle = style, navigationBarStyle = style)
            }
            MyApplicationTheme(appearance) {
                PracticeHost()
            }
        }
    }
}
