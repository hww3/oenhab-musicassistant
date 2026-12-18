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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.after;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.openhab.binding.musicassistant.internal.MusicAssistantBindingConstants.*;

import java.time.Duration;
import java.util.Set;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.junit.jupiter.api.Test;
import org.openhab.binding.musicassistant.internal.api.MusicAssistantPlayerListener;
import org.openhab.binding.musicassistant.internal.api.dto.EventMessageDto;
import org.openhab.binding.musicassistant.internal.api.dto.PlayerDto;
import org.openhab.binding.musicassistant.internal.api.dto.PlayerQueueDto;
import org.openhab.binding.musicassistant.internal.api.dto.ServerInfoMessageDto;
import org.openhab.binding.musicassistant.internal.discovery.MusicAssistantPlayerDiscoveryService;
import org.openhab.binding.musicassistant.internal.handler.mock.MusicAssistantBridgeHandlerMock;
import org.openhab.core.config.core.Configuration;
import org.openhab.core.config.discovery.DiscoveryListener;
import org.openhab.core.config.discovery.DiscoveryService;
import org.openhab.core.io.net.http.WebSocketFactory;
import org.openhab.core.library.types.StringType;
import org.openhab.core.thing.Bridge;
import org.openhab.core.thing.ChannelUID;
import org.openhab.core.thing.ThingStatus;
import org.openhab.core.thing.ThingStatusDetail;
import org.openhab.core.thing.ThingUID;
import org.openhab.core.thing.binding.ThingHandlerCallback;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

/**
 * @author William Welliver - Initial contribution
 */
@NonNullByDefault
public class MusicAssistantBridgeHandlerTest {

    @Test
    public void testInvalidConfigurationSetsOfflineConfigError() {
        final Bridge bridge = MusicAssistantBridgeHandlerMock.mockBridge("", "");
        final ThingHandlerCallback callback = mock(ThingHandlerCallback.class);
        final MusicAssistantBridgeHandlerMock handler = MusicAssistantBridgeHandlerMock.createHandler(callback, bridge);

        handler.initialize();

        verify(callback).statusUpdated(eq(bridge), argThat(info -> info.getStatus() == ThingStatus.OFFLINE
                && info.getStatusDetail() == ThingStatusDetail.CONFIGURATION_ERROR));
    }

    @Test
    public void testValidConfigurationSetsUnknown() {
        final Bridge bridge = MusicAssistantBridgeHandlerMock.mockBridge("localhost", "test-token");
        final ThingHandlerCallback callback = mock(ThingHandlerCallback.class);
        final MusicAssistantBridgeHandlerMock handler = MusicAssistantBridgeHandlerMock.createHandler(callback, bridge);

        handler.initialize();

        verify(callback).statusUpdated(eq(bridge), argThat(info -> info.getStatus() == ThingStatus.UNKNOWN));
    }

    @Test
    public void testOnServerInfoReceivedWithUnsupportedSchemaSetsConfigurationError() {
        final Bridge bridge = MusicAssistantBridgeHandlerMock.mockBridge("localhost", "test-token");
        final ThingHandlerCallback callback = mock(ThingHandlerCallback.class);
        final MusicAssistantBridgeHandlerMock handler = MusicAssistantBridgeHandlerMock.createHandler(callback, bridge);

        ServerInfoMessageDto serverInfo = new ServerInfoMessageDto();
        serverInfo.serverId = "test";
        serverInfo.serverVersion = "1.0.0";
        serverInfo.schemaVersion = 10;
        serverInfo.minSupportedSchemaVersion = 5;
        serverInfo.status = "running";

        handler.onServerInfoReceived(serverInfo);

        verify(callback).statusUpdated(eq(bridge), argThat(info -> info.getStatus() == ThingStatus.OFFLINE
                && info.getStatusDetail() == ThingStatusDetail.CONFIGURATION_ERROR));
    }

    @Test
    public void testServerThatDroppedOurSchemaSetsConfigurationError() {
        final Bridge bridge = MusicAssistantBridgeHandlerMock.mockBridge("localhost", "test-token");
        final ThingHandlerCallback callback = mock(ThingHandlerCallback.class);
        final MusicAssistantBridgeHandlerMock handler = MusicAssistantBridgeHandlerMock.createHandler(callback, bridge);

        ServerInfoMessageDto serverInfo = new ServerInfoMessageDto();
        serverInfo.serverId = "test";
        serverInfo.schemaVersion = API_SCHEMA_VERSION + 10;
        serverInfo.minSupportedSchemaVersion = API_SCHEMA_VERSION + 1;

        handler.onServerInfoReceived(serverInfo);

        verify(callback).statusUpdated(eq(bridge),
                argThat(info -> info.getStatus() == ThingStatus.OFFLINE
                        && info.getStatusDetail() == ThingStatusDetail.CONFIGURATION_ERROR
                        && "@text/offline.conf-error.server-too-new".equals(info.getDescription())));
    }

    @Test
    public void testServerInfoSetsServerIdProperty() {
        final Bridge bridge = MusicAssistantBridgeHandlerMock.mockBridge("localhost", "test-token");
        final ThingHandlerCallback callback = mock(ThingHandlerCallback.class);
        final MusicAssistantBridgeHandlerMock handler = MusicAssistantBridgeHandlerMock.createHandler(callback, bridge);

        ServerInfoMessageDto serverInfo = new ServerInfoMessageDto();
        serverInfo.serverId = "823d6aa978304fd2972ef909ee7cccf2";
        serverInfo.schemaVersion = API_SCHEMA_VERSION;
        serverInfo.minSupportedSchemaVersion = MIN_SUPPORTED_SCHEMA_VERSION;

        handler.onServerInfoReceived(serverInfo);

        verify(bridge).setProperty(PROPERTY_SERVER_ID, "823d6aa978304fd2972ef909ee7cccf2");
    }

    @Test
    public void testCallbackUrlFallsBackToDetectedAddress() {
        final Bridge bridge = MusicAssistantBridgeHandlerMock.mockBridge("localhost", "test-token");
        MusicAssistantBridgeHandler handler = new MusicAssistantBridgeHandler(bridge, mock(WebSocketFactory.class),
                "http://10.0.0.5:8080");

        assertEquals("http://10.0.0.5:8080", handler.getCallbackUrl());
    }

    @Test
    public void testConfiguredCallbackUrlWinsOverDetectedAddress() {
        final Bridge bridge = MusicAssistantBridgeHandlerMock.mockBridge("localhost", "test-token");
        Configuration config = new Configuration(bridge.getConfiguration().getProperties());
        config.put("callbackUrl", "http://openhab.local:8080/");
        when(bridge.getConfiguration()).thenReturn(config);
        MusicAssistantBridgeHandler handler = new MusicAssistantBridgeHandler(bridge, mock(WebSocketFactory.class),
                "http://10.0.0.5:8080");

        assertEquals("http://openhab.local:8080", handler.getCallbackUrl());
    }

    @Test
    public void testOnAuthFailedSetsOfflineConfigurationError() {
        final Bridge bridge = MusicAssistantBridgeHandlerMock.mockBridge("localhost", "test-token");
        final ThingHandlerCallback callback = mock(ThingHandlerCallback.class);
        final MusicAssistantBridgeHandlerMock handler = MusicAssistantBridgeHandlerMock.createHandler(callback, bridge);

        handler.onAuthFailed("Invalid token");

        verify(callback).statusUpdated(eq(bridge), argThat(info -> info.getStatus() == ThingStatus.OFFLINE
                && info.getStatusDetail() == ThingStatusDetail.CONFIGURATION_ERROR));
    }

    @Test
    public void testOnRawResponseReceivedUpdatesApiResponseChannel() {
        final Bridge bridge = MusicAssistantBridgeHandlerMock.mockBridge("localhost", "test-token");
        final ThingHandlerCallback callback = mock(ThingHandlerCallback.class);
        final MusicAssistantBridgeHandlerMock handler = MusicAssistantBridgeHandlerMock.createHandler(callback, bridge);

        handler.onRawResponseReceived("{\"message_id\":\"abc\",\"result\":{}}");

        verify(callback).stateUpdated(argThat(uid -> uid.getId().equals(CHANNEL_API_RESPONSE)),
                eq(new StringType("{\"message_id\":\"abc\",\"result\":{}}")));
    }

    @Test
    public void testHandleCommandWithInvalidJsonSendsClientErrorResponseWithoutMessageId() {
        final Bridge bridge = MusicAssistantBridgeHandlerMock.mockBridge("localhost", "test-token");
        final ThingHandlerCallback callback = mock(ThingHandlerCallback.class);
        final MusicAssistantBridgeHandlerMock handler = MusicAssistantBridgeHandlerMock.createHandler(callback, bridge);

        handler.handleCommand(new ChannelUID(bridge.getUID(), CHANNEL_API_REQUEST), new StringType("not valid json"));

        verify(callback).stateUpdated(argThat(uid -> uid.getId().equals(CHANNEL_API_RESPONSE)), argThat(state -> {
            JsonObject json = JsonParser.parseString(state.toString()).getAsJsonObject();
            return json.get("error_code").getAsInt() == API_REQUEST_CLIENT_ERROR_CODE && !json.has("message_id");
        }));
    }

    @Test
    public void testHandleCommandWhenNotConnectedSendsClientErrorResponseCorrelatedToMessageId() {
        final Bridge bridge = MusicAssistantBridgeHandlerMock.mockBridge("localhost", "test-token");
        final ThingHandlerCallback callback = mock(ThingHandlerCallback.class);
        final MusicAssistantBridgeHandlerMock handler = MusicAssistantBridgeHandlerMock.createHandler(callback, bridge);

        // MusicAssistantBridgeHandlerMock.initialize() never creates a real wsClient, so this
        // naturally exercises the "not connected" branch without any WebSocket mocking.
        handler.handleCommand(new ChannelUID(bridge.getUID(), CHANNEL_API_REQUEST),
                new StringType("{\"command\":\"players/all\",\"message_id\":\"abc-123\"}"));

        verify(callback).stateUpdated(argThat(uid -> uid.getId().equals(CHANNEL_API_RESPONSE)), argThat(state -> {
            JsonObject json = JsonParser.parseString(state.toString()).getAsJsonObject();
            return "abc-123".equals(json.get("message_id").getAsString())
                    && json.get("error_code").getAsInt() == API_REQUEST_CLIENT_ERROR_CODE;
        }));
    }

    @Test
    public void testQueueUpdatedEventIsStoredAndSentToEveryListener() {
        final Bridge bridge = MusicAssistantBridgeHandlerMock.mockBridge("localhost", "test-token");
        final ThingHandlerCallback callback = mock(ThingHandlerCallback.class);
        final MusicAssistantBridgeHandlerMock handler = MusicAssistantBridgeHandlerMock.createHandler(callback, bridge);

        MusicAssistantPlayerListener leader = mock(MusicAssistantPlayerListener.class);
        MusicAssistantPlayerListener member = mock(MusicAssistantPlayerListener.class);
        handler.registerPlayerListener("leader-id", leader);
        handler.registerPlayerListener("member-id", member);

        EventMessageDto event = new EventMessageDto();
        event.event = "queue_updated";
        event.objectId = "leader-id";
        event.data = JsonParser.parseString("{\"queue_id\":\"leader-id\",\"shuffle_enabled\":true}");

        handler.onEventReceived(event);

        PlayerQueueDto stored = handler.getQueue("leader-id");
        assertNotNull(stored);
        assertTrue(stored.shuffleEnabled);
        verify(leader).onQueueUpdated(argThat(q -> "leader-id".equals(q.queueId)));
        verify(member).onQueueUpdated(argThat(q -> "leader-id".equals(q.queueId)));
    }

    @Test
    public void testQueueEventWithoutQueueIdUsesObjectId() {
        final Bridge bridge = MusicAssistantBridgeHandlerMock.mockBridge("localhost", "test-token");
        final ThingHandlerCallback callback = mock(ThingHandlerCallback.class);
        final MusicAssistantBridgeHandlerMock handler = MusicAssistantBridgeHandlerMock.createHandler(callback, bridge);

        EventMessageDto event = new EventMessageDto();
        event.event = "queue_added";
        event.objectId = "new-queue";
        event.data = JsonParser.parseString("{\"repeat_mode\":\"all\"}");

        handler.onEventReceived(event);

        PlayerQueueDto stored = handler.getQueue("new-queue");
        assertNotNull(stored);
        assertEquals("all", stored.repeatMode);
    }

    @Test
    public void testPlayerRemovedEventDropsItsQueue() {
        final Bridge bridge = MusicAssistantBridgeHandlerMock.mockBridge("localhost", "test-token");
        final ThingHandlerCallback callback = mock(ThingHandlerCallback.class);
        final MusicAssistantBridgeHandlerMock handler = MusicAssistantBridgeHandlerMock.createHandler(callback, bridge);

        EventMessageDto added = new EventMessageDto();
        added.event = "queue_updated";
        added.objectId = "gone-id";
        added.data = JsonParser.parseString("{\"queue_id\":\"gone-id\"}");
        handler.onEventReceived(added);

        EventMessageDto removed = new EventMessageDto();
        removed.event = "player_removed";
        removed.objectId = "gone-id";
        handler.onEventReceived(removed);

        assertNull(handler.getQueue("gone-id"));
    }

    private static EventMessageDto playerEvent(String event, String json) {
        JsonObject data = JsonParser.parseString(json).getAsJsonObject();
        EventMessageDto message = new EventMessageDto();
        message.event = event;
        message.data = data;
        message.objectId = data.get("player_id").getAsString();
        return message;
    }

    private static DiscoveryListener attachDiscovery(MusicAssistantBridgeHandler handler) {
        MusicAssistantPlayerDiscoveryService discovery = new MusicAssistantPlayerDiscoveryService();
        discovery.setThingHandler(handler);
        DiscoveryListener listener = mock(DiscoveryListener.class);
        discovery.addDiscoveryListener(listener);
        handler.registerDiscoveryService(discovery);
        return listener;
    }

    private static ThingUID playerThingUID(String playerId) {
        return new ThingUID(THING_TYPE_PLAYER, new ThingUID("musicassistant", "server", "test-bridge"), playerId);
    }

    @Test
    public void testPlayerRemovedEventTakesPlayerOutOfInbox() {
        final Bridge bridge = MusicAssistantBridgeHandlerMock.mockBridge("localhost", "test-token");
        final MusicAssistantBridgeHandlerMock handler = MusicAssistantBridgeHandlerMock
                .createHandler(mock(ThingHandlerCallback.class), bridge);
        DiscoveryListener inbox = attachDiscovery(handler);

        EventMessageDto removed = new EventMessageDto();
        removed.event = "player_removed";
        removed.objectId = "gone-id";
        handler.onEventReceived(removed);

        verify(inbox).thingRemoved(any(DiscoveryService.class), eq(playerThingUID("gone-id")));
    }

    @Test
    public void testDisabledPlayerLeavesRegistryAndInbox() {
        final Bridge bridge = MusicAssistantBridgeHandlerMock.mockBridge("localhost", "test-token");
        final MusicAssistantBridgeHandlerMock handler = MusicAssistantBridgeHandlerMock
                .createHandler(mock(ThingHandlerCallback.class), bridge);
        DiscoveryListener inbox = attachDiscovery(handler);

        handler.onEventReceived(playerEvent("player_added",
                "{\"player_id\":\"kitchen\",\"name\":\"Kitchen\",\"type\":\"player\",\"available\":true,\"enabled\":true}"));
        handler.onEventReceived(playerEvent("player_updated",
                "{\"player_id\":\"kitchen\",\"name\":\"Kitchen\",\"type\":\"player\",\"available\":false,\"enabled\":false}"));

        verify(inbox, timeout(1000)).thingDiscovered(any(DiscoveryService.class), any());
        verify(inbox).thingRemoved(any(DiscoveryService.class), eq(playerThingUID("kitchen")));
        assertNull(handler.findPlayer("kitchen"));
    }

    @Test
    public void testRoutinePlayerUpdatesLeaveInboxAlone() {
        final Bridge bridge = MusicAssistantBridgeHandlerMock.mockBridge("localhost", "test-token");
        final MusicAssistantBridgeHandlerMock handler = MusicAssistantBridgeHandlerMock
                .createHandler(mock(ThingHandlerCallback.class), bridge);
        DiscoveryListener inbox = attachDiscovery(handler);
        String json = "{\"player_id\":\"kitchen\",\"type\":\"player\",\"available\":true,\"enabled\":true}";

        handler.onEventReceived(playerEvent("player_updated", json));
        handler.onEventReceived(playerEvent("player_updated", json));
        handler.onEventReceived(playerEvent("player_updated", json));

        // Core hands discovered things to listeners on its scheduler, so wait for any stragglers.
        verify(inbox, after(300).times(1)).thingDiscovered(any(DiscoveryService.class), any());
        verify(inbox, never()).thingRemoved(any(), any());
    }

    @Test
    public void testThingWithIdOfMergedPlayerFollowsThePlayerItWasMergedInto() {
        final Bridge bridge = MusicAssistantBridgeHandlerMock.mockBridge("localhost", "test-token");
        final MusicAssistantBridgeHandlerMock handler = MusicAssistantBridgeHandlerMock
                .createHandler(mock(ThingHandlerCallback.class), bridge);
        MusicAssistantPlayerListener listener = mock(MusicAssistantPlayerListener.class);
        handler.registerPlayerListener("old-id", listener);

        // MA drops the merged player first, then updates the one it merged into.
        EventMessageDto removed = new EventMessageDto();
        removed.event = "player_removed";
        removed.objectId = "old-id";
        handler.onEventReceived(removed);
        handler.onEventReceived(playerEvent("player_updated",
                "{\"player_id\":\"new-id\",\"available\":true,\"enabled\":true,\"legacy_ids\":[\"old-id\"]}"));

        verify(listener).onPlayerUpdated(argThat(p -> "new-id".equals(p.playerId)));
        PlayerDto found = handler.findPlayer("old-id");
        assertNotNull(found);
        assertEquals("new-id", found.playerId);

        // Once MA lists the old id under the new player, removing it again is not a removal of the thing's player.
        clearInvocations(listener);
        handler.onEventReceived(removed);
        verify(listener, after(300).never()).onPlayerRemoved(any());
    }

    @Test
    public void testMergedPlayerIsNotReportedGoneBeforeItsNewIdIsKnown() {
        final Bridge bridge = MusicAssistantBridgeHandlerMock.mockBridge("localhost", "test-token");
        final MusicAssistantBridgeHandlerMock handler = MusicAssistantBridgeHandlerMock
                .createHandler(mock(ThingHandlerCallback.class), bridge);
        handler.removalDelay = Duration.ofMillis(300);
        MusicAssistantPlayerListener listener = mock(MusicAssistantPlayerListener.class);
        handler.registerPlayerListener("old-id", listener);

        EventMessageDto removed = new EventMessageDto();
        removed.event = "player_removed";
        removed.objectId = "old-id";
        handler.onEventReceived(removed);
        handler.onEventReceived(playerEvent("player_updated",
                "{\"player_id\":\"new-id\",\"available\":true,\"enabled\":true,\"legacy_ids\":[\"old-id\"]}"));

        verify(listener, after(600).never()).onPlayerRemoved(any());
    }

    @Test
    public void testRemovingThePlayerAThingWasMergedIntoReachesTheThing() {
        final Bridge bridge = MusicAssistantBridgeHandlerMock.mockBridge("localhost", "test-token");
        final MusicAssistantBridgeHandlerMock handler = MusicAssistantBridgeHandlerMock
                .createHandler(mock(ThingHandlerCallback.class), bridge);
        MusicAssistantPlayerListener listener = mock(MusicAssistantPlayerListener.class);
        handler.registerPlayerListener("old-id", listener);
        handler.onEventReceived(playerEvent("player_updated",
                "{\"player_id\":\"new-id\",\"available\":true,\"enabled\":true,\"legacy_ids\":[\"old-id\"]}"));

        EventMessageDto removed = new EventMessageDto();
        removed.event = "player_removed";
        removed.objectId = "new-id";
        handler.onEventReceived(removed);

        verify(listener, timeout(1000)).onPlayerRemoved("old-id");
    }

    @Test
    public void testServerUrlIsTheBaseUrlSetInMusicAssistant() {
        final Bridge bridge = MusicAssistantBridgeHandlerMock.mockBridge("localhost", "test-token");
        final MusicAssistantBridgeHandlerMock handler = MusicAssistantBridgeHandlerMock
                .createHandler(mock(ThingHandlerCallback.class), bridge);
        assertEquals("http://localhost:8095", handler.getServerUrl());

        ServerInfoMessageDto info = new ServerInfoMessageDto();
        info.schemaVersion = API_SCHEMA_VERSION;
        info.baseUrl = "https://music.example.com/";
        handler.onServerInfoReceived(info);

        assertEquals("https://music.example.com", handler.getServerUrl());
    }

    @Test
    public void testServerUrlBracketsAnIpv6Address() {
        final Bridge bridge = MusicAssistantBridgeHandlerMock.mockBridge("fe80::1", "test-token");
        final MusicAssistantBridgeHandlerMock handler = MusicAssistantBridgeHandlerMock
                .createHandler(mock(ThingHandlerCallback.class), bridge);

        assertEquals("http://[fe80::1]:8095", handler.getServerUrl());
    }

    @Test
    public void testProvidersUpdatedEventSetsTheLoadedProviders() {
        final Bridge bridge = MusicAssistantBridgeHandlerMock.mockBridge("localhost", "test-token");
        final MusicAssistantBridgeHandlerMock handler = MusicAssistantBridgeHandlerMock
                .createHandler(mock(ThingHandlerCallback.class), bridge);

        EventMessageDto event = new EventMessageDto();
        event.event = "providers_updated";
        event.data = JsonParser.parseString("[{\"domain\":\"spotify\",\"instance_id\":\"spotify--1\"}]");
        handler.onEventReceived(event);

        assertEquals(Set.of("spotify", "spotify--1"), handler.getLoadedProviders());
    }

    @Test
    public void testOnConnectionErrorSetsOfflineCommunicationError() {
        final Bridge bridge = MusicAssistantBridgeHandlerMock.mockBridge("localhost", "test-token");
        final ThingHandlerCallback callback = mock(ThingHandlerCallback.class);
        final MusicAssistantBridgeHandlerMock handler = MusicAssistantBridgeHandlerMock.createHandler(callback, bridge);

        handler.onConnectionError(new RuntimeException("Connection refused"));

        verify(callback).statusUpdated(eq(bridge), argThat(info -> info.getStatus() == ThingStatus.OFFLINE
                && info.getStatusDetail() == ThingStatusDetail.COMMUNICATION_ERROR));
    }
}
