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
package org.openhab.binding.musicassistant.internal.handler.mock;

import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.when;

import java.time.Duration;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.openhab.binding.musicassistant.internal.config.MusicAssistantBridgeConfiguration;
import org.openhab.binding.musicassistant.internal.handler.MusicAssistantBridgeHandler;
import org.openhab.core.config.core.Configuration;
import org.openhab.core.io.net.http.WebSocketFactory;
import org.openhab.core.thing.Bridge;
import org.openhab.core.thing.ThingStatus;
import org.openhab.core.thing.ThingStatusDetail;
import org.openhab.core.thing.ThingStatusInfo;
import org.openhab.core.thing.ThingUID;
import org.openhab.core.thing.binding.ThingHandlerCallback;

/**
 * Test helper that mocks a Bridge and constructs a {@link MusicAssistantBridgeHandler} without
 * performing a real WebSocket connection.
 *
 * @author William Welliver - Initial contribution
 */
@NonNullByDefault
public class MusicAssistantBridgeHandlerMock extends MusicAssistantBridgeHandler {

    private static Configuration createConfig(String hostname, String token) {
        final Configuration config = new Configuration();
        config.put("hostname", hostname);
        config.put("port", 8095);
        config.put("token", token);
        return config;
    }

    public static Bridge mockBridge(String hostname, String token) {
        final Bridge bridge = mock(Bridge.class);
        when(bridge.getUID()).thenReturn(new ThingUID("musicassistant", "server", "test-bridge"));
        when(bridge.getConfiguration()).thenReturn(createConfig(hostname, token));
        when(bridge.getStatus()).thenReturn(ThingStatus.ONLINE);
        lenient().when(bridge.getStatusInfo())
                .thenReturn(new ThingStatusInfo(ThingStatus.UNINITIALIZED, ThingStatusDetail.NONE, null));
        return bridge;
    }

    public static MusicAssistantBridgeHandlerMock createHandler(final ThingHandlerCallback callback,
            final Bridge bridge) {
        WebSocketFactory wsFactory = mock(WebSocketFactory.class);
        final MusicAssistantBridgeHandlerMock handler = spy(new MusicAssistantBridgeHandlerMock(bridge, wsFactory));
        when(handler.getThing()).thenReturn(bridge);
        handler.setCallback(callback);
        return handler;
    }

    public Duration removalDelay = Duration.ZERO;

    public MusicAssistantBridgeHandlerMock(Bridge bridge, WebSocketFactory wsFactory) {
        super(bridge, wsFactory, null);
    }

    @Override
    protected Duration playerRemovalDelay() {
        return removalDelay;
    }

    @Override
    public void initialize() {
        var config = getConfigAs(MusicAssistantBridgeConfiguration.class);
        if (!config.isValid()) {
            updateStatus(ThingStatusDetail.CONFIGURATION_ERROR, "@text/offline.conf-error.missing-config");
            return;
        }
        updateStatus(ThingStatus.UNKNOWN);
    }
}
