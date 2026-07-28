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

import static org.mockito.ArgumentMatchers.anyDouble;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.openhab.binding.musicassistant.internal.MusicAssistantBindingConstants.*;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.junit.jupiter.api.Test;
import org.openhab.binding.musicassistant.internal.api.MusicAssistantPlayerListener;
import org.openhab.binding.musicassistant.internal.api.dto.EventMessageDto;
import org.openhab.binding.musicassistant.internal.api.dto.ServerInfoMessageDto;
import org.openhab.binding.musicassistant.internal.handler.mock.MusicAssistantBridgeHandlerMock;
import org.openhab.core.library.types.StringType;
import org.openhab.core.thing.Bridge;
import org.openhab.core.thing.ChannelUID;
import org.openhab.core.thing.ThingStatus;
import org.openhab.core.thing.ThingStatusDetail;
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
    public void testQueueTimeUpdatedEventDispatchesToListener() {
        final Bridge bridge = MusicAssistantBridgeHandlerMock.mockBridge("localhost", "test-token");
        final ThingHandlerCallback callback = mock(ThingHandlerCallback.class);
        final MusicAssistantBridgeHandlerMock handler = MusicAssistantBridgeHandlerMock.createHandler(callback, bridge);

        MusicAssistantPlayerListener listener = mock(MusicAssistantPlayerListener.class);
        handler.registerPlayerListener("test-player-id", listener);

        EventMessageDto event = new EventMessageDto();
        event.event = "queue_time_updated";
        event.objectId = "test-player-id";
        event.data = JsonParser.parseString("45.0");

        handler.onEventReceived(event);

        verify(listener).onQueueTimeUpdated(eq(45.0));
    }

    @Test
    public void testQueueTimeUpdatedEventWithInvalidPayloadIsIgnored() {
        final Bridge bridge = MusicAssistantBridgeHandlerMock.mockBridge("localhost", "test-token");
        final ThingHandlerCallback callback = mock(ThingHandlerCallback.class);
        final MusicAssistantBridgeHandlerMock handler = MusicAssistantBridgeHandlerMock.createHandler(callback, bridge);

        MusicAssistantPlayerListener listener = mock(MusicAssistantPlayerListener.class);
        handler.registerPlayerListener("test-player-id", listener);

        EventMessageDto event = new EventMessageDto();
        event.event = "queue_time_updated";
        event.objectId = "test-player-id";
        event.data = JsonParser.parseString("{\"elapsed_time\": 12.3}");

        handler.onEventReceived(event);

        verify(listener, never()).onQueueTimeUpdated(anyDouble());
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
