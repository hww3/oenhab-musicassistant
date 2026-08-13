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

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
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
import org.openhab.core.config.core.Configuration;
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
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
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

    private final Logger logger = LoggerFactory.getLogger(MusicAssistantBridgeHandler.class);
    private final WebSocketFactory wsFactory;
    private @Nullable MusicAssistantWebSocketClient wsClient;
    private final ConcurrentHashMap<String, MusicAssistantPlayerListener> playerListeners = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, PlayerDto> playerRegistry = new ConcurrentHashMap<>();
    private @Nullable MusicAssistantPlayerDiscoveryService discoveryService;
    private @Nullable ScheduledFuture<?> initialConnectionFuture;
    private final Gson gson = new GsonBuilder().setObjectToNumberStrategy(ToNumberPolicy.LONG_OR_DOUBLE).create();

    private volatile @Nullable ServerInfoMessageDto lastServerInfo;
    private volatile List<PlaylistDto> playlists = List.of();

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
            updateStatus(ThingStatus.OFFLINE, ThingStatusDetail.CONFIGURATION_ERROR,
                    "@text/offline.conf-error.missing-config");
            return;
        }

        if (config.callbackUrl.isBlank() && autoDetectedCallbackUrl != null) {
            Configuration editConfig = editConfiguration();
            editConfig.put("callbackUrl", autoDetectedCallbackUrl);
            updateConfiguration(editConfig);
        }

        stopInitialConnectionJob();

        MusicAssistantWebSocketClient existingClient = wsClient;
        if (existingClient != null) {
            existingClient.removeEventListener(this);
            existingClient.dispose();
        }

        MusicAssistantWebSocketClient newClient = new MusicAssistantWebSocketClient(
                wsFactory.getCommonWebSocketClient(), scheduler, config.token);
        newClient.addEventListener(this);
        wsClient = newClient;

        updateStatus(ThingStatus.UNKNOWN);

        String uri = "ws://" + config.hostname + ":" + config.port + "/ws";
        initialConnectionFuture = scheduler.schedule(() -> newClient.start(uri), 0, TimeUnit.SECONDS);
    }

    @Override
    public void dispose() {
        stopInitialConnectionJob();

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

        if (serverInfo.schemaVersion < MIN_SUPPORTED_SCHEMA_VERSION) {
            updateStatus(ThingStatus.OFFLINE, ThingStatusDetail.CONFIGURATION_ERROR,
                    "@text/offline.conf-error.unsupported-schema");
            MusicAssistantWebSocketClient client = wsClient;
            if (client != null) {
                client.stop();
            }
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
            fetchAllPlayers();
            fetchPlaylists();
        }).exceptionally(ex -> {
            onAuthFailed(messageFromThrowable(ex));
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
        updateStatus(ThingStatus.OFFLINE, ThingStatusDetail.COMMUNICATION_ERROR, message);
    }

    @Override
    public void onAuthFailed(String reason) {
        logger.warn("Authentication failed: {}", reason);
        updateStatus(ThingStatus.OFFLINE, ThingStatusDetail.CONFIGURATION_ERROR,
                "@text/offline.conf-error.invalid-token");

        MusicAssistantWebSocketClient client = wsClient;
        if (client != null) {
            client.stop();
        }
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
                if (!event.objectId.isBlank()) {
                    playerRegistry.remove(event.objectId);
                    MusicAssistantPlayerListener listener = playerListeners.get(event.objectId);
                    if (listener != null) {
                        listener.onPlayerRemoved(event.objectId);
                    }
                }
                break;
            case "queue_updated":
                handleQueueUpdatedEvent(event);
                break;
            case "queue_time_updated":
                handleQueueTimeUpdatedEvent(event);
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
        PlayerDto player = playerRegistry.get(playerId);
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
        playerRegistry.values().forEach(service::addPlayerDiscovery);
    }

    public void unregisterDiscoveryService() {
        discoveryService = null;
    }

    public CompletableFuture<JsonElement> sendCommand(String command, @Nullable JsonObject args) {
        MusicAssistantWebSocketClient client = wsClient;
        if (client == null) {
            return CompletableFuture.failedFuture(new IllegalStateException("Not connected"));
        }
        return client.sendCommand(command, args);
    }

    public Map<String, PlayerDto> getPlayerRegistry() {
        return Collections.unmodifiableMap(playerRegistry);
    }

    public MusicAssistantBridgeConfiguration getBridgeConfiguration() {
        return getConfigAs(MusicAssistantBridgeConfiguration.class);
    }

    public @Nullable String getCallbackUrl() {
        String url = getBridgeConfiguration().callbackUrl;
        if (url.isBlank()) {
            return null;
        }
        while (url.endsWith("/")) {
            url = url.substring(0, url.length() - 1);
        }
        return url;
    }

    private void stopInitialConnectionJob() {
        ScheduledFuture<?> future = initialConnectionFuture;
        if (future != null) {
            future.cancel(true);
            initialConnectionFuture = null;
        }
    }

    private void fetchAllPlayers() {
        MusicAssistantWebSocketClient client = wsClient;
        if (client == null) {
            return;
        }

        client.sendCommand("players/all", null).thenAccept(result -> {
            if (!result.isJsonArray()) {
                updateStatus(ThingStatus.OFFLINE, ThingStatusDetail.COMMUNICATION_ERROR,
                        "Unexpected response type for players/all");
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
                PlayerDto player = playerRegistry.get(playerId);
                if (player != null) {
                    listener.onPlayerUpdated(player);
                }
            });

            MusicAssistantPlayerDiscoveryService localDiscoveryService = discoveryService;
            if (localDiscoveryService != null) {
                playerRegistry.values().forEach(localDiscoveryService::addPlayerDiscovery);
            }

            onConnectionEstablished();
        }).exceptionally(ex -> {
            String message = "Failed to fetch players: " + messageFromThrowable(ex);
            logger.warn(message);
            updateStatus(ThingStatus.OFFLINE, ThingStatusDetail.COMMUNICATION_ERROR, message);
            return null;
        });
    }

    private void fetchPlaylists() {
        MusicAssistantWebSocketClient client = wsClient;
        if (client == null) {
            return;
        }

        JsonObject args = new JsonObject();
        args.addProperty("limit", 500);

        client.sendCommand("music/playlists/library_items", args).thenAccept(result -> {
            if (!result.isJsonArray()) {
                logger.debug("Unexpected response type for music/playlists/library_items");
                return;
            }

            List<PlaylistDto> fetchedPlaylists = new ArrayList<>();
            for (JsonElement element : result.getAsJsonArray()) {
                try {
                    PlaylistDto playlist = gson.fromJson(element, PlaylistDto.class);
                    if (playlist != null && playlist.name != null && playlist.uri != null) {
                        fetchedPlaylists.add(playlist);
                    }
                } catch (RuntimeException e) {
                    logger.debug("Failed to parse playlist from music/playlists/library_items: {}", e.getMessage());
                }
            }

            playlists = List.copyOf(fetchedPlaylists);
            playerListeners.values().forEach(listener -> listener.onPlaylistsUpdated(playlists));
        }).exceptionally(ex -> {
            logger.warn("Failed to fetch playlists: {}", messageFromThrowable(ex));
            return null;
        });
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
            playerRegistry.put(playerId, player);

            MusicAssistantPlayerListener listener = playerListeners.get(playerId);
            if (listener != null) {
                listener.onPlayerUpdated(player);
            }

            if (isNewPlayerEvent) {
                MusicAssistantPlayerDiscoveryService localDiscoveryService = discoveryService;
                if (localDiscoveryService != null) {
                    localDiscoveryService.addPlayerDiscovery(player);
                }
            }

            updateBridgeChannels();
        } catch (RuntimeException e) {
            logger.debug("Failed to parse {} event payload: {}", event.event, e.getMessage());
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

            MusicAssistantPlayerListener queueListener = playerListeners.get(queueId);
            if (queueListener != null) {
                queueListener.onQueueUpdated(queue);
            }
        } catch (RuntimeException e) {
            logger.debug("Failed to parse queue_updated event payload: {}", e.getMessage());
        }
    }

    private void handleQueueTimeUpdatedEvent(EventMessageDto event) {
        JsonElement data = event.data;
        if (data == null || data.isJsonNull() || !data.isJsonPrimitive()) {
            return;
        }

        try {
            double elapsedTime = data.getAsDouble();

            String queueId = event.objectId;
            if (queueId.isBlank()) {
                return;
            }

            MusicAssistantPlayerListener listener = playerListeners.get(queueId);
            if (listener != null) {
                listener.onQueueTimeUpdated(elapsedTime);
            }
        } catch (RuntimeException e) {
            logger.debug("Failed to parse queue_time_updated event payload: {}", e.getMessage());
        }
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
