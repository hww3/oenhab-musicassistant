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
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.after;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.openhab.binding.musicassistant.internal.MusicAssistantBindingConstants.*;

import java.time.Duration;
import java.time.Instant;
import java.util.Map;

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
import org.openhab.core.thing.ThingStatus;
import org.openhab.core.thing.ThingUID;

/**
 * Tests for {@link MusicAssistantPlayerDiscoveryService}.
 *
 * @author William Welliver - Initial contribution
 */
@NonNullByDefault
public class MusicAssistantPlayerDiscoveryServiceTest {

    private static final ThingUID BRIDGE_UID = new ThingUID("musicassistant", "server", "test-bridge");

    private MusicAssistantPlayerDiscoveryService service = new MusicAssistantPlayerDiscoveryService();
    private DiscoveryListener listener = mock(DiscoveryListener.class);
    private MusicAssistantBridgeHandler bridgeHandler = mock(MusicAssistantBridgeHandler.class);
    private Bridge bridge = mock(Bridge.class);

    @BeforeEach
    public void setUp() {
        service = new MusicAssistantPlayerDiscoveryService();
        listener = mock(DiscoveryListener.class);

        bridgeHandler = mock(MusicAssistantBridgeHandler.class);
        bridge = mock(Bridge.class);
        when(bridge.getUID()).thenReturn(BRIDGE_UID);
        when(bridgeHandler.getThing()).thenReturn(bridge);

        service.setThingHandler(bridgeHandler);
        service.addDiscoveryListener(listener);
    }

    private static PlayerDto createPlayer(String playerId) {
        PlayerDto player = new PlayerDto();
        player.playerId = playerId;
        player.name = "Test Player";
        player.available = true;
        player.enabled = true;
        player.provider = "squeezelite";
        player.type = "player";
        return player;
    }

    private static ThingUID thingUID(String playerId) {
        return new ThingUID(THING_TYPE_PLAYER, BRIDGE_UID, playerId);
    }

    // Core hands discovered things to listeners on its scheduler.
    private void verifyDiscovered() {
        verify(listener, timeout(1000)).thingDiscovered(any(DiscoveryService.class), any());
    }

    private void verifyNotDiscoveredAndRemoved(PlayerDto player) {
        service.updatePlayerDiscovery(player);

        verify(listener).thingRemoved(any(DiscoveryService.class), eq(thingUID(player.playerId)));
        verify(listener, after(100).never()).thingDiscovered(any(), any());
    }

    @Test
    public void testAddPlayerDiscoveryCreatesCorrectResult() {
        service.updatePlayerDiscovery(createPlayer("test-player-id"));

        ArgumentCaptor<DiscoveryResult> captor = ArgumentCaptor.forClass(DiscoveryResult.class);
        verify(listener, timeout(1000)).thingDiscovered(any(DiscoveryService.class), captor.capture());
        DiscoveryResult result = captor.getValue();
        assertNotNull(result);
        assertEquals(THING_TYPE_PLAYER, result.getThingTypeUID());
        assertEquals("test-player-id", result.getProperties().get(PROPERTY_PLAYER_ID));
        assertEquals("Test Player", result.getLabel());
    }

    @Test
    public void testPlayerThatIsOnlyOfflineStaysInInbox() {
        PlayerDto player = createPlayer("unavailable-player");
        player.available = false;

        service.updatePlayerDiscovery(player);

        // Removing it would also drop it being ignored.
        verifyDiscovered();
        verify(listener, never()).thingRemoved(any(), any());
    }

    @Test
    public void testDisabledPlayerIsNotDiscovered() {
        PlayerDto player = createPlayer("disabled-player");
        player.enabled = false;

        verifyNotDiscoveredAndRemoved(player);
    }

    @Test
    public void testHiddenPlayerIsNotDiscovered() {
        PlayerDto player = createPlayer("hidden-player");
        player.hideInUi = true;

        verifyNotDiscoveredAndRemoved(player);
    }

    @Test
    public void testWebClientPlayerIsNotDiscovered() {
        PlayerDto player = createPlayer("browser-player");
        player.isPrivate = true;

        verifyNotDiscoveredAndRemoved(player);
    }

    @Test
    public void testDeviceThatPlaysNoAudioIsNotDiscovered() {
        PlayerDto player = createPlayer("remote");
        player.type = "controller";

        verifyNotDiscoveredAndRemoved(player);
    }

    @Test
    public void testGroupPlayerIsDiscovered() {
        PlayerDto player = createPlayer("syncgroup_1");
        player.type = "group";

        service.updatePlayerDiscovery(player);

        verifyDiscovered();
    }

    @Test
    public void testScanDropsEntriesOfPlayersNotListedForAWhile() {
        when(bridge.getStatus()).thenReturn(ThingStatus.ONLINE);
        when(bridgeHandler.getPlayerRegistry()).thenReturn(Map.of("kept", createPlayer("kept")));

        service.startScan();

        verifyDiscovered();
        // A server that just started lists its players as their providers load.
        verify(listener).removeOlderResults(any(DiscoveryService.class),
                argThat(timestamp -> timestamp.isBefore(Instant.now().minus(Duration.ofMinutes(9)))), any(),
                eq(BRIDGE_UID));
    }

    @Test
    public void testScanDoesNothingWhileBridgeIsOffline() {
        when(bridge.getStatus()).thenReturn(ThingStatus.OFFLINE);
        when(bridgeHandler.getPlayerRegistry()).thenReturn(Map.of());

        service.startScan();

        verify(listener, never()).removeOlderResults(any(), any(), any(), any());
    }
}
