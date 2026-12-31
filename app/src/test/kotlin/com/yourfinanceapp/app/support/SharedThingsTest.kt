package com.yourfinanceapp.app.support

import com.yourfinanceapp.app.core.db.CurrencyEntity
import com.yourfinanceapp.app.core.db.MembershipEntity
import com.yourfinanceapp.app.core.db.OutboxEntity
import com.yourfinanceapp.app.core.db.ProfileEntity
import com.yourfinanceapp.app.core.sync.ChangeDownloader
import com.yourfinanceapp.app.core.sync.ChangeFeedApi
import com.yourfinanceapp.app.core.sync.ChangePage
import com.yourfinanceapp.app.core.sync.CommandApi
import com.yourfinanceapp.app.core.sync.CommandResult
import com.yourfinanceapp.app.core.sync.NobodyEntered
import com.yourfinanceapp.app.core.sync.OnlineCommands
import com.yourfinanceapp.app.core.sync.OutboxUploader
import com.yourfinanceapp.app.core.sync.RemoteChange
import com.yourfinanceapp.app.core.sync.RemoteTombstone
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject

/** A change feed the test fills, row by row. */
class FakeFeed : ChangeFeedApi {
    val rows = mutableListOf<RemoteChange>()
    val gone = mutableListOf<RemoteTombstone>()
    var reachable = true

    /** False: nobody has signed in, or the registration is not finished. */
    var entered = true

    override suspend fun changes(since: Long): ChangePage? {
        if (!entered) throw NobodyEntered()
        if (!reachable) return null
        val versions = (rows.map { it.version } + gone.map { it.version }).filter { it > since }.sorted()
        return ChangePage(rows.filter { it.version > since }, gone.filter { it.version > since }, versions.lastOrNull() ?: since, false)
    }

    private var next = 1L

    /** Adds a row with the next version; [json] is the row as the server sends it. */
    fun row(table: String, json: String): Long = next++.also { rows += RemoteChange(table, it, Json.parseToJsonElement(json).jsonObject) }

    fun gone(table: String, id: String): Long = next++.also { gone += RemoteTombstone(table, id, it) }
}

/** Answers commands from a script and remembers what was sent and where. */
class PathCommandApi : CommandApi {
    val sent = mutableListOf<Pair<String, OutboxEntity>>()
    private val script = ArrayDeque<CommandResult>()

    /** The server got the change and its answer does not come. */
    var neverAnswers = false

    fun willAnswer(vararg results: CommandResult) {
        script.addAll(results)
    }

    override suspend fun send(command: OutboxEntity): CommandResult = send(command, OnlineCommands.COMMANDS)

    override suspend fun send(command: OutboxEntity, path: String): CommandResult {
        sent += path to command
        if (neverAnswers) kotlinx.coroutines.awaitCancellation()
        return script.removeFirstOrNull() ?: CommandResult.Accepted
    }

    fun types(): List<String> = sent.map { it.second.type }

    fun payload(index: Int = sent.lastIndex): JsonObject = Json.parseToJsonElement(sent[index].second.payload).jsonObject
}

/** Base of the tests of shared things: the user "me", a feed, and commands that need the server. */
abstract class SharedThingsTest : DatabaseTest() {
    protected val feed = FakeFeed()
    protected val api = PathCommandApi()
    protected val notifier = RecordingNotifier()
    protected var isOnline = true
    protected var refreshes = 0
    protected val downloader by lazy { ChangeDownloader(db, feed) }
    protected val uploader by lazy { OutboxUploader(db, api, notifier) }
    /** The waits between attempts of an online write, as asked; the test's clock moves with them. */
    protected val pauses = mutableListOf<Long>()
    protected var elapsed = 0L
    protected val online by lazy {
        OnlineCommands(
            db, api, uploader, clock, { isOnline },
            elapsedMillis = { elapsed },
            pause = {
                pauses += it
                elapsed += it
            },
            refresh = {
                refreshes++
                downloader.download()
            },
        )
    }

    protected fun me(id: String = "me") = runBlocking {
        db.profile().upsert(ProfileEntity(userId = id, username = "ana.x", firstName = "Ana", lastName = "Pérez", email = "a@x.co", country = "CO", profileIcon = "avatar_fox", photoVersion = null))
        db.currencies().upsertCurrencies(listOf(CurrencyEntity("COP", "$", "Colombian peso", "Peso colombiano", hasRates = true, owned = true, isLocal = true)))
    }

    protected fun member(kind: String, thingId: String, userId: String, role: String = "member", joinedAt: Long = 0) = runBlocking {
        db.sharing().upsertMember(MembershipEntity("m-$kind-$thingId-$userId", kind, thingId, userId, role, joinedAt, "$userId.x", userId, "G", "avatar_fox", null))
    }

    protected fun download() = runBlocking { check(downloader.download()) }
}
