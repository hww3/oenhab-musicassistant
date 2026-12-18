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
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.openhab.binding.musicassistant.internal.MusicAssistantBindingConstants.*;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.junit.jupiter.api.Test;
import org.openhab.binding.musicassistant.internal.api.dto.ItemMappingDto;
import org.openhab.binding.musicassistant.internal.api.dto.PlayerDto;
import org.openhab.binding.musicassistant.internal.api.dto.PlayerMediaDto;
import org.openhab.binding.musicassistant.internal.api.dto.PlayerQueueDto;
import org.openhab.binding.musicassistant.internal.api.dto.PlaylistDto;
import org.openhab.binding.musicassistant.internal.api.dto.QueueItemDto;
import org.openhab.binding.musicassistant.internal.api.dto.TrackDto;
import org.openhab.binding.musicassistant.internal.provider.MusicAssistantDynamicStateDescriptionProvider;
import org.openhab.core.audio.AudioHTTPServer;
import org.openhab.core.config.core.Configuration;
import org.openhab.core.library.types.IncreaseDecreaseType;
import org.openhab.core.library.types.OnOffType;
import org.openhab.core.library.types.PercentType;
import org.openhab.core.library.types.PlayPauseType;
import org.openhab.core.library.types.QuantityType;
import org.openhab.core.library.types.StringType;
import org.openhab.core.library.unit.Units;
import org.openhab.core.thing.Bridge;
import org.openhab.core.thing.Channel;
import org.openhab.core.thing.ChannelUID;
import org.openhab.core.thing.Thing;
import org.openhab.core.thing.ThingStatus;
import org.openhab.core.thing.ThingStatusDetail;
import org.openhab.core.thing.ThingStatusInfo;
import org.openhab.core.thing.ThingUID;
import org.openhab.core.thing.binding.ThingHandlerCallback;
import org.openhab.core.types.RefreshType;
import org.openhab.core.types.StateDescription;
import org.openhab.core.types.StateOption;
import org.openhab.core.types.UnDefType;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;

/**
 * Tests for {@link MusicAssistantPlayerHandler}.
 *
 * @author William Welliver - Initial contribution
 */
@NonNullByDefault
public class MusicAssistantPlayerHandlerTest {

    private static Thing mockThing(String playerId) {
        Thing thing = mock(Thing.class);
        ThingUID bridgeUID = new ThingUID("musicassistant", "server", "test-bridge");
        ThingUID thingUID = new ThingUID("musicassistant", "player", "test-bridge", "test-player");
        when(thing.getUID()).thenReturn(thingUID);
        when(thing.getBridgeUID()).thenReturn(bridgeUID);
        Configuration config = new Configuration();
        config.put("playerId", playerId);
        when(thing.getConfiguration()).thenReturn(config);
        when(thing.getProperties()).thenReturn(new HashMap<>());
        return thing;
    }

    private static class TestSetup {
        final Thing thing;
        final Bridge bridge;
        final MusicAssistantBridgeHandler bridgeHandler;
        final ThingHandlerCallback callback;
        final MusicAssistantDynamicStateDescriptionProvider stateDescriptionProvider;
        final MusicAssistantPlayerHandler handler;

        TestSetup() {
            thing = mockThing("test-player-id");
            bridge = mock(Bridge.class);
            bridgeHandler = mock(MusicAssistantBridgeHandler.class);
            when(bridge.getHandler()).thenReturn(bridgeHandler);
            when(bridge.getStatus()).thenReturn(ThingStatus.ONLINE);
            PlayerDto registeredPlayer = new PlayerDto();
            registeredPlayer.playerId = "test-player-id";
            registeredPlayer.available = true;
            registeredPlayer.enabled = true;
            when(bridgeHandler.getPlayerRegistry()).thenReturn(Map.of("test-player-id", registeredPlayer));
            when(bridgeHandler.findPlayer("test-player-id")).thenReturn(registeredPlayer);

            callback = mock(ThingHandlerCallback.class);
            when(callback.getBridge(Objects.requireNonNull(thing.getBridgeUID()))).thenReturn(bridge);

            stateDescriptionProvider = new MusicAssistantDynamicStateDescriptionProvider();
            handler = new MusicAssistantPlayerHandler(thing, stateDescriptionProvider, mock(AudioHTTPServer.class));
            handler.setCallback(callback);
            handler.initialize();
        }
    }

    private PlayerDto createTestPlayer(boolean withMedia) {
        PlayerDto player = new PlayerDto();
        player.playerId = "test-player-id";
        player.name = "Test Player";
        player.available = true;
        player.enabled = true;
        player.powered = Boolean.TRUE;
        player.playbackState = "paused";
        player.volumeLevel = Integer.valueOf(75);
        player.volumeMuted = Boolean.FALSE;
        player.provider = "squeezelite";
        player.type = "player";
        if (withMedia) {
            PlayerMediaDto media = new PlayerMediaDto();
            media.uri = "library://track/1";
            media.title = "Test Song";
            media.artist = "Test Artist";
            media.album = "Test Album";
            media.imageUrl = "http://example.com/image.jpg";
            media.duration = Integer.valueOf(180);
            player.currentMedia = media;
        }
        return player;
    }

    private static PlayerQueueDto createQueue(String queueId, boolean shuffle, String repeat) {
        PlayerQueueDto queue = new PlayerQueueDto();
        queue.queueId = queueId;
        queue.shuffleEnabled = shuffle;
        queue.repeatMode = repeat;
        return queue;
    }

    private static PlayerMediaDto createMediaAt(double elapsed, double updatedAt) {
        PlayerMediaDto media = new PlayerMediaDto();
        media.uri = "library://track/1";
        media.elapsedTime = elapsed;
        media.elapsedTimeLastUpdated = updatedAt;
        return media;
    }

    private static double now() {
        return System.currentTimeMillis() / 1000.0;
    }

    private static boolean isSecondsAbove(Object state, double min) {
        if (!(state instanceof QuantityType<?> quantity)) {
            return false;
        }
        QuantityType<?> inSeconds = quantity.toUnit(Units.SECOND);
        return inSeconds != null && inSeconds.doubleValue() > min;
    }

    @Test
    public void testOnPlayerUpdatedUpdatesChannels() {
        TestSetup t = new TestSetup();
        t.handler.onPlayerUpdated(createTestPlayer(true));

        verify(t.callback).stateUpdated(argThat(uid -> uid.getId().equals(CHANNEL_POWER)), eq(OnOffType.ON));
        verify(t.callback).stateUpdated(argThat(uid -> uid.getId().equals(CHANNEL_VOLUME)), eq(new PercentType(75)));
        verify(t.callback).stateUpdated(argThat(uid -> uid.getId().equals(CHANNEL_MUTE)), eq(OnOffType.OFF));
        verify(t.callback).stateUpdated(argThat(uid -> uid.getId().equals(CHANNEL_CURRENT_TITLE)),
                eq(new StringType("Test Song")));
        verify(t.callback).stateUpdated(argThat(uid -> uid.getId().equals(CHANNEL_CURRENT_ARTIST)),
                eq(new StringType("Test Artist")));
    }

    @Test
    public void testRefreshReplaysLastStateForItemsLinkedLater() {
        TestSetup t = new TestSetup();
        t.handler.onPlayerUpdated(createTestPlayer(true));
        clearInvocations(t.callback);

        t.handler.handleCommand(new ChannelUID(t.thing.getUID(), CHANNEL_VOLUME), RefreshType.REFRESH);
        t.handler.handleCommand(new ChannelUID(t.thing.getUID(), CHANNEL_CURRENT_TITLE), RefreshType.REFRESH);

        verify(t.callback).stateUpdated(argThat(uid -> uid.getId().equals(CHANNEL_VOLUME)), eq(new PercentType(75)));
        verify(t.callback).stateUpdated(argThat(uid -> uid.getId().equals(CHANNEL_CURRENT_TITLE)),
                eq(new StringType("Test Song")));
    }

    @Test
    public void testRefreshBeforeAnyUpdateSendsNothing() {
        TestSetup t = new TestSetup();
        clearInvocations(t.callback);

        t.handler.handleCommand(new ChannelUID(t.thing.getUID(), CHANNEL_VOLUME), RefreshType.REFRESH);

        verify(t.callback, never()).stateUpdated(argThat(uid -> uid.getId().equals(CHANNEL_VOLUME)), any());
    }

    @Test
    public void testNullCurrentMediaSetsAllMediaChannelsToUndef() {
        TestSetup t = new TestSetup();
        t.handler.onPlayerUpdated(createTestPlayer(false));

        verify(t.callback).stateUpdated(argThat(uid -> uid.getId().equals(CHANNEL_CURRENT_TITLE)), eq(UnDefType.UNDEF));
        verify(t.callback).stateUpdated(argThat(uid -> uid.getId().equals(CHANNEL_CURRENT_ARTIST)),
                eq(UnDefType.UNDEF));
        verify(t.callback).stateUpdated(argThat(uid -> uid.getId().equals(CHANNEL_CURRENT_ALBUM)), eq(UnDefType.UNDEF));
        verify(t.callback).stateUpdated(argThat(uid -> uid.getId().equals(CHANNEL_CURRENT_IMAGE)), eq(UnDefType.UNDEF));
        verify(t.callback).stateUpdated(argThat(uid -> uid.getId().equals(CHANNEL_DURATION)), eq(UnDefType.UNDEF));
    }

    @Test
    public void testHandleCommandPowerOn() {
        TestSetup t = new TestSetup();
        t.handler.handleCommand(new ChannelUID(t.thing.getUID(), CHANNEL_POWER), OnOffType.ON);

        verify(t.bridgeHandler).sendCommand(eq("players/cmd/power"), any());
    }

    @Test
    public void testHandleCommandVolumeStepsUpAndDown() {
        TestSetup t = new TestSetup();
        ChannelUID volume = new ChannelUID(t.thing.getUID(), CHANNEL_VOLUME);

        t.handler.handleCommand(volume, IncreaseDecreaseType.INCREASE);
        t.handler.handleCommand(volume, IncreaseDecreaseType.DECREASE);

        verify(t.bridgeHandler).sendCommand(eq("players/cmd/volume_up"),
                argThat(args -> "test-player-id".equals(args.get("player_id").getAsString())));
        verify(t.bridgeHandler).sendCommand(eq("players/cmd/volume_down"),
                argThat(args -> "test-player-id".equals(args.get("player_id").getAsString())));
        verify(t.bridgeHandler, never()).sendCommand(eq("players/cmd/volume_set"), any());
    }

    @Test
    public void testHandleCommandShuffleRoutesToQueueEndpoint() {
        TestSetup t = new TestSetup();
        when(t.bridgeHandler.getQueue("test-player-id")).thenReturn(createQueue("test-player-id", false, "off"));
        t.handler.handleCommand(new ChannelUID(t.thing.getUID(), CHANNEL_SHUFFLE), OnOffType.ON);

        // MA's set_shuffle(queue_id, shuffle_enabled) binds kwargs by name and silently drops
        // an unrecognized key instead of erroring - asserting only the command name (via any())
        // let a wrong arg name ("enabled" instead of "shuffle_enabled") regress silently before,
        // so the exact arg key/value must be checked here.
        verify(t.bridgeHandler).sendCommand(eq("player_queues/shuffle"),
                argThat(args -> "test-player-id".equals(args.get("queue_id").getAsString())
                        && args.get("shuffle_enabled").getAsBoolean()));
    }

    @Test
    public void testHandleCommandRepeatRoutesToQueueEndpoint() {
        TestSetup t = new TestSetup();
        when(t.bridgeHandler.getQueue("test-player-id")).thenReturn(createQueue("test-player-id", false, "off"));
        t.handler.handleCommand(new ChannelUID(t.thing.getUID(), CHANNEL_REPEAT), new StringType("all"));

        verify(t.bridgeHandler).sendCommand(eq("player_queues/repeat"), any());
    }

    @Test
    public void testHandleCommandShuffleOnSyncedPlayerTargetsLeaderQueue() {
        TestSetup t = new TestSetup();
        when(t.bridgeHandler.getQueue("leader-id")).thenReturn(createQueue("leader-id", false, "off"));
        PlayerDto player = createTestPlayer(false);
        player.activeSource = "leader-id";
        t.handler.onPlayerUpdated(player);

        t.handler.handleCommand(new ChannelUID(t.thing.getUID(), CHANNEL_SHUFFLE), OnOffType.ON);
        t.handler.handleCommand(new ChannelUID(t.thing.getUID(), CHANNEL_REPEAT), new StringType("one"));

        verify(t.bridgeHandler).sendCommand(eq("player_queues/shuffle"),
                argThat(args -> "leader-id".equals(args.get("queue_id").getAsString())));
        verify(t.bridgeHandler).sendCommand(eq("player_queues/repeat"),
                argThat(args -> "leader-id".equals(args.get("queue_id").getAsString())));
    }

    @Test
    public void testHandleCommandShuffleWithoutActiveQueueSendsNothing() {
        TestSetup t = new TestSetup();
        PlayerDto player = createTestPlayer(false);
        player.activeSource = "linein";
        t.handler.onPlayerUpdated(player);

        t.handler.handleCommand(new ChannelUID(t.thing.getUID(), CHANNEL_SHUFFLE), OnOffType.ON);

        verify(t.bridgeHandler, never()).sendCommand(eq("player_queues/shuffle"), any());
    }

    @Test
    public void testHandleCommandSeekSendsPlayerSeekWithRequestedPosition() {
        TestSetup t = new TestSetup();
        t.handler.handleCommand(new ChannelUID(t.thing.getUID(), CHANNEL_SEEK), new QuantityType<>(50, Units.SECOND));

        verify(t.bridgeHandler).sendCommand(eq("players/cmd/seek"),
                argThat(args -> "test-player-id".equals(args.get("player_id").getAsString())
                        && args.get("position").getAsInt() == 50));
    }

    @Test
    public void testHandleCommandSeekClampsToTrackDuration() {
        TestSetup t = new TestSetup();
        t.handler.onPlayerUpdated(createTestPlayer(true));
        clearInvocations(t.bridgeHandler, t.callback);

        t.handler.handleCommand(new ChannelUID(t.thing.getUID(), CHANNEL_SEEK), new QuantityType<>(999, Units.SECOND));

        // createTestPlayer(true) sets media.duration = 180
        verify(t.bridgeHandler).sendCommand(eq("players/cmd/seek"),
                argThat(args -> args.get("position").getAsInt() == 180));
    }

    @Test
    public void testHandleCommandSeekClampsNegativePositionToZero() {
        TestSetup t = new TestSetup();
        t.handler.handleCommand(new ChannelUID(t.thing.getUID(), CHANNEL_SEEK), new QuantityType<>(-10, Units.SECOND));

        verify(t.bridgeHandler).sendCommand(eq("players/cmd/seek"),
                argThat(args -> args.get("position").getAsInt() == 0));
    }

    @Test
    public void testHandleCommandSeekOptimisticallyRebasesElapsedChannel() {
        TestSetup t = new TestSetup();
        t.handler.handleCommand(new ChannelUID(t.thing.getUID(), CHANNEL_SEEK), new QuantityType<>(42, Units.SECOND));

        // The displayed elapsed time should jump to the requested position without waiting for the server.
        verify(t.callback).stateUpdated(argThat(uid -> uid.getId().equals(CHANNEL_ELAPSED)),
                eq(new QuantityType<>(42, Units.SECOND)));
    }

    @Test
    public void testHandleCommandPlaySendsPlayCommand() {
        TestSetup t = new TestSetup();
        t.handler.handleCommand(new ChannelUID(t.thing.getUID(), CHANNEL_CONTROL), PlayPauseType.PLAY);

        verify(t.bridgeHandler).sendCommand(eq("players/cmd/play"), any());
    }

    @Test
    public void testHandleCommandStopSendsStopCommandAndBouncesBackToOff() {
        TestSetup t = new TestSetup();
        // initialize() already confirms CHANNEL_STOP=OFF once; isolate the assertion below to
        // what handleCommand itself does.
        clearInvocations(t.callback);
        t.handler.handleCommand(new ChannelUID(t.thing.getUID(), CHANNEL_STOP), OnOffType.ON);

        verify(t.bridgeHandler).sendCommand(eq("players/cmd/stop"), any());
        verify(t.callback).stateUpdated(argThat(uid -> uid.getId().equals(CHANNEL_STOP)), eq(OnOffType.OFF));
    }

    @Test
    public void testHandleCommandStopIgnoresOffCommandButStillConfirmsOffState() {
        TestSetup t = new TestSetup();
        clearInvocations(t.callback);
        t.handler.handleCommand(new ChannelUID(t.thing.getUID(), CHANNEL_STOP), OnOffType.OFF);

        verify(t.bridgeHandler, never()).sendCommand(eq("players/cmd/stop"), any());
        // Must still confirm OFF: autoUpdatePolicy=veto means the framework never auto-mirrors
        // a command into state, so without this the item would get stuck reporting stale state
        // and the next real ON trigger from the UI would never be sent.
        verify(t.callback).stateUpdated(argThat(uid -> uid.getId().equals(CHANNEL_STOP)), eq(OnOffType.OFF));
    }

    @Test
    public void testInitializeSetsOnlineOnlyWhenPlayerInRegistry() {
        TestSetup t = new TestSetup();

        verify(t.callback).statusUpdated(eq(t.thing), argThat(info -> info.getStatus() == ThingStatus.ONLINE));
    }

    @Test
    public void testInitializeConfirmsStopChannelOff() {
        TestSetup t = new TestSetup();

        // Guards against stale persisted state (e.g. leftover ON from before this channel
        // became a pure momentary trigger) being shown forever, since nothing else ever
        // pushes an initial value for this autoUpdatePolicy=veto channel.
        verify(t.callback).stateUpdated(argThat(uid -> uid.getId().equals(CHANNEL_STOP)), eq(OnOffType.OFF));
    }

    @Test
    public void testInitializeSetsOfflineGoneWhenPlayerNotInRegistry() {
        Thing thing = mockThing("unknown-player-id");
        Bridge bridge = mock(Bridge.class);
        MusicAssistantBridgeHandler bridgeHandler = mock(MusicAssistantBridgeHandler.class);
        when(bridge.getHandler()).thenReturn(bridgeHandler);
        when(bridge.getStatus()).thenReturn(ThingStatus.ONLINE);
        when(bridgeHandler.findPlayer("unknown-player-id")).thenReturn(null);

        ThingHandlerCallback callback = mock(ThingHandlerCallback.class);
        when(callback.getBridge(Objects.requireNonNull(thing.getBridgeUID()))).thenReturn(bridge);

        MusicAssistantPlayerHandler handler = new MusicAssistantPlayerHandler(thing,
                new MusicAssistantDynamicStateDescriptionProvider(), mock(AudioHTTPServer.class));
        handler.setCallback(callback);
        handler.initialize();

        verify(callback).statusUpdated(eq(thing), argThat(info -> info.getStatus() == ThingStatus.OFFLINE
                && info.getStatusDetail() == org.openhab.core.thing.ThingStatusDetail.GONE));
    }

    @Test
    public void testInitializeKeepsAnUnavailablePlayerOffline() {
        Thing thing = mockThing("off-player-id");
        Bridge bridge = mock(Bridge.class);
        MusicAssistantBridgeHandler bridgeHandler = mock(MusicAssistantBridgeHandler.class);
        when(bridge.getHandler()).thenReturn(bridgeHandler);
        when(bridge.getStatus()).thenReturn(ThingStatus.ONLINE);
        PlayerDto player = new PlayerDto();
        player.playerId = "off-player-id";
        player.enabled = true;
        player.available = false;
        when(bridgeHandler.findPlayer("off-player-id")).thenReturn(player);
        ThingHandlerCallback callback = mock(ThingHandlerCallback.class);
        when(callback.getBridge(Objects.requireNonNull(thing.getBridgeUID()))).thenReturn(bridge);

        MusicAssistantPlayerHandler handler = new MusicAssistantPlayerHandler(thing,
                new MusicAssistantDynamicStateDescriptionProvider(), mock(AudioHTTPServer.class));
        handler.setCallback(callback);
        handler.initialize();

        verify(callback, never()).statusUpdated(eq(thing), argThat(info -> info.getStatus() == ThingStatus.ONLINE));
        verify(callback).statusUpdated(eq(thing), argThat(info -> info.getStatus() == ThingStatus.OFFLINE));
    }

    @Test
    public void testBridgeComingOnlineSetsStatusFromWhatTheServerReports() {
        TestSetup t = new TestSetup();
        PlayerDto player = createTestPlayer(false);
        player.available = false;
        when(t.bridgeHandler.findPlayer("test-player-id")).thenReturn(player);
        clearInvocations(t.callback);

        t.handler.bridgeStatusChanged(new ThingStatusInfo(ThingStatus.ONLINE, ThingStatusDetail.NONE, null));

        verify(t.callback).statusUpdated(eq(t.thing), argThat(
                info -> info.getStatus() == ThingStatus.OFFLINE && info.getStatusDetail() == ThingStatusDetail.NONE));
    }

    @Test
    public void testPlayerUpdateWhileBridgeIsOfflineKeepsBridgeOffline() {
        TestSetup t = new TestSetup();
        when(t.bridge.getStatus()).thenReturn(ThingStatus.OFFLINE);
        clearInvocations(t.callback);

        t.handler.onPlayerUpdated(createTestPlayer(false));

        verify(t.callback).statusUpdated(eq(t.thing), argThat(info -> info.getStatus() == ThingStatus.OFFLINE
                && info.getStatusDetail() == ThingStatusDetail.BRIDGE_OFFLINE));
    }

    @Test
    public void testOnPlayerUpdatedInterpolatesElapsedWhenPlaying() {
        TestSetup t = new TestSetup();
        PlayerDto player = createTestPlayer(false);
        player.playbackState = "playing";
        player.currentMedia = createMediaAt(100.0, now() - 5.0);

        t.handler.onPlayerUpdated(player);

        verify(t.callback).stateUpdated(argThat(uid -> uid.getId().equals(CHANNEL_ELAPSED)),
                argThat(state -> isSecondsAbove(state, 104.0)));
        t.handler.dispose();
    }

    @Test
    public void testOnPlayerUpdatedKeepsElapsedSnapshotWhenPaused() {
        TestSetup t = new TestSetup();
        PlayerDto player = createTestPlayer(false);
        player.playbackState = "paused";
        player.currentMedia = createMediaAt(50.0, now() - 5.0);

        t.handler.onPlayerUpdated(player);

        verify(t.callback).stateUpdated(argThat(uid -> uid.getId().equals(CHANNEL_ELAPSED)),
                eq(new QuantityType<>(50, Units.SECOND)));
    }

    @Test
    public void testOnPlayerUpdatedRoundsElapsedToWholeSeconds() {
        TestSetup t = new TestSetup();
        PlayerDto player = createTestPlayer(false);
        player.playbackState = "paused";
        player.currentMedia = createMediaAt(23.651318788528442, now());

        t.handler.onPlayerUpdated(player);

        verify(t.callback).stateUpdated(argThat(uid -> uid.getId().equals(CHANNEL_ELAPSED)),
                eq(new QuantityType<>(24, Units.SECOND)));
    }

    @Test
    public void testOnPlayerUpdatedCorrectsElapsedForServerClockOffset() {
        TestSetup t = new TestSetup();
        // Server clock runs 60 s ahead, and reported the position 5 s ago by its own clock.
        when(t.bridgeHandler.getServerTimeOffset()).thenReturn(60.0);
        PlayerDto player = createTestPlayer(false);
        player.playbackState = "playing";
        player.currentMedia = createMediaAt(100.0, now() + 60.0 - 5.0);

        t.handler.onPlayerUpdated(player);

        verify(t.callback).stateUpdated(argThat(uid -> uid.getId().equals(CHANNEL_ELAPSED)),
                argThat(state -> isSecondsAbove(state, 104.0) && !isSecondsAbove(state, 110.0)));
        t.handler.dispose();
    }

    @Test
    public void testOnPlayerUpdatedWithoutMediaPositionSetsElapsedUndef() {
        TestSetup t = new TestSetup();

        t.handler.onPlayerUpdated(createTestPlayer(false));

        verify(t.callback).stateUpdated(argThat(uid -> uid.getId().equals(CHANNEL_ELAPSED)), eq(UnDefType.UNDEF));
    }

    @Test
    public void testOnPlayerUpdatedDoesNotTreatZeroVolumeAsMuted() {
        TestSetup t = new TestSetup();
        PlayerDto player = createTestPlayer(false);
        player.volumeLevel = Integer.valueOf(0);
        player.volumeMuted = Boolean.FALSE;

        t.handler.onPlayerUpdated(player);

        verify(t.callback).stateUpdated(argThat(uid -> uid.getId().equals(CHANNEL_MUTE)), eq(OnOffType.OFF));
    }

    @Test
    public void testOnPlayerUpdatedKeepsMutedFlagWhenVolumeIsNonZero() {
        TestSetup t = new TestSetup();
        PlayerDto player = createTestPlayer(false);
        player.volumeLevel = Integer.valueOf(50);
        player.volumeMuted = Boolean.TRUE;

        t.handler.onPlayerUpdated(player);

        verify(t.callback).stateUpdated(argThat(uid -> uid.getId().equals(CHANNEL_MUTE)), eq(OnOffType.ON));
    }

    @Test
    public void testOnPlayerUpdatedSetsMuteUndefWhenBothVolumeAndMutedFlagAreUnknown() {
        TestSetup t = new TestSetup();
        PlayerDto player = createTestPlayer(false);
        player.volumeLevel = null;
        player.volumeMuted = null;

        t.handler.onPlayerUpdated(player);

        verify(t.callback).stateUpdated(argThat(uid -> uid.getId().equals(CHANNEL_MUTE)), eq(UnDefType.UNDEF));
    }

    @Test
    public void testOnPlayerUpdatedNeverTouchesStopChannel() {
        TestSetup t = new TestSetup();
        clearInvocations(t.callback);
        PlayerDto player = createTestPlayer(false);
        player.playbackState = "idle";

        t.handler.onPlayerUpdated(player);

        verify(t.callback, never()).stateUpdated(argThat(uid -> uid.getId().equals(CHANNEL_STOP)), any());
    }

    @Test
    public void testOnQueueUpdatedUpdatesChannels() {
        TestSetup t = new TestSetup();
        PlayerQueueDto queue = new PlayerQueueDto();
        queue.queueId = "test-player-id";
        queue.shuffleEnabled = true;
        queue.repeatMode = "all";

        t.handler.onQueueUpdated(queue);

        verify(t.callback).stateUpdated(argThat(uid -> uid.getId().equals(CHANNEL_SHUFFLE)), eq(OnOffType.ON));
        verify(t.callback).stateUpdated(argThat(uid -> uid.getId().equals(CHANNEL_REPEAT)), eq(new StringType("all")));
    }

    @Test
    public void testOnPlaylistsUpdatedSetsStateOptionsOnProvider() {
        TestSetup t = new TestSetup();
        PlaylistDto playlist = new PlaylistDto();
        playlist.name = "My Playlist";
        playlist.uri = "library://playlist/1";

        t.handler.onPlaylistsUpdated(List.of(playlist));

        ChannelUID channelUID = new ChannelUID(t.thing.getUID(), CHANNEL_PLAYLIST);
        Channel channel = mock(Channel.class);
        when(channel.getUID()).thenReturn(channelUID);

        StateDescription description = t.stateDescriptionProvider.getStateDescription(channel, null, null);

        assertNotNull(description);
        assertEquals(1, description.getOptions().size());
        assertEquals("library://playlist/1", description.getOptions().get(0).getValue());
        assertEquals("My Playlist", description.getOptions().get(0).getLabel());
    }

    @Test
    public void testOnQueueUpdatedIgnoresQueuesThePlayerIsNotPlayingFrom() {
        TestSetup t = new TestSetup();

        t.handler.onQueueUpdated(createQueue("other-player-id", true, "all"));

        verify(t.callback, never()).stateUpdated(argThat(uid -> uid.getId().equals(CHANNEL_SHUFFLE)), any());
    }

    @Test
    public void testSyncedPlayerFollowsLeaderQueue() {
        TestSetup t = new TestSetup();
        when(t.bridgeHandler.getQueue("leader-id")).thenReturn(createQueue("leader-id", true, "all"));
        PlayerDto player = createTestPlayer(false);
        player.activeSource = "leader-id";

        // Switching to the leader pulls its current queue state from the bridge.
        t.handler.onPlayerUpdated(player);
        verify(t.callback).stateUpdated(argThat(uid -> uid.getId().equals(CHANNEL_SHUFFLE)), eq(OnOffType.ON));
        verify(t.callback).stateUpdated(argThat(uid -> uid.getId().equals(CHANNEL_REPEAT)), eq(new StringType("all")));

        // Later updates to the leader's queue apply; the player's own idle queue is ignored.
        clearInvocations(t.callback);
        t.handler.onQueueUpdated(createQueue("test-player-id", false, "off"));
        verify(t.callback, never()).stateUpdated(argThat(uid -> uid.getId().equals(CHANNEL_SHUFFLE)), any());
        t.handler.onQueueUpdated(createQueue("leader-id", false, "one"));
        verify(t.callback).stateUpdated(argThat(uid -> uid.getId().equals(CHANNEL_REPEAT)), eq(new StringType("one")));
    }

    @Test
    public void testActiveSourceWithoutQueueClearsQueueChannels() {
        TestSetup t = new TestSetup();
        PlayerDto player = createTestPlayer(false);
        player.activeSource = "linein";

        t.handler.onPlayerUpdated(player);

        verify(t.callback).stateUpdated(argThat(uid -> uid.getId().equals(CHANNEL_SHUFFLE)), eq(UnDefType.UNDEF));
        verify(t.callback).stateUpdated(argThat(uid -> uid.getId().equals(CHANNEL_NEXT_TRACK_TITLE)),
                eq(UnDefType.UNDEF));
    }

    @Test
    public void testOnQueueUpdatedWithNextItemUpdatesNextTrackChannels() {
        TestSetup t = new TestSetup();
        PlayerQueueDto queue = new PlayerQueueDto();
        queue.queueId = "test-player-id";
        QueueItemDto nextItem = new QueueItemDto();
        TrackDto track = new TrackDto();
        track.name = "Next Song";
        ItemMappingDto artist = new ItemMappingDto();
        artist.name = "Next Artist";
        track.artists = List.of(artist);
        ItemMappingDto album = new ItemMappingDto();
        album.name = "Next Album";
        track.album = album;
        nextItem.mediaItem = track;
        queue.nextItem = nextItem;

        t.handler.onQueueUpdated(queue);

        verify(t.callback).stateUpdated(argThat(uid -> uid.getId().equals(CHANNEL_NEXT_TRACK_TITLE)),
                eq(new StringType("Next Song")));
        verify(t.callback).stateUpdated(argThat(uid -> uid.getId().equals(CHANNEL_NEXT_TRACK_ARTIST)),
                eq(new StringType("Next Artist")));
        verify(t.callback).stateUpdated(argThat(uid -> uid.getId().equals(CHANNEL_NEXT_TRACK_ALBUM)),
                eq(new StringType("Next Album")));
    }

    @Test
    public void testOnQueueUpdatedNextItemWithMultipleArtistsJoinsWithSlash() {
        TestSetup t = new TestSetup();
        PlayerQueueDto queue = new PlayerQueueDto();
        queue.queueId = "test-player-id";
        QueueItemDto nextItem = new QueueItemDto();
        TrackDto track = new TrackDto();
        track.name = "Duet";
        ItemMappingDto artistOne = new ItemMappingDto();
        artistOne.name = "Artist One";
        ItemMappingDto artistTwo = new ItemMappingDto();
        artistTwo.name = "Artist Two";
        track.artists = List.of(artistOne, artistTwo);
        nextItem.mediaItem = track;
        queue.nextItem = nextItem;

        t.handler.onQueueUpdated(queue);

        verify(t.callback).stateUpdated(argThat(uid -> uid.getId().equals(CHANNEL_NEXT_TRACK_ARTIST)),
                eq(new StringType("Artist One/Artist Two")));
    }

    @Test
    public void testOnQueueUpdatedWithNullNextItemSetsNextTrackChannelsToUndef() {
        TestSetup t = new TestSetup();
        PlayerQueueDto queue = new PlayerQueueDto();
        queue.queueId = "test-player-id";
        // queue.nextItem left null - simulates being at the last item in the queue.

        t.handler.onQueueUpdated(queue);

        verify(t.callback).stateUpdated(argThat(uid -> uid.getId().equals(CHANNEL_NEXT_TRACK_TITLE)),
                eq(UnDefType.UNDEF));
        verify(t.callback).stateUpdated(argThat(uid -> uid.getId().equals(CHANNEL_NEXT_TRACK_ARTIST)),
                eq(UnDefType.UNDEF));
        verify(t.callback).stateUpdated(argThat(uid -> uid.getId().equals(CHANNEL_NEXT_TRACK_ALBUM)),
                eq(UnDefType.UNDEF));
    }

    @Test
    public void testOnPlayerUpdatedSnapshotsPreviousTrackOnTrackChange() {
        TestSetup t = new TestSetup();
        PlayerDto firstPlayer = createTestPlayer(true);
        t.handler.onPlayerUpdated(firstPlayer);
        clearInvocations(t.callback);

        PlayerDto secondPlayer = createTestPlayer(false);
        PlayerMediaDto secondMedia = new PlayerMediaDto();
        secondMedia.uri = "library://track/2";
        secondMedia.title = "Second Song";
        secondMedia.artist = "Second Artist";
        secondMedia.album = "Second Album";
        secondPlayer.currentMedia = secondMedia;
        t.handler.onPlayerUpdated(secondPlayer);

        // The FIRST track's info (from createTestPlayer(true): "Test Song"/"Test Artist"/"Test
        // Album") becomes "previous" once the SECOND, different-uri track starts playing.
        verify(t.callback).stateUpdated(argThat(uid -> uid.getId().equals(CHANNEL_PREVIOUS_TRACK_TITLE)),
                eq(new StringType("Test Song")));
        verify(t.callback).stateUpdated(argThat(uid -> uid.getId().equals(CHANNEL_PREVIOUS_TRACK_ARTIST)),
                eq(new StringType("Test Artist")));
        verify(t.callback).stateUpdated(argThat(uid -> uid.getId().equals(CHANNEL_PREVIOUS_TRACK_ALBUM)),
                eq(new StringType("Test Album")));
    }

    @Test
    public void testOnPlayerUpdatedDoesNotSnapshotPreviousOnFirstTrack() {
        TestSetup t = new TestSetup();

        t.handler.onPlayerUpdated(createTestPlayer(true));

        verify(t.callback, never()).stateUpdated(argThat(uid -> uid.getId().equals(CHANNEL_PREVIOUS_TRACK_TITLE)),
                any());
    }

    @Test
    public void testOnPlayerUpdatedDoesNotSnapshotPreviousOnSameTrackRepeat() {
        TestSetup t = new TestSetup();
        t.handler.onPlayerUpdated(createTestPlayer(true));
        clearInvocations(t.callback);

        // Same track (same media.uri) reported again - e.g. a routine player_updated tick, not
        // an actual track change - must not be treated as a track boundary.
        t.handler.onPlayerUpdated(createTestPlayer(true));

        verify(t.callback, never()).stateUpdated(argThat(uid -> uid.getId().equals(CHANNEL_PREVIOUS_TRACK_TITLE)),
                any());
    }

    @Test
    public void testHandleCommandPlaylistResolvesNameThenPlaysResolvedUri() {
        TestSetup t = new TestSetup();
        JsonObject playlist = new JsonObject();
        playlist.addProperty("uri", "library://playlist/42");
        JsonArray playlists = new JsonArray();
        playlists.add(playlist);
        JsonObject searchResult = new JsonObject();
        searchResult.add("playlists", playlists);
        // play_media's "media" string argument is passed straight to the server's URI parser and
        // silently rejects bare names (confirmed via source - no error is ever returned to the
        // client), so a name must first be resolved to a URI via music/search.
        when(t.bridgeHandler.sendCommand(eq("music/search"), any()))
                .thenReturn(CompletableFuture.completedFuture(searchResult));

        t.handler.handleCommand(new ChannelUID(t.thing.getUID(), CHANNEL_PLAYLIST), new StringType("My Playlist"));

        verify(t.bridgeHandler).sendCommand(eq("music/search"),
                argThat(args -> "My Playlist".equals(args.get("search_query").getAsString())));
        verify(t.bridgeHandler).sendCommand(eq("player_queues/play_media"),
                argThat(args -> "test-player-id".equals(args.get("queue_id").getAsString())
                        && "library://playlist/42".equals(args.get("media").getAsString())
                        && "play".equals(args.get("option").getAsString())));
    }

    @Test
    public void testHandleCommandPlaylistWithUriSkipsSearch() {
        TestSetup t = new TestSetup();

        t.handler.handleCommand(new ChannelUID(t.thing.getUID(), CHANNEL_PLAYLIST),
                new StringType("library://playlist/99"));

        verify(t.bridgeHandler, never()).sendCommand(eq("music/search"), any());
        verify(t.bridgeHandler).sendCommand(eq("player_queues/play_media"),
                argThat(args -> "library://playlist/99".equals(args.get("media").getAsString())
                        && "play".equals(args.get("option").getAsString())));
    }

    @Test
    public void testHandleCommandPlaylistNoMatchDoesNotSendPlayMedia() {
        TestSetup t = new TestSetup();
        JsonObject searchResult = new JsonObject();
        searchResult.add("playlists", new JsonArray());
        when(t.bridgeHandler.sendCommand(eq("music/search"), any()))
                .thenReturn(CompletableFuture.completedFuture(searchResult));

        t.handler.handleCommand(new ChannelUID(t.thing.getUID(), CHANNEL_PLAYLIST), new StringType("Nonexistent"));

        verify(t.bridgeHandler, never()).sendCommand(eq("player_queues/play_media"), any());
    }

    @Test
    public void testHandleCommandPlaylistOnSyncedPlayerLetsTheServerPickTheQueue() {
        TestSetup t = new TestSetup();
        when(t.bridgeHandler.getQueue("leader-id")).thenReturn(createQueue("leader-id", false, "off"));
        PlayerDto player = createTestPlayer(false);
        player.activeSource = "leader-id";
        t.handler.onPlayerUpdated(player);

        t.handler.handleCommand(new ChannelUID(t.thing.getUID(), CHANNEL_PLAYLIST),
                new StringType("library://playlist/99"));

        // MA decides from the player's settings whether it plays to the group or leaves it.
        verify(t.bridgeHandler).sendCommand(eq("player_queues/play_media"),
                argThat(args -> "test-player-id".equals(args.get("queue_id").getAsString())));
    }

    private static PlayerDto otherPlayer(String playerId, String name) {
        PlayerDto player = new PlayerDto();
        player.playerId = playerId;
        player.name = name;
        return player;
    }

    private @Nullable StateDescription groupLeaderDescription(TestSetup t) {
        ChannelUID channelUID = new ChannelUID(t.thing.getUID(), CHANNEL_GROUP_LEADER);
        Channel channel = mock(Channel.class);
        when(channel.getUID()).thenReturn(channelUID);
        return t.stateDescriptionProvider.getStateDescription(channel, null, null);
    }

    @Test
    public void testStandalonePlayerLeadsItselfAndOffersPlayersItCanJoin() {
        TestSetup t = new TestSetup();
        when(t.bridgeHandler.findPlayer("kitchen")).thenReturn(otherPlayer("kitchen", "Kitchen"));
        when(t.bridgeHandler.findPlayer("bath")).thenReturn(otherPlayer("bath", "Bath"));
        PlayerDto player = createTestPlayer(false);
        player.canGroupWith = List.of("kitchen", "bath");

        t.handler.onPlayerUpdated(player);

        verify(t.callback).stateUpdated(argThat(uid -> uid.getId().equals(CHANNEL_GROUP_LEADER)),
                eq(new StringType("test-player-id")));
        verify(t.callback).stateUpdated(argThat(uid -> uid.getId().equals(CHANNEL_GROUP_MEMBERS)),
                eq(new StringType("")));
        StateDescription description = groupLeaderDescription(t);
        assertNotNull(description);
        assertEquals(List.of("test-player-id", "bath", "kitchen"),
                description.getOptions().stream().map(StateOption::getValue).toList());
        assertEquals(List.of("Test Player", "Bath", "Kitchen"),
                description.getOptions().stream().map(StateOption::getLabel).toList());
    }

    @Test
    public void testSyncedPlayerShowsItsLeader() {
        TestSetup t = new TestSetup();
        when(t.bridgeHandler.findPlayer("leader-id")).thenReturn(otherPlayer("leader-id", "Living Room"));
        PlayerDto player = createTestPlayer(false);
        player.syncedTo = "leader-id";

        t.handler.onPlayerUpdated(player);

        verify(t.callback).stateUpdated(argThat(uid -> uid.getId().equals(CHANNEL_GROUP_LEADER)),
                eq(new StringType("leader-id")));
        StateDescription description = groupLeaderDescription(t);
        assertNotNull(description);
        assertEquals("Living Room", description.getOptions().get(1).getLabel());
    }

    @Test
    public void testGroupPlayerHoldingThePlayerIsItsLeader() {
        TestSetup t = new TestSetup();
        PlayerDto player = createTestPlayer(false);
        player.activeGroup = "syncgroup_1";
        player.syncedTo = "leader-id";

        t.handler.onPlayerUpdated(player);

        verify(t.callback).stateUpdated(argThat(uid -> uid.getId().equals(CHANNEL_GROUP_LEADER)),
                eq(new StringType("syncgroup_1")));
    }

    @Test
    public void testSelectingAnotherLeaderJoinsIt() {
        TestSetup t = new TestSetup();

        t.handler.handleCommand(new ChannelUID(t.thing.getUID(), CHANNEL_GROUP_LEADER), new StringType("kitchen"));

        verify(t.bridgeHandler).sendCommand(eq("players/cmd/group"),
                argThat(args -> "test-player-id".equals(args.get("player_id").getAsString())
                        && "kitchen".equals(args.get("target_player").getAsString())));
    }

    @Test
    public void testSelectingItselfAsLeaderLeavesTheGroup() {
        TestSetup t = new TestSetup();
        PlayerDto player = createTestPlayer(false);
        player.syncedTo = "living";
        t.handler.onPlayerUpdated(player);

        t.handler.handleCommand(new ChannelUID(t.thing.getUID(), CHANNEL_GROUP_LEADER),
                new StringType("test-player-id"));

        verify(t.bridgeHandler).sendCommand(eq("players/cmd/ungroup"),
                argThat(args -> "test-player-id".equals(args.get("player_id").getAsString())));
        verify(t.bridgeHandler, never()).sendCommand(eq("players/cmd/group"), any());
    }

    @Test
    public void testLeaderSelectingItselfKeepsItsGroup() {
        TestSetup t = new TestSetup();
        PlayerDto player = createTestPlayer(false);
        player.groupMembers = List.of("test-player-id", "kitchen");
        t.handler.onPlayerUpdated(player);

        t.handler.handleCommand(new ChannelUID(t.thing.getUID(), CHANNEL_GROUP_LEADER),
                new StringType("test-player-id"));

        // Ungroup would hand the group to a member.
        verify(t.bridgeHandler, never()).sendCommand(eq("players/cmd/ungroup"), any());
    }

    @Test
    public void testSelectingTheCurrentLeaderSendsNothing() {
        TestSetup t = new TestSetup();
        PlayerDto player = createTestPlayer(false);
        player.syncedTo = "living";
        t.handler.onPlayerUpdated(player);

        t.handler.handleCommand(new ChannelUID(t.thing.getUID(), CHANNEL_GROUP_LEADER), new StringType("living"));

        verify(t.bridgeHandler, never()).sendCommand(eq("players/cmd/group"), any());
    }

    @Test
    public void testGroupPlayerIgnoresGroupLeaderAndOffersOnlyItself() {
        TestSetup t = new TestSetup();
        when(t.bridgeHandler.findPlayer("kitchen")).thenReturn(otherPlayer("kitchen", "Kitchen"));
        PlayerDto player = createTestPlayer(false);
        player.type = "group";
        player.groupMembers = List.of("kitchen");
        player.canGroupWith = List.of("kitchen");
        t.handler.onPlayerUpdated(player);

        t.handler.handleCommand(new ChannelUID(t.thing.getUID(), CHANNEL_GROUP_LEADER), new StringType("kitchen"));
        t.handler.handleCommand(new ChannelUID(t.thing.getUID(), CHANNEL_GROUP_LEADER),
                new StringType("test-player-id"));

        // Ungrouping a group player stops all of its members.
        verify(t.bridgeHandler, never()).sendCommand(eq("players/cmd/group"), any());
        verify(t.bridgeHandler, never()).sendCommand(eq("players/cmd/ungroup"), any());
        StateDescription description = groupLeaderDescription(t);
        assertNotNull(description);
        assertEquals(List.of("test-player-id"), description.getOptions().stream().map(StateOption::getValue).toList());
    }

    @Test
    public void testGroupMembersCommandAlsoUndoesTheLastChangeNotReportedYet() {
        TestSetup t = new TestSetup();
        ChannelUID members = new ChannelUID(t.thing.getUID(), CHANNEL_GROUP_MEMBERS);

        t.handler.handleCommand(members, new StringType("kitchen"));
        // Sent before MA reports kitchen in the group.
        t.handler.handleCommand(members, new StringType("office"));

        verify(t.bridgeHandler).sendCommand(eq("players/cmd/set_members"),
                argThat(args -> "[\"office\"]".equals(args.get("player_ids_to_add").toString())
                        && "[\"kitchen\"]".equals(args.get("player_ids_to_remove").toString())));
    }

    @Test
    public void testGroupMembersCommandSendsOnlyTheChanges() {
        TestSetup t = new TestSetup();
        PlayerDto player = createTestPlayer(false);
        player.groupMembers = List.of("test-player-id", "kitchen", "bath");
        t.handler.onPlayerUpdated(player);

        t.handler.handleCommand(new ChannelUID(t.thing.getUID(), CHANNEL_GROUP_MEMBERS),
                new StringType("test-player-id, kitchen,office"));

        verify(t.bridgeHandler).sendCommand(eq("players/cmd/set_members"),
                argThat(args -> "test-player-id".equals(args.get("target_player").getAsString())
                        && "[\"office\"]".equals(args.get("player_ids_to_add").toString())
                        && "[\"bath\"]".equals(args.get("player_ids_to_remove").toString())));
    }

    @Test
    public void testGroupMembersCommandMatchingTheGroupSendsNothing() {
        TestSetup t = new TestSetup();
        PlayerDto player = createTestPlayer(false);
        player.groupMembers = List.of("test-player-id", "kitchen");
        t.handler.onPlayerUpdated(player);

        t.handler.handleCommand(new ChannelUID(t.thing.getUID(), CHANNEL_GROUP_MEMBERS), new StringType("kitchen"));

        verify(t.bridgeHandler, never()).sendCommand(eq("players/cmd/set_members"), any());
    }

    @Test
    public void testThingFollowsTheIdOfThePlayerItWasMergedInto() {
        TestSetup t = new TestSetup();
        when(t.bridgeHandler.getQueue("merged-id")).thenReturn(createQueue("merged-id", false, "off"));
        PlayerDto player = createTestPlayer(false);
        player.playerId = "merged-id";
        player.legacyIds = List.of("test-player-id");

        t.handler.onPlayerUpdated(player);
        t.handler.handleCommand(new ChannelUID(t.thing.getUID(), CHANNEL_POWER), OnOffType.ON);
        t.handler.handleCommand(new ChannelUID(t.thing.getUID(), CHANNEL_SHUFFLE), OnOffType.ON);

        verify(t.bridgeHandler).sendCommand(eq("players/cmd/power"),
                argThat(args -> "merged-id".equals(args.get("player_id").getAsString())));
        verify(t.bridgeHandler).sendCommand(eq("player_queues/shuffle"),
                argThat(args -> "merged-id".equals(args.get("queue_id").getAsString())));

        // The bridge still knows the thing's listener by the id it was set up with.
        t.handler.dispose();
        verify(t.bridgeHandler).unregisterPlayerListener("test-player-id");
    }

    @Test
    public void testDisabledPlayerGoesOffline() {
        TestSetup t = new TestSetup();
        PlayerDto player = createTestPlayer(false);
        player.enabled = false;
        player.available = false;

        t.handler.onPlayerUpdated(player);

        verify(t.callback).statusUpdated(eq(t.thing), argThat(info -> info.getStatus() == ThingStatus.OFFLINE
                && "@text/offline.player-disabled".equals(info.getDescription())));
    }
}
