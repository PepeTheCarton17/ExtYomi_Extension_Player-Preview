package eu.kanade.tachiyomi.util.devicesync

import eu.kanade.tachiyomi.data.relay.AppRelay
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class DeviceSyncFoundationTest {

    @Test
    fun `relay mailbox path is unique per recipient`() {
        val transport = DeviceSyncTransport()
        val phone = transport.relayPath("12345678", "/sync", "phone-id")
        val wsa = transport.relayPath("12345678", "/sync", "wsa-id")
        assertEquals("/sync/12345678/phone-id", phone)
        assertEquals("/sync/12345678/wsa-id", wsa)
        assertEquals("/pairing/12345678/phone-id", transport.relayPath("12345678", "/pairing", "phone-id"))
    }

    @Test
    fun `base64 round trips arbitrary bytes`() {
        val bytes = ByteArray(256) { it.toByte() }
        assertEquals(bytes.toList(), DeviceBase64.decode(DeviceBase64.encode(bytes)).toList())
    }

    @Test
    fun `aes gcm round trips and rejects a wrong key`() {
        val key = DeviceSyncCrypto.deriveKey("12345678", "ABCDEFGHJK")
        val (iv, ciphertext) = DeviceSyncCrypto.encrypt("{\"hello\":\"mundo\"}", key)

        assertEquals("{\"hello\":\"mundo\"}", DeviceSyncCrypto.decrypt(iv, ciphertext, key))
        assertThrows(Exception::class.java) {
            DeviceSyncCrypto.decrypt(
                iv,
                ciphertext,
                DeviceSyncCrypto.deriveKey("12345678", "JKHGFEDCBA"),
            )
        }
    }

    @Test
    fun `pairing values have the agreed shape`() {
        repeat(20) {
            assertTrue(DevicePairing.newCode().all { c -> c in '0'..'9' })
            assertEquals(8, DevicePairing.newCode().length)
            val password = DevicePairing.newPassword()
            assertEquals(10, password.length)
            assertTrue(password.all { c -> c in 'A'..'Z' || c in '2'..'9' })
        }
        assertEquals("1234 5678", DevicePairing.formatCode("12345678"))
    }

    @Test
    fun `password field accepts the same alphabet the generator uses`() {
        "ABCDEFGHJKLMNPQRSTUVWXYZ23456789".forEach { char ->
            assertTrue(DevicePairing.isPasswordChar(char), char.toString())
            assertTrue(DevicePairing.isPasswordChar(char.lowercaseChar()), char.toString())
        }
        listOf('0', '1', 'I', 'O', '-', ' ', 'ñ').forEach { char ->
            assertFalse(DevicePairing.isPasswordChar(char), char.toString())
        }
        repeat(20) {
            assertTrue(DevicePairing.newPassword().all(DevicePairing::isPasswordChar))
        }
    }

    @Test
    fun `qr payload survives a round trip and rejects foreign codes`() {
        val qr = DevicePairingQr(
            code = "12345678",
            name = "Mi ExtYomi",
            model = "Pixel 8",
            endpoint = "192.168.1.10:8787",
            endpoints = listOf("192.168.1.10:8787", "10.0.0.5:8787"),
            relayUrl = "https://relay.example.com",
        )
        val decoded = DevicePairing.decodeQr(DevicePairing.encodeQr(qr))
        assertEquals(qr, decoded)
        assertEquals(null, DevicePairing.decodeQr("otra cosa"))
    }

    @Test
    fun `invite link round trips and accepts a bare code`() {
        val qr = DevicePairingQr(
            code = "12345678",
            name = "Mi ExtYomi",
            model = "Pixel 8",
            endpoint = "192.168.1.10:8787",
            endpoints = listOf("192.168.1.10:8787", "10.0.0.5:8787"),
            relayUrl = "https://relay.example.com",
        )
        val invite = DevicePairing.encodeInvite(qr)

        assertTrue(invite.startsWith("extyomisync://pair#"))
        assertEquals(qr, DevicePairing.decodeInvite(invite))
        assertEquals("87654321", DevicePairing.decodeInvite(" 87654321 ")?.code)
        assertEquals(qr, DevicePairing.decodeInvite(DevicePairing.encodeQr(qr)))
    }

    @Test
    fun `invite link rejects foreign payloads`() {
        assertEquals(null, DevicePairing.decodeInvite("https://example.com/pair"))
        assertEquals(null, DevicePairing.decodeInvite("extyomisync://pair#not-base64"))
        assertEquals(null, DevicePairing.decodeInvite("1234567"))
    }

    @Test
    fun `pairing messages keep the relay and every address so the reply can reach us`() {
        val confirm = DevicePairingMessage(
            type = "CODE_CONFIRM",
            from = "second-device",
            code = "12345678",
            endpoint = "192.168.1.11:8787",
            endpoints = listOf("192.168.1.11:8787", "10.0.0.9:8787"),
            relayUrl = "https://relay.example.com",
            to = "first-device",
        )

        assertEquals(confirm, confirm.toJson().toDevicePairingMessage())
    }

    @Test
    fun `sync messages keep alternate addresses for VERIFY retries`() {
        val verify = DeviceSyncMessage(
            type = "VERIFY",
            from = "second-device",
            endpoint = "192.168.1.11:8787",
            endpoints = listOf("192.168.1.11:8787", "10.0.0.9:8787"),
        )
        val peer = DeviceSyncPeer(
            deviceId = "second-device",
            name = "Second",
            model = "Pixel",
            endpoint = verify.endpoint,
            endpoints = verify.endpoints,
            code = "12345678",
        )

        val config = DeviceSyncConfig(code = "12345678", peers = listOf(peer))
        assertEquals(verify.endpoints, verify.toJson().toDeviceSyncMessage().endpoints)
        assertEquals(peer.endpoints, config.toJson().toDeviceSyncConfig().peers.single().endpoints)
    }

    @Test
    fun `verify needs only the shared code and password`() {
        val code = "12345678"
        val password = "ABCDEFGHJK"
        // The joiner derives its key from the invite alone; the host from its own stored secret.
        val joinerKey = DeviceSyncCrypto.deriveKey(code, password)
        val hostKey = DeviceSyncCrypto.deriveKey(code, password)
        val verify = DeviceSyncMessage(
            type = "VERIFY",
            from = "second-device",
            deviceName = "Second",
        ).toJson()
        val (iv, ciphertext) = DeviceSyncCrypto.encrypt(verify, joinerKey)
        val envelope = DeviceSyncEnvelope(
            type = "VERIFY",
            from = "second-device",
            to = "first-device",
            code = code,
            iv = iv,
            ciphertext = ciphertext,
        ).toJson()

        val decoded = envelope.toDeviceSyncEnvelope().let {
            DeviceSyncCrypto.decrypt(it.iv, it.ciphertext, hostKey).toDeviceSyncMessage()
        }
        assertEquals("VERIFY", decoded.type)
        assertEquals("second-device", decoded.from)
        assertEquals("Second", decoded.deviceName)
    }

    @Test
    fun `newer chapter state wins while a tombstone clears favorite`() {
        val older = entry(updatedAt = 100L, seen = false, favorite = true)
        val newer = entry(updatedAt = 200L, seen = true, deleted = true)
        val merged = DeviceSyncMerge.mergeEntry(older, newer)

        assertTrue(merged.deleted)
        assertFalse(merged.favorite)
        assertTrue(merged.chapters.single().seen)
        assertEquals(200L, merged.updatedAt)
    }

    @Test
    fun `a newer generation clears seen marks and deletes history`() {
        val old = entry(updatedAt = 200L, seen = true).let { entry ->
            entry.copy(
                chapters = entry.chapters.map {
                    it.copy(
                        bookmark = true,
                        fillermark = true,
                        count = 2L,
                        position = 500L,
                        readAt = 1_000L,
                    )
                },
            )
        }
        val cleared = entry(updatedAt = 300L, seen = false).let { entry ->
            entry.copy(
                chapters = entry.chapters.map {
                    it.copy(
                        bookmark = false,
                        fillermark = false,
                        count = 0L,
                        position = 0L,
                        readAt = 0L,
                    )
                },
            )
        }

        listOf(
            DeviceSyncMerge.mergeEntry(old, cleared),
            DeviceSyncMerge.mergeEntry(cleared, old),
        ).forEach { merged ->
            val chapter = merged.chapters.single()
            assertFalse(chapter.seen)
            assertFalse(chapter.bookmark)
            assertFalse(chapter.fillermark)
            assertEquals(0L, chapter.position)
            assertEquals(0L, chapter.readAt)
            assertEquals(0L, chapter.count)
        }
    }

    @Test
    fun `a positive history timestamp cannot move backwards`() {
        val old = entry(updatedAt = 100L, seen = true).let { entry ->
            entry.copy(
                chapters = entry.chapters.map { it.copy(readAt = 2_000L) },
            )
        }
        val newer = entry(updatedAt = 200L, seen = true).let { entry ->
            entry.copy(
                chapters = entry.chapters.map { it.copy(readAt = 1_000L) },
            )
        }

        listOf(
            DeviceSyncMerge.mergeEntry(old, newer),
            DeviceSyncMerge.mergeEntry(newer, old),
        ).forEach { merged ->
            assertEquals(2_000L, merged.chapters.single().readAt)
        }
    }

    @Test
    fun `category removal survives an older add`() {
        val added = entry(updatedAt = 100L).copy(
            categories = listOf("Shonen"),
            categoryVersions = mapOf("Shonen" to 100L),
        )
        val removed = entry(updatedAt = 120L).copy(
            categories = emptyList(),
            categoryVersions = mapOf("Shonen" to -120L),
        )

        assertTrue(DeviceSyncMerge.mergeEntry(added, removed).categories.isEmpty())
        assertTrue(DeviceSyncMerge.mergeEntry(removed, added).categories.isEmpty())
    }

    @Test
    fun `a logical category add with more members wins an exact tie with a delete`() {
        val added = entry(updatedAt = 100L).copy(
            categories = listOf("Shonen"),
            categoryVersions = mapOf("Shonen" to 5L),
            categoryAuthors = mapOf("Shonen" to "phone"),
            categoryCounts = mapOf("Shonen" to 3),
        )
        val removed = entry(updatedAt = 100L).copy(
            categories = emptyList(),
            categoryVersions = mapOf("Shonen" to -5L),
            categoryAuthors = mapOf("Shonen" to "phone"),
            categoryCounts = mapOf("Shonen" to 1),
        )

        assertEquals(listOf("Shonen"), DeviceSyncMerge.mergeEntry(added, removed).categories)
        assertEquals(listOf("Shonen"), DeviceSyncMerge.mergeEntry(removed, added).categories)
    }

    @Test
    fun `category operations compare revision author and member count deterministically`() {
        val delete = DeviceSyncCategoryOp(
            type = "DELETE",
            name = "Shonen",
            revision = 5L,
            author = "phone",
            memberCount = 1,
        )
        val create = delete.copy(type = "CREATE", memberCount = 3)
        assertTrue(create.winsOver(DeviceSyncCategoryState(name = "Shonen").withOp(delete)))
        assertFalse(delete.winsOver(DeviceSyncCategoryState(name = "Shonen").withOp(create)))

        val older = create.copy(revision = 4L)
        assertFalse(older.winsOver(DeviceSyncCategoryState(name = "Shonen").withOp(delete)))
    }

    @Test
    fun `chapter order and duration survive a merge and legacy payloads do not erase them`() {
        val local = DeviceSyncEntry(
            key = "anime:1:/show",
            kind = "anime",
            sourceId = 1L,
            url = "/show",
            chapters = listOf(
                DeviceSyncChapter(
                    url = "/ep-7",
                    name = "Episode 7",
                    sourceOrder = 7L,
                    episodeNumber = 7.0,
                    totalSeconds = 1_461_000L,
                ),
            ),
        )
        val legacy = local.copy(
            chapters = listOf(DeviceSyncChapter(url = "/ep-7", name = "Episode 7")),
        )
        val merged = DeviceSyncMerge.mergeEntry(local, legacy)
        assertEquals(7L, merged.chapters.single().sourceOrder)
        assertEquals(7.0, merged.chapters.single().episodeNumber, 0.0)
        assertEquals(1_461_000L, merged.chapters.single().totalSeconds)
    }

    @Test
    fun `a private folder wins an otherwise identical visible folder`() {
        val visible = DeviceSyncCategoryState(name = "Private", revision = 7L, author = "phone")
        val hide = DeviceSyncCategoryOp(
            type = "FLAGS",
            name = "Private",
            revision = 7L,
            author = "phone",
            hidden = true,
            autoHide = true,
        )
        val privateState = DeviceSyncCategoryState(name = "Private").withOp(hide)
        assertTrue(hide.winsOver(visible))
        assertFalse(visible.copy(hidden = true, autoHide = true).winsOver(privateState))
        assertTrue(privateState.hidden)
        assertTrue(privateState.autoHide)
    }

    @Test
    fun `library settings sync always and portable device preferences require opt in`() {
        val libraryKeys = listOf(
            "pref_display_mode_library",
            "library_sorting_mode",
            "animelib_sorting_mode",
            "display_category_tabs",
            "hidden_categories",
            "library_group_mode_anime",
            "pref_filter_animelib_unread_v2",
            "pref_filter_novellib_bookmarked_v2",
            "pref_filter_animelib_genres_include",
            "pref_filter_animelib_completed_v2",
            "pref_filter_library_interval_custom",
        )
        val portableDeviceKeys = listOf(
            "pref_player_speed",
            "pref_audio_lang",
            "pref_subtitle_lang",
            "pref_bold_subtitles",
            "pref_opening_skip_mode",
            "pref_ending_skip_mode",
            "pref_default_reading_mode_key",
        )
        val localOnlyKeys = listOf(
            // Local ids, random seeds and screen-dependent grid columns.
            "library_pinned_anime_ids",
            "library_pinned_manga_ids",
            "library_pinned_novel_ids",
            "library_random_anime_sort_seed",
            "library_random_manga_sort_seed",
            "pref_library_columns_portrait_key",
            "pref_animelib_columns_landscape_key",
            "pref_novellib_columns_portrait_key",
            // Decoder / mpv / audio config / WSA defaults.
            "pref_try_hwdec",
            "pref_gpu_next",
            "pref_video_debanding",
            "use_yuv420p",
            "wsa_player_defaults_applied",
            "pref_mpv_conf",
            "mpv_scripts",
            "pref_audio_config",
            "pref_audio_pitch_correction",
            // External player, screen/aspect/orientation/PiP, brightness/volume.
            "external_player_preference",
            "pref_always_use_external_player",
            "player_fullscreen",
            "pref_player_aspect_state",
            "pref_default_orientation_type_key",
            "pref_default_player_orientation_type_key",
            "pref_enable_pip",
            "pref_pip_on_exit",
            "player_brightness_value",
            "player_volume_value",
            "pref_player_statistics_page",
            // Reader theme/image scale/zoom/padding/novel text/cutout.
            "pref_reader_theme_key",
            "pref_image_scale_type_key",
            "pref_zoom_start_key",
            "webtoon_side_padding",
            "pref_novel_text_scale",
            "pref_novel_margin",
            "cutout_short",
            "fullscreen",
            // Download paths and advanced player.
            "create_folder_per_manga",
            "pref_reader_flash_mode",
        )

        libraryKeys.forEach { key ->
            assertTrue(DeviceSyncSettings.canSync(key, false), key)
            assertTrue(DeviceSyncSettings.canSync(key, true), key)
        }
        portableDeviceKeys.forEach { key ->
            assertFalse(DeviceSyncSettings.canSync(key, false), key)
            assertTrue(DeviceSyncSettings.canSync(key, true), key)
        }
        localOnlyKeys.forEach { key ->
            assertFalse(DeviceSyncSettings.canSync(key, false), key)
            assertFalse(DeviceSyncSettings.canSync(key, true), key)
        }
    }

    @Test
    fun `filters are last write wins per key`() {
        val current = DeviceSyncSnapshot(
            deviceId = "a",
            filters = listOf(DeviceSyncFilter("library.sort", "title", 100L)),
        )
        val incoming = DeviceSyncSnapshot(
            deviceId = "b",
            filters = listOf(DeviceSyncFilter("library.sort", "date", 200L)),
        )

        assertEquals("date", DeviceSyncMerge.merge(current, incoming).filters.single().value)
    }

    @Test
    fun `qr carries the host id so the joiner can pair optimistically`() {
        val qr = DevicePairingQr(
            code = "12345678",
            deviceId = "host-device-id",
            name = "Phone",
            endpoint = "192.168.1.10:8787",
        )

        val decoded = DevicePairing.decodeQr(DevicePairing.encodeQr(qr))
        assertEquals("host-device-id", decoded?.deviceId)
        assertEquals(qr, decoded)
        // Old invites stay readable.
        assertEquals("", DevicePairingQr(code = "12345678").deviceId)
    }

    @Test
    fun `cross version policy only accepts a direction both devices allow`() {
        val both = DeviceSyncCrossVersionDirection.BOTH
        val stableToPreview = DeviceSyncCrossVersionDirection.STABLE_TO_PREVIEW
        val previewToStable = DeviceSyncCrossVersionDirection.PREVIEW_TO_STABLE

        assertTrue(crossVersionIncomingAllowed("preview", both, "stable", both.name))
        assertTrue(crossVersionIncomingAllowed("preview", stableToPreview, "stable", both.name))
        assertTrue(crossVersionIncomingAllowed("preview", both, "stable", stableToPreview.name))
        assertTrue(crossVersionIncomingAllowed("preview", stableToPreview, "stable", stableToPreview.name))
        assertFalse(crossVersionIncomingAllowed("stable", stableToPreview, "preview", both.name))
        assertFalse(crossVersionIncomingAllowed("preview", previewToStable, "stable", stableToPreview.name))
        // Same-version and legacy peers are untouched by the direction policy.
        assertTrue(crossVersionIncomingAllowed("stable", stableToPreview, "stable", previewToStable.name))
        assertTrue(crossVersionIncomingAllowed("stable", stableToPreview, "", ""))
        assertTrue(
            crossVersionPolicyConflict("stable", stableToPreview, "preview", previewToStable.name),
        )
        assertFalse(crossVersionPolicyConflict("stable", stableToPreview, "preview", both.name))
    }

    @Test
    fun `cross version pairing fields survive qr and config serialization`() {
        val qr = DevicePairingQr(
            code = "12345678",
            deviceId = "preview-device",
            variant = "preview",
            crossPolicy = DeviceSyncCrossVersionDirection.STABLE_TO_PREVIEW.name,
        )
        assertEquals(qr, DevicePairing.decodeQr(DevicePairing.encodeQr(qr)))
        val config = DeviceSyncConfig(
            deviceId = "stable-device",
            code = "12345678",
            crossVersionAutoSync = false,
            crossVersionDirection = DeviceSyncCrossVersionDirection.PREVIEW_TO_STABLE,
            peers = listOf(
                DeviceSyncPeer(
                    deviceId = "preview-device",
                    name = "Phone",
                    model = "Phone",
                    endpoint = "192.168.1.20:51828",
                    code = "12345678",
                    variant = "preview",
                    crossPolicy = DeviceSyncCrossVersionDirection.BOTH.name,
                ),
            ),
        )
        assertEquals(config, config.toJson().toDeviceSyncConfig())
    }

    @Test
    fun `network mode defaults to any and legacy configs have no relay`() {
        val defaults = DeviceSyncConfig()
        assertEquals(DeviceSyncNetworkMode.ANY, defaults.networkMode)
        assertEquals("", defaults.relayUrl)
        val legacy = """{"deviceId":"phone","code":"12345678","password":"ABCDEF23456","peers":[]}"""
        val decoded = deviceSyncJson.decodeFromString<DeviceSyncConfig>(legacy)
        assertEquals(DeviceSyncNetworkMode.ANY, decoded.networkMode)
        assertEquals("", decoded.relayUrl)
        val any = DeviceSyncConfig(networkMode = DeviceSyncNetworkMode.ANY)
        assertEquals(
            any,
            deviceSyncJson.decodeFromString<DeviceSyncConfig>(any.toJson()),
        )
        val wifi = DeviceSyncConfig(networkMode = DeviceSyncNetworkMode.WIFI)
        assertEquals(
            wifi,
            deviceSyncJson.decodeFromString<DeviceSyncConfig>(wifi.toJson()),
        )
    }

    @Test
    fun `legacy wifi configs migrate to any unless the user chose wifi`() {
        val legacy = DeviceSyncConfig(
            relayUrl = "https://relay.example.com",
            networkMode = DeviceSyncNetworkMode.WIFI,
        )
        val migrated = legacy.migrateLegacyNetworkMode()
        assertEquals(DeviceSyncNetworkMode.ANY, migrated.networkMode)
        assertTrue(migrated.networkModeChosen)
        assertEquals("https://relay.example.com", migrated.relayUrl)

        val legacyWithoutRelay = DeviceSyncConfig(networkMode = DeviceSyncNetworkMode.WIFI)
        assertEquals(
            DeviceSyncNetworkMode.ANY,
            legacyWithoutRelay.migrateLegacyNetworkMode().networkMode,
        )

        val chosenWifi = DeviceSyncConfig(
            networkMode = DeviceSyncNetworkMode.WIFI,
            networkModeChosen = true,
        )
        assertEquals(
            DeviceSyncNetworkMode.WIFI,
            chosenWifi.migrateLegacyNetworkMode().networkMode,
        )

        val alreadyAny = DeviceSyncConfig(
            relayUrl = "https://relay.example.com",
            networkMode = DeviceSyncNetworkMode.ANY,
        )
        assertEquals(alreadyAny, alreadyAny.migrateLegacyNetworkMode())
    }

    @Test
    fun `default device sync relay is the integrated app relay`() {
        assertEquals(AppRelay.DEVICE_SYNC_ADDRESS, DEFAULT_DEVICE_SYNC_RELAY_URL)
        assertTrue(isDefaultDeviceSyncRelay(AppRelay.DEVICE_SYNC_ADDRESS))
        assertTrue(isDefaultDeviceSyncRelay("${AppRelay.DEVICE_SYNC_ADDRESS}/"))
        assertFalse(isDefaultDeviceSyncRelay(AppRelay.WATCH_PARTY_ADDRESS))
        assertFalse(isDefaultDeviceSyncRelay("https://relay.example.com"))
        assertEquals("", storedDeviceSyncRelayUrl(AppRelay.DEVICE_SYNC_ADDRESS, allowInsecure = false))
        assertEquals(
            "https://relay.example.com",
            storedDeviceSyncRelayUrl("relay.example.com", allowInsecure = false),
        )
        assertEquals(null, storedDeviceSyncRelayUrl("http://relay.example.com", allowInsecure = false))
    }

    @Test
    fun `effective relay defaults to the integrated relay only in any mode`() {
        assertEquals(
            DEFAULT_DEVICE_SYNC_RELAY_URL,
            effectiveDeviceSyncRelayUrl(DeviceSyncNetworkMode.ANY, ""),
        )
        assertEquals(
            DEFAULT_DEVICE_SYNC_RELAY_URL,
            effectiveDeviceSyncRelayUrl(DeviceSyncNetworkMode.ANY, "   "),
        )
        assertEquals(
            "https://relay.example.com",
            effectiveDeviceSyncRelayUrl(DeviceSyncNetworkMode.ANY, " https://relay.example.com "),
        )
        assertEquals(
            "",
            effectiveDeviceSyncRelayUrl(DeviceSyncNetworkMode.WIFI, "https://relay.example.com"),
        )
    }

    @Test
    fun `custom byow relay is private and never written in pairing links`() {
        assertEquals(
            "",
            pairingRelayUrl(DeviceSyncNetworkMode.ANY, "https://my-worker.example.workers.dev"),
        )
        assertEquals(
            DEFAULT_DEVICE_SYNC_RELAY_URL,
            pairingRelayUrl(DeviceSyncNetworkMode.ANY, ""),
        )
        assertEquals("", pairingRelayUrl(DeviceSyncNetworkMode.WIFI, ""))
        assertEquals(
            "https://mine.example",
            resolveInvitedRelayUrl("", "https://mine.example"),
        )
        assertEquals(
            "",
            resolveInvitedRelayUrl(DEFAULT_DEVICE_SYNC_RELAY_URL, "https://mine.example"),
        )
        assertEquals(
            "https://other.example",
            resolveInvitedRelayUrl("https://other.example", "https://mine.example"),
        )
    }

    @Test
    fun `relay url is normalized and rejects insecure addresses unless allowed`() {
        assertEquals(
            "https://relay.example.com",
            normalizeDeviceSyncRelayUrl("relay.example.com", allowInsecure = false),
        )
        assertEquals(
            "https://relay.example.com",
            normalizeDeviceSyncRelayUrl(" https://relay.example.com/ ", allowInsecure = false),
        )
        assertTrue(normalizeDeviceSyncRelayUrl("http://relay.example.com", allowInsecure = false) == null)
        assertEquals(
            "http://relay.example.com",
            normalizeDeviceSyncRelayUrl("http://relay.example.com/", allowInsecure = true),
        )
        assertEquals("", normalizeDeviceSyncRelayUrl("   ", allowInsecure = false))
        assertTrue(normalizeDeviceSyncRelayUrl("ftp://relay.example.com", allowInsecure = true) == null)
    }

    @Test
    fun `virtual android is detected without treating a phone as one`() {
        assertTrue(DeviceSyncNat.isVirtualAndroid("Microsoft", "Subsystem for Android", ""))
        assertTrue(DeviceSyncNat.isVirtualAndroid("unknown", "WSA", "Microsoft"))
        assertFalse(DeviceSyncNat.isVirtualAndroid("Google", "Pixel 8", "google"))
    }

    @Test
    fun `poll request and response survive serialization`() {
        val request = DevicePollRequest("joiner", listOf("a", "b"))
        assertEquals(
            request,
            deviceSyncJson.decodeFromString<DevicePollRequest>(deviceSyncJson.encodeToString(request)),
        )

        val response = DevicePollResponse(
            listOf(DeviceQueuedMessage("id", "/sync", "ciphertext", 42L)),
        )
        assertEquals(
            response,
            deviceSyncJson.decodeFromString<DevicePollResponse>(deviceSyncJson.encodeToString(response)),
        )
    }

    @Test
    fun `queued ciphertext is delivered once and removed after acknowledgement`() = runTest {
        val host = DeviceSyncTransport()
        val client = DeviceSyncTransport()
        host.start()
        try {
            // Same dedupe key, different body: only the first reply is kept.
            host.enqueueReply("joiner", "/sync", "first-ciphertext", "VERIFY_ACK:host:joiner")
            host.enqueueReply("joiner", "/sync", "second-ciphertext", "VERIFY_ACK:host:joiner")

            val first = client.poll(host.endpoint, "joiner").getOrThrow()
            assertEquals(1, first.size)
            assertEquals("/sync", first.single().path)
            assertEquals("first-ciphertext", first.single().body)

            val acknowledged = client.poll(host.endpoint, "joiner", listOf(first.single().id)).getOrThrow()
            assertTrue(acknowledged.isEmpty())
        } finally {
            host.stop()
            client.stop()
        }
    }

    @Test
    fun `mailbox rejects overflow without evicting earlier replies`() = runTest {
        val host = DeviceSyncTransport()
        val client = DeviceSyncTransport()
        host.start()
        try {
            assertTrue(host.enqueueReply("joiner", "/sync", "first", "k1"))
            assertFalse(host.enqueueReply("joiner", "/sync", "second", "k2", maxTotalChars = 8))

            val messages = client.poll(host.endpoint, "joiner").getOrThrow()
            assertEquals(listOf("first"), messages.map { it.body })
        } finally {
            host.stop()
            client.stop()
        }
    }

    @Test
    fun `batching keeps every event and respects both limits`() {
        val events = (0 until 40).map { index ->
            DeviceSyncEvent(
                opId = "op-$index",
                author = "phone",
                seq = index.toLong(),
                entry = entry(updatedAt = index.toLong()).copy(
                    chapters = (0 until 40).map { n ->
                        DeviceSyncChapter(url = "/chapter/$n", name = "Chapter $n")
                    },
                ),
            )
        }

        val batches = events.batched(maxEvents = 8, maxChars = 20_000)
        assertTrue(batches.size > 1)
        assertEquals(events, batches.flatten())
        assertTrue(batches.all { it.size <= 8 })
        assertTrue(batches.all { batch -> batch.sumOf { it.toJson().length } <= 20_000 })
    }

    @Test
    fun `an oversized entry is split into independent chunks without losing chapters`() {
        val chapters = (0 until 500).map { index ->
            DeviceSyncChapter(
                url = "/chapter/$index",
                name = "Chapter $index with a name long enough to matter ${"x".repeat(40)}",
                seen = index % 3 == 0,
            )
        }
        val original = DeviceSyncEvent(
            opId = "huge-op",
            author = "phone",
            seq = 7L,
            createdAt = 1_000L,
            entry = entry(updatedAt = 2L).copy(chapters = chapters),
        )
        assertTrue(original.toJson().length > 40_000)

        val chunks = original.splitForSize(maxChars = 20_000)
        assertTrue(chunks.size > 1)
        assertTrue(chunks.all { it.toJson().length <= 20_000 })
        assertEquals("huge-op", chunks.first().opId)
        assertEquals(chunks.size, chunks.map { it.opId }.toSet().size)
        assertEquals(chapters, chunks.flatMap { it.entry!!.chapters })
        assertTrue(chunks.all { it.entry!!.key == original.entry!!.key })
        assertTrue(chunks.all { it.createdAt == original.createdAt })

        // A normal event must not be rewritten: its opId is what peers acknowledge.
        val small = original.copy(entry = original.entry!!.copy(chapters = chapters.take(1)))
        assertEquals(listOf(small), small.splitForSize(20_000))
    }

    @Test
    fun `dateFetch survives serialization and merges monotonically`() {
        val original = entry(updatedAt = 1L).copy(
            chapters = listOf(
                DeviceSyncChapter(url = "/chapter/1", dateFetch = 100L, dateUpload = 90L),
            ),
        )
        val event = DeviceSyncEvent(opId = "op-1", author = "phone", entry = original)
        assertEquals(event, event.toJson().toDeviceSyncEvent())
        assertTrue(event.toJson().contains("\"dateFetch\":100"))

        val newer = original.copy(
            updatedAt = 2L,
            chapters = listOf(original.chapters.single().copy(dateFetch = 200L)),
        )
        assertEquals(200L, DeviceSyncMerge.mergeEntry(original, newer).chapters.single().dateFetch)
        // An older event arriving late (relay redelivery) must not move the date backwards.
        assertEquals(
            200L,
            DeviceSyncMerge.mergeEntry(DeviceSyncMerge.mergeEntry(original, newer), original)
                .chapters.single().dateFetch,
        )
    }

    @Test
    fun `category op and state keep kind through json round trip`() {
        val op = DeviceSyncCategoryOp(
            type = "CREATE",
            kind = "novel",
            name = "Lecturas",
            revision = 4L,
            author = "phone",
        )
        val event = DeviceSyncEvent(opId = "op-cat", author = "phone", categoryOp = op)
        assertEquals("novel", event.toJson().toDeviceSyncEvent().categoryOp?.kind)

        val state = DeviceSyncCategoryState(kind = "novel", name = "Lecturas", revision = 4L, author = "phone")
        val encoded = deviceSyncJson.encodeToString(state)
        assertEquals("novel", deviceSyncJson.decodeFromString<DeviceSyncCategoryState>(encoded).kind)
    }

    @Test
    fun `legacy category state without kind decodes blank`() {
        val decoded = deviceSyncJson.decodeFromString<DeviceSyncCategoryState>(
            """{"name":"Lecturas","revision":4,"author":"phone"}""",
        )
        assertEquals("", decoded.kind)
        assertFalse(categoryKey("anime", "Lecturas") == categoryKey("novel", "Lecturas"))
    }

    @Test
    fun `withOp preserves kind and merge keeps same name in different libraries`() {
        val op = DeviceSyncCategoryOp(type = "CREATE", kind = "novel", name = "X", revision = 1L, author = "p")
        assertEquals("novel", DeviceSyncCategoryState(name = "X").withOp(op).kind)

        val anime = DeviceSyncCategoryState(kind = "anime", name = "X", revision = 1L, author = "a")
        val novel = DeviceSyncCategoryState(kind = "novel", name = "X", revision = 1L, author = "b")
        val merged = DeviceSyncMerge.merge(
            DeviceSyncSnapshot(deviceId = "a", categoryStates = listOf(anime)),
            DeviceSyncSnapshot(deviceId = "b", categoryStates = listOf(novel)),
        )
        assertEquals(2, merged.categoryStates.size)
        assertTrue(merged.categoryStates.any { it.kind == "anime" && it.name == "X" })
        assertTrue(merged.categoryStates.any { it.kind == "novel" && it.name == "X" })
    }

    @Test
    fun `send cursor keeps advancing when acknowledged files disappear`() {
        val events = (0 until 6).map { index ->
            DeviceSyncEvent(
                opId = "op-$index",
                author = "phone",
                seq = index.toLong(),
                createdAt = 1_000L + index,
                entry = entry(updatedAt = index.toLong()),
            )
        }
        val ordered = events.shuffled()
            .sortedWith(compareBy<DeviceSyncEvent> { it.createdAt }.thenBy { it.opId })

        val first = ordered.nextBatch(maxEvents = 2, maxChars = Int.MAX_VALUE)
        assertEquals(events.take(2), first)
        val cursor = OutboxCursor(first.last().createdAt, first.last().opId)

        // Simulate ACKs deleting the first two outbox files before the next tick.
        val remaining = ordered.after(cursor)
        assertEquals(events.drop(2), remaining)
        assertEquals(events.drop(2).take(2), remaining.nextBatch(2, Int.MAX_VALUE))

        // Ties in createdAt are disambiguated by opId, so no event is skipped or resent forever.
        val tied = listOf("b", "a", "c").map {
            DeviceSyncEvent(opId = it, author = "phone", createdAt = 5L)
        }
        assertEquals(listOf("a", "b", "c"), tied.sortedBy { it.opId }.map { it.opId })
        assertEquals(
            listOf("b", "c"),
            tied.sortedBy { it.opId }.after(OutboxCursor(5L, "a")).map { it.opId },
        )
    }

    private fun entry(
        updatedAt: Long,
        seen: Boolean = false,
        favorite: Boolean = true,
        deleted: Boolean = false,
    ) = DeviceSyncEntry(
        key = "anime:12:/show",
        kind = "anime",
        sourceId = 12L,
        url = "/show",
        title = "Show",
        favorite = favorite,
        updatedAt = updatedAt,
        deleted = deleted,
        chapters = listOf(
            DeviceSyncChapter(url = "/show/1", seen = seen, updatedAt = updatedAt),
        ),
    )
}
