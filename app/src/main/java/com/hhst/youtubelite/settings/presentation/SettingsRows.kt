package com.hhst.youtubelite.settings.presentation

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.toggleable
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.hhst.youtubelite.R
import com.hhst.youtubelite.extension.PreferenceKeys
import com.hhst.youtubelite.ui.design.AppText
import com.hhst.youtubelite.ui.design.DesignTokens

@Composable
internal fun SettingsGroup(label: String) {
    AppText(label, Modifier.padding(start = 16.dp, end = 16.dp, top = 20.dp, bottom = 8.dp),
        size = 14, line = 20, weight = FontWeight.Medium, color = DesignTokens.Secondary)
}

@Composable
internal fun SettingsToggle(
    title: String,
    summary: String,
    key: String,
    preferences: Map<String, Boolean>,
    onToggle: (String, Boolean) -> Unit,
) {
    val enabled = preferences[key] == true
    val haptic = com.hhst.youtubelite.ui.design.rememberHapticAction()
    Row(
        Modifier.fillMaxWidth().heightIn(min = 48.dp)
            .toggleable(value = enabled, role = Role.Switch) { haptic(); onToggle(key, it) }
            .testTag("settings-toggle-$key").padding(horizontal = 16.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        SettingsLabels(title, summary, Modifier.weight(1f))
        Spacer(Modifier.width(16.dp))
        com.hhst.youtubelite.ui.components.AppSwitch(enabled, onCheckedChange = null,
            modifier = Modifier.testTag("settings-toggle-state-$key"))
    }
}

@Composable
internal fun SettingsRow(
    title: String,
    summary: String? = null,
    value: String? = null,
    tag: String,
    onClick: (() -> Unit)? = null,
) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 48.dp)
            .then(if (onClick != null) Modifier.clickable(role = Role.Button, onClick = onClick) else Modifier)
            .testTag(tag).padding(horizontal = 16.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        SettingsLabels(title, summary, Modifier.weight(1f))
        if (value != null) {
            Spacer(Modifier.width(16.dp))
            AppText(value, size = 14, line = 20, color = DesignTokens.Secondary)
        }
    }
}

@Composable
internal fun SettingsLabels(title: String, summary: String?, modifier: Modifier = Modifier) {
    Column(modifier) {
        AppText(title, size = 16, line = 22)
        if (!summary.isNullOrBlank()) AppText(summary, size = 12, line = 18, color = DesignTokens.Secondary)
    }
}

internal val SUBTITLE_LANGUAGE_OPTIONS: List<Pair<String, String?>> = listOf(
    "auto" to null,
    "zh" to "中文 (Chinese)",
    "zh-Hans" to "中文（简体）",
    "zh-Hant" to "中文（繁體）",
    "en" to "English",
    "ja" to "日本語",
    "ko" to "한국어",
    "es" to "Español",
    "fr" to "Français",
    "de" to "Deutsch",
    "pt" to "Português",
    "ru" to "Русский",
)

@Composable
internal fun SubtitleLanguageSettingRow(
    selectedCode: String,
    onSelect: (String) -> Unit,
) {
    var showDialog by remember { mutableStateOf(false) }
    val autoLabel = stringResource(R.string.player_quality_auto)
    val currentLabel = SUBTITLE_LANGUAGE_OPTIONS.firstOrNull { it.first == selectedCode }
        ?.let { it.second ?: autoLabel }
        ?: selectedCode.ifBlank { autoLabel }
    SettingsRow(
        title = stringResource(R.string.preferred_subtitle_language),
        value = currentLabel,
        tag = "settings-row-${PreferenceKeys.PREFERRED_SUBTITLE_LANGUAGE}",
        onClick = { showDialog = true },
    )
    if (showDialog) {
        RadioDialog(
            title = stringResource(R.string.preferred_subtitle_language),
            options = SUBTITLE_LANGUAGE_OPTIONS.map { (code, label) ->
                (label ?: autoLabel) to (code == selectedCode)
            },
            tag = "subtitle-language-dialog",
            onSelect = { index ->
                onSelect(SUBTITLE_LANGUAGE_OPTIONS[index].first)
                showDialog = false
            },
            onDismiss = { showDialog = false },
        )
    }
}
