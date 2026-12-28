-keep class eu.kanade.tachiyomi.source.model.** { public protected *; }
-keep class eu.kanade.tachiyomi.source.online.** { public protected *; }
-keep class eu.kanade.tachiyomi.source.** extends eu.kanade.tachiyomi.source.MangaSource { public protected *; }

-keep class eu.kanade.tachiyomi.animesource.model.** { public protected *; }
-keep class eu.kanade.tachiyomi.animesource.online.** { public protected *; }
-keep class eu.kanade.tachiyomi.animesource.** extends eu.kanade.tachiyomi.animesource.AnimeSource { public protected *; }

# CarouselAnimeSource is implemented by extensions loaded at runtime. R8 must keep the binary
# API intact (constructors, default-arg bridges, getters and companion members); otherwise a
# release build strips/mangles it and extensions fail to load with NoSuchMethodError.
-keep class eu.kanade.tachiyomi.animesource.CarouselAnimeSource { *; }
-keep class eu.kanade.tachiyomi.animesource.CarouselConfig { *; }
-keep class eu.kanade.tachiyomi.animesource.CarouselRailAction { *; }
-keep class eu.kanade.tachiyomi.animesource.CarouselRailAction$Companion { *; }
-keep class eu.kanade.tachiyomi.animesource.CarouselExtensionAction { *; }
-keep class eu.kanade.tachiyomi.animesource.CarouselSection { *; }
-keep class eu.kanade.tachiyomi.animesource.CarouselFeedItem { *; }
-keep class eu.kanade.tachiyomi.animesource.CarouselFollowedProfile { *; }
-keep class eu.kanade.tachiyomi.animesource.CarouselMutedChannel { *; }
-keep class eu.kanade.tachiyomi.animesource.CarouselPage { *; }

# Extensions catch HttpException and read its `code` (compiled to getCode()I). Keep the whole
# class intact so R8 cannot strip the getter that extension error handling depends on.
-keep class eu.kanade.tachiyomi.network.HttpException { *; }

# Extensions that use a local HTTP server (HttpServer) bundle NanoHTTPD; R8 must not strip it.
-keep class fi.iki.elonen.** { *; }

-keep,allowoptimization class eu.kanade.tachiyomi.util.JsoupExtensionsKt { public protected *; }
