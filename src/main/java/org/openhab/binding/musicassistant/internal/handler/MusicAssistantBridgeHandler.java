/*
 * Copyright (c) 2010-2026 Contributors to the openHAB project
 *
 * See the NOTICE file(s) distributed with this work for additional
 * information.
 *
 * This program and the accompanying materials are made available under the
 * terms of the Eclipse Public License 2.0 which is available at
 * http://www.eclipse.org/legal/epl-2.0
 *
 * SPDX-License-Identifier: EPL-2.0
 */
package org.openhab.binding.musicassistant.internal.handler;

import static org.openhab.binding.musicassistant.internal.MusicAssistantBindingConstants.*;
import static org.openhab.binding.musicassistant.internal.discovery.MusicAssistantPlayerDiscoveryService.isDiscoverable;

import java.io.IOException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.openhab.binding.musicassistant.internal.api.MusicAssistantCommandException;
import org.openhab.binding.musicassistant.internal.api.MusicAssistantEventListener;
import org.openhab.binding.musicassistant.internal.api.MusicAssistantPlayerListener;
import org.openhab.binding.musicassistant.internal.api.MusicAssistantWebSocketClient;
import org.openhab.binding.musicassistant.internal.api.dto.EventMessageDto;
import org.openhab.binding.musicassistant.internal.api.dto.PlayerDto;
import org.openhab.binding.musicassistant.internal.api.dto.PlayerQueueDto;
import org.openhab.binding.musicassistant.internal.api.dto.PlaylistDto;
import org.openhab.binding.musicassistant.internal.api.dto.ServerInfoMessageDto;
import org.openhab.binding.musicassistant.internal.config.MusicAssistantBridgeConfiguration;
import org.openhab.binding.musicassistant.internal.discovery.MusicAssistantPlayerDiscoveryService;
import org.openhab.core.io.net.http.WebSocketFactory;
import org.openhab.core.library.types.DecimalType;
import org.openhab.core.library.types.StringType;
import org.openhab.core.thing.Bridge;
import org.openhab.core.thing.ChannelUID;
import org.openhab.core.thing.ThingStatus;
import org.openhab.core.thing.ThingStatusDetail;
import org.openhab.core.thing.binding.BaseBridgeHandler;
import org.openhab.core.thing.binding.ThingHandlerService;
import org.openhab.core.types.Command;
import org.openhab.core.types.RefreshType;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.google.gson.JsonSyntaxException;
import com.google.gson.ToNumberPolicy;

/**
 * The {@link MusicAssistantBridgeHandler} manages the Music Assistant websocket connection and dispatches
 * bridge-level events to child handlers.
 *
 * @author William Welliver - Initial contribution
 */
@NonNullByDefault
public class MusicAssistantBridgeHandler extends BaseBridgeHandler implements MusicAssistantEventListener {

    private static final int RETRY_MINUTES = 5;
    private static final int PLAYLIST_PAGE_SIZE = 500;
    private static final int PLAYLIST_REFRESH_DELAY_SECONDS = 5;
    // MA removes a player it merges into another one before it lists it under the other one.
    private static final Duration PLAYER_REMOVAL_DELAY = Duration.ofSeconds(30);

    private final Logger logger = LoggerFactory.getLogger(MusicAssistantBridgeHandler.class);
    private final WebSocketFactory wsFactory;
    private @Nullable MusicAssistantWebSocketClient wsClient;
    private final ConcurrentHashMap<String, MusicAssistantPlayerListener> playerListeners = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, PlayerDto> playerRegistry = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, PlayerQueueDto> queueRegistry = new ConcurrentHashMap<>();
    private @Nullable MusicAssistantPlayerDiscoveryService discoveryService;
    private @Nullable ScheduledFuture<?> initialConnectionFuture;
    private @Nullable ScheduledFuture<?> retryFuture;
    private @Nullable ScheduledFuture<?> playlistRefreshFuture;
    private String uri = "";
    private final Gson gson = new GsonBuilder().setObjectToNumberStrategy(ToNumberPolicy.LONG_OR_DOUBLE).create();

    private volatile @Nullable ServerInfoMessageDto lastServerInfo;
    private volatile List<PlaylistDto> playlists = List.of();
    private volatile Set<String> loadedProviders = Set.of();
    // Players that left Music Assistant, waiting to be reported gone; see handlePlayerRemoved.
    private final Map<String, ScheduledFuture<?>> pendingRemovals = new ConcurrentHashMap<>();
    // Seconds to add to the local clock to get the server clock.
    private volatile double serverTimeOffset;

    private final @Nullable String autoDetectedCallbackUrl;

    public MusicAssistantBridgeHandler(Bridge bridge, WebSocketFactory wsFactory,
            @Nullable String autoDetectedCallbackUrl) {
        super(bridge);
        this.wsFactory = wsFactory;
        this.autoDetectedCallbackUrl = autoDetectedCallbackUrl;
    }

    @Override
    public void initialize() {
        MusicAssistantBridgeConfiguration config = getConfigAs(MusicAssistantBridgeConfiguration.class);

        if (!config.isValid()) {
            updateStatus(ThingStatusDetail.CONFIGURATION_ERROR, "@text/offline.conf-error.missing-config");
            return;
        }

        stopJobs();

        MusicAssistantWebSocketClient existingClient = wsClient;
        if (existingClient != null) {
            existingClient.removeEventListener(this);
            existingClient.dispose();
        }

        MusicAssistantWebSocketClient newClient = new MusicAssistantWebSocketClient(
                wsFactory.getCommonWebSocketClient(), scheduler);
        newClient.addEventListener(this);
        wsClient = newClient;

        updateStatus(ThingStatus.UNKNOWN);

        String uri = "ws://" + config.hostname + ":" + config.port + "/ws";
        this.uri = uri;
        initialConnectionFuture = scheduler.schedule(() -> newClient.start(uri), 0, TimeUnit.SECONDS);
    }

    @Override
    public void dispose() {
        stopJobs();

        MusicAssistantWebSocketClient client = wsClient;
        if (client != null) {
            client.removeEventListener(this);
            client.dispose();
            wsClient = null;
        }

        super.dispose();
    }

    @Override
    public void handleCommand(ChannelUID channelUID, Command command) {
        if (command instanceof RefreshType) {
            updateBridgeChannels();
            return;
        }
        if (!CHANNEL_API_REQUEST.equals(channelUID.getIdWithoutGroup()) || !(command instanceof StringType)) {
            // All other bridge channels are read-only.
            return;
        }

        JsonObject message;
        try {
            message = JsonParser.parseString(command.toString()).getAsJsonObject();
        } catch (JsonSyntaxException | IllegalStateException e) {
            logger.warn("Ignoring invalid JSON sent to the API request channel: {}", e.getMessage());
            // No message_id could be determined from unparseable input, so the synthesized error
            // response is emitted without one - still useful for a client generically watching
            // apiResponse after writing to apiRequest, just not correlatable to a specific id.
            sendClientErrorResponse(null, "Invalid JSON: " + e.getMessage());
            return;
        }

        String messageId = MusicAssistantWebSocketClient.ensureMessageId(message);

        MusicAssistantWebSocketClient client = wsClient;
        if (client == null) {
            logger.warn("Cannot send API request: not connected");
            sendClientErrorResponse(messageId, "Not connected to Music Assistant server");
            return;
        }

        try {
            client.sendRaw(message);
        } catch (IOException e) {
            logger.warn("Failed to send API request: {}", e.getMessage());
            sendClientErrorResponse(messageId, "Failed to send request: " + e.getMessage());
        }
    }

    /**
     * Synthesizes a client-side error response - never actually sent to or received from MA - and
     * routes it through the normal {@code onRawResponseReceived} path (i.e. straight to the
     * apiResponse channel), so a client watching that channel can tell "this request will never
     * get a real reply" apart from silently waiting forever. Uses
     * {@link MusicAssistantBindingConstants#API_REQUEST_CLIENT_ERROR_CODE} as a sentinel
     * {@code error_code} that can never collide with a genuine MA server error code.
     *
     * @param messageId the request's message id to correlate against, or {@code null} if it could
     *            not be determined (e.g. the input JSON itself was unparseable)
     * @param details a human-readable description of why the request could not be sent
     */
    private void sendClientErrorResponse(@Nullable String messageId, String details) {
        JsonObject error = new JsonObject();
        if (messageId != null) {
            error.addProperty("message_id", messageId);
        }
        error.addProperty("error_code", API_REQUEST_CLIENT_ERROR_CODE);
        error.addProperty("details", details);
        onRawResponseReceived(gson.toJson(error));
    }

    @Override
    public void onServerInfoReceived(ServerInfoMessageDto serverInfo) {
        logger.debug("Received server info: MA {} schema {}", serverInfo.serverVersion, serverInfo.schemaVersion);
        lastServerInfo = serverInfo;
        updateBridgeChannels();
        if (!serverInfo.serverId.isBlank()) {
            updateProperty(PROPERTY_SERVER_ID, serverInfo.serverId);
        }

        if (serverInfo.schemaVersion < MIN_SUPPORTED_SCHEMA_VERSION) {
            updateStatus(ThingStatusDetail.CONFIGURATION_ERROR, "@text/offline.conf-error.unsupported-schema");
            stopAndRetryLater();
            return;
        }
        if (serverInfo.minSupportedSchemaVersion > API_SCHEMA_VERSION) {
            updateStatus(ThingStatusDetail.CONFIGURATION_ERROR, "@text/offline.conf-error.server-too-new");
            stopAndRetryLater();
            return;
        }

        MusicAssistantWebSocketClient client = wsClient;
        if (client == null) {
            return;
        }

        MusicAssistantBridgeConfiguration config = getConfigAs(MusicAssistantBridgeConfiguration.class);
        JsonObject authArgs = new JsonObject();
        authArgs.addProperty("token", config.token);

        client.sendCommand("auth", authArgs).thenAccept(result -> {
            logger.debug("Authentication successful");
            fetchServerTimeOffset();
            fetchProviders();
            fetchQueuesThenPlayers();
            fetchPlaylists();
        }).exceptionally(ex -> {
            Throwable cause = ex.getCause();
            if (!(ex instanceof CompletionException) || cause == null) {
                cause = ex;
            }
            if (cause instanceof MusicAssistantCommandException) {
                onAuthFailed(messageFromThrowable(cause));
            } else {
                logger.debug("Authentication did not complete: {}", messageFromThrowable(cause));
                client.reconnect();
            }
            return null;
        });
    }

    @Override
    public void onConnectionEstablished() {
        updateBridgeChannels();
        updateStatus(ThingStatus.ONLINE);
    }

    @Override
    public void onConnectionError(Throwable cause) {
        String message = messageFromThrowable(cause);

        if (message.contains("Binding shutdown")
                || getThing().getStatusInfo().getStatusDetail() == ThingStatusDetail.CONFIGURATION_ERROR) {
            logger.debug("Ignoring connection error because bridge is stopping or has a configuration error: {}",
                    message);
            return;
        }

        logger.debug("Connection error: {}", message);
        updateStatus(ThingStatusDetail.COMMUNICATION_ERROR, message);
    }

    @Override
    public void onAuthFailed(String reason) {
        logger.warn("Authentication failed: {}", reason);
        updateStatus(ThingStatusDetail.CONFIGURATION_ERROR, "@text/offline.conf-error.invalid-token");
        stopAndRetryLater();
    }

    @Override
    public void onRawResponseReceived(String rawJson) {
        updateState(CHANNEL_API_RESPONSE, new StringType(rawJson));
    }

    @Override
    public void onEventReceived(EventMessageDto event) {
        switch (event.event) {
            case "player_added":
            case "player_updated":
                handlePlayerEvent(event, "player_added".equals(event.event));
                break;
            case "player_removed":
                handlePlayerRemoved(event.objectId);
                break;
            case "queue_added":
            case "queue_updated":
            case "queue_items_updated":
                handleQueueUpdatedEvent(event);
                break;
            case "media_item_added":
            case "media_item_updated":
            case "media_item_deleted":
                if (event.objectId.contains("://playlist/")) {
                    schedulePlaylistRefresh();
                }
                break;
            case "music_sync_completed":
                schedulePlaylistRefresh();
                break;
            case "providers_updated":
                JsonElement providers = event.data;
                if (providers != null) {
                    loadedProviders = providerIds(providers);
                }
                break;
            default:
                logger.trace("Ignoring event type: {}", event.event);
                break;
        }
    }

    @Override
    public Collection<Class<? extends ThingHandlerService>> getServices() {
        return Set.of(MusicAssistantPlayerDiscoveryService.class);
    }

    public void registerPlayerListener(String playerId, MusicAssistantPlayerListener listener) {
        playerListeners.put(playerId, listener);
        PlayerDto player = findPlayer(playerId);
        if (player != null) {
            listener.onPlayerUpdated(player);
        }

        List<PlaylistDto> currentPlaylists = playlists;
        if (!currentPlaylists.isEmpty()) {
            listener.onPlaylistsUpdated(currentPlaylists);
        }
    }

    public void unregisterPlayerListener(String playerId) {
        playerListeners.remove(playerId);
    }

    public void registerDiscoveryService(MusicAssistantPlayerDiscoveryService service) {
        discoveryService = service;
        playerRegistry.values().forEach(service::updatePlayerDiscovery);
    }

    public void unregisterDiscoveryService() {
        discoveryService = null;
    }

    public CompletableFuture<JsonElement> sendCommand(String command, @Nullable JsonObject args) {
        return sendCommand(command, args, MusicAssistantWebSocketClient.COMMAND_TIMEOUT);
    }

    public CompletableFuture<JsonElement> sendCommand(String command, @Nullable JsonObject args, Duration timeout) {
        MusicAssistantWebSocketClient client = wsClient;
        if (client == null) {
            return CompletableFuture.failedFuture(new CancellationException("Not connected"));
        }
        return client.sendCommand(command, args, timeout);
    }

    public Map<String, PlayerDto> getPlayerRegistry() {
        return Collections.unmodifiableMap(playerRegistry);
    }

    /**
     * Returns the player with this id, or the player MA merged it into.
     */
    public @Nullable PlayerDto findPlayer(String playerId) {
        PlayerDto player = playerRegistry.get(playerId);
        if (player != null) {
            return player;
        }
        return playerRegistry.values().stream().filter(p -> p.legacyIds.contains(playerId)).findFirst().orElse(null);
    }

    public @Nullable PlayerQueueDto getQueue(String queueId) {
        return queueRegistry.get(queueId);
    }

    public double getServerTimeOffset() {
        return serverTimeOffset;
    }

    public MusicAssistantBridgeConfiguration getBridgeConfiguration() {
        return getConfigAs(MusicAssistantBridgeConfiguration.class);
    }

    /**
     * The address Music Assistant is set up to be reached at, or else the one we connect to.
     */
    public String getServerUrl() {
        ServerInfoMessageDto serverInfo = lastServerInfo;
        String baseUrl = serverInfo != null ? serverInfo.baseUrl.trim() : "";
        if (!baseUrl.isEmpty()) {
            return baseUrl.endsWith("/") ? baseUrl.substring(0, baseUrl.length() - 1) : baseUrl;
        }
        MusicAssistantBridgeConfiguration config = getBridgeConfiguration();
        String host = config.hostname.contains(":") && !config.hostname.startsWith("[") ? "[" + config.hostname + "]"
                : config.hostname;
        return "http://" + host + ":" + config.port;
    }

    public int getSchemaVersion() {
        ServerInfoMessageDto serverInfo = lastServerInfo;
        return serverInfo != null ? serverInfo.schemaVersion : 0;
    }

    /**
     * Domains and instance ids of the providers Music Assistant has loaded; empty when unknown.
     */
    public Set<String> getLoadedProviders() {
        return loadedProviders;
    }

    public @Nullable String getCallbackUrl() {
        String url = getBridgeConfiguration().callbackUrl;
        if (url.isBlank()) {
            return autoDetectedCallbackUrl;
        }
        while (url.endsWith("/")) {
            url = url.substring(0, url.length() - 1);
        }
        return url;
    }

    private void stopJobs() {
        initialConnectionFuture = cancel(initialConnectionFuture);
        retryFuture = cancel(retryFuture);
        playlistRefreshFuture = cancel(playlistRefreshFuture);
        pendingRemovals.values().forEach(future -> future.cancel(false));
        pendingRemovals.clear();
    }

    private @Nullable ScheduledFuture<?> cancel(@Nullable ScheduledFuture<?> future) {
        if (future != null) {
            future.cancel(true);
        }
        return null;
    }

    // Auth and schema errors need a change on the server or here, so only check back now and then.
    private void stopAndRetryLater() {
        MusicAssistantWebSocketClient client = wsClient;
        if (client == null) {
            return;
        }
        client.stop();
        cancel(retryFuture);
        String uri = this.uri;
        retryFuture = scheduler.schedule(() -> client.start(uri), RETRY_MINUTES, TimeUnit.MINUTES);
    }

    private void fetchServerTimeOffset() {
        MusicAssistantWebSocketClient client = wsClient;
        if (client == null) {
            return;
        }

        double sentAt = System.currentTimeMillis() / 1000.0;
        client.sendCommand("time", null).thenAccept(result -> {
            double receivedAt = System.currentTimeMillis() / 1000.0;
            serverTimeOffset = result.getAsDouble() - (sentAt + receivedAt) / 2;
            logger.debug("Server clock offset is {} s", serverTimeOffset);
        }).exceptionally(ex -> {
            // Older servers have no time command; assume the clocks match.
            logger.debug("Could not read server time: {}", messageFromThrowable(ex));
            serverTimeOffset = 0;
            return null;
        });
    }

    private void fetchProviders() {
        MusicAssistantWebSocketClient client = wsClient;
        if (client == null) {
            return;
        }

        client.sendCommand("providers", null).thenAccept(result -> loadedProviders = providerIds(result))
                .exceptionally(ex -> {
                    // Without the list, availability rests on what each item reports.
                    logger.debug("Could not read the loaded providers: {}", messageFromThrowable(ex));
                    return null;
                });
    }

    // MA matches an item's provider by domain or by instance id.
    private static Set<String> providerIds(JsonElement providers) {
        if (!providers.isJsonArray()) {
            return Set.of();
        }
        Set<String> ids = new HashSet<>();
        for (JsonElement element : providers.getAsJsonArray()) {
            if (element.isJsonObject()) {
                JsonObject provider = element.getAsJsonObject();
                for (String key : List.of("domain", "instance_id")) {
                    JsonElement id = provider.get(key);
                    if (id != null && id.isJsonPrimitive()) {
                        ids.add(id.getAsString());
                    }
                }
            }
        }
        return Set.copyOf(ids);
    }

    // The connection went away; its close already sets the status and reconnects.
    private static boolean isConnectionLoss(Throwable ex) {
        Throwable cause = ex instanceof CompletionException && ex.getCause() != null ? ex.getCause() : ex;
        return cause instanceof CancellationException;
    }

    // Queues are loaded first so players can resolve their active queue when they are dispatched.
    private void fetchQueuesThenPlayers() {
        MusicAssistantWebSocketClient client = wsClient;
        if (client == null) {
            return;
        }

        client.sendCommand("player_queues/all", null).thenApply(result -> {
            queueRegistry.clear();
            if (!result.isJsonArray()) {
                logger.debug("Unexpected response type for player_queues/all");
                return true;
            }
            for (JsonElement element : result.getAsJsonArray()) {
                try {
                    PlayerQueueDto queue = gson.fromJson(element, PlayerQueueDto.class);
                    if (queue != null && !queue.queueId.isBlank()) {
                        queueRegistry.put(queue.queueId, queue);
                    }
                } catch (RuntimeException e) {
                    logger.debug("Failed to parse queue from player_queues/all: {}", e.getMessage());
                }
            }
            queueRegistry.values().forEach(this::notifyQueueUpdated);
            return true;
        }).exceptionally(ex -> {
            if (isConnectionLoss(ex)) {
                logger.debug("Fetching queues stopped: {}", messageFromThrowable(ex));
                return false;
            }
            logger.warn("Failed to fetch queues: {}", messageFromThrowable(ex));
            return true;
        }).thenAccept(fetchPlayers -> {
            if (fetchPlayers) {
                fetchAllPlayers();
            }
        });
    }

    private void fetchAllPlayers() {
        MusicAssistantWebSocketClient client = wsClient;
        if (client == null) {
            return;
        }

        client.sendCommand("players/all", null).thenAccept(result -> {
            if (!result.isJsonArray()) {
                updateStatus(ThingStatusDetail.COMMUNICATION_ERROR, "Unexpected response type for players/all");
                return;
            }

            playerRegistry.clear();
            for (JsonElement element : result.getAsJsonArray()) {
                try {
                    PlayerDto player = gson.fromJson(element, PlayerDto.class);
                    if (player == null || player.playerId.isBlank()) {
                        continue;
                    }
                    playerRegistry.put(player.playerId, player);
                } catch (RuntimeException e) {
                    logger.debug("Failed to parse player from players/all: {}", e.getMessage());
                }
            }

            playerListeners.forEach((playerId, listener) -> {
                PlayerDto player = findPlayer(playerId);
                if (player != null) {
                    listener.onPlayerUpdated(player);
                } else {
                    // Gone while we were away, or not loaded yet; MA adds it again once it is.
                    listener.onPlayerRemoved(playerId);
                }
            });

            client.resetReconnectDelay();
            onConnectionEstablished();

            // A full scan also drops inbox entries for players removed while we were away.
            MusicAssistantPlayerDiscoveryService localDiscoveryService = discoveryService;
            if (localDiscoveryService != null) {
                localDiscoveryService.startScan();
            }
        }).exceptionally(ex -> {
            if (isConnectionLoss(ex)) {
                logger.debug("Fetching players stopped: {}", messageFromThrowable(ex));
                return null;
            }
            String message = "Failed to fetch players: " + messageFromThrowable(ex);
            logger.warn(message);
            updateStatus(ThingStatusDetail.COMMUNICATION_ERROR, message);
            client.reconnect();
            return null;
        });
    }

    private void fetchPlaylists() {
        MusicAssistantWebSocketClient client = wsClient;
        if (client == null) {
            return;
        }

        fetchPlaylistPage(client, 0, new ArrayList<>()).thenAccept(fetched -> {
            playlists = List.copyOf(fetched);
            playerListeners.values().forEach(listener -> listener.onPlaylistsUpdated(playlists));
        }).exceptionally(ex -> {
            logger.warn("Failed to fetch playlists: {}", messageFromThrowable(ex));
            return null;
        });
    }

    private CompletableFuture<List<PlaylistDto>> fetchPlaylistPage(MusicAssistantWebSocketClient client, int offset,
            List<PlaylistDto> fetched) {
        JsonObject args = new JsonObject();
        args.addProperty("limit", PLAYLIST_PAGE_SIZE);
        args.addProperty("offset", offset);

        return client.sendCommand("music/playlists/library_items", args).thenCompose(result -> {
            if (!result.isJsonArray()) {
                logger.debug("Unexpected response type for music/playlists/library_items");
                return CompletableFuture.completedFuture(fetched);
            }
            JsonArray page = result.getAsJsonArray();
            for (JsonElement element : page) {
                try {
                    PlaylistDto playlist = gson.fromJson(element, PlaylistDto.class);
                    if (playlist != null && playlist.name != null && playlist.uri != null) {
                        fetched.add(playlist);
                    }
                } catch (RuntimeException e) {
                    logger.debug("Failed to parse playlist from music/playlists/library_items: {}", e.getMessage());
                }
            }
            return page.size() < PLAYLIST_PAGE_SIZE ? CompletableFuture.completedFuture(fetched)
                    : fetchPlaylistPage(client, offset + page.size(), fetched);
        });
    }

    // Library changes come in bursts, so wait for them to settle before reloading.
    private void schedulePlaylistRefresh() {
        ScheduledFuture<?> future = playlistRefreshFuture;
        if (future == null || future.isDone()) {
            playlistRefreshFuture = scheduler.schedule(this::fetchPlaylists, PLAYLIST_REFRESH_DELAY_SECONDS,
                    TimeUnit.SECONDS);
        }
    }

    private void handlePlayerEvent(EventMessageDto event, boolean isNewPlayerEvent) {
        JsonElement data = event.data;
        if (data == null || data.isJsonNull()) {
            return;
        }

        try {
            PlayerDto player = gson.fromJson(data, PlayerDto.class);
            if (player == null) {
                return;
            }

            String playerId = !player.playerId.isBlank() ? player.playerId : event.objectId;
            if (playerId.isBlank()) {
                return;
            }

            player.playerId = playerId;
            // A disabled player gets a last update and then leaves MA's player list.
            PlayerDto previous = player.enabled ? playerRegistry.put(playerId, player)
                    : playerRegistry.remove(playerId);

            notifyPlayerUpdated(player);

            // Only touch the inbox when the player comes or goes; updates arrive constantly while playing.
            MusicAssistantPlayerDiscoveryService localDiscoveryService = discoveryService;
            if (localDiscoveryService != null
                    && (isNewPlayerEvent || previous == null || isDiscoverable(previous) != isDiscoverable(player))) {
                localDiscoveryService.updatePlayerDiscovery(player);
            }

            updateBridgeChannels();
        } catch (RuntimeException e) {
            logger.debug("Failed to parse {} event payload: {}", event.event, e.getMessage());
        }
    }

    private void handlePlayerRemoved(String playerId) {
        if (playerId.isBlank()) {
            return;
        }
        PlayerDto removed = playerRegistry.remove(playerId);
        queueRegistry.remove(playerId);

        MusicAssistantPlayerDiscoveryService localDiscoveryService = discoveryService;
        if (localDiscoveryService != null) {
            localDiscoveryService.removePlayerDiscovery(playerId);
        }

        // Things set up with an id merged into the removed player lose it too.
        Set<String> ids = new HashSet<>();
        ids.add(playerId);
        if (removed != null) {
            ids.addAll(removed.legacyIds);
        }
        // A player merged into another one comes back under the other one's id, so check again later.
        for (String id : ids) {
            if (playerListeners.containsKey(id)) {
                ScheduledFuture<?> previous = pendingRemovals.put(id, scheduler.schedule(() -> {
                    pendingRemovals.remove(id);
                    MusicAssistantPlayerListener listener = playerListeners.get(id);
                    if (listener != null && findPlayer(id) == null) {
                        listener.onPlayerRemoved(id);
                    }
                }, playerRemovalDelay().toMillis(), TimeUnit.MILLISECONDS));
                if (previous != null) {
                    previous.cancel(false);
                }
            }
        }
        updateBridgeChannels();
    }

    protected Duration playerRemovalDelay() {
        return PLAYER_REMOVAL_DELAY;
    }

    // Things set up with the id of a player MA has since merged into this one get its updates too.
    private void notifyPlayerUpdated(PlayerDto player) {
        MusicAssistantPlayerListener listener = playerListeners.get(player.playerId);
        if (listener != null) {
            listener.onPlayerUpdated(player);
        }
        for (String legacyId : player.legacyIds) {
            MusicAssistantPlayerListener legacyListener = playerListeners.get(legacyId);
            if (legacyListener != null) {
                legacyListener.onPlayerUpdated(player);
            }
        }
    }

    private void handleQueueUpdatedEvent(EventMessageDto event) {
        JsonElement data = event.data;
        if (data == null || data.isJsonNull()) {
            return;
        }

        try {
            PlayerQueueDto queue = gson.fromJson(data, PlayerQueueDto.class);
            if (queue == null) {
                return;
            }

            String queueId = !queue.queueId.isBlank() ? queue.queueId : event.objectId;
            if (queueId.isBlank()) {
                return;
            }

            queue.queueId = queueId;
            queueRegistry.put(queueId, queue);
            notifyQueueUpdated(queue);
        } catch (RuntimeException e) {
            logger.debug("Failed to parse {} event payload: {}", event.event, e.getMessage());
        }
    }

    // Every listener gets every queue: synced and grouped players play from another player's queue.
    private void notifyQueueUpdated(PlayerQueueDto queue) {
        playerListeners.values().forEach(listener -> listener.onQueueUpdated(queue));
    }

    private void updateBridgeChannels() {
        ServerInfoMessageDto serverInfo = lastServerInfo;
        if (serverInfo != null) {
            updateState(CHANNEL_STATUS, new StringType(serverInfo.status));
            updateState(CHANNEL_VERSION, new StringType(serverInfo.serverVersion));
        }
        updateState(CHANNEL_PLAYER_COUNT, new DecimalType(playerRegistry.size()));
    }

    private String messageFromThrowable(Throwable throwable) {
        String message = throwable.getMessage();
        return message != null ? message : throwable.getClass().getSimpleName();
    }
}
