package eu.kanade.tachiyomi.source

/**
 * Base contract shared by every source a third-party extension can create.
 *
 * Extensions compiled against Mihon/Tsundoku reference this interface directly (for example a
 * novel source class may implement `Source`, `NovelSource` and `ConfigurableSource`), so it must
 * exist with the same members for the extension class to link at runtime.
 *
 * [MangaSource] extends this interface and keeps declaring the same members for binary
 * compatibility with older manga extensions.
 */
interface Source {

    /**
     * ID for the source. Must be unique.
     */
    val id: Long

    /**
     * Name of the source.
     */
    val name: String

    /**
     * An ISO 639-1 compliant language code (two letters in lower case).
     */
    val lang: String
        get() = ""
}
