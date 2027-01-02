package eu.kanade.tachiyomi.data.watchparty.connection

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class ServerChoicesTest {
    private val extyomi = ServerChoice(Relay.ExtYomi)
    private val app = ServerChoice(Relay.App)
    private val public = ServerChoice(PartyServer.Public)
    private val syncplay = ServerChoice(PartyServer.Syncplay)
    private val own = ServerChoice(Relay.Own("https://party.example.org"))

    @Test
    fun `the server of the app is the first one until the user decides`() {
        assertEquals(listOf(extyomi, app, public, syncplay), ServerChoices.parse(""))
    }

    @Test
    fun `the order and the ones turned off are kept`() {
        val choices = listOf(public, syncplay, own, extyomi, app.copy(isEnabled = false))
        assertEquals(choices, ServerChoices.parse(ServerChoices.format(choices)))
    }

    @Test
    fun `a legacy list gets the new own server before the old app relay`() {
        assertEquals(
            listOf(extyomi, app, public, syncplay),
            ServerChoices.parse(ServerChoices.format(listOf(app, public, syncplay))),
        )
        assertEquals(
            listOf(own, extyomi, app, public, syncplay),
            ServerChoices.parse(ServerChoices.format(listOf(own, app))),
        )
    }

    @Test
    fun `what isn't an address is left out`() {
        assertEquals(listOf(extyomi, app, public, syncplay), ServerChoices.parse("not an address\napp\napp"))
    }

    @Test
    fun `the name of an own server is kept, whatever it has`() {
        val choices =
            listOf(
                own.copy(name = "- Mi casa, app"),
                own.copy(Relay.Own("https://b.org"), false, "Dos"),
                extyomi,
                app,
                public,
                syncplay,
            )
        assertEquals(choices, ServerChoices.parse(ServerChoices.format(choices)))
        val pasted = ServerChoices.format(listOf(own.copy(name = "Mi\ncasa")))
        assertEquals("Mi casa", ServerChoices.parse(pasted).first().name)
    }

    @Test
    fun `a room uses the servers that are on, unless others are chosen for it`() {
        val choices = listOf(own.copy(isEnabled = false), app, public, syncplay)
        fun servers(ids: Set<String>?) = ServerChoices.forRoom(choices, ids, hasPassword = false)
        assertEquals(listOf(Relay.App, PartyServer.Public, PartyServer.Syncplay), servers(null))
        assertEquals(listOf(own.server, Relay.App), servers(setOf("app", ServerChoices.idOf(own.server))))
        assertEquals(emptyList<PartyServer>(), servers(emptySet()))
    }

    @Test
    fun `a room with a password is never in Syncplay`() {
        val choices = listOf(app, public, syncplay)
        assertEquals(
            listOf(Relay.App, PartyServer.Public),
            ServerChoices.forRoom(choices, null, hasPassword = true),
        )
        assertEquals(
            emptyList<PartyServer>(),
            ServerChoices.forRoom(choices, setOf("syncplay"), hasPassword = true),
        )
    }
}
