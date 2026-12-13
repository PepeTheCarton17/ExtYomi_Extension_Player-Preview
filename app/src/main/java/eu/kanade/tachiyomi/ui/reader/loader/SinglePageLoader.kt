package eu.kanade.tachiyomi.ui.reader.loader

import com.hippo.unifile.UniFile
import eu.kanade.tachiyomi.source.model.Page
import eu.kanade.tachiyomi.ui.reader.model.ReaderPage

/** Loader for a chapter that is a single image file, such as a one-page AVIF/JPG. */
internal class SinglePageLoader(private val file: UniFile) : PageLoader() {

    override var isLocal: Boolean = true

    override suspend fun getPages(): List<ReaderPage> = listOf(
        ReaderPage(0).apply {
            stream = { file.openInputStream() }
            status = Page.State.READY
        },
    )
}
