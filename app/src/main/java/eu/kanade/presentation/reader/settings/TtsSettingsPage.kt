package eu.kanade.presentation.reader.settings

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.speech.tts.Voice
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.VolumeUp
import androidx.compose.material.icons.outlined.ChevronRight
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.window.Dialog
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import eu.kanade.tachiyomi.ui.reader.setting.ReaderPreferences
import eu.kanade.tachiyomi.ui.reader.setting.ReaderSettingsScreenModel
import eu.kanade.tachiyomi.ui.reader.tts.NovelTtsRuntime
import eu.kanade.tachiyomi.util.system.toast
import kotlinx.coroutines.launch
import tachiyomi.i18n.MR
import tachiyomi.i18n.aniyomi.AYMR
import tachiyomi.presentation.core.components.CheckboxItem
import tachiyomi.presentation.core.components.HeadingItem
import tachiyomi.presentation.core.components.RadioItem
import tachiyomi.presentation.core.components.SettingsChipRow
import tachiyomi.presentation.core.components.SettingsItemsPaddings
import tachiyomi.presentation.core.components.SliderItem
import tachiyomi.presentation.core.components.material.padding
import tachiyomi.presentation.core.i18n.stringResource
import tachiyomi.presentation.core.util.collectAsState
import java.util.Locale
import kotlin.math.roundToInt

// The slider is integer based, so speed and pitch are edited as percentages and stored as floats.
private const val RATE_MIN = 50
private const val RATE_MAX = 200
private const val RATE_STEP = 10

private val commonLanguageTags = listOf("en", "es", "fr", "de", "pt", "it", "ja", "ko", "zh", "ru")

/**
 * TTS tab of the novel reader settings. It is only shown while the module is installed and the
 * current viewer is a [eu.kanade.tachiyomi.ui.reader.viewer.text.TextViewer].
 */
@Composable
internal fun ColumnScope.TtsSettingsPage(
    screenModel: ReaderSettingsScreenModel,
    onReadFromViewport: () -> Unit,
    onStop: () -> Unit,
    onUninstallRequested: () -> Unit,
) {
    val preferences = screenModel.preferences
    val context = LocalContext.current
    val installed by preferences.novelTtsModuleInstalled().collectAsState()
    val engine by preferences.novelTtsEngine().collectAsState()
    val voice by preferences.novelTtsVoice().collectAsState()
    val language by preferences.novelTtsLanguage().collectAsState()
    val speed by preferences.novelTtsSpeed().collectAsState()
    val pitch by preferences.novelTtsPitch().collectAsState()
    val engineState = rememberTtsEngineState()
    val effectiveEngine = NovelTtsRuntime.preferredEngine(context, engine)
    val hayaiInstalled = remember(engineState.engines) {
        NovelTtsRuntime.isHayaiTtsInstalled(context)
    }
    val voxSherpaInstalled = remember(engineState.engines) {
        NovelTtsRuntime.isVoxSherpaInstalled(context)
    }
    val scope = rememberCoroutineScope()
    var installingHayai by remember { mutableStateOf(false) }
    val installHayai: () -> Unit = {
        if (!installingHayai) {
            installingHayai = true
            scope.launch {
                val apk = NovelTtsRuntime.downloadHayaiTts(context)
                if (apk == null || !NovelTtsRuntime.installHayaiTts(context, apk)) {
                    context.toast(AYMR.strings.novel_tts_download_failed)
                }
                installingHayai = false
            }
        }
    }
    var showVoiceDialog by remember { mutableStateOf(false) }

    HeadingItem(AYMR.strings.novel_tts_title)

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(
                horizontal = SettingsItemsPaddings.Horizontal,
                vertical = SettingsItemsPaddings.Vertical,
            ),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = stringResource(
                if (installed) AYMR.strings.novel_tts_module_installed else AYMR.strings.novel_tts_module_install,
            ),
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.weight(1f),
        )
        if (installed) {
            TextButton(onClick = onUninstallRequested) {
                Text(text = stringResource(AYMR.strings.novel_tts_module_uninstall))
            }
        }
    }

    if (!engineState.available) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(
                    horizontal = SettingsItemsPaddings.Horizontal,
                    vertical = SettingsItemsPaddings.Vertical,
                ),
            verticalArrangement = Arrangement.spacedBy(MaterialTheme.padding.small),
        ) {
            Text(
                text = stringResource(AYMR.strings.novel_tts_engine_unavailable),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
            )
            FlowRow(horizontalArrangement = Arrangement.spacedBy(MaterialTheme.padding.small)) {
                TextButton(onClick = { NovelTtsRuntime.openSystemTtsSettings(context) }) {
                    Text(text = stringResource(AYMR.strings.novel_tts_open_settings))
                }
                TextButton(onClick = installHayai, enabled = !installingHayai) {
                    Text(
                        text = stringResource(
                            if (installingHayai) {
                                AYMR.strings.novel_tts_downloading
                            } else {
                                AYMR.strings.novel_tts_install_hayaitts
                            },
                        ),
                    )
                }
            }
        }
    }

    SettingsChipRow(AYMR.strings.novel_tts_engine) {
        FilterChip(
            selected = effectiveEngine.isBlank(),
            onClick = {
                if (engine != NovelTtsRuntime.SYSTEM_ENGINE) {
                    preferences.novelTtsEngine().set(NovelTtsRuntime.SYSTEM_ENGINE)
                    // A voice belongs to one engine. Keeping a Hayai voice here made the next
                    // engine look like it had no language/voice at all.
                    preferences.novelTtsVoice().set("")
                    onStop()
                }
            },
            label = { Text(text = stringResource(AYMR.strings.novel_tts_engine_system)) },
        )
        engineState.engines.forEach { entry ->
            FilterChip(
                selected = effectiveEngine == entry.packageName,
                onClick = {
                    if (engine != entry.packageName) {
                        preferences.novelTtsEngine().set(entry.packageName)
                        preferences.novelTtsVoice().set("")
                        onStop()
                    }
                },
                label = { Text(text = entry.label) },
            )
        }
    }
    if (engine.isBlank() && effectiveEngine.isNotBlank()) {
        Text(
            text = stringResource(AYMR.strings.novel_tts_hayaitts_auto),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(
                horizontal = SettingsItemsPaddings.Horizontal,
                vertical = MaterialTheme.padding.small,
            ),
        )
    }
    Text(
        text = stringResource(AYMR.strings.novel_tts_engine_extension_hint),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(
            horizontal = SettingsItemsPaddings.Horizontal,
            vertical = MaterialTheme.padding.small,
        ),
    )
    FlowRow(
        modifier = Modifier.padding(horizontal = SettingsItemsPaddings.Horizontal),
        horizontalArrangement = Arrangement.spacedBy(MaterialTheme.padding.small),
    ) {
        if (!hayaiInstalled) {
            TextButton(onClick = installHayai, enabled = !installingHayai) {
                Text(
                    text = stringResource(
                        if (installingHayai) {
                            AYMR.strings.novel_tts_downloading
                        } else {
                            AYMR.strings.novel_tts_install_hayaitts
                        },
                    ),
                )
            }
        }
        TextButton(
            onClick = {
                if (voxSherpaInstalled) {
                    NovelTtsRuntime.openVoxSherpaModels(context)
                } else {
                    NovelTtsRuntime.openVoxSherpa(context)
                }
            },
        ) {
            Text(
                text = stringResource(
                    if (voxSherpaInstalled) {
                        AYMR.strings.novel_tts_voxsherpa_models
                    } else {
                        AYMR.strings.novel_tts_install_voxsherpa
                    },
                ),
            )
        }
    }

    val languageTags = remember { ttsLanguageTags() }
    val automaticLanguage = language.isBlank() || language == "auto"
    val selectedLanguage = remember(language) {
        if (language.isBlank() || language == "auto") null else Locale.forLanguageTag(language).language
    }
    SettingsChipRow(AYMR.strings.novel_tts_language) {
        FilterChip(
            selected = automaticLanguage,
            onClick = {
                preferences.novelTtsLanguage().set("auto")
                preferences.novelTtsVoice().set("")
            },
            label = { Text(text = stringResource(AYMR.strings.novel_tts_language_auto)) },
        )
        languageTags.forEach { tag ->
            val locale = remember(tag) { Locale.forLanguageTag(tag) }
            FilterChip(
                selected = selectedLanguage == locale.language,
                onClick = {
                    preferences.novelTtsLanguage().set(tag)
                    // A voice for the previous language is not valid for this one.
                    preferences.novelTtsVoice().set("")
                },
                label = { Text(text = locale.getDisplayLanguage()) },
            )
        }
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { showVoiceDialog = true }
            .padding(
                horizontal = SettingsItemsPaddings.Horizontal,
                vertical = SettingsItemsPaddings.Vertical,
            ),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(MaterialTheme.padding.small),
    ) {
        Text(
            text = stringResource(AYMR.strings.novel_tts_voice),
            style = MaterialTheme.typography.bodyMedium,
        )
        Text(
            text = voice.ifBlank { stringResource(AYMR.strings.novel_tts_voice_system) },
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.End,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        Icon(
            imageVector = Icons.Outlined.ChevronRight,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }

    SliderItem(
        value = (speed * 100).roundToInt().coerceIn(RATE_MIN, RATE_MAX),
        valueRange = RATE_MIN..RATE_MAX,
        steps = (RATE_MAX - RATE_MIN) / RATE_STEP - 1,
        label = stringResource(AYMR.strings.novel_tts_speed),
        valueText = formatRate(speed),
        onChange = { preferences.novelTtsSpeed().set(it / 100f) },
        pillColor = MaterialTheme.colorScheme.surfaceContainerHighest,
    )

    SliderItem(
        value = (pitch * 100).roundToInt().coerceIn(RATE_MIN, RATE_MAX),
        valueRange = RATE_MIN..RATE_MAX,
        steps = (RATE_MAX - RATE_MIN) / RATE_STEP - 1,
        label = stringResource(AYMR.strings.novel_tts_pitch),
        valueText = formatPitch(pitch),
        onChange = { preferences.novelTtsPitch().set(it / 100f) },
        pillColor = MaterialTheme.colorScheme.surfaceContainerHighest,
    )

    CheckboxItem(
        label = stringResource(AYMR.strings.novel_tts_highlight),
        pref = preferences.novelTtsHighlight(),
    )
    CheckboxItem(
        label = stringResource(AYMR.strings.novel_tts_auto_next),
        pref = preferences.novelTtsAutoNextChapter(),
    )
    CheckboxItem(
        label = stringResource(AYMR.strings.novel_tts_resume),
        pref = preferences.novelTtsResume(),
    )
    CheckboxItem(
        label = stringResource(AYMR.strings.novel_tts_background),
        pref = preferences.novelTtsBackgroundPlayback(),
    )

    FlowRow(
        modifier = Modifier
            .fillMaxWidth()
            .padding(
                horizontal = SettingsItemsPaddings.Horizontal,
                vertical = SettingsItemsPaddings.Vertical,
            ),
        horizontalArrangement = Arrangement.spacedBy(MaterialTheme.padding.small),
    ) {
        TextButton(onClick = onReadFromViewport) {
            Text(text = stringResource(AYMR.strings.novel_tts_read_viewport))
        }
        TextButton(onClick = onStop) {
            Text(text = stringResource(AYMR.strings.novel_tts_stop))
        }
    }

    if (showVoiceDialog) {
        TtsVoiceDialog(
            enginePackage = effectiveEngine,
            language = language,
            selectedVoice = voice,
            onSelectVoice = { preferences.novelTtsVoice().set(it) },
            onDismiss = { showVoiceDialog = false },
        )
    }
}

/** Install prompt shown from the novel reader when the TTS module isn't installed yet. */
@Composable
fun NovelTtsInstallDialog(
    preferences: ReaderPreferences,
    onDismissRequest: () -> Unit,
) {
    val context = LocalContext.current
    val engineState = rememberTtsEngineState()
    val scope = rememberCoroutineScope()
    var installingHayai by remember { mutableStateOf(false) }
    val installHayai: () -> Unit = {
        if (!installingHayai) {
            installingHayai = true
            scope.launch {
                val apk = NovelTtsRuntime.downloadHayaiTts(context)
                if (apk == null || !NovelTtsRuntime.installHayaiTts(context, apk)) {
                    context.toast(AYMR.strings.novel_tts_download_failed)
                }
                installingHayai = false
            }
        }
    }

    AlertDialog(
        onDismissRequest = onDismissRequest,
        icon = { Icon(imageVector = Icons.AutoMirrored.Outlined.VolumeUp, contentDescription = null) },
        title = { Text(text = stringResource(AYMR.strings.novel_tts_module_install)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(MaterialTheme.padding.small)) {
                Text(text = stringResource(AYMR.strings.novel_tts_module_summary))
                if (!engineState.available) {
                    Text(
                        text = stringResource(AYMR.strings.novel_tts_engine_unavailable),
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            }
        },
        confirmButton = {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(MaterialTheme.padding.small, Alignment.End),
            ) {
                TextButton(onClick = onDismissRequest) {
                    Text(text = stringResource(MR.strings.action_cancel))
                }
                if (engineState.available) {
                    TextButton(
                        onClick = {
                            NovelTtsRuntime.setInstalled(preferences, true)
                            context.toast(AYMR.strings.novel_tts_installed_toast)
                            onDismissRequest()
                        },
                    ) {
                        Text(text = stringResource(AYMR.strings.novel_tts_module_install))
                    }
                } else {
                    TextButton(onClick = installHayai, enabled = !installingHayai) {
                        Text(
                            text = stringResource(
                                if (installingHayai) {
                                    AYMR.strings.novel_tts_downloading
                                } else {
                                    AYMR.strings.novel_tts_install_hayaitts
                                },
                            ),
                        )
                    }
                    TextButton(onClick = { NovelTtsRuntime.openSystemTtsSettings(context) }) {
                        Text(text = stringResource(AYMR.strings.novel_tts_open_settings))
                    }
                }
            }
        },
    )
}

@Composable
private fun TtsVoiceDialog(
    enginePackage: String,
    language: String,
    selectedVoice: String,
    onSelectVoice: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val loader = remember(enginePackage, language) {
        TtsVoiceLoader(context.applicationContext, enginePackage, language)
    }
    DisposableEffect(loader) {
        onDispose { loader.release() }
    }
    val voices = remember(loader.voices, language) {
        if (language.isBlank() || language == "auto") {
            loader.voices
        } else {
            val languageCode = Locale.forLanguageTag(language).language
            loader.voices.filter { it.locale.language == languageCode }
        }
    }

    Dialog(onDismissRequest = onDismiss) {
        Surface(
            shape = MaterialTheme.shapes.extraLarge,
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
        ) {
            Column(
                modifier = Modifier
                    .verticalScroll(rememberScrollState())
                    .padding(MaterialTheme.padding.large),
                verticalArrangement = Arrangement.spacedBy(MaterialTheme.padding.small),
            ) {
                Text(
                    text = stringResource(AYMR.strings.novel_tts_voice),
                    style = MaterialTheme.typography.titleMedium,
                )
                RadioItem(
                    label = stringResource(AYMR.strings.novel_tts_voice_system),
                    selected = selectedVoice.isBlank(),
                    onClick = {
                        onSelectVoice("")
                        onDismiss()
                    },
                )
                voices.forEach { entry ->
                    RadioItem(
                        label = entry.name,
                        selected = selectedVoice == entry.name,
                        onClick = {
                            onSelectVoice(entry.name)
                            onDismiss()
                        },
                    )
                }
                if (NovelTtsRuntime.isHayaiTtsInstalled(context)) {
                    TextButton(
                        onClick = {
                            NovelTtsRuntime.openHayaiTtsVoices(context)
                            onDismiss()
                        },
                    ) {
                        Text(text = stringResource(AYMR.strings.novel_tts_hayaitts_voices))
                    }
                }
                TextButton(
                    onClick = onDismiss,
                    modifier = Modifier.align(Alignment.End),
                ) {
                    Text(text = stringResource(MR.strings.action_cancel))
                }
            }
        }
    }
}

private class TtsEngineState(
    val available: Boolean,
    val engines: List<NovelTtsRuntime.Engine>,
)

/** Engine availability can change while the user is in the system TTS settings, so re-check on resume. */
@Composable
private fun rememberTtsEngineState(): TtsEngineState {
    val context = LocalContext.current
    var state by remember {
        mutableStateOf(loadTtsEngineState(context))
    }
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                state = loadTtsEngineState(context)
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    return state
}

private fun loadTtsEngineState(context: Context): TtsEngineState = TtsEngineState(
    available = NovelTtsRuntime.isEngineAvailable(context),
    engines = NovelTtsRuntime.installedEngines(context),
)

/** Loads the voices of the selected engine once [TextToSpeech] finishes initialising. */
private class TtsVoiceLoader(
    context: Context,
    enginePackage: String,
    languageTag: String,
) {

    private var tts: TextToSpeech? = null
    private val handler = Handler(Looper.getMainLooper())
    private var released = false

    var voices by mutableStateOf<List<Voice>>(emptyList())
        private set

    init {
        val locale = languageTag
            .takeIf { it.isNotBlank() && it != "auto" }
            ?.let { runCatching { Locale.forLanguageTag(it) }.getOrNull() }
            ?.takeIf { it.language.isNotBlank() }
            ?: Locale.getDefault()
        val listener = TextToSpeech.OnInitListener { status ->
            if (status == TextToSpeech.SUCCESS) {
                // HayaiTTS (and several OEM engines) only populate `voices` for a concrete locale.
                runCatching { tts?.setLanguage(locale) }
                loadVoices(attempt = 0)
            }
        }
        tts = runCatching {
            if (enginePackage.isBlank()) {
                TextToSpeech(context, listener)
            } else {
                TextToSpeech(context, listener, enginePackage)
            }
        }.getOrNull()
    }

    private fun loadVoices(attempt: Int) {
        if (released) return
        val loaded = runCatching { tts?.voices?.toList().orEmpty() }.getOrDefault(emptyList())
        voices = loaded
        // Some engines publish the catalog after OnInit, so retry briefly instead of showing an
        // empty selector for HayaiTTS.
        if (loaded.isEmpty() && attempt < 6) {
            handler.postDelayed({ loadVoices(attempt + 1) }, 200)
        }
    }

    fun release() {
        released = true
        handler.removeCallbacksAndMessages(null)
        tts?.stop()
        tts?.shutdown()
        tts = null
    }
}

/** Common languages plus the device language, identified by a BCP-47 tag. */
private fun ttsLanguageTags(): List<String> {
    val tags = mutableListOf<String>()
    val device = Locale.getDefault()
    if (device.language.isNotBlank() && device.language != "und" && device.language !in commonLanguageTags) {
        tags += device.toLanguageTag()
    }
    tags += commonLanguageTags
    return tags
}

private fun formatRate(value: Float): String = String.format(Locale.getDefault(), "%.1f×", value)

private fun formatPitch(value: Float): String = String.format(Locale.getDefault(), "%.1f", value)
