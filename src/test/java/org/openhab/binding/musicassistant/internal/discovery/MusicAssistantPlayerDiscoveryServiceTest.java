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
package org.openhab.binding.musicassistant.internal.discovery;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.openhab.binding.musicassistant.internal.MusicAssistantBindingConstants.*;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.openhab.binding.musicassistant.internal.api.dto.PlayerDto;
import org.openhab.binding.musicassistant.internal.handler.MusicAssistantBridgeHandler;
import org.openhab.core.config.discovery.DiscoveryListener;
import org.openhab.core.config.discovery.DiscoveryResult;
import org.openhab.core.config.discovery.DiscoveryService;
import org.openhab.core.thing.Bridge;
import org.openhab.core.thing.ThingUID;

/**
 * Tests for {@link MusicAssistantPlayerDiscoveryService}.
 *
 * @author William Welliver - Initial contribution
 */
@NonNullByDefault
public class MusicAssistantPlayerDiscoveryServiceTest {

    private MusicAssistantPlayerDiscoveryService service = new MusicAssistantPlayerDiscoveryService();
    private DiscoveryListener listener = mock(DiscoveryListener.class);

    @BeforeEach
    public void setUp() {
        service = new MusicAssistantPlayerDiscoveryService();
        listener = mock(DiscoveryListener.class);

        MusicAssistantBridgeHandler bridgeHandler = mock(MusicAssistantBridgeHandler.class);
        Bridge bridge = mock(Bridge.class);
        when(bridge.getUID()).thenReturn(new ThingUID("musicassistant", "server", "test-bridge"));
        when(bridgeHandler.getThing()).thenReturn(bridge);

        service.setThingHandler(bridgeHandler);
        service.addDiscoveryListener(listener);
    }

    @Test
    public void testAddPlayerDiscoveryCreatesCorrectResult() {
        PlayerDto player = new PlayerDto();
        player.playerId = "test-player-id";
        player.name = "Test Player";
        player.available = true;
        player.enabled = true;
        player.provider = "squeezelite";
        player.type = "player";

        service.addPlayerDiscovery(player);

        ArgumentCaptor<DiscoveryResult> captor = ArgumentCaptor.forClass(DiscoveryResult.class);
        verify(listener).thingDiscovered(any(DiscoveryService.class), captor.capture());
        DiscoveryResult result = captor.getValue();
        assertNotNull(result);
        assertEquals(THING_TYPE_PLAYER, result.getThingTypeUID());
        assertEquals("test-player-id", result.getProperties().get(PROPERTY_PLAYER_ID));
        assertEquals("Test Player", result.getLabel());
    }

    @Test
    public void testUnavailablePlayerIsNotDiscovered() {
        PlayerDto player = new PlayerDto();
        player.playerId = "unavailable-player";
        player.name = "Unavailable Player";
        player.available = false;
        player.enabled = true;

        service.addPlayerDiscovery(player);

        verify(listener, never()).thingDiscovered(any(), any());
    }

    @Test
    public void testDisabledPlayerIsNotDiscovered() {
        PlayerDto player = new PlayerDto();
        player.playerId = "disabled-player";
        player.name = "Disabled Player";
        player.available = true;
        player.enabled = false;

        service.addPlayerDiscovery(player);

        verify(listener, never()).thingDiscovered(any(), any());
    }
}
