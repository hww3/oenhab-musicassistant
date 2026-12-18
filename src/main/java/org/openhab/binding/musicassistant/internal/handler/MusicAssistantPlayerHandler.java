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
import java.util.Arrays;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.openhab.binding.musicassistant.internal.action.MusicAssistantActions;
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
import org.openhab.core.library.types.IncreaseDecreaseType;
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
import org.openhab.core.thing.ThingStatusInfo;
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
    // Last state sent per channel, replayed on REFRESH for items linked after the update.
    private final Map<String, State> stateCache = new ConcurrentHashMap<>();
    private final MusicAssistantDynamicStateDescriptionProvider stateDescriptionProvider;
    private final AudioHTTPServer audioHTTPServer;

    // The id the thing is configured with, which the bridge knows its listener by.
    private String configuredPlayerId = "";
    // The id MA reports now; differs from the configured one once MA merged the player into another.
    private volatile String playerId = "";
    private volatile List<String> groupMembers = List.of();
    // The members last asked for with the groupMembers channel.
    private volatile Set<String> requestedMembers = Set.of();
    // Who this player follows; the player itself when it plays on its own.
    private volatile String groupLeader = "";
    private volatile boolean isGroupPlayer;
    private volatile @Nullable MusicAssistantBridgeHandler bridgeHandler;
    private @Nullable PercentType cachedVolume;
    private @Nullable String lastFetchedImageUrl;
    // Player's active source as last reported; null until the first update.
    private @Nullable String activeSource;
    private volatile @Nullable Double elapsedAnchor;
    // Server clock time of elapsedAnchor, in seconds since epoch.
    private volatile double elapsedAnchorTime;
    private volatile boolean playing;
    private @Nullable ScheduledFuture<?> elapsedTickFuture;
    private final Object tickerLock = new Object();
    // Cached so CHANNEL_SEEK commands can clamp to the track length without depending on
    // handleCommand having access to the last PlayerDto.
    private @Nullable Integer currentTrackDuration;
    // MA has no "previous_item" concept server-side, so the outgoing track is snapshotted here
    // right before it's overwritten - this reflects actual play history rather than a queue-list
    // lookup, which would diverge from reality under shuffle.
    private @Nullable PlayerMediaDto lastMedia;

    public MusicAssistantPlayerHandler(Thing thing,
            MusicAssistantDynamicStateDescriptionProvider stateDescriptionProvider, AudioHTTPServer audioHTTPServer) {
        super(thing);
        this.stateDescriptionProvider = stateDescriptionProvider;
        this.audioHTTPServer = audioHTTPServer;
    }

    @Override
    public void initialize() {
        MusicAssistantPlayerConfiguration config = getConfigAs(MusicAssistantPlayerConfiguration.class);
        this.configuredPlayerId = config.playerId;
        this.playerId = config.playerId;
        this.groupMembers = List.of();
        this.requestedMembers = Set.of();
        this.groupLeader = "";
        this.isGroupPlayer = false;
        this.activeSource = null;

        if (playerId.isBlank()) {
            updateStatus(ThingStatusDetail.CONFIGURATION_ERROR, "@text/offline.conf-error.missing-player-id");
            return;
        }

        Bridge bridge = getBridge();
        if (bridge == null || !(bridge.getHandler() instanceof MusicAssistantBridgeHandler handler)) {
            updateStatus(ThingStatusDetail.BRIDGE_OFFLINE);
            return;
        }

        this.bridgeHandler = handler;
        // CHANNEL_STOP is a momentary trigger with autoUpdatePolicy=veto, so nothing else
        // ever pushes an initial value - without this, the item shows whatever was last
        // persisted (e.g. stale ON from before this channel became a pure trigger) forever.
        updateState(CHANNEL_STOP, OnOffType.OFF);
        handler.registerPlayerListener(playerId, this);
        updateThingStatus(handler.findPlayer(playerId));
    }

    @Override
    public void dispose() {
        MusicAssistantBridgeHandler handler = bridgeHandler;
        if (handler != null) {
            handler.unregisterPlayerListener(configuredPlayerId);
        }
        synchronized (tickerLock) {
            // An update already on its way can't start the ticker again once this is cleared.
            bridgeHandler = null;
            stopElapsedTicker();
        }
        stateCache.clear();
    }

    @Override
    public void bridgeStatusChanged(ThingStatusInfo bridgeStatusInfo) {
        MusicAssistantBridgeHandler handler = bridgeHandler;
        if (handler == null) {
            // The bridge was not set up yet when this player was.
            if (bridgeStatusInfo.getStatus() == ThingStatus.ONLINE) {
                initialize();
            }
            return;
        }
        updateThingStatus(handler.findPlayer(playerId));
    }

    private void updateThingStatus(@Nullable PlayerDto player) {
        Bridge bridge = getBridge();
        if (bridge == null || bridge.getStatus() != ThingStatus.ONLINE) {
            updateStatus(ThingStatusDetail.BRIDGE_OFFLINE);
        } else if (player == null) {
            updateStatus(ThingStatusDetail.GONE, "@text/offline.player-unavailable");
        } else if (!player.enabled) {
            updateStatus(ThingStatus.OFFLINE, "@text/offline.player-disabled");
        } else if (player.available) {
            updateStatus(ThingStatus.ONLINE);
        } else {
            updateStatus(ThingStatus.OFFLINE, "@text/offline.player-unavailable");
        }
    }

    @Override
    public Collection<Class<? extends ThingHandlerService>> getServices() {
        return Set.of(MusicAssistantAudioSink.class, MusicAssistantActions.class);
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
        return handler != null ? handler.getCallbackUrl() : null;
    }

    public @Nullable PercentType getPlayerVolume() {
        return cachedVolume;
    }

    @Override
    protected void updateState(String channelID, State state) {
        stateCache.put(channelID, state);
        super.updateState(channelID, state);
    }

    @Override
    public void handleCommand(ChannelUID channelUID, Command command) {
        if (command instanceof RefreshType) {
            String refreshedId = channelUID.getIdWithoutGroup();
            if (CHANNEL_ELAPSED.equals(refreshedId)) {
                // The ticker only runs while elapsed is linked.
                updateElapsedTicker();
                updateElapsedTimeChannel();
            } else {
                State cached = stateCache.get(refreshedId);
                if (cached != null) {
                    super.updateState(refreshedId, cached);
                }
            }
            return;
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
                } else if (command instanceof IncreaseDecreaseType step) {
                    // MA steps by the volume step set for the player.
                    sendCommandLogged(handler,
                            step == IncreaseDecreaseType.INCREASE ? "players/cmd/volume_up" : "players/cmd/volume_down",
                            args);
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
                    String queueId = activeQueueId(handler);
                    if (queueId == null) {
                        logger.debug("Ignoring shuffle for player {}: no active queue", playerId);
                        break;
                    }
                    JsonObject queueArgs = new JsonObject();
                    queueArgs.addProperty("queue_id", queueId);
                    // MA's set_shuffle() binds kwargs by name against its own signature
                    // (queue_id, shuffle_enabled) - an unrecognized key like "enabled" is
                    // silently dropped rather than erroring, so the arg name must match exactly.
                    queueArgs.addProperty("shuffle_enabled", onOff == OnOffType.ON);
                    sendCommandLogged(handler, "player_queues/shuffle", queueArgs);
                }
                break;
            case CHANNEL_REPEAT:
                if (command instanceof StringType str) {
                    String queueId = activeQueueId(handler);
                    if (queueId == null) {
                        logger.debug("Ignoring repeat for player {}: no active queue", playerId);
                        break;
                    }
                    JsonObject queueArgs = new JsonObject();
                    queueArgs.addProperty("queue_id", queueId);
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
                    // The server routes a player seek to whatever the player is playing from.
                    args.addProperty("position", (int) Math.round(clampedSeconds));
                    sendCommandLogged(handler, "players/cmd/seek", args);
                    // Show the new position now rather than after the server's next update.
                    elapsedAnchor = clampedSeconds;
                    elapsedAnchorTime = serverNow();
                    updateElapsedTimeChannel();
                }
                break;
            case CHANNEL_GROUP_LEADER:
                if (command instanceof StringType str) {
                    String leader = str.toString().trim();
                    String following = groupLeader;
                    if (isGroupPlayer) {
                        // Ungrouping a group player would stop all of its members.
                        logger.debug("Ignoring group leader for group player {}", playerId);
                    } else if (leader.isEmpty() || leader.equals(playerId)) {
                        // A leader leaving would hand its group to a member, so only a follower leaves.
                        if (!following.isEmpty() && !following.equals(playerId)) {
                            sendCommandLogged(handler, "players/cmd/ungroup", args);
                        }
                    } else if (!leader.equals(following)) {
                        args.addProperty("target_player", leader);
                        sendCommandLogged(handler, "players/cmd/group", args);
                    }
                }
                break;
            case CHANNEL_GROUP_MEMBERS:
                if (command instanceof StringType str) {
                    setGroupMembers(handler, str.toString());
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

    // set_members takes the players to add and to remove, not the whole group.
    private void setGroupMembers(MusicAssistantBridgeHandler handler, String value) {
        String self = playerId;
        Set<String> wanted = Arrays.stream(value.split(",")).map(String::trim)
                .filter(id -> !id.isEmpty() && !id.equals(self)).collect(Collectors.toCollection(LinkedHashSet::new));
        List<String> current = groupMembers.stream().filter(id -> !id.equals(self)).toList();
        // The reported group may not show the last change yet, so also take out what that change added.
        // MA skips removing a player that is not in the group.
        Set<String> previous = new LinkedHashSet<>(current);
        previous.addAll(requestedMembers);
        requestedMembers = Set.copyOf(wanted);

        JsonArray toAdd = new JsonArray();
        wanted.stream().filter(id -> !current.contains(id)).forEach(toAdd::add);
        JsonArray toRemove = new JsonArray();
        previous.stream().filter(id -> !wanted.contains(id)).forEach(toRemove::add);
        if (toAdd.isEmpty() && toRemove.isEmpty()) {
            return;
        }

        JsonObject args = new JsonObject();
        args.addProperty("target_player", self);
        args.add("player_ids_to_add", toAdd);
        args.add("player_ids_to_remove", toRemove);
        sendCommandLogged(handler, "players/cmd/set_members", args);
    }

    private void playPlaylistUri(MusicAssistantBridgeHandler handler, String uri) {
        // Explicit, rather than relying on the server's per-media-type default: correct for
        // playlists today, but this makes the binding's behavior independent of that default.
        playMedia(handler, uri, "play").exceptionally(err -> {
            logger.warn("Playing {} failed for player {}: {}", uri, playerId, err.getMessage());
            return JsonNull.INSTANCE;
        });
    }

    /**
     * Plays a media URI on this player.
     *
     * @param option one of MA's queue options (play, replace, next, replace_next, add), or null for the
     *            server's default for the media type
     */
    public CompletableFuture<JsonElement> playMedia(String uri, @Nullable String option) {
        MusicAssistantBridgeHandler handler = bridgeHandler;
        if (handler == null) {
            return CompletableFuture.failedFuture(new IllegalStateException("Player is not initialized"));
        }
        return playMedia(handler, uri, option);
    }

    // MA picks the queue itself: a player in a group either plays to the group or leaves it, as set up in MA.
    private CompletableFuture<JsonElement> playMedia(MusicAssistantBridgeHandler handler, String uri,
            @Nullable String option) {
        JsonObject args = new JsonObject();
        args.addProperty("queue_id", playerId);
        args.addProperty("media", uri);
        if (option != null) {
            args.addProperty("option", option);
        }
        return handler.sendCommand("player_queues/play_media", args);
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
        if (!player.playerId.equals(playerId)) {
            logger.debug("Player {} is now known to Music Assistant as {}", configuredPlayerId, player.playerId);
            playerId = player.playerId;
        }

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

        // MA tracks its own fake mute (volume parked at 0), so volume_muted is accurate for every player.
        Boolean volumeMuted = player.volumeMuted;
        if (volumeMuted != null) {
            updateState(CHANNEL_MUTE, OnOffType.from(volumeMuted));
        } else {
            updateState(CHANNEL_MUTE, UnDefType.UNDEF);
        }

        // Update playback state
        updateState(CHANNEL_STATE, new StringType(player.playbackState));

        // Update control channel based on playback state. Idle/stopped status is already fully
        // covered by CHANNEL_STATE above, so CHANNEL_STOP itself stays a pure momentary trigger
        // (see handleCommand) rather than duplicating that status.
        playing = "playing".equals(player.playbackState);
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

        updateActiveSource(player);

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
        updateElapsedAnchor(media);
        updateGroupChannels(player);

        updateThingStatus(player);
    }

    private void updateGroupChannels(PlayerDto player) {
        groupMembers = List.copyOf(player.groupMembers);
        updateState(CHANNEL_GROUP_MEMBERS, new StringType(String.join(",", player.groupMembers)));

        // The player itself stands for "not following anyone".
        String leader = player.playerId;
        String activeGroup = player.activeGroup;
        String syncedTo = player.syncedTo;
        if (activeGroup != null && !activeGroup.isBlank()) {
            leader = activeGroup;
        } else if (syncedTo != null && !syncedTo.isBlank()) {
            leader = syncedTo;
        }
        groupLeader = leader;
        isGroupPlayer = PLAYER_TYPE_GROUP.equals(player.type);
        updateState(CHANNEL_GROUP_LEADER, new StringType(leader));
        stateDescriptionProvider.setStateOptions(new ChannelUID(getThing().getUID(), CHANNEL_GROUP_LEADER),
                groupLeaderOptions(player, leader));
    }

    // The player itself first, then the players it can join (and the one it follows), by name.
    private List<StateOption> groupLeaderOptions(PlayerDto player, String leader) {
        MusicAssistantBridgeHandler handler = bridgeHandler;
        Map<String, String> others = new HashMap<>();
        // A group player does not join others; the players it lists are the ones it can take in.
        if (handler != null && !PLAYER_TYPE_GROUP.equals(player.type)) {
            for (String id : player.canGroupWith) {
                PlayerDto other = handler.findPlayer(id);
                if (other != null) {
                    others.put(other.playerId, displayName(other));
                } else {
                    // Older servers name a whole provider when all of its players can group.
                    handler.getPlayerRegistry().values().stream().filter(p -> p.provider.equals(id))
                            .forEach(p -> others.put(p.playerId, displayName(p)));
                }
            }
            PlayerDto current = handler.findPlayer(leader);
            others.put(leader, current != null ? displayName(current) : leader);
        }
        others.remove(player.playerId);

        List<StateOption> options = new ArrayList<>();
        options.add(new StateOption(player.playerId, displayName(player)));
        others.entrySet().stream().sorted(Map.Entry.comparingByValue())
                .forEach(e -> options.add(new StateOption(e.getKey(), e.getValue())));
        return options;
    }

    private static String displayName(PlayerDto player) {
        return player.name.isBlank() ? player.playerId : player.name;
    }

    @Override
    public void onQueueUpdated(PlayerQueueDto queue) {
        if (queue.queueId.equals(currentSource())) {
            updateQueueChannels(queue);
        }
    }

    private void updateActiveSource(PlayerDto player) {
        String reported = player.activeSource;
        String source = reported != null && !reported.isBlank() ? reported : playerId;
        if (source.equals(activeSource)) {
            return;
        }
        activeSource = source;

        MusicAssistantBridgeHandler handler = bridgeHandler;
        PlayerQueueDto queue = handler != null ? handler.getQueue(source) : null;
        if (queue != null) {
            updateQueueChannels(queue);
        } else {
            updateState(CHANNEL_SHUFFLE, UnDefType.UNDEF);
            updateState(CHANNEL_REPEAT, UnDefType.UNDEF);
            updateState(CHANNEL_NEXT_TRACK_TITLE, UnDefType.UNDEF);
            updateState(CHANNEL_NEXT_TRACK_ARTIST, UnDefType.UNDEF);
            updateState(CHANNEL_NEXT_TRACK_ALBUM, UnDefType.UNDEF);
        }
    }

    private String currentSource() {
        String source = activeSource;
        return source != null ? source : playerId;
    }

    // Null when the player plays something other than an MA queue, such as a line-in or app source.
    private @Nullable String activeQueueId(MusicAssistantBridgeHandler handler) {
        String source = currentSource();
        return handler.getQueue(source) != null ? source : null;
    }

    private void updateQueueChannels(PlayerQueueDto queue) {
        updateState(CHANNEL_SHUFFLE, OnOffType.from(queue.shuffleEnabled));
        updateState(CHANNEL_REPEAT, new StringType(queue.repeatMode));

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
        updateStatus(ThingStatusDetail.GONE);
    }

    // current_media carries a per-track position even for synced/grouped players and flow-mode playback.
    private void updateElapsedAnchor(@Nullable PlayerMediaDto media) {
        Double elapsed = media != null ? media.elapsedTime : null;
        if (media != null && elapsed != null) {
            Double updatedAt = media.elapsedTimeLastUpdated;
            elapsedAnchorTime = updatedAt != null ? updatedAt : serverNow();
        }
        elapsedAnchor = elapsed;
        updateElapsedTicker();
        updateElapsedTimeChannel();
    }

    private void updateElapsedTicker() {
        if (playing && elapsedAnchor != null && isLinked(CHANNEL_ELAPSED)) {
            startElapsedTicker();
        } else {
            stopElapsedTicker();
        }
    }

    private void updateElapsedTimeChannel() {
        Double anchor = elapsedAnchor;
        if (anchor == null) {
            updateState(CHANNEL_ELAPSED, UnDefType.UNDEF);
            return;
        }
        double elapsed = playing ? anchor + serverNow() - elapsedAnchorTime : anchor;
        updateState(CHANNEL_ELAPSED, new QuantityType<>(Math.max(0, Math.round(elapsed)), Units.SECOND));
    }

    private double serverNow() {
        MusicAssistantBridgeHandler handler = bridgeHandler;
        double offset = handler != null ? handler.getServerTimeOffset() : 0;
        return System.currentTimeMillis() / 1000.0 + offset;
    }

    // Started from refreshes and from server updates, which run on different threads.
    private void startElapsedTicker() {
        synchronized (tickerLock) {
            ScheduledFuture<?> tickFuture = elapsedTickFuture;
            if (bridgeHandler == null || (tickFuture != null && !tickFuture.isDone())) {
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
    }

    private void stopElapsedTicker() {
        synchronized (tickerLock) {
            ScheduledFuture<?> tickFuture = elapsedTickFuture;
            if (tickFuture != null) {
                tickFuture.cancel(true);
                elapsedTickFuture = null;
            }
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
