# ExtYomi as an external player in Aniyomi forks

## Why it does not appear in their preference list

Nekoyomi, Animiru, Animetail, AniZen and Aniyomi do **not** enumerate every installed player.
Their settings filter installed packages against a hardcoded list:

```kotlin
val supportedPlayers = installedPackages.filter { it.packageName in externalPlayers }
```

That list currently contains only MPV, MX Player, VLC, mpvKt, Just Player, Next Player, X Player
and Web Video Caster. No intent filter added by ExtYomi can change that dropdown. The ExtYomi
APK cannot inject itself into another app's list.

## What already works

ExtYomi exposes `eu.kanade.tachiyomi.ui.player.PlayerActivity` with the standard Aniyomi contract:

- `ACTION_VIEW` + `video/*` (and HLS/DASH mime types)
- `http`, `https`, `content` and `file` schemes
- `title`, `position`, `headers`, `subs`, `subs.name`, `return_result` extras
- progress returned on exit

If the sending app's external-player preference is set to **None**, Android's chooser can show
ExtYomi. On WSA it is listed when querying with `MATCH_ALL`:

```bash
adb shell cmd package query-activities \
  -a android.intent.action.VIEW \
  -d "https://example.com/video.mp4" \
  -t "video/mp4" --query-flags 0x00020000 --brief
```

If a default video app is set, Android resolves that app directly. Clear the default for video
links in Android settings (or in the app's chooser) to see ExtYomi again.

## Patch for the forks (this is the only way to get the dropdown entry)

Add both packages, because preview and stable are installed side by side:

```kotlin
const val EXTYOMI = "com.pepethecarton17.extyomi"
const val EXTYOMI_PREVIEW = "com.pepethecarton17.extyomi.preview"

val externalPlayers = listOf(
    // existing entries...
    EXTYOMI,
    EXTYOMI_PREVIEW,
)
```

The filenames are:

- Nekoyomi: `app/src/main/java/eu/kanade/presentation/more/settings/screen/player/PlayerSettingsPlayerScreen.kt`
- AniZen: same path (it may use `MR`/`AMR` instead of `AYMR`)
- Animiru / Animetail / Aniyomi: the same `PlayerSettingsPlayerScreen` area, check their current package list

When selected explicitly, their `ExternalIntents` must resolve a component. ExtYomi's player is:

```
<package>/eu.kanade.tachiyomi.ui.player.PlayerActivity
```

Either add it to `getComponent(packageName)`:

```kotlin
EXTYOMI, EXTYOMI_PREVIEW ->
    ComponentName(packageName, "eu.kanade.tachiyomi.ui.player.PlayerActivity")
```

or make the branch use `setPackage(packageName)` instead of a component. The generic
`ACTION_VIEW` branch with `setDataAndType(uri, "video/*")` already works.

## Related limitation

ExtYomi's own URL section no longer contains site-specific code. Links that are not direct
video/image/EPUB are handed to the generic resolver module (yt-dlp), which is still a separate
phase. The WebView/`fxtwitter` shortcuts were intentionally removed because they are per-site
hacks and do not scale to the sites yt-dlp already supports.
