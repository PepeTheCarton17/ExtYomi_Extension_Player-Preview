# ExtYomi Resolver extension repo

This is a one-extension repo for the optional GPL-3.0 `ExtYomi Resolver` extension.

Add this URL in **Browse → Extensions → Repositories**:

```text
https://raw.githubusercontent.com/PepeTheCarton17/ExtYomi_Extension_Player-Preview/main/resolver-repo
```

Then install **ExtYomi Resolver** from the Extensions list. ExtYomi installs it with the
normal extension installer; the app no longer downloads or installs the APK itself.

- Package: `com.pepethecarton17.extyomi.resolver`
- Version: `14.1.0` (extension lib 14)
- APK: `apk/extyomi-resolver-universal-release.apk` (universal, all ABIs)
- Runtime: yt-dlp/Python; no FFmpeg. The APK is GPL-3.0.
- The extension exposes a placeholder anime source plus the bound resolver service. ExtYomi
  binds to the service; the placeholder source is not used for browsing.

If the APK is not present under `apk/`, download the universal APK from the
`resolver-v0.1.0` release and place it there before publishing the repo.
