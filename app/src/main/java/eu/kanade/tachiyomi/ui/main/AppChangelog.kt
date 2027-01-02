package eu.kanade.tachiyomi.ui.main

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import dev.icerock.moko.resources.StringResource
import eu.kanade.tachiyomi.BuildConfig
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.components.material.padding
import tachiyomi.presentation.core.i18n.stringResource

data class AppChangelogEntry(
    val versionCode: Int,
    val versionName: String,
    val changes: List<StringResource>,
)

object AppChangelog {
    val entries: List<AppChangelogEntry> = listOf(
        AppChangelogEntry(
            versionCode = 240,
            versionName = "0.4.55",
            changes = listOf(
                MR.strings.changelog_0_4_55_1,
                MR.strings.changelog_0_4_55_2,
                MR.strings.changelog_0_4_55_3,
            ),
        ),
        AppChangelogEntry(
            versionCode = 239,
            versionName = "0.4.54",
            changes = listOf(
                MR.strings.changelog_0_4_54_1,
                MR.strings.changelog_0_4_54_2,
                MR.strings.changelog_0_4_54_3,
            ),
        ),
        AppChangelogEntry(
            versionCode = 238,
            versionName = "0.4.53",
            changes = listOf(
                MR.strings.changelog_0_4_53_1,
                MR.strings.changelog_0_4_53_2,
                MR.strings.changelog_0_4_53_3,
                MR.strings.changelog_0_4_53_4,
            ),
        ),
        AppChangelogEntry(
            versionCode = 237,
            versionName = "0.4.52",
            changes = listOf(
                MR.strings.changelog_0_4_52_1,
            ),
        ),
        AppChangelogEntry(
            versionCode = 236,
            versionName = "0.4.51",
            changes = listOf(
                MR.strings.changelog_0_4_51_1,
            ),
        ),
        AppChangelogEntry(
            versionCode = 235,
            versionName = "0.4.50",
            changes = listOf(
                MR.strings.changelog_0_4_50_1,
                MR.strings.changelog_0_4_50_2,
                MR.strings.changelog_0_4_50_3,
                MR.strings.changelog_0_4_50_4,
                MR.strings.changelog_0_4_50_5,
            ),
        ),
        AppChangelogEntry(
            versionCode = 234,
            versionName = "0.4.49",
            changes = listOf(
                MR.strings.changelog_0_4_49_1,
                MR.strings.changelog_0_4_49_2,
                MR.strings.changelog_0_4_49_3,
                MR.strings.changelog_0_4_49_4,
            ),
        ),
        AppChangelogEntry(
            versionCode = 233,
            versionName = "0.4.48",
            changes = listOf(
                MR.strings.changelog_0_4_48_1,
                MR.strings.changelog_0_4_48_2,
                MR.strings.changelog_0_4_48_3,
                MR.strings.changelog_0_4_48_4,
                MR.strings.changelog_0_4_48_5,
            ),
        ),
        AppChangelogEntry(
            versionCode = 232,
            versionName = "0.4.47",
            changes = listOf(
                MR.strings.changelog_0_4_47_1,
            ),
        ),
        AppChangelogEntry(
            versionCode = 231,
            versionName = "0.4.46",
            changes = listOf(
                MR.strings.changelog_0_4_46_1,
            ),
        ),
        AppChangelogEntry(
            versionCode = 230,
            versionName = "0.4.45",
            changes = listOf(
                MR.strings.changelog_0_4_45_1,
                MR.strings.changelog_0_4_45_2,
                MR.strings.changelog_0_4_45_3,
            ),
        ),
        AppChangelogEntry(
            versionCode = 229,
            versionName = "0.4.44",
            changes = listOf(
                MR.strings.changelog_0_4_44_1,
                MR.strings.changelog_0_4_44_2,
                MR.strings.changelog_0_4_44_3,
                MR.strings.changelog_0_4_44_4,
            ),
        ),
        AppChangelogEntry(
            versionCode = 228,
            versionName = "0.4.43",
            changes = listOf(
                MR.strings.changelog_0_4_43_1,
            ),
        ),
        AppChangelogEntry(
            versionCode = 227,
            versionName = "0.4.42",
            changes = listOf(
                MR.strings.changelog_0_4_42_1,
            ),
        ),
        AppChangelogEntry(
            versionCode = 226,
            versionName = "0.4.41",
            changes = listOf(
                MR.strings.changelog_0_4_41_1,
                MR.strings.changelog_0_4_41_2,
                MR.strings.changelog_0_4_41_3,
                MR.strings.changelog_0_4_41_4,
            ),
        ),
        AppChangelogEntry(
            versionCode = 225,
            versionName = "0.4.40",
            changes = listOf(
                MR.strings.changelog_0_4_40_1,
            ),
        ),
        AppChangelogEntry(
            versionCode = 224,
            versionName = "0.4.39",
            changes = listOf(
                MR.strings.changelog_0_4_39_1,
            ),
        ),
        AppChangelogEntry(
            versionCode = 223,
            versionName = "0.4.38",
            changes = listOf(
                MR.strings.changelog_0_4_38_1,
            ),
        ),
        AppChangelogEntry(
            versionCode = 222,
            versionName = "0.4.37",
            changes = listOf(
                MR.strings.changelog_0_4_37_1,
            ),
        ),
        AppChangelogEntry(
            versionCode = 221,
            versionName = "0.4.36",
            changes = listOf(
                MR.strings.changelog_0_4_36_1,
            ),
        ),
        AppChangelogEntry(
            versionCode = 220,
            versionName = "0.4.35",
            changes = listOf(
                MR.strings.changelog_0_4_35_1,
            ),
        ),
        AppChangelogEntry(
            versionCode = 219,
            versionName = "0.4.34",
            changes = listOf(
                MR.strings.changelog_0_4_34_1,
            ),
        ),
        AppChangelogEntry(
            versionCode = 218,
            versionName = "0.4.33",
            changes = listOf(
                MR.strings.changelog_0_4_33_1,
            ),
        ),
        AppChangelogEntry(
            versionCode = 217,
            versionName = "0.4.32",
            changes = listOf(
                MR.strings.changelog_0_4_32_1,
            ),
        ),
        AppChangelogEntry(
            versionCode = 216,
            versionName = "0.4.31",
            changes = listOf(
                MR.strings.changelog_0_4_31_1,
            ),
        ),
        AppChangelogEntry(
            versionCode = 215,
            versionName = "0.4.30",
            changes = listOf(
                MR.strings.changelog_0_4_30_1,
            ),
        ),
        AppChangelogEntry(
            versionCode = 214,
            versionName = "0.4.29",
            changes = listOf(
                MR.strings.changelog_0_4_29_1,
            ),
        ),
        AppChangelogEntry(
            versionCode = 213,
            versionName = "0.4.28",
            changes = listOf(
                MR.strings.changelog_0_4_28_1,
            ),
        ),
        AppChangelogEntry(
            versionCode = 212,
            versionName = "0.4.27",
            changes = listOf(
                MR.strings.changelog_0_4_27_1,
            ),
        ),
        AppChangelogEntry(
            versionCode = 211,
            versionName = "0.4.26",
            changes = listOf(
                MR.strings.changelog_0_4_26_1,
                MR.strings.changelog_0_4_26_2,
            ),
        ),
        AppChangelogEntry(
            versionCode = 210,
            versionName = "0.4.25",
            changes = listOf(
                MR.strings.changelog_0_4_25_1,
            ),
        ),
        AppChangelogEntry(
            versionCode = 209,
            versionName = "0.4.24",
            changes = listOf(
                MR.strings.changelog_0_4_24_1,
            ),
        ),
        AppChangelogEntry(
            versionCode = 208,
            versionName = "0.4.23",
            changes = listOf(
                MR.strings.changelog_0_4_23_1,
            ),
        ),
        AppChangelogEntry(
            versionCode = 207,
            versionName = "0.4.22",
            changes = listOf(
                MR.strings.changelog_0_4_22_1,
                MR.strings.changelog_0_4_22_2,
            ),
        ),
        AppChangelogEntry(
            versionCode = 206,
            versionName = "0.4.21",
            changes = listOf(
                MR.strings.changelog_0_4_21_1,
                MR.strings.changelog_0_4_21_2,
                MR.strings.changelog_0_4_21_3,
            ),
        ),
        AppChangelogEntry(
            versionCode = 205,
            versionName = "0.4.20",
            changes = listOf(
                MR.strings.changelog_0_4_20_1,
                MR.strings.changelog_0_4_20_2,
            ),
        ),
        AppChangelogEntry(
            versionCode = 204,
            versionName = "0.4.19",
            changes = listOf(
                MR.strings.changelog_0_4_19_1,
                MR.strings.changelog_0_4_19_2,
            ),
        ),
        AppChangelogEntry(
            versionCode = 203,
            versionName = "0.4.18",
            changes = listOf(
                MR.strings.changelog_0_4_18_1,
                MR.strings.changelog_0_4_18_2,
            ),
        ),
        AppChangelogEntry(
            versionCode = 202,
            versionName = "0.4.17",
            changes = listOf(
                MR.strings.changelog_0_4_17_1,
                MR.strings.changelog_0_4_17_2,
            ),
        ),
        AppChangelogEntry(
            versionCode = 201,
            versionName = "0.4.16",
            changes = listOf(
                MR.strings.changelog_0_4_16_1,
                MR.strings.changelog_0_4_16_2,
            ),
        ),
        AppChangelogEntry(
            versionCode = 200,
            versionName = "0.4.15",
            changes = listOf(
                MR.strings.changelog_0_4_15_1,
                MR.strings.changelog_0_4_15_2,
            ),
        ),
        AppChangelogEntry(
            versionCode = 199,
            versionName = "0.4.14",
            changes = listOf(
                MR.strings.changelog_0_4_14_1,
                MR.strings.changelog_0_4_14_2,
            ),
        ),
        AppChangelogEntry(
            versionCode = 198,
            versionName = "0.4.13",
            changes = listOf(
                MR.strings.changelog_0_4_13_1,
                MR.strings.changelog_0_4_13_2,
            ),
        ),
        AppChangelogEntry(
            versionCode = 197,
            versionName = "0.4.12",
            changes = listOf(
                MR.strings.changelog_0_4_12_1,
                MR.strings.changelog_0_4_12_2,
            ),
        ),
        AppChangelogEntry(
            versionCode = 196,
            versionName = "0.4.11",
            changes = listOf(
                MR.strings.changelog_0_4_11_1,
                MR.strings.changelog_0_4_11_2,
            ),
        ),
        AppChangelogEntry(
            versionCode = 195,
            versionName = "0.4.10",
            changes = listOf(
                MR.strings.changelog_0_4_10_1,
                MR.strings.changelog_0_4_10_2,
            ),
        ),
        AppChangelogEntry(
            versionCode = 194,
            versionName = "0.4.9",
            changes = listOf(
                MR.strings.changelog_0_4_9_1,
            ),
        ),
        AppChangelogEntry(
            versionCode = 193,
            versionName = "0.4.8",
            changes = listOf(
                MR.strings.changelog_0_4_8_1,
            ),
        ),
        AppChangelogEntry(
            versionCode = 192,
            versionName = "0.4.7",
            changes = listOf(
                MR.strings.changelog_0_4_7_1,
                MR.strings.changelog_0_4_7_2,
                MR.strings.changelog_0_4_7_3,
                MR.strings.changelog_0_4_7_4,
            ),
        ),
        AppChangelogEntry(
            versionCode = 191,
            versionName = "0.4.6",
            changes = listOf(
                MR.strings.changelog_0_4_6_1,
            ),
        ),
        AppChangelogEntry(
            versionCode = 190,
            versionName = "0.4.5",
            changes = listOf(
                MR.strings.changelog_0_4_5_1,
                MR.strings.changelog_0_4_5_2,
                MR.strings.changelog_0_4_5_3,
                MR.strings.changelog_0_4_5_4,
            ),
        ),
        AppChangelogEntry(
            versionCode = 189,
            versionName = "0.4.4",
            changes = listOf(
                MR.strings.changelog_0_4_4_1,
                MR.strings.changelog_0_4_4_2,
                MR.strings.changelog_0_4_4_3,
                MR.strings.changelog_0_4_4_4,
            ),
        ),
        AppChangelogEntry(
            versionCode = 188,
            versionName = "0.4.3",
            changes = listOf(
                MR.strings.changelog_0_4_3_1,
                MR.strings.changelog_0_4_3_2,
                MR.strings.changelog_0_4_3_3,
                MR.strings.changelog_0_4_3_4,
            ),
        ),
        AppChangelogEntry(
            versionCode = 187,
            versionName = "0.4.2",
            changes = listOf(
                MR.strings.changelog_0_4_2_1,
                MR.strings.changelog_0_4_2_2,
            ),
        ),
        AppChangelogEntry(
            versionCode = 186,
            versionName = "0.4.1",
            changes = listOf(
                MR.strings.changelog_0_4_1_1,
                MR.strings.changelog_0_4_1_2,
            ),
        ),
        AppChangelogEntry(
            versionCode = 185,
            versionName = "0.4.0",
            changes = listOf(
                MR.strings.changelog_0_4_0_1,
            ),
        ),
        AppChangelogEntry(
            versionCode = 184,
            versionName = "0.3.100",
            changes = listOf(
                MR.strings.changelog_0_3_100_1,
                MR.strings.changelog_0_3_100_2,
                MR.strings.changelog_0_3_100_3,
                MR.strings.changelog_0_3_100_4,
            ),
        ),
        AppChangelogEntry(
            versionCode = 183,
            versionName = "0.3.99",
            changes = listOf(
                MR.strings.changelog_0_3_99_1,
                MR.strings.changelog_0_3_99_2,
                MR.strings.changelog_0_3_99_3,
                MR.strings.changelog_0_3_99_4,
                MR.strings.changelog_0_3_99_5,
                MR.strings.changelog_0_3_99_6,
            ),
        ),
        AppChangelogEntry(
            versionCode = 182,
            versionName = "0.3.98",
            changes = listOf(
                MR.strings.changelog_0_3_98_1,
                MR.strings.changelog_0_3_98_2,
            ),
        ),
        AppChangelogEntry(
            versionCode = 181,
            versionName = "0.3.97",
            changes = listOf(
                MR.strings.changelog_0_3_97_1,
                MR.strings.changelog_0_3_97_2,
            ),
        ),
        AppChangelogEntry(
            versionCode = 180,
            versionName = "0.3.96",
            changes = listOf(
                MR.strings.changelog_0_3_96_1,
                MR.strings.changelog_0_3_96_2,
                MR.strings.changelog_0_3_96_3,
                MR.strings.changelog_0_3_96_4,
            ),
        ),
        AppChangelogEntry(
            versionCode = 179,
            versionName = "0.3.95",
            changes = listOf(
                MR.strings.changelog_0_3_94_1,
                MR.strings.changelog_0_3_94_2,
            ),
        ),
        AppChangelogEntry(
            versionCode = 177,
            versionName = "0.3.93",
            changes = listOf(
                MR.strings.changelog_0_3_93_1,
            ),
        ),
        AppChangelogEntry(
            versionCode = 176,
            versionName = "0.3.92",
            changes = listOf(
                MR.strings.changelog_0_3_92_1,
                MR.strings.changelog_0_3_92_2,
            ),
        ),
        AppChangelogEntry(
            versionCode = 175,
            versionName = "0.3.91",
            changes = listOf(
                MR.strings.changelog_0_3_91_1,
            ),
        ),
        AppChangelogEntry(
            versionCode = 174,
            versionName = "0.3.90",
            changes = listOf(
                MR.strings.changelog_0_3_90_1,
                MR.strings.changelog_0_3_90_2,
                MR.strings.changelog_0_3_90_3,
            ),
        ),
        AppChangelogEntry(
            versionCode = 173,
            versionName = "0.3.89",
            changes = listOf(
                MR.strings.changelog_0_3_89_1,
                MR.strings.changelog_0_3_89_2,
                MR.strings.changelog_0_3_89_3,
                MR.strings.changelog_0_3_89_4,
            ),
        ),
        AppChangelogEntry(
            versionCode = 172,
            versionName = "0.3.88",
            changes = listOf(
                MR.strings.changelog_0_3_88_1,
                MR.strings.changelog_0_3_88_2,
            ),
        ),
        AppChangelogEntry(
            versionCode = 171,
            versionName = "0.3.87",
            changes = listOf(
                MR.strings.changelog_0_3_87_1,
            ),
        ),
        AppChangelogEntry(
            versionCode = 170,
            versionName = "0.3.86",
            changes = listOf(
                MR.strings.changelog_0_3_86_1,
            ),
        ),
        AppChangelogEntry(
            versionCode = 169,
            versionName = "0.3.85",
            changes = listOf(
                MR.strings.changelog_0_3_85_1,
                MR.strings.changelog_0_3_85_2,
                MR.strings.changelog_0_3_85_3,
            ),
        ),
        AppChangelogEntry(
            versionCode = 168,
            versionName = "0.3.84",
            changes = listOf(
                MR.strings.changelog_0_3_84_1,
            ),
        ),
        AppChangelogEntry(
            versionCode = 167,
            versionName = "0.3.83",
            changes = listOf(
                MR.strings.changelog_0_3_83_1,
                MR.strings.changelog_0_3_83_2,
            ),
        ),
        AppChangelogEntry(
            versionCode = 166,
            versionName = "0.3.82",
            changes = listOf(
                MR.strings.changelog_0_3_82_1,
                MR.strings.changelog_0_3_82_2,
                MR.strings.changelog_0_3_82_3,
            ),
        ),
        AppChangelogEntry(
            versionCode = 165,
            versionName = "0.3.81",
            changes = listOf(
                MR.strings.changelog_0_3_81_1,
            ),
        ),
        AppChangelogEntry(
            versionCode = 164,
            versionName = "0.3.80",
            changes = listOf(
                MR.strings.changelog_0_3_80_1,
            ),
        ),
        AppChangelogEntry(
            versionCode = 163,
            versionName = "0.3.79",
            changes = listOf(
                MR.strings.changelog_0_3_79_1,
                MR.strings.changelog_0_3_79_2,
                MR.strings.changelog_0_3_79_3,
                MR.strings.changelog_0_3_79_4,
            ),
        ),
        AppChangelogEntry(
            versionCode = 162,
            versionName = "0.3.78",
            changes = listOf(
                MR.strings.changelog_0_3_78_1,
                MR.strings.changelog_0_3_78_2,
                MR.strings.changelog_0_3_78_3,
                MR.strings.changelog_0_3_78_4,
                MR.strings.changelog_0_3_78_5,
            ),
        ),
        AppChangelogEntry(
            versionCode = 161,
            versionName = "0.3.77",
            changes = listOf(
                MR.strings.changelog_0_3_77_1,
            ),
        ),
    )

    fun changesSince(lastShownVersionCode: Int): List<AppChangelogEntry> {
        // Zero/negative means "never tracked" (fresh install): that is not an update, so there are
        // no release notes to show. Only versions strictly between the stored and installed
        // versionCode are part of an update.
        if (lastShownVersionCode <= 0 || lastShownVersionCode >= BuildConfig.VERSION_CODE) {
            return emptyList()
        }
        return entries
            .filter { it.versionCode > lastShownVersionCode && it.versionCode <= BuildConfig.VERSION_CODE }
            .sortedByDescending { it.versionCode }
    }
}

@Composable
fun AppChangelogDialog(
    entries: List<AppChangelogEntry>,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                text = stringResource(MR.strings.updated_version, BuildConfig.VERSION_NAME),
            )
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(end = MaterialTheme.padding.small),
                verticalArrangement = Arrangement.spacedBy(MaterialTheme.padding.medium),
            ) {
                entries.forEach { entry ->
                    Column(
                        verticalArrangement = Arrangement.spacedBy(MaterialTheme.padding.small),
                    ) {
                        if (entries.size > 1) {
                            Text(
                                text = stringResource(MR.strings.changelog_version_header, entry.versionName),
                                style = MaterialTheme.typography.titleSmall,
                                color = MaterialTheme.colorScheme.primary,
                            )
                        }
                        entry.changes.forEach { change ->
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(MaterialTheme.padding.small),
                            ) {
                                Text(
                                    text = "•",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.primary,
                                )
                                Text(
                                    text = stringResource(change),
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text(text = stringResource(MR.strings.action_ok))
            }
        },
    )
}
