# ExtYomi Resolver

Optional Android module that resolves page links with **yt-dlp**. ExtYomi itself stays
Apache-2.0 and contains no yt-dlp, Python or FFmpeg code; it only binds to this module's
exported service.

- Package: `com.pepethecarton17.extyomi.resolver`
- Service: `com.pepethecarton17.extyomi.resolver.ResolverService`
- Action: `com.pepethecarton17.extyomi.resolver.RESOLVE`
- Protocol: `Messenger`; send `MSG_RESOLVE` (1) with the URL in the `url` extra and a
  `replyTo` messenger. The reply is `MSG_RESULT` (2) with a JSON string in the `json` extra:
  `{"status":"ok","url":"...","title":"...","ext":"mp4","duration":0,"headers":{...}}` or
  `{"status":"error","message":"..."}`.
- Format selection prefers a progressive stream (video + audio in one URL) so ExoPlayer/mpv
  can play it immediately. The URL is resolved, not downloaded.
- yt-dlp is refreshed automatically by the service when the installed version is missing or
  older than 30 days; failed updates retry every 6 h. The button in `ResolverActivity` forces
  an update immediately.

## Licensing

This module is **GPL-3.0** because it bundles and links
[youtubedl-android](https://github.com/yausername/youtubedl-android), which is GPL-3.0.
Do not copy this module's code or its dependencies into the Apache-2.0 ExtYomi app.

Build the APK with:

```bash
./gradlew :resolver:assembleRelease
```
