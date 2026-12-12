package eu.kanade.tachiyomi.data.sync.service

import android.content.Context
import eu.kanade.domain.sync.SyncPreferences
import eu.kanade.tachiyomi.network.GET
import eu.kanade.tachiyomi.network.PUT
import eu.kanade.tachiyomi.network.await
import kotlinx.serialization.SerializationException
import kotlinx.serialization.protobuf.ProtoBuf
import okhttp3.CacheControl
import okhttp3.Headers
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import tachiyomi.core.common.i18n.stringResource
import tachiyomi.i18n.MR
import java.util.concurrent.TimeUnit

/**
 * SyncYomi backend: a self-hosted service that stores one protobuf backup per API key.
 *
 * The protocol is optimistic-concurrency based:
 * - GET /api/sync/content with an optional If-None-Match returns 304, 404 or the protobuf + ETag.
 * - PUT /api/sync/content with an optional If-Match stores the new revision and returns a new ETag.
 * A 412 means another device wrote in between; the caller reports the conflict and the next run
 * will merge again.
 */
class SyncYomiSyncService(
    context: Context,
    syncPreferences: SyncPreferences,
    protoBuf: ProtoBuf,
    private val client: OkHttpClient = defaultClient(),
) : SyncService(context, syncPreferences, protoBuf) {

    override suspend fun doSync(syncData: SyncData): SyncService.Result {
        val apiKey = syncPreferences.clientAPIKey().get()
        if (apiKey.isBlank()) {
            throw SyncYomiException(context.stringResource(MR.strings.sync_yomi_api_key_required))
        }

        val pulled = pullSyncData()
        val remoteData = pulled.backup
        if (remoteData != null) {
            val merged = mergeSyncData(syncData, remoteData)
            pushSyncData(merged, pulled.etag)
            return SyncService.Result.Restore(requireNotNull(merged.backup))
        }

        pushSyncData(syncData, pulled.etag)
        return SyncService.Result.Applied()
    }

    private suspend fun pullSyncData(): PullResult {
        val lastEtag = syncPreferences.lastSyncEtag().get()

        // Ask first with If-None-Match. On 304 the server tells us the revision did not change,
        // but the response has no body, so fetch the full content in a second request and merge it
        // anyway. Skipping the merge would let an empty/damaged local database overwrite the
        // remote copy when we push.
        val conditional = requestContent(ifNoneMatch = lastEtag)
        val parsed = conditional.use { response ->
            if (response.code == HTTP_NOT_MODIFIED) {
                null
            } else {
                parseContentResponse(response)
            }
        }
        if (parsed != null) {
            return parsed
        }

        return requestContent(ifNoneMatch = null).use { parseContentResponse(it) }
    }

    private suspend fun requestContent(ifNoneMatch: String?): Response {
        val headers = Headers.Builder()
            .add("X-API-Token", syncPreferences.clientAPIKey().get())
            .apply { if (!ifNoneMatch.isNullOrEmpty()) add("If-None-Match", ifNoneMatch) }
            .build()
        return client.newCall(GET(contentUrl(), headers, CacheControl.FORCE_NETWORK)).await()
    }

    private fun parseContentResponse(response: Response): PullResult {
        return when {
            response.code == HTTP_NOT_MODIFIED -> throw SyncYomiException(
                context.stringResource(MR.strings.sync_yomi_download_failed, response.code, ""),
            )
            response.code == HTTP_NOT_FOUND -> PullResult(backup = null, etag = "")
            !response.isSuccessful -> throw SyncYomiException(
                context.stringResource(
                    MR.strings.sync_yomi_download_failed,
                    response.code,
                    response.body.string().take(ERROR_BODY_LIMIT),
                ),
            )
            else -> {
                val etag = response.headers["ETag"].orEmpty()
                if (etag.isEmpty()) {
                    throw SyncYomiException(context.stringResource(MR.strings.sync_yomi_missing_etag))
                }

                val bytes = response.body.bytes()
                val backup = try {
                    SyncCodec.decodeRaw(bytes, protoBuf)
                } catch (_: SerializationException) {
                    // A corrupt/foreign body is treated like a missing one: overwrite it with
                    // the local backup instead of failing forever.
                    null
                }

                PullResult(
                    backup = backup?.let { remote -> SyncData(backup = remote) },
                    etag = if (backup != null) etag else "",
                )
            }
        }
    }

    private suspend fun pushSyncData(syncData: SyncData, etag: String) {
        val backup = syncData.backup ?: return
        val bytes = SyncCodec.encodeRaw(backup, protoBuf)
        if (bytes.isEmpty()) {
            throw IllegalStateException(context.stringResource(MR.strings.empty_backup_error))
        }

        val headers = Headers.Builder()
            .add("X-API-Token", syncPreferences.clientAPIKey().get())
            .apply { if (etag.isNotEmpty()) add("If-Match", etag) }
            .build()

        val response = client.newCall(
            PUT(
                url = contentUrl(),
                headers = headers,
                body = bytes.toRequestBody("application/octet-stream".toMediaType()),
            ),
        ).await()

        response.use {
            when {
                it.isSuccessful -> {
                    val newEtag = it.headers["ETag"].orEmpty()
                    if (newEtag.isEmpty()) {
                        throw SyncYomiException(context.stringResource(MR.strings.sync_yomi_missing_etag))
                    }
                    syncPreferences.lastSyncEtag().set(newEtag)
                }
                it.code == HTTP_PRECONDITION_FAILED -> {
                    throw SyncYomiException(context.stringResource(MR.strings.sync_yomi_conflict))
                }
                else -> throw SyncYomiException(
                    context.stringResource(
                        MR.strings.sync_yomi_upload_failed,
                        it.code,
                        it.body.string().take(ERROR_BODY_LIMIT),
                    ),
                )
            }
        }
    }

    private fun contentUrl(): String {
        val host = syncPreferences.clientHost().get()
            .trim()
            .trimEnd('/')
            .ifBlank { SyncPreferences.DEFAULT_HOST }
        return "$host/api/sync/content"
    }

    private data class PullResult(
        val backup: SyncData?,
        val etag: String,
    )

    private class SyncYomiException(message: String) : Exception(message)

    companion object {
        private const val HTTP_NOT_MODIFIED = 304
        private const val HTTP_NOT_FOUND = 404
        private const val HTTP_PRECONDITION_FAILED = 412
        private const val ERROR_BODY_LIMIT = 512

        private fun defaultClient(): OkHttpClient {
            return OkHttpClient.Builder()
                .connectTimeout(30, TimeUnit.SECONDS)
                .readTimeout(60, TimeUnit.SECONDS)
                .writeTimeout(60, TimeUnit.SECONDS)
                .build()
        }
    }
}
