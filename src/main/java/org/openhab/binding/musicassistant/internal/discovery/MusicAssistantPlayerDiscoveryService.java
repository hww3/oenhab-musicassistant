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

import static org.openhab.binding.musicassistant.internal.MusicAssistantBindingConstants.*;

import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.openhab.binding.musicassistant.internal.api.dto.DeviceInfoDto;
import org.openhab.binding.musicassistant.internal.api.dto.PlayerDto;
import org.openhab.binding.musicassistant.internal.handler.MusicAssistantBridgeHandler;
import org.openhab.core.config.discovery.AbstractThingHandlerDiscoveryService;
import org.openhab.core.config.discovery.DiscoveryResult;
import org.openhab.core.config.discovery.DiscoveryResultBuilder;
import org.openhab.core.thing.ThingStatus;
import org.openhab.core.thing.ThingTypeUID;
import org.openhab.core.thing.ThingUID;
import org.osgi.service.component.annotations.Activate;
import org.osgi.service.component.annotations.Component;
import org.osgi.service.component.annotations.ServiceScope;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Discovers player things from a connected Music Assistant bridge.
 *
 * @author William Welliver - Initial contribution
 */
@Component(scope = ServiceScope.PROTOTYPE, service = MusicAssistantPlayerDiscoveryService.class)
@NonNullByDefault
public class MusicAssistantPlayerDiscoveryService
        extends AbstractThingHandlerDiscoveryService<MusicAssistantBridgeHandler> {
    public static final Set<ThingTypeUID> SUPPORTED_THING_TYPES = Set.of(THING_TYPE_PLAYER);
    private static final int SEARCH_TIME = 30;
    private static final int BACKGROUND_DISCOVERY_INTERVAL_SECONDS = 60;
    // A restarted server lists its players as their providers load, so a missing one may still come.
    private static final Duration MISSING_PLAYER_GRACE = Duration.ofMinutes(10);
    // Devices that show, light up, capture or control, but do not play audio.
    private static final Set<String> NON_AUDIO_PLAYER_TYPES = Set.of("protocol", "display", "visualizer", "light",
            "source", "controller");

    private final Logger logger = LoggerFactory.getLogger(MusicAssistantPlayerDiscoveryService.class);
    private @Nullable ScheduledFuture<?> backgroundDiscoveryFuture;

    @Activate
    public MusicAssistantPlayerDiscoveryService() {
        super(MusicAssistantBridgeHandler.class, SUPPORTED_THING_TYPES, SEARCH_TIME, true);
    }

    @Override
    public void initialize() {
        thingHandler.registerDiscoveryService(this);
        super.initialize();
    }

    @Override
    public void dispose() {
        super.dispose();
        thingHandler.unregisterDiscoveryService();
    }

    @Override
    public void startScan() {
        // Before the first players/all the registry is empty or stale.
        if (thingHandler.getThing().getStatus() != ThingStatus.ONLINE) {
            return;
        }
        Instant scanStart = Instant.now();
        thingHandler.getPlayerRegistry().values().forEach(this::updatePlayerDiscovery);
        // Removing an entry also drops it being ignored, so only drop players MA stopped listing.
        removeOlderResults(scanStart.minus(MISSING_PLAYER_GRACE), thingHandler.getThing().getUID());
    }

    @Override
    protected void startBackgroundDiscovery() {
        backgroundDiscoveryFuture = scheduler.scheduleWithFixedDelay(this::startScan, 0,
                BACKGROUND_DISCOVERY_INTERVAL_SECONDS, TimeUnit.SECONDS);
    }

    @Override
    protected void stopBackgroundDiscovery() {
        ScheduledFuture<?> future = backgroundDiscoveryFuture;
        if (future != null) {
            future.cancel(true);
            backgroundDiscoveryFuture = null;
        }
    }

    /**
     * Whether a player belongs in the inbox: one the Music Assistant UI shows for playback. One that is
     * only unavailable for now stays, so an entry the user ignored stays ignored.
     */
    public static boolean isDiscoverable(PlayerDto player) {
        return player.enabled && !player.hideInUi && !player.isPrivate && !NON_AUDIO_PLAYER_TYPES.contains(player.type);
    }

    /**
     * Adds the player to the inbox, or takes it out when it is no longer discoverable.
     */
    public void updatePlayerDiscovery(PlayerDto player) {
        if (!isDiscoverable(player)) {
            removePlayerDiscovery(player.playerId);
            return;
        }

        ThingUID bridgeUID = thingHandler.getThing().getUID();
        ThingUID thingUID = playerThingUID(player.playerId);

        Map<String, Object> properties = new HashMap<>();
        properties.put(PROPERTY_PLAYER_ID, player.playerId);
        properties.put(PROPERTY_PROVIDER, player.provider);
        properties.put(PROPERTY_PLAYER_TYPE, player.type);
        DeviceInfoDto deviceInfo = player.deviceInfo;
        if (deviceInfo != null) {
            properties.put(PROPERTY_MODEL, deviceInfo.model);
            properties.put(PROPERTY_MANUFACTURER, deviceInfo.manufacturer);
        }
        // playerId is the config parameter for the player thing
        properties.put("playerId", player.playerId);

        DiscoveryResult result = DiscoveryResultBuilder.create(thingUID).withThingType(THING_TYPE_PLAYER)
                .withProperties(properties).withBridge(bridgeUID).withRepresentationProperty(PROPERTY_PLAYER_ID)
                .withLabel(player.name).build();

        thingDiscovered(result);
        logger.debug("Discovered player: {} ({})", player.name, player.playerId);
    }

    public void removePlayerDiscovery(String playerId) {
        thingRemoved(playerThingUID(playerId));
    }

    private ThingUID playerThingUID(String playerId) {
        // Use player_id as the thing UID suffix (sanitize for valid UID chars)
        String thingIdSuffix = playerId.replaceAll("[^a-zA-Z0-9_-]", "_");
        return new ThingUID(THING_TYPE_PLAYER, thingHandler.getThing().getUID(), thingIdSuffix);
    }
}
