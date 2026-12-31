/*
 * Vendored from software-mansion-labs/moq-kit (Apache-2.0), commit 4f4a706.
 * Trimmed to the publish path used by @capgo/capacitor-moq. See android/NOTICE.
 */
package app.capgo.moq.moqkit

import android.util.Log
import app.capgo.moq.moqkit.publish.Publisher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import dev.moq.Backoff
import dev.moq.BandwidthConsumer
import dev.moq.ClientConfig
import dev.moq.ClientTls
import dev.moq.Moq
import dev.moq.OriginConfig
import dev.moq.OriginProducer
import java.time.Duration

/**
 * A connection to one MoQ relay.
 *
 * Create one session for a relay URL and use it as the starting point for discovering
 * broadcasts, publishing media, and sending or receiving raw data tracks. A session owns
 * the native connection and the work created through it, so closing the session also
 * closes active subscriptions and stops active publishers.
 *
 * ### Lifecycle
 * 1. Create a session with the relay [url].
 * 2. Call [connect] to establish the connection.
 * 3. Call [publish] to announce media.
 * 4. Call [close] to tear down the connection and free all resources.
 *
 * @param url Relay URL, for example `"https://relay.example.com:4443/anon"`.
 * @param parentScope Coroutine scope whose lifetime bounds background session work. In apps,
 *   pass a lifecycle-owned scope such as `lifecycleScope` or `viewModelScope`.
 */
class Session(
    private val url: String,
    parentScope: CoroutineScope = CoroutineScope(Dispatchers.IO + SupervisorJob()),
) {
    companion object {
        private const val TAG = "Session"
    }

    private val scope = CoroutineScope(parentScope.coroutineContext + SupervisorJob())

    /** Connection state machine for this session. */
    sealed class State {
        /** Session has not been started yet. */
        object Idle : State()
        /** QUIC handshake is in progress. */
        object Connecting : State()
        /** Handshake complete; the session may now publish and subscribe. */
        object Connected : State()
        /** The session ended due to a transport or protocol error.
         * @property message Human-readable error description. */
        data class Error(val message: String) : State()
        /** [Session.close] was called and all resources have been released. */
        object Closed : State()
    }

    private val _state = MutableStateFlow<State>(State.Idle)

    /**
     * Current connection state. Starts at [State.Idle] and progresses through
     * [State.Connecting] → [State.Connected] → [State.Closed] (or [State.Error]).
     */
    val state: StateFlow<State> = _state.asStateFlow()

    private var connection: Moq? = null
    private var receiveBandwidth: BandwidthConsumer? = null
    private var monitorJob: Job? = null
    private val closeMutex = kotlinx.coroutines.sync.Mutex()

    private val activePublishers = mutableMapOf<String, Publisher>()

    /**
     * Opens the QUIC connection.
     *
     * Suspends until the handshake is complete. Once this function returns, [state] is
     * [State.Connected] and the session may publish or create broadcast subscriptions.
     *
     * A session can be connected only once. Create a new [Session] after [close].
     *
     * @throws IllegalStateException if called on a session that has already been started.
     * @throws Exception if the connection attempt fails (state becomes [State.Error]).
     */
    suspend fun connect() {
        check(_state.value == State.Idle) { "Session already started" }
        _state.value = State.Connecting
        Log.d(TAG, "Connecting to $url")
        try {
            val newConnection = OriginProducer(OriginConfig()).use { consumeOrigin ->
                OriginProducer(OriginConfig()).use { publishOrigin ->
                    Moq.connect(
                        url,
                        ClientConfig(
                            tls = ClientTls(systemRoots = true),
                            backoff = Backoff(timeout = Duration.ofSeconds(10)),
                            publish = publishOrigin,
                            consume = consumeOrigin,
                        ),
                    )
                }
            }
            connection = newConnection
            val newSession = newConnection.session
            receiveBandwidth = newSession.recvBandwidth()
            _state.value = State.Connected
            Log.d(TAG, "Connected successfully")

            monitorJob = scope.launch {
                try {
                    newSession.closed()
                } catch (e: Exception) {
                    Log.w(TAG, "Session closed with error: $e")
                    _state.compareAndSet(State.Connected, State.Error("Session ended: $e"))
                    close()
                    return@launch
                }

                if (_state.value == State.Connected) {
                    Log.w(TAG, "Session ended unexpectedly")
                    _state.value = State.Error("Session ended unexpectedly")
                    close()
                }
            }
        } catch (e: Exception) {
            Log.e(TAG, "Connection failed: ${e.message}", e)
            _state.value = State.Error(e.message ?: "Connection failed")
            tearDown()
            throw e
        }
    }

    /**
     * Returns the latest transport statistics for this relay connection.
     *
     * Call this periodically when an application needs live connection diagnostics. The
     * snapshot is available only while the session is [State.Connected], and individual
     * fields may still be `null` when the transport cannot report them or has not produced
     * an estimate.
     */
    fun connectionStats(): ConnectionStats? {
        if (_state.value != State.Connected) return null
        return connection?.session?.stats()?.toConnectionStats(receiveBandwidth?.rate())
    }

    /**
     * Announces a publisher at the given broadcast path.
     *
     * Configure the [Publisher] first, call this method to register the broadcast with the
     * relay, then call [Publisher.start] to begin sending media or data.
     *
     * @param path Broadcast path on the relay (e.g. `"live/my-stream"`).
     * @param publisher A configured [Publisher] with at least one track added.
     * @throws IllegalStateException if the session is not connected or already publishes at
     *   the same [path].
     */
    fun publish(path: String, publisher: Publisher) {
        check(_state.value == State.Connected) { "Session must be connected before publishing" }
        check(!activePublishers.containsKey(path)) {
            "Already publishing at '$path'. Call unpublish() first."
        }
        val currentConnection = connection ?: error("MoQ connection not available")
        Log.d(TAG, "Publishing broadcast at '$path'")
        val route = currentConnection.route(path)
        try {
            publisher.attachRoute(route)
        } catch (t: Throwable) {
            // Unpublish the path we just created; the publisher never owned it.
            try { route.close() } catch (_: Exception) {}
            throw t
        }
        activePublishers[path] = publisher
    }

    /**
     * Stops publishing at the given path.
     *
     * If [path] is active, this calls [Publisher.stop] for the associated publisher. If the
     * path is not active, this method does nothing.
     */
    suspend fun unpublish(path: String) {
        val publisher = activePublishers.remove(path) ?: return
        Log.d(TAG, "Unpublishing broadcast at '$path'")
        publisher.stop()
    }

    /**
     * Closes the session and releases all resources.
     *
     * Safe to call from any thread. No-op if the session is already [State.Closed].
     * After this returns, [state] is [State.Closed] and background work owned by this
     * session is cancelled.
     */
    suspend fun close() = kotlinx.coroutines.withContext(kotlinx.coroutines.NonCancellable) {
        closeMutex.lock()
        try {
            if (_state.value != State.Closed) {
                _state.value = State.Closed
                tearDown()
            }
        } finally { closeMutex.unlock() }
    }

    private suspend fun tearDown() {
        activePublishers.values.forEach { publisher ->
            try {
                publisher.stop()
            } catch (e: Exception) {
                Log.w(TAG, "Failed to stop publisher during teardown", e)
            }
        }
        activePublishers.clear()

        monitorJob?.cancel()
        monitorJob = null

        receiveBandwidth?.close()
        receiveBandwidth = null
        try {
            connection?.close()
        } catch (e: Exception) {
            Log.w(TAG, "Failed to close MoQ connection", e)
        }
        connection = null

        scope.cancel()
        Log.d(TAG, "Teardown complete")
    }
}
