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
package org.openhab.binding.musicassistant.internal.audio;

import java.io.IOException;
import java.io.InputStream;
import java.time.Duration;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeoutException;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.openhab.binding.musicassistant.internal.handler.MusicAssistantBridgeHandler;
import org.openhab.binding.musicassistant.internal.handler.MusicAssistantPlayerHandler;
import org.openhab.core.audio.AudioFormat;
import org.openhab.core.audio.AudioSinkSync;
import org.openhab.core.audio.AudioStream;
import org.openhab.core.audio.StreamServed;
import org.openhab.core.audio.URLAudioStream;
import org.openhab.core.audio.UnsupportedAudioFormatException;
import org.openhab.core.audio.UnsupportedAudioStreamException;
import org.openhab.core.library.types.PercentType;
import org.openhab.core.thing.binding.ThingHandler;
import org.openhab.core.thing.binding.ThingHandlerService;
import org.osgi.service.component.annotations.Component;
import org.osgi.service.component.annotations.ServiceScope;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.google.gson.JsonObject;

/**
 * The {@link MusicAssistantAudioSink} allows Music Assistant players to act as OpenHAB audio sinks.
 * Audio is delivered to players via the Music Assistant {@code players/cmd/play_announcement} command.
 *
 * @author William Welliver - Initial contribution
 */
@Component(scope = ServiceScope.PROTOTYPE, service = MusicAssistantAudioSink.class)
@NonNullByDefault
public class MusicAssistantAudioSink extends AudioSinkSync implements ThingHandlerService {

    private final Logger logger = LoggerFactory.getLogger(MusicAssistantAudioSink.class);

    private static final Set<AudioFormat> SUPPORTED_AUDIO_FORMATS = Set.of(AudioFormat.MP3, AudioFormat.WAV);
    private static final Set<Class<? extends AudioStream>> SUPPORTED_AUDIO_STREAMS = Set.of(AudioStream.class);
    // MA caps an announcement at 300 s plus a 30 s chime, and answers once playback ends.
    private static final Duration ANNOUNCEMENT_TIMEOUT = Duration.ofSeconds(360);
    // MA plays a player's announcements one at a time, so a stream may wait for one already playing.
    static final int STREAM_TIMEOUT_SECONDS = (int) ANNOUNCEMENT_TIMEOUT.toSeconds();

    private @Nullable MusicAssistantPlayerHandler handler;
    private volatile @Nullable PercentType volume;
    // Once an announcement played, core sets the volume back to what getVolume() returned.
    private volatile @Nullable PercentType reportedVolume;

    @Override
    protected void processSynchronously(@Nullable AudioStream audioStream)
            throws UnsupportedAudioFormatException, UnsupportedAudioStreamException {
        if (audioStream == null) {
            logger.debug("MusicAssistant audio sink does not support stopping the currently playing stream.");
            return;
        }

        MusicAssistantPlayerHandler localHandler = this.handler;
        if (localHandler == null) {
            tryClose(audioStream);
            return;
        }
        MusicAssistantBridgeHandler bridge = localHandler.getBridgeHandler();
        if (bridge == null) {
            tryClose(audioStream);
            return;
        }

        String audioUrl;
        if (audioStream instanceof URLAudioStream urlAudioStream) {
            // External URL — pass directly to MA (player fetches it directly)
            audioUrl = urlAudioStream.getURL();
            tryClose(audioStream);
        } else {
            String callbackUrl = localHandler.getCallbackUrl();
            if (callbackUrl != null) {
                // Serve via openHAB HTTP server, pass resulting URL to MA
                StreamServed streamServed;
                try {
                    streamServed = localHandler.getAudioHTTPServer().serve(audioStream, STREAM_TIMEOUT_SECONDS, true);
                } catch (IOException e) {
                    tryClose(audioStream);
                    throw new UnsupportedAudioStreamException(
                            "MusicAssistant was not able to handle the audio stream (cache on disk failed).",
                            audioStream.getClass(), e);
                }
                audioUrl = callbackUrl + streamServed.url();
            } else {
                logger.warn("We do not have any callback url, so MusicAssistant cannot play the audio stream!");
                tryClose(audioStream);
                return;
            }
        }

        JsonObject args = new JsonObject();
        args.addProperty("player_id", localHandler.getPlayerId());
        args.addProperty("url", audioUrl);
        PercentType announcementVolume = this.volume;
        if (announcementVolume != null) {
            args.addProperty("volume_level", announcementVolume.intValue());
        }
        args.addProperty("pre_announce", bridge.getBridgeConfiguration().preAnnounce);
        // Reset announcement volume — next call without setVolume() uses MA's default
        this.volume = null;

        // Wait for playback to end so queued announcements don't cut each other off.
        try {
            bridge.sendCommand("players/cmd/play_announcement", args, ANNOUNCEMENT_TIMEOUT).get();
        } catch (ExecutionException e) {
            Throwable cause = e.getCause();
            if (cause instanceof TimeoutException) {
                logger.debug("Announcement on player {} did not finish within {} s", localHandler.getPlayerId(),
                        ANNOUNCEMENT_TIMEOUT.toSeconds());
            } else {
                logger.warn("Announcement command failed for player {}: {}", localHandler.getPlayerId(),
                        cause != null ? cause.getMessage() : e.getMessage());
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private void tryClose(@Nullable InputStream is) {
        if (is != null) {
            try {
                is.close();
            } catch (IOException ignored) {
            }
        }
    }

    @Override
    public Set<AudioFormat> getSupportedFormats() {
        return SUPPORTED_AUDIO_FORMATS;
    }

    @Override
    public Set<Class<? extends AudioStream>> getSupportedStreams() {
        return SUPPORTED_AUDIO_STREAMS;
    }

    @Override
    public String getId() {
        MusicAssistantPlayerHandler h = handler;
        if (h != null) {
            return h.getThing().getUID().toString();
        }
        throw new IllegalStateException();
    }

    @Override
    public @Nullable String getLabel(@Nullable Locale locale) {
        MusicAssistantPlayerHandler h = handler;
        if (h != null) {
            return h.getThing().getLabel();
        }
        return null;
    }

    @Override
    public PercentType getVolume() throws IOException {
        MusicAssistantPlayerHandler h = handler;
        PercentType vol = h != null ? h.getPlayerVolume() : null;
        PercentType reported = vol != null ? vol : PercentType.ZERO;
        reportedVolume = reported;
        return reported;
    }

    @Override
    public void setVolume(final PercentType volume) throws IOException {
        // Store locally — never send a volume command to the player.
        // MA auto-restores volume after the announcement; we don't need to.
        // Core only sets a volume that differs from the reported one, except when it sets it back.
        this.volume = volume.equals(reportedVolume) ? null : volume;
    }

    @Override
    public void setThingHandler(ThingHandler handler) {
        this.handler = (MusicAssistantPlayerHandler) handler;
    }

    @Override
    public @Nullable ThingHandler getThingHandler() {
        return handler;
    }
}
