package com.keyvee.pianocoach.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.Info
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.keyvee.pianocoach.BuildConfig
import com.keyvee.pianocoach.data.AppDataLayer
import com.keyvee.pianocoach.data.AppSettings
import com.keyvee.pianocoach.di.LocalAppContainer
import java.util.Locale
import kotlin.math.roundToInt

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val container = LocalAppContainer.current
    val dataLayer = container?.dataLayer ?: remember(context.applicationContext) {
        AppDataLayer.getInstance(context)
    }
    val settingsViewModel: SettingsViewModel = viewModel(
        factory = SettingsViewModel.Factory(dataLayer.settingsRepository)
    )
    SettingsScreen(viewModel = settingsViewModel, onBack = onBack)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SettingsScreen(
    viewModel: SettingsViewModel,
    onBack: () -> Unit,
    isDebugBuild: Boolean = BuildConfig.DEBUG
) {
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    var aboutTapCount by rememberSaveable { mutableIntStateOf(0) }
    var unlockMessage by remember { mutableStateOf<String?>(null) }
    val showDeveloperTools = isDebugBuild || settings.labModeEnabled

    fun enableDeveloperTools() {
        aboutTapCount = 0
        unlockMessage = "Developer tools enabled."
        if (!settings.labModeEnabled) {
            viewModel.setLabModeEnabled(true)
        }
    }

    fun registerAboutTap() {
        aboutTapCount += 1
        if (aboutTapCount >= ABOUT_UNLOCK_TAPS) {
            enableDeveloperTools()
        } else {
            unlockMessage = null
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Settings") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = "Back"
                        )
                    }
                }
            )
        }
    ) { padding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .testTag("settings_list"),
            contentPadding = PaddingValues(horizontal = 20.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            item {
                SettingsIntro()
            }

            item { SectionTitle("Practice") }
            item {
                SettingsSliderCard(
                    title = "Input gain",
                    valueLabel = String.format(
                        Locale.getDefault(),
                        "%.1fx",
                        settings.inputGain
                    ),
                    description = "Boost quiet microphones. Applied to new practice and lab runs.",
                    value = settings.inputGain,
                    onValueChange = viewModel::previewInputGain,
                    onValueChangeFinished = viewModel::commitInputGain,
                    range = AppSettings.MIN_INPUT_GAIN..AppSettings.MAX_INPUT_GAIN,
                    steps = 29,
                    testTag = "settings_input_gain"
                )
            }
            item {
                SettingsSliderCard(
                    title = "Fall speed",
                    valueLabel = "${settings.fallSpeedMs} ms",
                    description = "How long a note takes to reach the keyboard.",
                    value = settings.fallSpeedMs.toFloat(),
                    onValueChange = { viewModel.previewFallSpeedMs(it.roundToInt()) },
                    onValueChangeFinished = viewModel::commitFallSpeedMs,
                    range = AppSettings.MIN_FALL_SPEED_MS.toFloat()..
                        AppSettings.MAX_FALL_SPEED_MS.toFloat(),
                    steps = 19,
                    testTag = "settings_fall_speed"
                )
            }
            item {
                SettingsToggleCard(
                    title = "Show note names",
                    description = "Show note names on the keyboard and falling notes.",
                    checked = settings.showNoteNames,
                    onCheckedChange = viewModel::setShowNoteNames,
                    testTag = "settings_show_note_names"
                )
            }

            item { SectionTitle("Detection") }
            item {
                SettingsSliderCard(
                    title = "Note threshold (T_NOTE)",
                    valueLabel = String.format(
                        Locale.getDefault(),
                        "%.1f dB",
                        settings.noteThresholdDb
                    ),
                    description = "Higher values reject more room noise but may miss soft notes.",
                    value = settings.noteThresholdDb,
                    onValueChange = viewModel::previewNoteThresholdDb,
                    onValueChangeFinished = viewModel::commitNoteThresholdDb,
                    range = AppSettings.MIN_NOTE_THRESHOLD_DB..
                        AppSettings.MAX_NOTE_THRESHOLD_DB,
                    steps = 23,
                    testTag = "settings_note_threshold"
                )
            }
            if (showDeveloperTools) {
                item {
                    SettingsToggleCard(
                        title = "Lab / test mode",
                        description = "Show developer tools for microphone checks and labeled exports.",
                        checked = settings.labModeEnabled,
                        onCheckedChange = viewModel::setLabModeEnabled,
                        leadingIcon = true,
                        testTag = "settings_lab_mode"
                    )
                }
            }

            item { SectionTitle("About") }
            item {
                Card(
                    modifier = Modifier
                        .fillMaxWidth()
                        .widthIn(max = 720.dp)
                        .pointerInput(isDebugBuild, settings.labModeEnabled) {
                            detectTapGestures(
                                onTap = { registerAboutTap() },
                                onLongPress = { enableDeveloperTools() }
                            )
                        }
                        .testTag("settings_about"),
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.surfaceContainer
                    )
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            text = "Piano Coach ${BuildConfig.VERSION_NAME}",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.testTag("settings_about_version")
                        )
                        Text(
                            text = "Offline piano practice with on-device audio processing.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        HorizontalDivider()
                        Text(
                            text = "No INTERNET permission. Normal practice audio is processed " +
                                "in memory and discarded; audio is recorded only when explicitly " +
                                "enabled in Lab mode.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        if (!isDebugBuild) {
                            Text(
                                text = when {
                                    settings.labModeEnabled -> "Developer tools enabled."
                                    unlockMessage != null -> unlockMessage.orEmpty()
                                    aboutTapCount in 1 until ABOUT_UNLOCK_TAPS ->
                                        "${ABOUT_UNLOCK_TAPS - aboutTapCount} more taps to " +
                                            "enable developer tools."
                                    else -> "Keyvee 1.0"
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.testTag("settings_about_status")
                            )
                        }
                    }
                }
            }
        }
    }
}

private const val ABOUT_UNLOCK_TAPS = 7

@Composable
private fun SettingsIntro() {
    Surface(
        color = MaterialTheme.colorScheme.primaryContainer,
        contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
        shape = MaterialTheme.shapes.large
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.Top
        ) {
            Icon(
                imageVector = Icons.Filled.Info,
                contentDescription = null
            )
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    text = "Tune the app to your piano",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold
                )
                Text(
                    text = "Settings are stored on this device and apply to practice and lab runs.",
                    style = MaterialTheme.typography.bodyMedium
                )
            }
        }
    }
}

@Composable
private fun SectionTitle(title: String) {
    Text(
        text = title.uppercase(),
        style = MaterialTheme.typography.labelMedium,
        color = MaterialTheme.colorScheme.primary,
        fontWeight = FontWeight.Bold,
        modifier = Modifier.padding(top = 8.dp, start = 4.dp)
    )
}

@Composable
private fun SettingsSliderCard(
    title: String,
    valueLabel: String,
    description: String,
    value: Float,
    onValueChange: (Float) -> Unit,
    onValueChangeFinished: () -> Unit,
    range: ClosedFloatingPointRange<Float>,
    steps: Int,
    testTag: String
) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .widthIn(max = 720.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainer
        )
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold
                )
                Text(
                    text = valueLabel,
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.primary
                )
            }
            Text(
                text = description,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Slider(
                value = value.coerceIn(range.start, range.endInclusive),
                onValueChange = onValueChange,
                onValueChangeFinished = onValueChangeFinished,
                valueRange = range,
                steps = steps,
                modifier = Modifier.testTag(testTag)
            )
        }
    }
}

@Composable
private fun SettingsToggleCard(
    title: String,
    description: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    testTag: String,
    leadingIcon: Boolean = false
) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .widthIn(max = 720.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainer
        )
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 14.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (leadingIcon) {
                Icon(
                    imageVector = Icons.Filled.Build,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary
                )
            }
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold
                )
                Text(
                    text = description,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Switch(
                checked = checked,
                onCheckedChange = onCheckedChange,
                modifier = Modifier.testTag(testTag)
            )
        }
    }
}
