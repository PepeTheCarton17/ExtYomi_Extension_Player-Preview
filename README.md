> **ExtYomi** — reproductor de anime y lector de manga y novelas para Android, basado en Nekoyomi (Apache-2.0). Las versiones estables se publican en [ExtYomi_Extension_Player](https://github.com/PepeTheCarton17/ExtYomi_Extension_Player/releases); las Preview en [ExtYomi_Extension_Player-Preview](https://github.com/PepeTheCarton17/ExtYomi_Extension_Player-Preview/releases).

<div align="center">

# ExtYomi

**An open-source anime player, manga reader and novel reader for Android, based on Nekoyomi.**

Play external videos inside the app and organize large libraries, group related titles, migrate multiple entries at once, find online subtitles and customize the app around your workflow.

| <img src=".github/assets/logo.png" alt="ExtYomi Stable logo" width="96"> | <img src=".github/assets/logo-preview.png" alt="ExtYomi Preview logo" width="96"> |
| :---: | :---: |
| **Stable** | **Preview** |
| [![Latest stable release](https://img.shields.io/github/v/release/PepeTheCarton17/ExtYomi_Extension_Player?style=flat-square&label=stable)](https://github.com/PepeTheCarton17/ExtYomi_Extension_Player/releases/latest) | [![Latest preview release](https://img.shields.io/github/v/release/PepeTheCarton17/ExtYomi_Extension_Player-Preview?style=flat-square&label=preview)](https://github.com/PepeTheCarton17/ExtYomi_Extension_Player-Preview/releases/latest) |
| [⬇ Download stable APK](https://github.com/PepeTheCarton17/ExtYomi_Extension_Player/releases/latest) | [⬇ Download preview APK](https://github.com/PepeTheCarton17/ExtYomi_Extension_Player-Preview/releases/latest) |

[![Android 8.0+](https://img.shields.io/badge/Android-8.0%2B-3DDC84?style=flat-square&logo=android&logoColor=white)](https://github.com/PepeTheCarton17/ExtYomi_Extension_Player/releases/latest)
[![License](https://img.shields.io/github/license/PepeTheCarton17/ExtYomi_Extension_Player?style=flat-square)](LICENSE)

**Android 8.0 or newer · Most users should download the universal APK**

[Stable release notes](https://github.com/PepeTheCarton17/ExtYomi_Extension_Player/releases) ·
[Preview release notes](https://github.com/PepeTheCarton17/ExtYomi_Extension_Player-Preview/releases) ·
[Changelog](CHANGELOG.md) ·
[Report a problem](https://github.com/PepeTheCarton17/ExtYomi_Extension_Player-Preview/issues) ·
[Contribute](CONTRIBUTING.md)

</div>

---

## About ExtYomi

ExtYomi is an independent Android anime player, manga reader and novel reader built on top of [Nekoyomi](https://github.com/Seguaz/Nekoyomi), which is based on [Aniyomi](https://github.com/aniyomiorg/aniyomi), which is based on [Mihon](https://github.com/mihonapp/mihon).

It keeps the reader, video player, tracking and library tools of the Aniyomi ecosystem while adding features focused on **large-library management, migration, organization and interface customization**.

## Highlights

### External video playback

Play external videos from other apps or shared with ExtYomi directly in the app, without requiring external storage permissions.

### Custom series

Group related manga, anime or novel entries into a named, collapsible series.

Seasons, adaptations, editions or entries from different sources can be displayed under a single cover and expanded directly inside the library.

### Mass migration

Select and migrate multiple anime, manga or novel entries in one operation.

ExtYomi searches for possible replacements and lets you review, replace, skip or confirm each match before starting the migration.

### Smarter source matching

Control how migration candidates are discovered:

* Prioritize your preferred sources.
* Exclude unwanted sources.
* Filter candidates by language.
* Review and replace automatic matches manually.

### Online subtitles

Search and download subtitles through OpenSubtitles directly from the video player, then attach them without leaving the app.

### Better library organization

* Pin important entries to the top of a category.
* Sort manga by times read.
* Sort anime by times watched.
* Track rereads and rewatches.
* Organize entries into categories.
* Schedule automatic library updates.
* Create and restore backups.

### Deeper customization

* Choose which tabs appear in the navigation bar.
* Switch between classic and floating navigation styles.
* Adjust navigation opacity and icon size.
* Pick from several app icons, including community art-contest designs.
* Display a customizable blurred cover backdrop.
* Use light and dark themes.

---

## Core features

### Manga reader

* Multiple reading modes and directions.
* Configurable viewers and reader controls.
* Display and color filters.
* Reading history and progress tracking.
* Chapter downloads.
* Local manga support.

### Anime player

* Configurable player based on `mpv`.
* Gesture controls.
* Press-and-hold to fast-forward, with slide-to-adjust speed.
* Subtitle selection and online subtitle search.
* Playback history and progress tracking.
* Episode downloads.
* External player support.
* Experimental screen-tearing reduction.

### Novel reader

* Built-in text reader with configurable text size, font, line spacing, margins and justification.
* Reading themes and color customization.
* Reading history and progress tracking.
* Chapter downloads.
* Local novel support, including EPUB files.
* Optional text-to-speech and chapter translation.

### Library and tracking

* Separate anime, manga and novel libraries.
* Categories, filters and sorting options.
* Local and scheduled library updates.
* Backup and restore tools.
* Support for popular tracking services, including:

  * MyAnimeList
  * AniList
  * Kitsu
  * MangaUpdates
  * Shikimori
  * Simkl
  * Bangumi

### Extensions

* Extension repository support, including anime, manga and novel repositories.
* Repository labels for installed extensions.
* Sequential extension installation.
* Clear signature-mismatch warnings.
* Source priority and filtering tools for migration.

---

## Download and installation

ExtYomi is published in two channels:

* **Stable** — [ExtYomi_Extension_Player releases](https://github.com/PepeTheCarton17/ExtYomi_Extension_Player/releases/latest); app name **ExtYomi**, package `com.pepethecarton17.extyomi`.
* **Preview** — [ExtYomi_Extension_Player-Preview releases](https://github.com/PepeTheCarton17/ExtYomi_Extension_Player-Preview/releases/latest); app name **ExtYomi Preview**, package `com.pepethecarton17.extyomi.preview3`.

Both channels can be installed side by side and update independently from their own repository. Each one has its own version and release history.

1. Open the latest release for the channel you want.
2. Download the **universal APK** unless you know which architecture your device uses.
3. Open the downloaded file.
4. Allow installation from your browser or file manager if Android requests permission.
5. Install ExtYomi (or ExtYomi Preview).

Only install APKs downloaded from these repositories or from distribution channels explicitly linked by the project.

<details>
<summary><strong>Which APK should I download?</strong></summary>

| APK variant   | Recommended for                             |
| ------------- | ------------------------------------------- |
| `universal`   | Most users                                  |
| `arm64-v8a`   | Most modern Android phones and tablets      |
| `armeabi-v7a` | Older 32-bit Android devices                |
| `x86`         | Some older emulators and x86 devices        |
| `x86_64`      | Compatible 64-bit emulators and x86 devices |

Stable assets use the `release` suffix (`app-universal-release.apk`) and Preview assets use the `preview` suffix (`app-universal-preview.apk`).

When unsure, choose the **universal APK**.

</details>

## Updating

Install the new APK over your existing ExtYomi installation, or over ExtYomi Preview for preview builds. Each channel updates from its own repository, and both include the in-app updater.

Your library and settings should remain available, but creating a backup before major updates is strongly recommended.

SHA-256 checksums are included in each release so downloaded APKs can be verified.

---

## Frequently asked questions

### Is ExtYomi an Aniyomi fork?

ExtYomi is built on [Nekoyomi](https://github.com/Seguaz/Nekoyomi), which is based on [Aniyomi](https://github.com/aniyomiorg/aniyomi), which is based on [Mihon](https://github.com/mihonapp/mihon). It includes additional library, migration, subtitle and customization features.

ExtYomi is not an official Nekoyomi, Aniyomi or Mihon project.

### Does ExtYomi provide anime, manga or novels?

No. ExtYomi does not host, provide or distribute anime, manga, novels or other copyrighted content.

### Does ExtYomi include sources or extensions?

ExtYomi supports compatible extension repositories for anime, manga and novels, but third-party repositories, extensions and content providers are maintained independently from the application unless explicitly stated otherwise.

### Which Android versions are supported?

ExtYomi requires **Android 8.0 or newer**.

### Which APK is recommended?

The **universal APK** is the safest option for most users.

### Where should I report a problem?

Application bugs can be reported through [GitHub Issues](https://github.com/PepeTheCarton17/ExtYomi_Extension_Player-Preview/issues).

Before opening an issue, check whether the problem is caused by ExtYomi itself or by an independently maintained extension or content provider.

---

## Community

Project updates, releases and support are handled through GitHub:

* [Stable releases](https://github.com/PepeTheCarton17/ExtYomi_Extension_Player/releases)
* [Preview releases](https://github.com/PepeTheCarton17/ExtYomi_Extension_Player-Preview/releases)
* [Issues](https://github.com/PepeTheCarton17/ExtYomi_Extension_Player-Preview/issues)

---

## Contributing

Contributions, bug reports and technical discussions are welcome.

Please read the following documents before contributing:

* [Contributing guide](CONTRIBUTING.md)
* [Code of conduct](CODE_OF_CONDUCT.md)

For substantial changes, open an issue first so the implementation can be discussed before development begins.

---

## Credits

ExtYomi is built on the work of the [Nekoyomi](https://github.com/Seguaz/Nekoyomi), [Aniyomi](https://github.com/aniyomiorg/aniyomi), [Mihon](https://github.com/mihonapp/mihon) and Tachiyomi projects, and includes adaptations from [Animetail](https://github.com/Animetailapp/Animetail).

Thank you to their maintainers and contributors for making this project possible.

---

## Disclaimer

ExtYomi does not host, provide or distribute copyrighted content and is not affiliated with any content provider.

Users are responsible for how they configure and use the application and for complying with the laws applicable in their country.

Third-party repositories, extensions and services are maintained independently and are not under ExtYomi's control.

---

## License

ExtYomi is licensed under the [Apache License 2.0](LICENSE).

```text
Copyright © 2015 Javier Tomás
Copyright © 2024 Mihon Open Source Project
Copyright © 2024 Aniyomi Open Source Project
Copyright © 2026 Nekoyomi
Copyright © 2026 ExtYomi
```
