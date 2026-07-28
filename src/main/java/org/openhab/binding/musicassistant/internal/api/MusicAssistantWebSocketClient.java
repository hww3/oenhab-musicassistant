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
package org.openhab.binding.musicassistant.internal.api;

import java.io.IOException;
import java.net.URI;
import java.net.URISyntaxException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArraySet;
import java.util.concurrent.Future;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.eclipse.jetty.websocket.api.Session;
import org.eclipse.jetty.websocket.api.StatusCode;
import org.eclipse.jetty.websocket.api.WebSocketListener;
import org.eclipse.jetty.websocket.client.WebSocketClient;
import org.openhab.binding.musicassistant.internal.api.dto.ErrorResultMessageDto;
import org.openhab.binding.musicassistant.internal.api.dto.EventMessageDto;
import org.openhab.binding.musicassistant.internal.api.dto.ServerInfoMessageDto;
import org.openhab.binding.musicassistant.internal.api.dto.SuccessResultMessageDto;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonElement;
import com.google.gson.JsonNull;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.google.gson.ToNumberPolicy;

/**
 * WebSocket client for communicating with the Music Assistant server.
 *
 * @author William Welliver - Initial contribution
 */
@NonNullByDefault
public class MusicAssistantWebSocketClient implements WebSocketListener {

    private static final int RECONNECT_INTERVAL_MINUTES = 2;
    private static final int KEEPALIVE_INTERVAL_SECONDS = 25;
    private static final String BINDING_SHUTDOWN_MESSAGE = "Binding shutdown";
    // MA responses (e.g. players/all with sync groups) and events can exceed Jetty's default
    // 64 KiB WebSocket text message limit, causing the server to close with code 1009
    // (Message Too Big). Raise the limit the same way the zwavejs binding's reference client does.
    private static final int MAX_MESSAGE_SIZE = 1048576 * 4; // 4 MiB

    private final Logger logger = LoggerFactory.getLogger(MusicAssistantWebSocketClient.class);
    private final WebSocketClient wsClient;
    private final ScheduledExecutorService scheduler;
    private final Gson gson = new GsonBuilder().setObjectToNumberStrategy(ToNumberPolicy.LONG_OR_DOUBLE).create();
    private final String token;

    private final Set<MusicAssistantEventListener> eventListeners = new CopyOnWriteArraySet<>();
    private final ConcurrentHashMap<String, CompletableFuture<JsonElement>> pendingCommands = new ConcurrentHashMap<>();
    // Message IDs registered via sendRaw() whose eventual result/error_code response must be
    // forwarded verbatim to listeners via onRawResponseReceived, then forgotten (one-shot).
    // Disjoint from pendingCommands by construction: sendRaw() never populates pendingCommands,
    // and sendCommand() never populates this set, so internal typed commands (auth, players/all,
    // etc.) can never leak into the raw-response channel.
    private final Set<String> watchedMessageIds = ConcurrentHashMap.newKeySet();
    private final Object lifecycleLock = new Object();
    private final Object sendLock = new Object();

    private volatile @Nullable Session session;
    private @Nullable Future<?> sessionFuture;
    private @Nullable ScheduledFuture<?> keepAliveFuture;
    private @Nullable ScheduledFuture<?> reconnectFuture;
    private volatile String uri = "";
    private volatile boolean shuttingDown = false;
    private volatile boolean authenticated = false;

    public MusicAssistantWebSocketClient(WebSocketClient wsClient, ScheduledExecutorService scheduler, String token) {
        this.wsClient = wsClient;
        this.scheduler = scheduler;
        this.token = token;
    }

    public void start(String uri) {
        logger.debug("Connecting to Music Assistant WebSocket server");
        synchronized (lifecycleLock) {
            this.uri = uri;
            startLocked();
        }
    }

    private void startLocked() {
        if (shuttingDown) {
            return;
        }
        if (hasActiveConnectionOrAttempt()) {
            logger.debug("Skipping connect attempt because a connection or connection attempt is already active");
            return;
        }
        try {
            shuttingDown = false;
            sessionFuture = wsClient.connect(this, new URI(uri));
        } catch (IOException | URISyntaxException e) {
            if (e.getCause() instanceof InterruptedException) {
                Thread.currentThread().interrupt();
            }
            logger.debug("Failed to connect to Music Assistant WebSocket server ({}): {}", uri, e.getMessage());
            notifyConnectionError(
                    new IllegalStateException("Failed to connect to Music Assistant WebSocket server", e));
            scheduleReconnect();
        }
    }

    public void stop() {
        logger.debug("Disconnecting from Music Assistant WebSocket server");
        synchronized (lifecycleLock) {
            shuttingDown = true;
            authenticated = false;
            closeSessionLocked(this.session, StatusCode.NORMAL, BINDING_SHUTDOWN_MESSAGE);
            this.session = null;

            stopReconnectJobLocked();
            cancelPendingCommandsLocked(new CancellationException("Connection stopped"));
            watchedMessageIds.clear();
        }
    }

    public void dispose() {
        logger.debug("Disposing MusicAssistantWebSocketClient");

        stop();

        eventListeners.clear();
        cancelPendingCommandsLocked(new CancellationException("Client disposed"));
        logger.debug("MusicAssistantWebSocketClient disposed");
    }

    public void addEventListener(MusicAssistantEventListener listener) {
        eventListeners.add(listener);
    }

    public void removeEventListener(MusicAssistantEventListener listener) {
        eventListeners.remove(listener);
    }

    /**
     * Package-private accessor for testing.
     */
    ConcurrentHashMap<String, CompletableFuture<JsonElement>> getPendingCommands() {
        return pendingCommands;
    }

    /**
     * Package-private accessor for testing.
     */
    Set<String> getWatchedMessageIds() {
        return watchedMessageIds;
    }

    public CompletableFuture<JsonElement> sendCommand(String command, @Nullable JsonObject args) {
        String messageId = UUID.randomUUID().toString();
        CompletableFuture<JsonElement> future = new CompletableFuture<>();
        pendingCommands.put(messageId, future);

        JsonObject msg = new JsonObject();
        msg.addProperty("message_id", messageId);
        msg.addProperty("command", command);
        if (args != null) {
            msg.add("args", args);
        }

        String json = gson.toJson(msg);
        Session session = this.session;
        try {
            if (session == null || !session.isOpen()) {
                pendingCommands.remove(messageId);
                future.completeExceptionally(new IllegalStateException("Not connected"));
                return future;
            }
            logger.trace("SEND | {}", json);
            synchronized (sendLock) {
                session.getRemote().sendString(json);
            }
        } catch (IOException e) {
            pendingCommands.remove(messageId);
            future.completeExceptionally(e);
        }
        return future;
    }

    /**
     * Ensures {@code message} has a {@code message_id} field, generating a random one if absent
     * (existing values, of any type, are preserved as-is via {@code getAsString()}). Exposed as a
     * static utility (not just used internally by {@link #sendRaw}) so a caller can determine -
     * and correlate against - the message id BEFORE knowing whether sending will actually succeed,
     * e.g. to synthesize a client-side error response when sending is skipped entirely (no
     * connection) rather than only after a send attempt fails.
     *
     * @param message the message to mutate in place
     * @return the message id that is now guaranteed to be present on {@code message}
     */
    public static String ensureMessageId(JsonObject message) {
        JsonElement idElement = message.get("message_id");
        String messageId = idElement != null && !idElement.isJsonNull() ? idElement.getAsString()
                : UUID.randomUUID().toString();
        message.addProperty("message_id", messageId);
        return messageId;
    }

    /**
     * Sends a raw, caller-constructed JSON message over the WebSocket connection as-is (no
     * command/args wrapping, unlike {@link #sendCommand}). If {@code message} has no
     * {@code message_id} field, one is generated and inserted before sending. The generated (or
     * preserved) message id is registered so that the eventual result/error_code response for it
     * is forwarded to listeners via {@link MusicAssistantEventListener#onRawResponseReceived} -
     * see {@link #onWebSocketText} - instead of being matched against {@link #pendingCommands}.
     *
     * @param message the message to send; mutated in place to ensure a {@code message_id} field
     * @return the message id that was sent (either the caller-supplied one or a newly generated one)
     * @throws IOException if not connected or the underlying send fails
     */
    public String sendRaw(JsonObject message) throws IOException {
        String messageId = ensureMessageId(message);

        Session session = this.session;
        if (session == null || !session.isOpen()) {
            throw new IOException("Not connected");
        }

        watchedMessageIds.add(messageId);
        String json = gson.toJson(message);
        try {
            logger.trace("SEND | {}", json);
            synchronized (sendLock) {
                session.getRemote().sendString(json);
            }
        } catch (IOException e) {
            watchedMessageIds.remove(messageId);
            throw e;
        }
        return messageId;
    }

    @Override
    public void onWebSocketClose(int statusCode, @NonNullByDefault({}) String reason) {
        String closeReason = reason != null ? reason : "";
        logger.debug("Closing WebSocket with status code {}, reason '{}'", statusCode, closeReason);

        notifyConnectionError(new RuntimeException("Connection closed: " + statusCode + " " + closeReason));

        synchronized (lifecycleLock) {
            authenticated = false;
            stopKeepAliveLocked();
            this.session = null;
            stopSessionFutureLocked();
            cancelPendingCommandsLocked(new CancellationException("Connection closed"));
            watchedMessageIds.clear();
        }

        if (statusCode == StatusCode.NORMAL && BINDING_SHUTDOWN_MESSAGE.equals(closeReason)) {
            logger.debug("Music Assistant WebSocket server connection closed normally");
            return;
        }
        scheduleReconnect();
    }

    @Override
    public void onWebSocketConnect(@NonNullByDefault({}) Session session) {
        synchronized (lifecycleLock) {
            if (shuttingDown) {
                logger.debug("WebSocket connected but client is shutting down, closing session");
                closeSessionLocked(session, StatusCode.SHUTDOWN, BINDING_SHUTDOWN_MESSAGE);
                this.session = null;
                return;
            }

            logger.debug("onWebSocketConnect('{}')", session);
            this.session = session;
            authenticated = false;

            session.getPolicy().setMaxTextMessageSize(MAX_MESSAGE_SIZE);
            session.getPolicy().setInputBufferSize(MAX_MESSAGE_SIZE);

            keepAliveFuture = scheduler.scheduleWithFixedDelay(() -> {
                try {
                    ByteBuffer payload = ByteBuffer.wrap("Ping".getBytes(StandardCharsets.UTF_8));
                    session.getRemote().sendPing(payload);
                } catch (IOException e) {
                    logger.warn("Problem sending periodic Ping: {}", e.getMessage());
                }
            }, KEEPALIVE_INTERVAL_SECONDS, KEEPALIVE_INTERVAL_SECONDS, TimeUnit.SECONDS);

            stopReconnectJobLocked();
        }
    }

    @Override
    public void onWebSocketError(@NonNullByDefault({}) Throwable cause) {
        Throwable localThrowable = cause != null ? cause
                : new IllegalStateException("Null exception passed to onWebSocketError");
        logger.debug("Error during websocket communication: {}", localThrowable.getMessage());

        synchronized (lifecycleLock) {
            authenticated = false;
            if (this.session != null) {
                stopKeepAliveLocked();
                closeSessionLocked(this.session, StatusCode.SERVER_ERROR, "Error: " + localThrowable.getMessage());
                this.session = null;
            } else {
                stopSessionFutureLocked();
            }
            cancelPendingCommandsLocked(new CancellationException("Connection error"));
            watchedMessageIds.clear();
        }

        notifyConnectionError(localThrowable);
        scheduleReconnect();
    }

    @Override
    public void onWebSocketBinary(@NonNullByDefault({}) byte[] payload, int offset, int len) {
        logger.debug("Ignoring unsupported binary websocket message (offset={}, len={})", offset, len);
    }

    @Override
    public void onWebSocketText(@NonNullByDefault({}) String message) {
        try {
            JsonObject json = JsonParser.parseString(message).getAsJsonObject();
            logger.trace("RECV | {}", message);

            if (json.has("event")) {
                EventMessageDto event = gson.fromJson(json, EventMessageDto.class);
                if (event != null) {
                    handleEvent(event);
                }
            } else if (json.has("error_code")) {
                ErrorResultMessageDto error = gson.fromJson(json, ErrorResultMessageDto.class);
                if (error != null) {
                    handleErrorResult(error);
                }
            } else if (json.has("result")) {
                SuccessResultMessageDto result = gson.fromJson(json, SuccessResultMessageDto.class);
                if (result != null) {
                    handleSuccessResult(result);
                }
            } else if (json.has("server_id")) {
                ServerInfoMessageDto serverInfo = gson.fromJson(json, ServerInfoMessageDto.class);
                if (serverInfo != null) {
                    handleServerInfo(serverInfo);
                }
            } else {
                logger.debug("Received unexpected message: {}", message);
            }
            notifyWatchedResponse(json, message);
        } catch (Exception e) {
            logger.warn("Failed to parse incoming WebSocket message: {}", e.getMessage());
        }
    }

    /**
     * If {@code json}'s {@code message_id} matches one registered via {@link #sendRaw}, the raw
     * response text is forwarded to listeners and the id is removed from the watch list (one-shot).
     * This never overlaps with the {@link #pendingCommands} dispatch above it in
     * {@link #onWebSocketText}, since the two maps are populated by disjoint code paths.
     */
    private void notifyWatchedResponse(JsonObject json, String rawMessage) {
        JsonElement messageIdElement = json.get("message_id");
        if (messageIdElement == null || messageIdElement.isJsonNull()) {
            return;
        }
        if (!watchedMessageIds.remove(messageIdElement.getAsString())) {
            return;
        }
        for (MusicAssistantEventListener listener : eventListeners) {
            try {
                listener.onRawResponseReceived(rawMessage);
            } catch (Exception e) {
                logger.warn("Error notifying listener of raw API response", e);
            }
        }
    }

    private void handleServerInfo(ServerInfoMessageDto serverInfo) {
        logger.debug("Received server info: MA {} schema {}", serverInfo.serverVersion, serverInfo.schemaVersion);
        for (MusicAssistantEventListener listener : eventListeners) {
            try {
                listener.onServerInfoReceived(serverInfo);
            } catch (Exception e) {
                logger.warn("Error notifying listener", e);
            }
        }
    }

    private void handleSuccessResult(SuccessResultMessageDto result) {
        CompletableFuture<JsonElement> future = pendingCommands.remove(result.messageId);
        if (future != null) {
            JsonElement resultData = result.result;
            future.complete(resultData != null ? resultData : JsonNull.INSTANCE);
        }
    }

    private void handleErrorResult(ErrorResultMessageDto error) {
        logger.debug("Received error result for message {}: code={}, details={}", error.messageId, error.errorCode,
                error.details);
        CompletableFuture<JsonElement> future = pendingCommands.remove(error.messageId);
        if (future != null) {
            String details = error.details != null ? error.details : "no details";
            future.completeExceptionally(new RuntimeException("MA error " + error.errorCode + ": " + details));
        }
    }

    private void handleEvent(EventMessageDto event) {
        logger.trace("Received event: {} for {}", event.event, event.objectId);
        for (MusicAssistantEventListener listener : eventListeners) {
            try {
                listener.onEventReceived(event);
            } catch (Exception e) {
                logger.warn("Error notifying listener of event", e);
            }
        }
    }

    private void notifyConnectionError(Throwable cause) {
        for (MusicAssistantEventListener listener : eventListeners) {
            try {
                listener.onConnectionError(cause);
            } catch (Exception e) {
                logger.warn("Error notifying listener of connection error", e);
            }
        }
    }

    private void closeSessionLocked(@Nullable Session session, int statusCode, String reason) {
        if (session != null) {
            stopKeepAliveLocked();
            try {
                session.close(statusCode, reason);
            } catch (Exception e) {
                logger.warn("Error while closing websocket session: {}", e.getMessage());
            }
        }

        stopSessionFutureLocked();
    }

    private void stopReconnectJobLocked() {
        ScheduledFuture<?> reconnectFuture = this.reconnectFuture;
        if (reconnectFuture != null) {
            reconnectFuture.cancel(true);
            this.reconnectFuture = null;
        }
    }

    private void stopSessionFutureLocked() {
        Future<?> sessionFuture = this.sessionFuture;
        if (sessionFuture != null) {
            sessionFuture.cancel(true);
            this.sessionFuture = null;
        }
    }

    private void stopKeepAliveLocked() {
        ScheduledFuture<?> keepAliveFuture = this.keepAliveFuture;
        if (keepAliveFuture != null) {
            keepAliveFuture.cancel(true);
        }
        this.keepAliveFuture = null;
    }

    private boolean hasActiveConnectionOrAttempt() {
        Session session = this.session;
        if (session != null && session.isOpen()) {
            return true;
        }
        Future<?> sessionFuture = this.sessionFuture;
        return sessionFuture != null && !sessionFuture.isDone();
    }

    private void scheduleReconnect() {
        synchronized (lifecycleLock) {
            if (shuttingDown) {
                logger.debug("Not scheduling reconnect because client is shutting down");
                return;
            }

            ScheduledFuture<?> reconnectFuture = this.reconnectFuture;
            if (reconnectFuture != null) {
                return;
            }

            logger.info("Scheduling reconnect to Music Assistant server every {} minutes", RECONNECT_INTERVAL_MINUTES);
            this.reconnectFuture = scheduler.scheduleWithFixedDelay(() -> {
                synchronized (lifecycleLock) {
                    startLocked();
                }
            }, RECONNECT_INTERVAL_MINUTES, RECONNECT_INTERVAL_MINUTES, TimeUnit.MINUTES);
        }
    }

    private void cancelPendingCommandsLocked(CancellationException cancellationException) {
        pendingCommands.forEach((messageId, pendingFuture) -> {
            pendingFuture.completeExceptionally(cancellationException);
            pendingCommands.remove(messageId);
        });
    }
}
