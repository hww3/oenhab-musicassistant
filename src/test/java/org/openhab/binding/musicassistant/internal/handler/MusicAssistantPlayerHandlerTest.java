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
import org.openhab.core.thing.ThingUID;
import org.openhab.core.thing.binding.ThingHandlerCallback;
import org.openhab.core.types.StateDescription;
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

            callback = mock(ThingHandlerCallback.class);
            when(callback.getBridge(Objects.requireNonNull(thing.getBridgeUID()))).thenReturn(bridge);

            stateDescriptionProvider = new MusicAssistantDynamicStateDescriptionProvider();
            handler = new MusicAssistantPlayerHandler(thing, stateDescriptionProvider, mock(AudioHTTPServer.class),
                    null);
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
        player.elapsedTime = Double.valueOf(42.5);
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
    public void testHandleCommandShuffleRoutesToQueueEndpoint() {
        TestSetup t = new TestSetup();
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
        t.handler.handleCommand(new ChannelUID(t.thing.getUID(), CHANNEL_REPEAT), new StringType("all"));

        verify(t.bridgeHandler).sendCommand(eq("player_queues/repeat"), any());
    }

    @Test
    public void testHandleCommandSeekSendsQueueSeekWithRequestedPosition() {
        TestSetup t = new TestSetup();
        t.handler.handleCommand(new ChannelUID(t.thing.getUID(), CHANNEL_SEEK), new QuantityType<>(50, Units.SECOND));

        verify(t.bridgeHandler).sendCommand(eq("player_queues/seek"),
                argThat(args -> "test-player-id".equals(args.get("queue_id").getAsString())
                        && args.get("position").getAsInt() == 50));
    }

    @Test
    public void testHandleCommandSeekClampsToTrackDuration() {
        TestSetup t = new TestSetup();
        t.handler.onPlayerUpdated(createTestPlayer(true));
        clearInvocations(t.bridgeHandler, t.callback);

        t.handler.handleCommand(new ChannelUID(t.thing.getUID(), CHANNEL_SEEK), new QuantityType<>(999, Units.SECOND));

        // createTestPlayer(true) sets media.duration = 180
        verify(t.bridgeHandler).sendCommand(eq("player_queues/seek"),
                argThat(args -> args.get("position").getAsInt() == 180));
    }

    @Test
    public void testHandleCommandSeekClampsNegativePositionToZero() {
        TestSetup t = new TestSetup();
        t.handler.handleCommand(new ChannelUID(t.thing.getUID(), CHANNEL_SEEK), new QuantityType<>(-10, Units.SECOND));

        verify(t.bridgeHandler).sendCommand(eq("player_queues/seek"),
                argThat(args -> args.get("position").getAsInt() == 0));
    }

    @Test
    public void testHandleCommandSeekOptimisticallyRebasesElapsedChannel() {
        TestSetup t = new TestSetup();
        t.handler.handleCommand(new ChannelUID(t.thing.getUID(), CHANNEL_SEEK), new QuantityType<>(42, Units.SECOND));

        // Must not wait for the server's confirming queue_time_updated event: the displayed
        // elapsed time should jump immediately to the requested (clamped) position.
        verify(t.callback).stateUpdated(argThat(uid -> uid.getId().equals(CHANNEL_ELAPSED)),
                eq(new QuantityType<>(42.0, Units.SECOND)));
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
        when(bridgeHandler.getPlayerRegistry()).thenReturn(Map.of());

        ThingHandlerCallback callback = mock(ThingHandlerCallback.class);
        when(callback.getBridge(Objects.requireNonNull(thing.getBridgeUID()))).thenReturn(bridge);

        MusicAssistantPlayerHandler handler = new MusicAssistantPlayerHandler(thing,
                new MusicAssistantDynamicStateDescriptionProvider(), mock(AudioHTTPServer.class), null);
        handler.setCallback(callback);
        handler.initialize();

        verify(callback).statusUpdated(eq(thing), argThat(info -> info.getStatus() == ThingStatus.OFFLINE
                && info.getStatusDetail() == org.openhab.core.thing.ThingStatusDetail.GONE));
    }

    @Test
    public void testOnQueueTimeUpdatedUpdatesElapsedChannel() {
        TestSetup t = new TestSetup();
        t.handler.onQueueTimeUpdated(123.5);

        verify(t.callback).stateUpdated(argThat(uid -> uid.getId().equals(CHANNEL_ELAPSED)),
                eq(new QuantityType<>(123.5, Units.SECOND)));
    }

    @Test
    public void testOnPlayerUpdatedInterpolatesElapsedWhenPlaying() {
        TestSetup t = new TestSetup();
        PlayerDto player = createTestPlayer(false);
        player.playbackState = "playing";
        player.elapsedTime = Double.valueOf(100.0);
        player.elapsedTimeLastUpdated = Double.valueOf(System.currentTimeMillis() / 1000.0 - 5.0);

        t.handler.onPlayerUpdated(player);

        verify(t.callback).stateUpdated(argThat(uid -> uid.getId().equals(CHANNEL_ELAPSED)), argThat(state -> {
            if (!(state instanceof QuantityType<?> quantity)) {
                return false;
            }
            QuantityType<?> inSeconds = quantity.toUnit(Units.SECOND);
            return inSeconds != null && inSeconds.doubleValue() > 100.0;
        }));
        t.handler.dispose();
    }

    @Test
    public void testOnPlayerUpdatedKeepsElapsedSnapshotWhenPaused() {
        TestSetup t = new TestSetup();
        PlayerDto player = createTestPlayer(false);
        player.playbackState = "paused";
        player.elapsedTime = Double.valueOf(50.0);
        player.elapsedTimeLastUpdated = Double.valueOf(System.currentTimeMillis() / 1000.0 - 5.0);

        t.handler.onPlayerUpdated(player);

        verify(t.callback).stateUpdated(argThat(uid -> uid.getId().equals(CHANNEL_ELAPSED)),
                eq(new QuantityType<>(50.0, Units.SECOND)));
    }

    @Test
    public void testOnPlayerUpdatedTreatsZeroVolumeAsMutedEvenWhenFlagSaysFalse() {
        TestSetup t = new TestSetup();
        PlayerDto player = createTestPlayer(false);
        player.volumeLevel = Integer.valueOf(0);
        player.volumeMuted = Boolean.FALSE;

        t.handler.onPlayerUpdated(player);

        verify(t.callback).stateUpdated(argThat(uid -> uid.getId().equals(CHANNEL_MUTE)), eq(OnOffType.ON));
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
    public void testOnQueueUpdatedWithElapsedTimeRebasesElapsedChannel() {
        TestSetup t = new TestSetup();
        PlayerQueueDto queue = new PlayerQueueDto();
        queue.queueId = "test-player-id";
        queue.elapsedTime = Double.valueOf(12.0);
        queue.elapsedTimeLastUpdated = Double.valueOf(System.currentTimeMillis() / 1000.0);

        t.handler.onQueueUpdated(queue);

        verify(t.callback).stateUpdated(argThat(uid -> uid.getId().equals(CHANNEL_ELAPSED)),
                eq(new QuantityType<>(12.0, Units.SECOND)));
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
    public void testOnPlayerUpdatedStopsTrustingPlayerElapsedTimeOnceQueueElapsedTimeSeen() {
        TestSetup t = new TestSetup();

        // Queue reports a fresh, correct per-track position for a newly started track.
        PlayerQueueDto queue = new PlayerQueueDto();
        queue.queueId = "test-player-id";
        queue.elapsedTime = Double.valueOf(5.0);
        queue.elapsedTimeLastUpdated = Double.valueOf(System.currentTimeMillis() / 1000.0);
        t.handler.onQueueUpdated(queue);

        // A subsequent player_updated event carries the flow-mode cumulative stream position
        // (e.g. left over from a prior track), which must not overwrite the queue-sourced value.
        PlayerDto player = createTestPlayer(false);
        player.elapsedTime = Double.valueOf(700.0);
        player.elapsedTimeLastUpdated = Double.valueOf(System.currentTimeMillis() / 1000.0);
        t.handler.onPlayerUpdated(player);

        verify(t.callback, never()).stateUpdated(argThat(uid -> uid.getId().equals(CHANNEL_ELAPSED)), argThat(state -> {
            if (!(state instanceof QuantityType<?> quantity)) {
                return false;
            }
            QuantityType<?> inSeconds = quantity.toUnit(Units.SECOND);
            return inSeconds != null && inSeconds.doubleValue() > 100.0;
        }));
    }
}
