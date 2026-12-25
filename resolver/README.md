# ExtYomi Resolver

Optional extension that resolves page links with **yt-dlp** and **gallery-dl**, and downloads
resolved videos with bundled FFmpeg. ExtYomi itself stays Apache-2.0 and contains no yt-dlp,
gallery-dl, Python or FFmpeg code; it only binds to this extension's exported service.

- Package: `com.pepethecarton17.extyomi.resolver`
- Service: `com.pepethecarton17.extyomi.resolver.ResolverService`
- Action: `com.pepethecarton17.extyomi.resolver.RESOLVE`
- Protocol: `Messenger`; send `MSG_RESOLVE` (1) with the URL in the `url` extra and a
  `replyTo` messenger. The reply is `MSG_RESULT` (2) with a JSON string in the `json` extra:
  - Video: `{"status":"ok","url":"...","title":"...","ext":"mp4","duration":0,"headers":{...},"audio":[{"url":"...","lang":"Audio"}]}` (optional `thumbnail` and `qualities`).
  - Multi-video playlist: `{"status":"ok","type":"playlist","title":"...","items":[ITEM,...]}` where each `ITEM` has the video fields without `status` (`url`, `title`, `ext`, `duration`, optional `headers`/`thumbnail`/`audio`/`qualities`). The first item's `url`, `ext`, `headers`, `audio`, `thumbnail` and `qualities` are also copied to the playlist root for older clients.
  - Gallery: `{"status":"ok","type":"gallery","title":"...","images":["..."],"videos":[ITEM,...],"audio":[{"url":"...","lang":"Audio"}],"thumbnail":"..."}`. `images` is always present; `videos` (ITEM objects, same shape as playlist items) and `audio` are optional.
  - Error: `{"status":"error","code":"...","message":"..."}`. `code` is `extension_update`
    when the installed build is too old for the URL/current extractor, `unsupported_url` when
    the link cannot be resolved, or `error` for other failures. Raw extractor output is never
    returned.

  `audio` on a video is optional and is only sent when yt-dlp returns a video-only +
  audio-only pair; ExtYomi adds it as an external audio track. `qualities` is optional and only
  sent when more than one quality is available.
- `thumbnail` is optional and carries a cover image URL for resolved videos and galleries.
- yt-dlp handles video pages. All JSON objects emitted by `--dump-json` are parsed: multiple
  per-entry objects and playlist objects with an `entries` array both flatten into video items,
  producing a playlist response when there is more than one video and the single-video response
  when there is one. When yt-dlp rejects a URL (or only returns the music track of a photo
  slideshow), the module runs gallery-dl inside the same Python runtime (bundled as the
  `gallery_dl.pyz` asset) to extract image/audio galleries. Short links that gallery-dl reports
  as queue/redirect messages are followed once.
- Some hosts rejected by the default extractor get an extra fallback with an alternative
  extractor mode and a public embed metadata lookup. When a post mixes images and videos, the
  response is a gallery that carries both the images and the video items.
- Share/redirect links are also followed with a generic HTTP GET (crawler/browser user agent);
  gallery-dl is retried on the canonical URL, then OpenGraph `og:image`/`og:title` is used as a
  single-image fallback. Posts mixing image-carousel entries with videos are handled by running
  yt-dlp with `--ignore-no-formats-error`: entries without playable formats become gallery images
  from their thumbnail URL while video entries are kept as gallery `videos`. Gallery results with
  videos but no images return the single-video/playlist shape instead of a gallery. Resolve never
  downloads media.
- `MSG_DOWNLOAD` (3) with the URL in `url` and a `ParcelFileDescriptor` in `fd`:
  downloads with yt-dlp + bundled FFmpeg (video+audio up to 720p, merged to MP4) into the
  extension cache and copies the file into the descriptor; replies `{"status":"ok","ext":"mp4"}`
  or a normalized error. ExtYomi then imports the file into its own downloads cache.
- Format selection for playback prefers HLS at up to 720p (`-S res:720,+proto:m3u8`), so hosts
  that serve a DASH video/audio pair work without the progressive MP4 that can return HTTP 500.
  Resolve only returns URLs; media is downloaded only by `MSG_DOWNLOAD`. Cookies from yt-dlp's
  session are forwarded in the `Cookie` header when the media host matches, which is required by
  some CDNs.
- Video pages never fall back to their thumbnail/poster as a photo gallery: OpenGraph
  `og:video`/`twitter:player:stream` URLs become a playable video and a failed video extraction
  reports an error instead of opening the cover image. Mixed photo+video carousels keep photos
  and video entries separate even when yt-dlp returns image URLs or entries without formats.
- yt-dlp is refreshed automatically by the service when the installed version is missing or
  older than 30 days; failed updates retry every 6 h. New extension builds can ship updated
  resolution logic and the user only updates the extension from ExtYomi's Extensions list.
- Build the gallery bundle with the six pure-Python packages (`gallery-dl`, `requests`, `urllib3`,
  `certifi`, `charset_normalizer`, `idna`) plus a `__main__.py` calling `gallery_dl.main()`.
  Compiled `.pyd`/`.exe` files are removed so the same zip works on Android.

## Licensing

This extension is **GPL-3.0** because it bundles and links
[youtubedl-android](https://github.com/yausername/youtubedl-android) and its FFmpeg package,
which are GPL-3.0, and bundles [gallery-dl](https://github.com/mikf/gallery-dl), which is
GPL-2.0. Do not copy this module's code or its dependencies into the Apache-2.0 ExtYomi app.

Build the APK with:

```bash
./gradlew :resolver:assembleRelease
```
