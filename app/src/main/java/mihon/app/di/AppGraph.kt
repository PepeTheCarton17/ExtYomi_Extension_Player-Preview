package mihon.app.di

import android.content.Context
import aniyomi.core.common.torrent.TorrentServerApi
import aniyomi.core.common.torrent.TorrentServerUtils
import eu.kanade.domain.source.anime.interactor.GetAnimeIncognitoState
import eu.kanade.domain.track.anime.interactor.TrackEpisode
import eu.kanade.domain.track.service.TrackPreferences
import eu.kanade.tachiyomi.data.cache.AnimeCoverCache
import eu.kanade.tachiyomi.data.download.anime.AnimeDownloadManager
import eu.kanade.tachiyomi.data.download.manga.MangaDownloadManager
import eu.kanade.tachiyomi.network.NetworkHelper
import eu.kanade.tachiyomi.ui.player.cast.direct.DirectCastController
import eu.kanade.tachiyomi.ui.player.cast.dlna.DlnaPlayback
import eu.kanade.tachiyomi.ui.player.settings.PlayerPreferences
import eu.kanade.tachiyomi.ui.reader.setting.ReaderPreferences
import eu.kanade.tachiyomi.util.LocalHttpServerHolder
import tachiyomi.core.common.preference.PreferenceStore
import tachiyomi.domain.download.service.DownloadPreferences
import tachiyomi.domain.entries.anime.interactor.GetAnime
import tachiyomi.domain.history.anime.interactor.UpsertAnimeHistory
import tachiyomi.domain.items.episode.interactor.GetEpisode
import tachiyomi.domain.items.episode.interactor.GetEpisodesByAnimeId
import tachiyomi.domain.items.episode.interactor.UpdateEpisode
import tachiyomi.domain.source.anime.service.AnimeSourceManager
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get

/**
 * Compatibility facade for the Metro AppGraph used by the cast/DLNA sources ported from Animetail.
 * All instances remain owned by ExtYomi's Injekt graph.
 */
object AppGraph {
    val animeSourceManager: AnimeSourceManager get() = Injekt.get()
    val directCastController: DirectCastController get() = Injekt.get()
    val dlnaPlayback: DlnaPlayback get() = Injekt.get()
    val localHttpServerHolder: LocalHttpServerHolder get() = Injekt.get()
    val mangaDownloadManager: MangaDownloadManager get() = Injekt.get()
    val networkHelper: NetworkHelper get() = Injekt.get()
    val playerPreferences: PlayerPreferences get() = Injekt.get()
    val preferenceStore: PreferenceStore get() = Injekt.get()
    val readerPreferences: ReaderPreferences get() = Injekt.get()
    val torrentServerApi: TorrentServerApi get() = Injekt.get()
    val torrentServerUtils: TorrentServerUtils get() = Injekt.get()
    val animeCoverCache: AnimeCoverCache get() = Injekt.get()
    val animeDownloadManager: AnimeDownloadManager get() = Injekt.get()
    val downloadPreferences: DownloadPreferences get() = Injekt.get()
    val getAnime: GetAnime get() = Injekt.get()
    val getAnimeIncognitoState: GetAnimeIncognitoState get() = Injekt.get()
    val getEpisode: GetEpisode get() = Injekt.get()
    val getEpisodesByAnimeId: GetEpisodesByAnimeId get() = Injekt.get()
    val trackEpisode: TrackEpisode get() = Injekt.get()
    val trackPreferences: TrackPreferences get() = Injekt.get()
    val updateEpisode: UpdateEpisode get() = Injekt.get()
    val upsertAnimeHistory: UpsertAnimeHistory get() = Injekt.get()
}

val Context.appGraph: AppGraph get() = AppGraph
