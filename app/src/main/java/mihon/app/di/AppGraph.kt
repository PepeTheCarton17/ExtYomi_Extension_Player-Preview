package mihon.app.di

import android.content.Context
import android.app.Application
import aniyomi.core.common.torrent.TorrentServerApi
import aniyomi.core.common.torrent.TorrentServerUtils
import eu.kanade.domain.entries.anime.interactor.SyncSeasonsWithSource
import eu.kanade.domain.items.episode.interactor.SyncEpisodesWithSource
import eu.kanade.domain.source.anime.interactor.GetAnimeIncognitoState
import eu.kanade.domain.track.anime.interactor.TrackEpisode
import eu.kanade.domain.track.service.TrackPreferences
import eu.kanade.tachiyomi.data.cache.AnimeCoverCache
import eu.kanade.tachiyomi.data.download.anime.AnimeDownloadManager
import eu.kanade.tachiyomi.data.download.manga.MangaDownloadManager
import eu.kanade.tachiyomi.data.watchparty.WatchPartyManager
import eu.kanade.tachiyomi.data.watchparty.WatchPartyPreferences
import eu.kanade.tachiyomi.data.watchparty.episode.PartyCovers
import eu.kanade.tachiyomi.data.watchparty.episode.PartyEpisodeDownload
import eu.kanade.tachiyomi.data.watchparty.episode.PartyEpisodeFinder
import eu.kanade.tachiyomi.data.watchparty.episode.PartyLibrary
import eu.kanade.tachiyomi.data.watchparty.episode.PartyRemoteUpdates
import eu.kanade.tachiyomi.data.watchparty.sharing.HostVideoSaver
import eu.kanade.tachiyomi.network.NetworkHelper
import eu.kanade.tachiyomi.ui.player.cast.direct.DirectCastController
import eu.kanade.tachiyomi.ui.player.cast.dlna.DlnaPlayback
import eu.kanade.tachiyomi.ui.player.settings.PlayerPreferences
import eu.kanade.tachiyomi.ui.reader.setting.ReaderPreferences
import eu.kanade.tachiyomi.ui.watchparty.player.PartyEntries
import eu.kanade.tachiyomi.util.LocalHttpServerHolder
import tachiyomi.core.common.preference.PreferenceStore
import tachiyomi.data.handlers.anime.AnimeDatabaseHandler
import tachiyomi.domain.category.anime.interactor.GetAnimeCategories
import tachiyomi.domain.download.service.DownloadPreferences
import tachiyomi.domain.entries.anime.interactor.GetAnime
import tachiyomi.domain.entries.anime.interactor.GetAnimeFavorites
import tachiyomi.domain.entries.anime.interactor.GetLibraryAnime
import tachiyomi.domain.entries.anime.interactor.NetworkToLocalAnime
import tachiyomi.domain.history.anime.interactor.GetAnimeHistory
import tachiyomi.domain.history.anime.interactor.GetNextEpisodes
import tachiyomi.domain.history.anime.interactor.UpsertAnimeHistory
import tachiyomi.domain.items.episode.interactor.GetEpisode
import tachiyomi.domain.items.episode.interactor.GetEpisodesByAnimeId
import tachiyomi.domain.items.episode.interactor.UpdateEpisode
import tachiyomi.domain.items.season.interactor.GetAnimeSeasonsByParentId
import tachiyomi.domain.source.anime.service.AnimeSourceManager
import tachiyomi.domain.storage.service.StorageManager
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

    // Watch parties, owned by this object so every surface shares the same room and preferences.
    private val partyRemoteUpdates: PartyRemoteUpdates by lazy {
        PartyRemoteUpdates(
            sourceManager = Injekt.get(),
            getEpisodes = Injekt.get(),
            getSeasons = Injekt.get(),
            syncEpisodes = Injekt.get(),
            syncSeasons = Injekt.get(),
        )
    }

    private val hostVideoSaver: HostVideoSaver by lazy {
        HostVideoSaver(
            storageManager = Injekt.get<StorageManager>(),
            networkHelper = Injekt.get(),
        )
    }

    val watchPartyPreferences: WatchPartyPreferences by lazy {
        WatchPartyPreferences(Injekt.get())
    }

    val partyEpisodeDownload: PartyEpisodeDownload by lazy {
        PartyEpisodeDownload(
            downloadManager = animeDownloadManager,
            getAnime = Injekt.get<GetAnime>(),
            getEpisode = Injekt.get<GetEpisode>(),
        )
    }

    val partyLibrary: PartyLibrary by lazy {
        PartyLibrary(
            getHistory = Injekt.get<GetAnimeHistory>(),
            getLibrary = Injekt.get<GetLibraryAnime>(),
            getCategories = Injekt.get<GetAnimeCategories>(),
            getNextEpisodes = Injekt.get<GetNextEpisodes>(),
            getAnime = Injekt.get<GetAnime>(),
            getEpisodes = Injekt.get<GetEpisodesByAnimeId>(),
            getSeasons = Injekt.get<GetAnimeSeasonsByParentId>(),
            getIncognitoState = Injekt.get<GetAnimeIncognitoState>(),
            updateFromRemote = partyRemoteUpdates,
            sourceManager = animeSourceManager,
            database = Injekt.get<AnimeDatabaseHandler>(),
            downloads = animeDownloadManager,
        )
    }

    val partyEpisodeFinder: PartyEpisodeFinder by lazy {
        PartyEpisodeFinder(
            getAnime = Injekt.get<GetAnime>(),
            getFavorites = Injekt.get<GetAnimeFavorites>(),
            getSeasons = Injekt.get<GetAnimeSeasonsByParentId>(),
            getEpisodes = Injekt.get<GetEpisodesByAnimeId>(),
            networkToLocalAnime = Injekt.get<NetworkToLocalAnime>(),
            updateFromRemote = partyRemoteUpdates,
            sourceManager = animeSourceManager,
            sourcePreferences = Injekt.get(),
            database = Injekt.get<AnimeDatabaseHandler>(),
            episodeDownload = partyEpisodeDownload,
            library = partyLibrary,
        )
    }

    val partyCovers: PartyCovers by lazy {
        PartyCovers(partyEpisodeFinder)
    }

    val watchPartyManager: WatchPartyManager by lazy {
        WatchPartyManager(
            context = Injekt.get<Application>(),
            preferences = watchPartyPreferences,
            episodeFinder = partyEpisodeFinder,
            videoSaver = hostVideoSaver,
            episodeDownload = partyEpisodeDownload,
            library = partyLibrary,
        )
    }

    val partyEntries: PartyEntries by lazy {
        PartyEntries(
            getAnime = Injekt.get<GetAnime>(),
            getCategories = Injekt.get<GetAnimeCategories>(),
            getIncognitoState = Injekt.get<GetAnimeIncognitoState>(),
            sourceManager = animeSourceManager,
            episodeDownload = partyEpisodeDownload,
        )
    }
}

val Context.appGraph: AppGraph get() = AppGraph
