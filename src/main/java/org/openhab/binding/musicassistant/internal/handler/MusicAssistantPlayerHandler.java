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

import static org.openhab.binding.musicassistant.internal.MusicAssistantBindingConstants.*;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.openhab.binding.musicassistant.internal.api.MusicAssistantPlayerListener;
import org.openhab.binding.musicassistant.internal.api.dto.DeviceInfoDto;
import org.openhab.binding.musicassistant.internal.api.dto.ItemMappingDto;
import org.openhab.binding.musicassistant.internal.api.dto.PlayerDto;
import org.openhab.binding.musicassistant.internal.api.dto.PlayerMediaDto;
import org.openhab.binding.musicassistant.internal.api.dto.PlayerQueueDto;
import org.openhab.binding.musicassistant.internal.api.dto.PlaylistDto;
import org.openhab.binding.musicassistant.internal.api.dto.QueueItemDto;
import org.openhab.binding.musicassistant.internal.api.dto.TrackDto;
import org.openhab.binding.musicassistant.internal.audio.MusicAssistantAudioSink;
import org.openhab.binding.musicassistant.internal.config.MusicAssistantBridgeConfiguration;
import org.openhab.binding.musicassistant.internal.config.MusicAssistantPlayerConfiguration;
import org.openhab.binding.musicassistant.internal.provider.MusicAssistantDynamicStateDescriptionProvider;
import org.openhab.core.audio.AudioHTTPServer;
import org.openhab.core.io.net.http.HttpUtil;
import org.openhab.core.library.types.DecimalType;
import org.openhab.core.library.types.NextPreviousType;
import org.openhab.core.library.types.OnOffType;
import org.openhab.core.library.types.PercentType;
import org.openhab.core.library.types.PlayPauseType;
import org.openhab.core.library.types.QuantityType;
import org.openhab.core.library.types.RawType;
import org.openhab.core.library.types.RewindFastforwardType;
import org.openhab.core.library.types.StringType;
import org.openhab.core.library.unit.Units;
import org.openhab.core.thing.Bridge;
import org.openhab.core.thing.ChannelUID;
import org.openhab.core.thing.Thing;
import org.openhab.core.thing.ThingStatus;
import org.openhab.core.thing.ThingStatusDetail;
import org.openhab.core.thing.binding.BaseThingHandler;
import org.openhab.core.thing.binding.ThingHandlerService;
import org.openhab.core.types.Command;
import org.openhab.core.types.RefreshType;
import org.openhab.core.types.State;
import org.openhab.core.types.StateOption;
import org.openhab.core.types.UnDefType;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonNull;
import com.google.gson.JsonObject;

/**
 * The {@link MusicAssistantPlayerHandler} manages a single Music Assistant player thing.
 *
 * @author William Welliver - Initial contribution
 */
@NonNullByDefault
public class MusicAssistantPlayerHandler extends BaseThingHandler implements MusicAssistantPlayerListener {

    private static final long ELAPSED_TICK_INTERVAL_SECONDS = 1;
    // Note: despite its name, HttpUtil.downloadImage's third parameter is a maximum content size in
    // bytes, not a timeout. A too-small value here silently rejects any real-world album art (which
    // is typically tens to hundreds of KB) and returns null with only a DEBUG-level core log entry.
    private static final long MAX_ALBUM_ART_SIZE_BYTES = 500_000;

    private final Logger logger = LoggerFactory.getLogger(MusicAssistantPlayerHandler.class);
    private final MusicAssistantDynamicStateDescriptionProvider stateDescriptionProvider;
    private final AudioHTTPServer audioHTTPServer;
    private final @Nullable String callbackUrl;

    private String playerId = "";
    private @Nullable MusicAssistantBridgeHandler bridgeHandler;
    private @Nullable PercentType cachedVolume;
    private @Nullable String lastFetchedImageUrl;
    private double baseElapsedTime;
    private double baseElapsedTimeLastUpdated;
    private boolean elapsedTimeAnchorValid;
    private @Nullable ScheduledFuture<?> elapsedTickFuture;
    private boolean lastKnownPlaying;
    // Once any queue-level elapsed time has been observed, it must always take priority over
    // Player.elapsed_time (see PlayerQueueDto.elapsedTime for why), so player_updated events
    // stop rebasing from the player-level field from that point on.
    private boolean queueElapsedTimeAvailable;
    // Cached so CHANNEL_SEEK commands can clamp to the track length without depending on
    // handleCommand having access to the last PlayerDto.
    private @Nullable Integer currentTrackDuration;
    // MA has no "previous_item" concept server-side, so the outgoing track is snapshotted here
    // right before it's overwritten - this reflects actual play history rather than a queue-list
    // lookup, which would diverge from reality under shuffle.
    private @Nullable PlayerMediaDto lastMedia;

    public MusicAssistantPlayerHandler(Thing thing,
            MusicAssistantDynamicStateDescriptionProvider stateDescriptionProvider, AudioHTTPServer audioHTTPServer,
            @Nullable String callbackUrl) {
        super(thing);
        this.stateDescriptionProvider = stateDescriptionProvider;
        this.audioHTTPServer = audioHTTPServer;
        this.callbackUrl = callbackUrl;
    }

    @Override
    public void initialize() {
        MusicAssistantPlayerConfiguration config = getConfigAs(MusicAssistantPlayerConfiguration.class);
        this.playerId = config.playerId;

        if (playerId.isBlank()) {
            updateStatus(ThingStatus.OFFLINE, ThingStatusDetail.CONFIGURATION_ERROR,
                    "@text/offline.conf-error.missing-player-id");
            return;
        }

        Bridge bridge = getBridge();
        if (bridge == null || !(bridge.getHandler() instanceof MusicAssistantBridgeHandler handler)) {
            updateStatus(ThingStatus.OFFLINE, ThingStatusDetail.BRIDGE_UNINITIALIZED);
            return;
        }

        this.bridgeHandler = handler;
        handler.registerPlayerListener(playerId, this);

        // Set initial status based on bridge status AND whether this player is known to the bridge
        if (bridge.getStatus() == ThingStatus.ONLINE && handler.getPlayerRegistry().containsKey(playerId)) {
            updateStatus(ThingStatus.ONLINE);
            // CHANNEL_STOP is a momentary trigger with autoUpdatePolicy=veto, so nothing else
            // ever pushes an initial value - without this, the item shows whatever was last
            // persisted (e.g. stale ON from before this channel became a pure trigger) forever.
            updateState(CHANNEL_STOP, OnOffType.OFF);
        } else if (bridge.getStatus() != ThingStatus.ONLINE) {
            updateStatus(ThingStatus.OFFLINE, ThingStatusDetail.BRIDGE_OFFLINE);
        } else {
            updateStatus(ThingStatus.OFFLINE, ThingStatusDetail.GONE, "@text/offline.player-unavailable");
        }
    }

    @Override
    public void dispose() {
        stopElapsedTicker();

        MusicAssistantBridgeHandler handler = bridgeHandler;
        if (handler != null) {
            handler.unregisterPlayerListener(playerId);
            bridgeHandler = null;
        }
    }

    @Override
    public Collection<Class<? extends ThingHandlerService>> getServices() {
        return Set.of(MusicAssistantAudioSink.class);
    }

    public String getPlayerId() {
        return playerId;
    }

    public @Nullable MusicAssistantBridgeHandler getBridgeHandler() {
        return bridgeHandler;
    }

    public AudioHTTPServer getAudioHTTPServer() {
        return audioHTTPServer;
    }

    public @Nullable String getCallbackUrl() {
        MusicAssistantBridgeHandler handler = bridgeHandler;
        if (handler != null) {
            String configured = handler.getCallbackUrl();
            if (configured != null) {
                return configured;
            }
        }
        return callbackUrl;
    }

    public @Nullable PercentType getPlayerVolume() {
        return cachedVolume;
    }

    @Override
    public void handleCommand(ChannelUID channelUID, Command command) {
        if (command instanceof RefreshType) {
            return; // State updates come from events
        }

        MusicAssistantBridgeHandler handler = bridgeHandler;
        if (handler == null) {
            return;
        }

        String channelId = channelUID.getIdWithoutGroup();
        JsonObject args = new JsonObject();
        args.addProperty("player_id", playerId);

        switch (channelId) {
            case CHANNEL_POWER:
                if (command instanceof OnOffType onOff) {
                    args.addProperty("powered", onOff == OnOffType.ON);
                    sendCommandLogged(handler, "players/cmd/power", args);
                }
                break;
            case CHANNEL_VOLUME:
                if (command instanceof PercentType percent) {
                    args.addProperty("volume_level", percent.intValue());
                    sendCommandLogged(handler, "players/cmd/volume_set", args);
                }
                break;
            case CHANNEL_MUTE:
                if (command instanceof OnOffType onOff) {
                    args.addProperty("muted", onOff == OnOffType.ON);
                    sendCommandLogged(handler, "players/cmd/volume_mute", args);
                }
                break;
            case CHANNEL_CONTROL:
                handleControlCommand(command, handler);
                break;
            case CHANNEL_STOP:
                if (command instanceof OnOffType onOff) {
                    if (onOff == OnOffType.ON) {
                        sendCommandLogged(handler, "players/cmd/stop", args);
                    }
                    // Confirm OFF unconditionally, even for an OFF command that triggers no
                    // action: with autoUpdatePolicy=veto, the framework never auto-mirrors a
                    // command into state, so skipping this would leave the item stuck reporting
                    // whatever it last was - the next UI toggle would then also send OFF instead
                    // of the intended ON trigger.
                    updateState(CHANNEL_STOP, OnOffType.OFF);
                }
                break;
            case CHANNEL_SHUFFLE:
                if (command instanceof OnOffType onOff) {
                    JsonObject queueArgs = new JsonObject();
                    queueArgs.addProperty("queue_id", playerId);
                    // MA's set_shuffle() binds kwargs by name against its own signature
                    // (queue_id, shuffle_enabled) - an unrecognized key like "enabled" is
                    // silently dropped rather than erroring, so the arg name must match exactly.
                    queueArgs.addProperty("shuffle_enabled", onOff == OnOffType.ON);
                    sendCommandLogged(handler, "player_queues/shuffle", queueArgs);
                }
                break;
            case CHANNEL_REPEAT:
                if (command instanceof StringType str) {
                    JsonObject queueArgs = new JsonObject();
                    queueArgs.addProperty("queue_id", playerId);
                    queueArgs.addProperty("repeat_mode", str.toString());
                    sendCommandLogged(handler, "player_queues/repeat", queueArgs);
                }
                break;
            case CHANNEL_PLAYLIST:
                if (command instanceof StringType str) {
                    String value = str.toString();
                    if (value.contains("://")) {
                        // Already a resolvable Music Assistant/provider URI (e.g.
                        // library://playlist/1, spotify://playlist/abc) - play_media's "media"
                        // string argument only ever accepts URIs (it's passed straight to
                        // parse_uri() server-side and silently rejects bare names, logging a
                        // warning with no error surfaced to the client), so skip resolution.
                        playPlaylistUri(handler, value);
                    } else {
                        resolvePlaylistByNameThenPlay(handler, value);
                    }
                }
                break;
            case CHANNEL_SEEK:
                Double requestedSeconds = null;
                if (command instanceof QuantityType<?> quantity) {
                    QuantityType<?> inSeconds = quantity.toUnit(Units.SECOND);
                    if (inSeconds != null) {
                        requestedSeconds = inSeconds.doubleValue();
                    }
                } else if (command instanceof DecimalType decimal) {
                    requestedSeconds = decimal.doubleValue();
                }
                if (requestedSeconds != null) {
                    double clampedSeconds = clampSeekPosition(requestedSeconds);
                    JsonObject queueArgs = new JsonObject();
                    queueArgs.addProperty("queue_id", playerId);
                    queueArgs.addProperty("position", (int) Math.round(clampedSeconds));
                    sendCommandLogged(handler, "player_queues/seek", queueArgs);
                    // Rebase immediately instead of waiting for the server's confirming
                    // queue_time_updated event: without this, the ticker keeps interpolating
                    // from the pre-seek anchor for the entire round-trip.
                    rebaseElapsedTime(clampedSeconds, System.currentTimeMillis() / 1000.0, lastKnownPlaying);
                }
                break;
            default:
                logger.debug("Unhandled command {} for channel {}", command, channelId);
        }
    }

    /**
     * Sends a command to the bridge and logs a warning if the server rejects it or the
     * connection drops. {@link MusicAssistantBridgeHandler#sendCommand} returns a future whose
     * result was previously discarded everywhere it was called, silently swallowing any
     * server-side error (e.g. {@code PlayerCommandFailed}) and connection failures alike.
     */
    private void sendCommandLogged(MusicAssistantBridgeHandler handler, String command, JsonObject args) {
        handler.sendCommand(command, args).exceptionally(err -> {
            logger.warn("Command '{}' failed for player {}: {}", command, playerId, err.getMessage());
            return JsonNull.INSTANCE;
        });
    }

    private void playPlaylistUri(MusicAssistantBridgeHandler handler, String uri) {
        JsonObject playArgs = new JsonObject();
        playArgs.addProperty("queue_id", playerId);
        playArgs.addProperty("media", uri);
        // Explicit, rather than relying on the server's per-media-type default: correct for
        // playlists today, but this makes the binding's behavior independent of that default.
        playArgs.addProperty("option", "play");
        sendCommandLogged(handler, "player_queues/play_media", playArgs);
    }

    private void resolvePlaylistByNameThenPlay(MusicAssistantBridgeHandler handler, String name) {
        JsonObject searchArgs = new JsonObject();
        searchArgs.addProperty("search_query", name);
        JsonArray mediaTypes = new JsonArray();
        mediaTypes.add("playlist");
        searchArgs.add("media_types", mediaTypes);
        searchArgs.addProperty("limit", 1);
        handler.sendCommand("music/search", searchArgs).thenAccept(result -> {
            String uri = extractFirstPlaylistUri(result);
            if (uri == null) {
                logger.warn("No playlist found matching '{}' for player {}", name, playerId);
                return;
            }
            playPlaylistUri(handler, uri);
        }).exceptionally(err -> {
            logger.warn("Playlist search for '{}' failed for player {}: {}", name, playerId, err.getMessage());
            return null;
        });
    }

    private @Nullable String extractFirstPlaylistUri(@Nullable JsonElement result) {
        if (result == null || !result.isJsonObject()) {
            return null;
        }
        JsonElement playlists = result.getAsJsonObject().get("playlists");
        if (playlists == null || !playlists.isJsonArray() || playlists.getAsJsonArray().isEmpty()) {
            return null;
        }
        JsonElement first = playlists.getAsJsonArray().get(0);
        if (!first.isJsonObject()) {
            return null;
        }
        JsonElement uriElement = first.getAsJsonObject().get("uri");
        return uriElement != null && !uriElement.isJsonNull() ? uriElement.getAsString() : null;
    }

    private double clampSeekPosition(double requestedSeconds) {
        double clamped = Math.max(0, requestedSeconds);
        Integer duration = currentTrackDuration;
        if (duration != null) {
            clamped = Math.min(clamped, duration);
        }
        return clamped;
    }

    private void handleControlCommand(Command command, MusicAssistantBridgeHandler handler) {
        JsonObject args = new JsonObject();
        args.addProperty("player_id", playerId);

        if (command instanceof PlayPauseType playPause) {
            if (playPause == PlayPauseType.PLAY) {
                sendCommandLogged(handler, "players/cmd/play", args);
            } else {
                sendCommandLogged(handler, "players/cmd/pause", args);
            }
        } else if (command instanceof NextPreviousType nextPrev) {
            if (nextPrev == NextPreviousType.NEXT) {
                sendCommandLogged(handler, "players/cmd/next", args);
            } else {
                sendCommandLogged(handler, "players/cmd/previous", args);
            }
        } else if (command instanceof RewindFastforwardType rwff) {
            if (rwff == RewindFastforwardType.FASTFORWARD) {
                sendCommandLogged(handler, "players/cmd/next", args);
            } else {
                sendCommandLogged(handler, "players/cmd/previous", args);
            }
        }
    }

    @Override
    public void onPlayerUpdated(PlayerDto player) {
        // Set thing properties from player metadata (only on first update or if changed)
        Map<String, String> properties = new HashMap<>();
        properties.put(PROPERTY_PLAYER_ID, player.playerId);
        properties.put(PROPERTY_PROVIDER, player.provider);
        properties.put(PROPERTY_PLAYER_TYPE, player.type);
        DeviceInfoDto deviceInfo = player.deviceInfo;
        if (deviceInfo != null) {
            properties.put(PROPERTY_MODEL, deviceInfo.model);
            properties.put(PROPERTY_MANUFACTURER, deviceInfo.manufacturer);
        }
        updateProperties(properties);

        // Update power channel
        Boolean powered = player.powered;
        if (powered != null) {
            updateState(CHANNEL_POWER, OnOffType.from(powered));
        } else {
            updateState(CHANNEL_POWER, UnDefType.UNDEF);
        }

        // Update volume channel
        Integer volumeLevel = player.volumeLevel;
        if (volumeLevel != null) {
            PercentType volumePercent = new PercentType(Math.max(0, Math.min(100, volumeLevel)));
            cachedVolume = volumePercent;
            updateState(CHANNEL_VOLUME, volumePercent);
        } else {
            cachedVolume = null;
            updateState(CHANNEL_VOLUME, UnDefType.UNDEF);
        }

        // Update mute channel. Some player providers only support a "fake" mute (simulated by
        // setting the volume to zero), and Music Assistant's own volume_muted flag can be left
        // stale relative to the actual audio output for those providers. Treat a volume level of
        // zero as an additional, authoritative signal for "muted" rather than relying solely on
        // the flag.
        Boolean volumeMuted = player.volumeMuted;
        boolean silentByVolume = volumeLevel != null && volumeLevel == 0;
        if (volumeMuted != null || silentByVolume) {
            updateState(CHANNEL_MUTE, OnOffType.from(silentByVolume || Boolean.TRUE.equals(volumeMuted)));
        } else {
            updateState(CHANNEL_MUTE, UnDefType.UNDEF);
        }

        // Update playback state
        updateState(CHANNEL_STATE, new StringType(player.playbackState));

        // Update control channel based on playback state. Idle/stopped status is already fully
        // covered by CHANNEL_STATE above, so CHANNEL_STOP itself stays a pure momentary trigger
        // (see handleCommand) rather than duplicating that status.
        boolean isPlaying = "playing".equals(player.playbackState);
        lastKnownPlaying = isPlaying;
        switch (player.playbackState) {
            case "playing":
                updateState(CHANNEL_CONTROL, PlayPauseType.PLAY);
                break;
            case "paused":
            case "idle":
            default:
                updateState(CHANNEL_CONTROL, PlayPauseType.PAUSE);
                break;
        }

        // Player.elapsed_time is the player's raw stream position, which during flow-mode/gapless
        // playback is cumulative across tracks and never resets at track boundaries. Once queue-level
        // elapsed time has been observed (see onQueueUpdated/onQueueTimeUpdated), it is the correct,
        // per-track source and this must stop overwriting it with the player-level value.
        if (!queueElapsedTimeAvailable) {
            rebaseElapsedTime(player.elapsedTime, player.elapsedTimeLastUpdated, isPlaying);
        }

        // Update current media channels
        PlayerMediaDto media = player.currentMedia;

        PlayerMediaDto previousMedia = lastMedia;
        if (media != null && (previousMedia == null || !media.uri.equals(previousMedia.uri))) {
            if (previousMedia != null) {
                updateState(CHANNEL_PREVIOUS_TRACK_TITLE,
                        previousMedia.title != null ? new StringType(previousMedia.title) : UnDefType.UNDEF);
                updateState(CHANNEL_PREVIOUS_TRACK_ARTIST,
                        previousMedia.artist != null ? new StringType(previousMedia.artist) : UnDefType.UNDEF);
                updateState(CHANNEL_PREVIOUS_TRACK_ALBUM,
                        previousMedia.album != null ? new StringType(previousMedia.album) : UnDefType.UNDEF);
            }
            lastMedia = media;
        }

        if (media == null) {
            updateState(CHANNEL_CURRENT_TITLE, UnDefType.UNDEF);
            updateState(CHANNEL_CURRENT_ARTIST, UnDefType.UNDEF);
            updateState(CHANNEL_CURRENT_ALBUM, UnDefType.UNDEF);
            updateState(CHANNEL_CURRENT_IMAGE, UnDefType.UNDEF);
            updateState(CHANNEL_DURATION, UnDefType.UNDEF);
            currentTrackDuration = null;
            updateAlbumArtChannel(null);
        } else {
            updateState(CHANNEL_CURRENT_TITLE, media.title != null ? new StringType(media.title) : UnDefType.UNDEF);
            updateState(CHANNEL_CURRENT_ARTIST, media.artist != null ? new StringType(media.artist) : UnDefType.UNDEF);
            updateState(CHANNEL_CURRENT_ALBUM, media.album != null ? new StringType(media.album) : UnDefType.UNDEF);

            // Handle image URL — prepend base URL if relative
            String imageUrl = media.imageUrl;
            if (imageUrl != null && !imageUrl.isBlank()) {
                if (imageUrl.startsWith("/")) {
                    // Relative URL — get bridge config to build absolute URL
                    Bridge bridge = getBridge();
                    if (bridge != null && bridge.getHandler() instanceof MusicAssistantBridgeHandler) {
                        MusicAssistantBridgeConfiguration bridgeConfig = bridge.getConfiguration()
                                .as(MusicAssistantBridgeConfiguration.class);
                        imageUrl = "http://" + bridgeConfig.hostname + ":" + bridgeConfig.port + imageUrl;
                    }
                }
                updateState(CHANNEL_CURRENT_IMAGE, new StringType(imageUrl));
                updateAlbumArtChannel(imageUrl);
            } else {
                updateState(CHANNEL_CURRENT_IMAGE, UnDefType.UNDEF);
                updateAlbumArtChannel(null);
            }

            Integer duration = media.duration;
            currentTrackDuration = duration;
            if (duration != null) {
                updateState(CHANNEL_DURATION, new QuantityType<>(duration, Units.SECOND));
            } else {
                updateState(CHANNEL_DURATION, UnDefType.UNDEF);
            }
        }

        // Update thing status
        if (player.available) {
            updateStatus(ThingStatus.ONLINE);
        } else {
            updateStatus(ThingStatus.OFFLINE, ThingStatusDetail.NONE, "@text/offline.player-unavailable");
        }
    }

    @Override
    public void onQueueUpdated(PlayerQueueDto queue) {
        updateState(CHANNEL_SHUFFLE, OnOffType.from(queue.shuffleEnabled));
        updateState(CHANNEL_REPEAT, new StringType(queue.repeatMode));

        Double queueElapsedTime = queue.elapsedTime;
        if (queueElapsedTime != null) {
            queueElapsedTimeAvailable = true;
            rebaseElapsedTime(queueElapsedTime, queue.elapsedTimeLastUpdated, lastKnownPlaying);
        }

        QueueItemDto nextItem = queue.nextItem;
        TrackDto nextTrack = nextItem != null ? nextItem.mediaItem : null;
        if (nextTrack == null) {
            updateState(CHANNEL_NEXT_TRACK_TITLE, UnDefType.UNDEF);
            updateState(CHANNEL_NEXT_TRACK_ARTIST, UnDefType.UNDEF);
            updateState(CHANNEL_NEXT_TRACK_ALBUM, UnDefType.UNDEF);
        } else {
            updateState(CHANNEL_NEXT_TRACK_TITLE,
                    nextTrack.name != null ? new StringType(nextTrack.name) : UnDefType.UNDEF);
            updateState(CHANNEL_NEXT_TRACK_ARTIST, formatArtists(nextTrack.artists));
            ItemMappingDto album = nextTrack.album;
            updateState(CHANNEL_NEXT_TRACK_ALBUM,
                    album != null && album.name != null ? new StringType(album.name) : UnDefType.UNDEF);
        }
    }

    // MA already pre-joins multiple artists into a single "/"-separated display string for
    // Player.currentMedia (PlayerMediaDto.artist), but QueueItem.media_item.artists ships as a
    // raw list of ItemMapping references - so this mirrors MA's own joining convention rather
    // than exposing raw array data through a plain String channel.
    private State formatArtists(@Nullable List<ItemMappingDto> artists) {
        if (artists == null || artists.isEmpty()) {
            return UnDefType.UNDEF;
        }
        String joined = artists.stream().map(a -> a.name).filter(Objects::nonNull).collect(Collectors.joining("/"));
        return joined.isBlank() ? UnDefType.UNDEF : new StringType(joined);
    }

    @Override
    public void onQueueTimeUpdated(double elapsedTime) {
        // The server just computed this value "now" - rebase using the current wall-clock time
        // as the timestamp. We don't know the current playback state from this event alone, so
        // preserve whatever ticking state is already active (don't stop/start the ticker here).
        queueElapsedTimeAvailable = true;
        baseElapsedTime = elapsedTime;
        baseElapsedTimeLastUpdated = System.currentTimeMillis() / 1000.0;
        elapsedTimeAnchorValid = true;
        updateElapsedTimeChannel();
    }

    @Override
    public void onPlaylistsUpdated(List<PlaylistDto> playlists) {
        List<StateOption> options = new ArrayList<>();
        for (PlaylistDto playlist : playlists) {
            String uri = playlist.uri;
            String name = playlist.name;
            if (uri != null && name != null) {
                options.add(new StateOption(uri, name));
            }
        }
        stateDescriptionProvider.setStateOptions(new ChannelUID(getThing().getUID(), CHANNEL_PLAYLIST), options);
    }

    @Override
    public void onPlayerRemoved(String playerId) {
        updateStatus(ThingStatus.OFFLINE, ThingStatusDetail.GONE);
    }

    private void rebaseElapsedTime(@Nullable Double elapsedTime, @Nullable Double elapsedTimeLastUpdated,
            boolean isPlaying) {
        if (elapsedTime == null) {
            stopElapsedTicker();
            elapsedTimeAnchorValid = false;
            updateState(CHANNEL_ELAPSED, UnDefType.UNDEF);
            return;
        }

        baseElapsedTime = elapsedTime;
        baseElapsedTimeLastUpdated = elapsedTimeLastUpdated != null ? elapsedTimeLastUpdated
                : System.currentTimeMillis() / 1000.0;
        elapsedTimeAnchorValid = true;

        if (isPlaying) {
            startElapsedTicker();
        } else {
            stopElapsedTicker();
        }

        updateElapsedTimeChannel();
    }

    private void updateElapsedTimeChannel() {
        if (!elapsedTimeAnchorValid) {
            return;
        }

        double now = System.currentTimeMillis() / 1000.0;
        ScheduledFuture<?> tickFuture = elapsedTickFuture;
        boolean isTicking = tickFuture != null && !tickFuture.isDone();
        double interpolated = isTicking ? baseElapsedTime + (now - baseElapsedTimeLastUpdated) : baseElapsedTime;
        updateState(CHANNEL_ELAPSED, new QuantityType<>(Math.max(0, interpolated), Units.SECOND));
    }

    private void startElapsedTicker() {
        ScheduledFuture<?> tickFuture = elapsedTickFuture;
        if (tickFuture != null && !tickFuture.isDone()) {
            return;
        }

        elapsedTickFuture = scheduler.scheduleWithFixedDelay(() -> {
            try {
                updateElapsedTimeChannel();
            } catch (Exception e) {
                // A ScheduledExecutorService permanently suppresses further executions of a periodic
                // task after any uncaught exception, so this must never be allowed to propagate.
                logger.warn("Error updating elapsed time for player '{}': {}", playerId, e.getMessage(), e);
            }
        }, ELAPSED_TICK_INTERVAL_SECONDS, ELAPSED_TICK_INTERVAL_SECONDS, TimeUnit.SECONDS);
    }

    private void stopElapsedTicker() {
        ScheduledFuture<?> tickFuture = elapsedTickFuture;
        if (tickFuture != null) {
            tickFuture.cancel(true);
            elapsedTickFuture = null;
        }
    }

    private void updateAlbumArtChannel(@Nullable String imageUrl) {
        if (imageUrl == null || imageUrl.isBlank()) {
            updateState(CHANNEL_ALBUM_ART, UnDefType.UNDEF);
            lastFetchedImageUrl = null;
            return;
        }

        if (imageUrl.equals(lastFetchedImageUrl)) {
            return;
        }
        lastFetchedImageUrl = imageUrl;

        scheduler.submit(() -> {
            RawType image = null;
            try {
                image = HttpUtil.downloadImage(imageUrl, true, MAX_ALBUM_ART_SIZE_BYTES);
                if (image == null) {
                    logger.debug("Album art download returned no data for URL '{}'", imageUrl);
                }
            } catch (Exception e) {
                logger.warn("Failed to download album art from '{}': {}", imageUrl, e.getMessage());
            }
            updateState(CHANNEL_ALBUM_ART, image != null ? image : UnDefType.UNDEF);
        });
    }
}
