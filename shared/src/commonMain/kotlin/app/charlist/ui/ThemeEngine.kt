package app.charlist.ui

import androidx.compose.material3.*
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import app.charlist.model.*

object ThemeEngine {
    val defaults = listOf(ThemeDefinition("dark", "Тёмная"), ThemeDefinition("light", "Светлая", light = true,
        primary = "#675080", background = "#FAF8FD", surface = "#FFFFFF"))
    fun themes(preset: PresetDefinition?) = (preset?.layout?.themes.orEmpty() + defaults).distinctBy { it.id }
    fun theme(preset: PresetDefinition?, id: String) = themes(preset).find { it.id == id } ?: defaults.first()
    private fun color(value: String) = Color(0xFF000000L or value.removePrefix("#").toLong(16))
    fun colors(theme: ThemeDefinition): ColorScheme = (if (theme.light) lightColorScheme() else CharListColors).copy(
        primary = color(theme.primary), background = color(theme.background), surface = color(theme.surface))
    fun typography(theme: ThemeDefinition): Typography {
        val base = Typography()
        val family = when (theme.fontFamily) { "serif" -> FontFamily.Serif; "mono" -> FontFamily.Monospace; else -> FontFamily.SansSerif }
        fun androidx.compose.ui.text.TextStyle.scaled() = copy(fontSize = fontSize * theme.fontScale, lineHeight = lineHeight * theme.fontScale, fontFamily = family)
        return base.copy(bodyLarge = base.bodyLarge.scaled(), bodyMedium = base.bodyMedium.scaled(), bodySmall = base.bodySmall.scaled(),
            titleLarge = base.titleLarge.scaled(), titleMedium = base.titleMedium.scaled(), titleSmall = base.titleSmall.scaled())
    }
    fun icon(preset: PresetDefinition?, themeId: String, id: String): String = if (id.isBlank()) "" else
        theme(preset, themeId).icons[id] ?: mapOf("overview" to "◫", "sheet" to "☷", "dashboard" to "▶", "dice" to "⚄", "person" to "●")[id] ?: "•"
}
