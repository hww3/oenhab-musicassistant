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

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicReference;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.eclipse.jetty.websocket.api.Callback;
import org.eclipse.jetty.websocket.api.Session;
import org.eclipse.jetty.websocket.client.WebSocketClient;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.openhab.binding.musicassistant.internal.api.dto.EventMessageDto;
import org.openhab.binding.musicassistant.internal.api.dto.ServerInfoMessageDto;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

/**
 * @author William Welliver - Initial contribution
 */
@NonNullByDefault
public class MusicAssistantWebSocketClientTest {

    private MusicAssistantWebSocketClient client = createClient();
    private final AtomicReference<@Nullable ServerInfoMessageDto> receivedServerInfo = new AtomicReference<>();
    private final AtomicReference<@Nullable EventMessageDto> receivedEvent = new AtomicReference<>();
    private final AtomicReference<@Nullable String> receivedRawResponse = new AtomicReference<>();

    private static MusicAssistantWebSocketClient createClient() {
        WebSocketClient wsClient = mock(WebSocketClient.class);
        return new MusicAssistantWebSocketClient(wsClient, Executors.newSingleThreadScheduledExecutor());
    }

    @BeforeEach
    public void setUp() {
        client = createClient();
        receivedServerInfo.set(null);
        receivedEvent.set(null);
        receivedRawResponse.set(null);
        client.addEventListener(new MusicAssistantEventListener() {
            @Override
            public void onServerInfoReceived(ServerInfoMessageDto info) {
                receivedServerInfo.set(info);
            }

            @Override
            public void onEventReceived(EventMessageDto event) {
                receivedEvent.set(event);
            }

            @Override
            public void onConnectionEstablished() {
            }

            @Override
            public void onConnectionError(Throwable cause) {
            }

            @Override
            public void onAuthFailed(String reason) {
            }

            @Override
            public void onRawResponseReceived(String rawJson) {
                receivedRawResponse.set(rawJson);
            }
        });
    }

    private String loadFixture(String name) throws IOException {
        try (InputStream is = getClass().getResourceAsStream("/json/" + name)) {
            assertNotNull(is, "Fixture not found: " + name);
            return new String(is.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    @Test
    public void testServerInfoMessageDiscrimination() throws IOException {
        client.onWebSocketText(loadFixture("server_info.json"));
        ServerInfoMessageDto info = receivedServerInfo.get();
        assertNotNull(info);
        assertEquals("test-server-id", info.serverId);
        assertEquals("2.9.9", info.serverVersion);
        assertEquals(31, info.schemaVersion);
    }

    @Test
    public void testEventMessageDiscrimination() throws IOException {
        client.onWebSocketText(loadFixture("player_updated_event.json"));
        EventMessageDto event = receivedEvent.get();
        assertNotNull(event);
        assertEquals("player_updated", event.event);
        assertEquals("test-player-id", event.objectId);
    }

    @Test
    public void testQueueUpdatedEventDiscrimination() throws IOException {
        client.onWebSocketText(loadFixture("queue_updated_event.json"));
        EventMessageDto event = receivedEvent.get();
        assertNotNull(event);
        assertEquals("queue_updated", event.event);
    }

    @Test
    public void testSuccessResultCompletesCommandFuture() throws IOException {
        String messageId = "test-msg-id";
        CompletableFuture<JsonElement> future = new CompletableFuture<>();
        client.getPendingCommands().put(messageId, future);

        client.onWebSocketText(loadFixture("auth_success.json"));

        assertTrue(future.isDone());
        assertFalse(future.isCompletedExceptionally());
    }

    @Test
    public void testErrorResultCompletesCommandFutureExceptionally() throws IOException {
        String messageId = "test-msg-id";
        CompletableFuture<JsonElement> future = new CompletableFuture<>();
        client.getPendingCommands().put(messageId, future);

        client.onWebSocketText(loadFixture("auth_error.json"));

        assertTrue(future.isDone());
        assertTrue(future.isCompletedExceptionally());
    }

    @Test
    public void testErrorResultCarriesServerErrorCode() throws IOException {
        CompletableFuture<JsonElement> future = new CompletableFuture<>();
        client.getPendingCommands().put("test-msg-id", future);

        client.onWebSocketText(loadFixture("auth_error.json"));

        ExecutionException e = assertThrows(ExecutionException.class, future::get);
        MusicAssistantCommandException cause = assertInstanceOf(MusicAssistantCommandException.class, e.getCause());
        assertEquals(23, cause.getErrorCode());
    }

    @Test
    public void testSendCommandTimesOutWithoutReply() {
        Session session = mock(Session.class);
        when(session.isOpen()).thenReturn(true);
        client.onWebSocketOpen(session);

        CompletableFuture<JsonElement> future = client.sendCommand("players/all", null, Duration.ofMillis(50));

        ExecutionException e = assertThrows(ExecutionException.class, () -> future.get(5, TimeUnit.SECONDS));
        assertInstanceOf(TimeoutException.class, e.getCause());
        assertTrue(client.getPendingCommands().isEmpty());
        client.dispose();
    }

    @Test
    public void testReconnectDelayDoublesAndResetsOnceConnectionIsSetUp() {
        ScheduledExecutorService scheduler = mock(ScheduledExecutorService.class);
        doReturn(mock(ScheduledFuture.class)).when(scheduler).schedule(any(Runnable.class), anyLong(), any());
        MusicAssistantWebSocketClient backoffClient = new MusicAssistantWebSocketClient(mock(WebSocketClient.class),
                scheduler);
        backoffClient.start("ws://localhost:8095/ws");

        backoffClient.onWebSocketError(new IOException("Connection refused"));
        ArgumentCaptor<Runnable> reconnect = ArgumentCaptor.forClass(Runnable.class);
        verify(scheduler).schedule(reconnect.capture(), eq(5L), eq(TimeUnit.SECONDS));

        reconnect.getValue().run();
        verify(scheduler).schedule(any(Runnable.class), eq(10L), eq(TimeUnit.SECONDS));

        Session session = mock(Session.class);
        when(session.isOpen()).thenReturn(true);
        backoffClient.onWebSocketOpen(session);
        backoffClient.resetReconnectDelay();
        backoffClient.onWebSocketClose(1006, "gone");
        verify(scheduler, times(2)).schedule(any(Runnable.class), eq(5L), eq(TimeUnit.SECONDS));
    }

    @Test
    public void testReconnectDelayKeepsGrowingWhenSetupFailsAfterConnecting() {
        ScheduledExecutorService scheduler = mock(ScheduledExecutorService.class);
        doReturn(mock(ScheduledFuture.class)).when(scheduler).schedule(any(Runnable.class), anyLong(), any());
        MusicAssistantWebSocketClient backoffClient = new MusicAssistantWebSocketClient(mock(WebSocketClient.class),
                scheduler);
        backoffClient.start("ws://localhost:8095/ws");
        Session session = mock(Session.class);
        when(session.isOpen()).thenReturn(true);

        backoffClient.onWebSocketOpen(session);
        backoffClient.reconnect();
        backoffClient.onWebSocketClose(1000, "");
        ArgumentCaptor<Runnable> reconnect = ArgumentCaptor.forClass(Runnable.class);
        verify(scheduler).schedule(reconnect.capture(), eq(5L), eq(TimeUnit.SECONDS));

        // Connecting again does not start the delay over; only a connection that is set up does.
        reconnect.getValue().run();
        backoffClient.onWebSocketOpen(session);
        backoffClient.reconnect();
        backoffClient.onWebSocketClose(1000, "");
        verify(scheduler, times(1)).schedule(any(Runnable.class), eq(5L), eq(TimeUnit.SECONDS));
        verify(scheduler).schedule(any(Runnable.class), eq(20L), eq(TimeUnit.SECONDS));
    }

    @Test
    public void testOwnCloseIsNotAConnectionError() {
        MusicAssistantEventListener listener = mock(MusicAssistantEventListener.class);
        client.addEventListener(listener);
        Session session = mock(Session.class);
        when(session.isOpen()).thenReturn(true);
        client.onWebSocketOpen(session);

        client.reconnect();
        // The server answers our close with its own status and no reason.
        client.onWebSocketClose(1000, "");

        verify(listener, never()).onConnectionError(any());
    }

    @Test
    public void testServerCloseIsAConnectionError() {
        MusicAssistantEventListener listener = mock(MusicAssistantEventListener.class);
        client.addEventListener(listener);
        Session session = mock(Session.class);
        when(session.isOpen()).thenReturn(true);
        client.onWebSocketOpen(session);

        client.onWebSocketClose(1000, "");

        verify(listener).onConnectionError(any());
    }

    @Test
    public void testDisposedClientDoesNotConnectAgain() throws Exception {
        WebSocketClient wsClient = mock(WebSocketClient.class);
        MusicAssistantWebSocketClient disposedClient = new MusicAssistantWebSocketClient(wsClient,
                Executors.newSingleThreadScheduledExecutor());

        disposedClient.dispose();
        disposedClient.start("ws://localhost:8095/ws");

        verify(wsClient, never()).connect(any(), any(URI.class));
    }

    @Test
    public void testSendCommandFailsFutureWhenWriteFails() {
        Session session = mock(Session.class);
        when(session.isOpen()).thenReturn(true);
        doAnswer(invocation -> {
            Callback callback = invocation.getArgument(1);
            callback.fail(new IOException("broken pipe"));
            return null;
        }).when(session).sendText(anyString(), any());
        client.onWebSocketOpen(session);

        CompletableFuture<JsonElement> future = client.sendCommand("players/all", null);

        assertTrue(future.isCompletedExceptionally());
        assertTrue(client.getPendingCommands().isEmpty());
        client.dispose();
    }

    @Test
    public void testSendCommandStaysPendingUntilResult() {
        Session session = mock(Session.class);
        when(session.isOpen()).thenReturn(true);
        client.onWebSocketOpen(session);

        CompletableFuture<JsonElement> future = client.sendCommand("players/all", null);

        verify(session).sendText(argThat(json -> json.contains("\"command\":\"players/all\"")), any());
        assertFalse(future.isDone());
        assertEquals(1, client.getPendingCommands().size());
        client.dispose();
    }

    @Test
    public void testSendRawThrowsWhenNotConnectedButStillAssignsMessageId() {
        JsonObject message = new JsonObject();
        message.addProperty("command", "some/command");

        assertThrows(IOException.class, () -> client.sendRaw(message));

        assertTrue(message.has("message_id"));
        assertFalse(message.get("message_id").getAsString().isBlank());
    }

    @Test
    public void testEnsureMessageIdGeneratesIdWhenMissing() {
        JsonObject message = new JsonObject();

        String id = MusicAssistantWebSocketClient.ensureMessageId(message);

        assertFalse(id.isBlank());
        assertEquals(id, message.get("message_id").getAsString());
    }

    @Test
    public void testEnsureMessageIdPreservesExistingId() {
        JsonObject message = new JsonObject();
        message.addProperty("message_id", "custom-id");

        String id = MusicAssistantWebSocketClient.ensureMessageId(message);

        assertEquals("custom-id", id);
        assertEquals("custom-id", message.get("message_id").getAsString());
    }

    @Test
    public void testSendRawPreservesCallerSuppliedMessageId() {
        JsonObject message = new JsonObject();
        message.addProperty("message_id", "custom-id");
        message.addProperty("command", "some/command");

        assertThrows(IOException.class, () -> client.sendRaw(message));

        assertEquals("custom-id", message.get("message_id").getAsString());
    }

    @Test
    public void testWatchedResponseIsForwardedToListenerAndRemovedFromWatchList() throws IOException {
        client.getWatchedMessageIds().add("test-msg-id");

        client.onWebSocketText(loadFixture("auth_success.json"));

        assertNotNull(receivedRawResponse.get());
        assertTrue(receivedRawResponse.get().contains("test-msg-id"));
        assertFalse(client.getWatchedMessageIds().contains("test-msg-id"));
    }

    @Test
    public void testUnwatchedResponseIsNotForwardedToRawListener() throws IOException {
        // "test-msg-id" (the id in auth_success.json) was never registered via sendRaw/watch list,
        // so this must NOT be routed to the raw-response listener - it's an ordinary internal
        // command response (matched against pendingCommands elsewhere, not tested here).
        client.onWebSocketText(loadFixture("auth_success.json"));

        assertNull(receivedRawResponse.get());
    }
}
