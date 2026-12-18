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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.io.IOException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.openhab.binding.musicassistant.internal.api.MusicAssistantWebSocketClient;
import org.openhab.binding.musicassistant.internal.config.MusicAssistantBridgeConfiguration;
import org.openhab.binding.musicassistant.internal.handler.MusicAssistantBridgeHandler;
import org.openhab.binding.musicassistant.internal.handler.MusicAssistantPlayerHandler;
import org.openhab.core.audio.AudioFormat;
import org.openhab.core.audio.AudioHTTPServer;
import org.openhab.core.audio.AudioStream;
import org.openhab.core.audio.StreamServed;
import org.openhab.core.audio.URLAudioStream;
import org.openhab.core.library.types.PercentType;
import org.openhab.core.thing.Thing;
import org.openhab.core.thing.ThingUID;

import com.google.gson.JsonElement;
import com.google.gson.JsonNull;

/**
 * Tests for {@link MusicAssistantAudioSink}.
 *
 * @author William Welliver - Initial contribution
 */
@NonNullByDefault
public class MusicAssistantAudioSinkTest {

    private MusicAssistantAudioSink sink = new MusicAssistantAudioSink();
    private MusicAssistantPlayerHandler handler = mock(MusicAssistantPlayerHandler.class);
    private MusicAssistantBridgeHandler bridge = mock(MusicAssistantBridgeHandler.class);
    private AudioHTTPServer audioHTTPServer = mock(AudioHTTPServer.class);
    private Thing thing = mock(Thing.class);
    private ThingUID thingUID = new ThingUID("musicassistant", "player", "test-bridge", "test-player");

    @BeforeEach
    public void setUp() {
        when(handler.getPlayerId()).thenReturn("test-player-id");
        when(handler.getBridgeHandler()).thenReturn(bridge);
        when(handler.getAudioHTTPServer()).thenReturn(audioHTTPServer);
        when(handler.getCallbackUrl()).thenReturn("http://192.168.1.100:8080");
        when(handler.getPlayerVolume()).thenReturn(new PercentType(50));
        when(handler.getThing()).thenReturn(thing);
        when(thing.getUID()).thenReturn(thingUID);
        when(thing.getLabel()).thenReturn("Test Player");
        when(bridge.sendCommand(anyString(), any(), any()))
                .thenReturn(CompletableFuture.completedFuture(JsonNull.INSTANCE));
        when(bridge.getBridgeConfiguration()).thenReturn(new MusicAssistantBridgeConfiguration());
        sink.setThingHandler(handler);
    }

    @Test
    public void testProcessNullStreamDoesNotThrowOrSendCommand() throws Exception {
        sink.processAndComplete(null).join();
        verify(bridge, never()).sendCommand(anyString(), any(), any());
    }

    @Test
    public void testProcessURLAudioStreamExtractsURLAndSendsPlayAnnouncement() throws Exception {
        URLAudioStream stream = mock(URLAudioStream.class);
        when(stream.getURL()).thenReturn("http://example.com/tts.mp3");

        sink.processAndComplete(stream).join();

        verify(bridge).sendCommand(eq("players/cmd/play_announcement"),
                argThat(args -> "test-player-id".equals(args.get("player_id").getAsString())
                        && "http://example.com/tts.mp3".equals(args.get("url").getAsString())
                        && !args.has("volume_level")),
                any());
        verify(stream).close();
    }

    @Test
    public void testProcessURLAudioStreamWithVolumeIncludesVolumeLevel() throws Exception {
        URLAudioStream stream = mock(URLAudioStream.class);
        when(stream.getURL()).thenReturn("http://example.com/tts.mp3");
        sink.setVolume(new PercentType(75));

        sink.processAndComplete(stream).join();

        verify(bridge).sendCommand(eq("players/cmd/play_announcement"),
                argThat(args -> args.has("volume_level") && args.get("volume_level").getAsInt() == 75), any());
    }

    @Test
    public void testVolumeIsResetAfterAnnouncement() throws Exception {
        URLAudioStream stream1 = mock(URLAudioStream.class);
        URLAudioStream stream2 = mock(URLAudioStream.class);
        when(stream1.getURL()).thenReturn("http://example.com/first.mp3");
        when(stream2.getURL()).thenReturn("http://example.com/second.mp3");
        sink.setVolume(new PercentType(75));

        sink.processAndComplete(stream1).join();

        // Second call should have no volume_level since it was reset
        sink.processAndComplete(stream2).join();
        verify(bridge, org.mockito.Mockito.times(1)).sendCommand(eq("players/cmd/play_announcement"),
                argThat(args -> args.has("volume_level")), any());
    }

    @Test
    public void testVolumeCoreSetsBackIsNotUsedForTheNextAnnouncement() throws Exception {
        URLAudioStream stream1 = mock(URLAudioStream.class);
        URLAudioStream stream2 = mock(URLAudioStream.class);
        when(stream1.getURL()).thenReturn("http://example.com/first.mp3");
        when(stream2.getURL()).thenReturn("http://example.com/second.mp3");

        // What core does for say(..., 75%): read the volume, set it, play, then set it back.
        PercentType before = sink.getVolume();
        sink.setVolume(new PercentType(75));
        sink.processAndComplete(stream1).join();
        sink.setVolume(before);
        // The next announcement has no volume of its own.
        sink.processAndComplete(stream2).join();

        verify(bridge).sendCommand(eq("players/cmd/play_announcement"),
                argThat(args -> "http://example.com/second.mp3".equals(args.get("url").getAsString())
                        && !args.has("volume_level")),
                any());
    }

    @Test
    public void testProcessServedStreamUsesAudioHTTPServer() throws Exception {
        AudioStream stream = mock(AudioStream.class);
        StreamServed streamServed = mock(StreamServed.class);
        when(audioHTTPServer.serve(any(), eq(MusicAssistantAudioSink.STREAM_TIMEOUT_SECONDS), eq(true)))
                .thenReturn(streamServed);
        when(streamServed.url()).thenReturn("/audio/12345");

        sink.processAndComplete(stream).join();

        verify(audioHTTPServer).serve(stream, MusicAssistantAudioSink.STREAM_TIMEOUT_SECONDS, true);
        verify(bridge).sendCommand(eq("players/cmd/play_announcement"),
                argThat(args -> "http://192.168.1.100:8080/audio/12345".equals(args.get("url").getAsString())), any());
    }

    @Test
    public void testProcessWaitsUntilAnnouncementFinishes() throws Exception {
        CompletableFuture<JsonElement> announcement = new CompletableFuture<>();
        when(bridge.sendCommand(eq("players/cmd/play_announcement"), any(), any())).thenReturn(announcement);
        URLAudioStream stream = mock(URLAudioStream.class);
        when(stream.getURL()).thenReturn("http://example.com/tts.mp3");

        CompletableFuture<@Nullable Void> processed = CompletableFuture
                .runAsync(() -> sink.processAndComplete(stream).join());
        Thread.sleep(200);
        assertFalse(processed.isDone());

        announcement.complete(JsonNull.INSTANCE);
        processed.get(5, TimeUnit.SECONDS);
    }

    @Test
    public void testProcessReturnsNormallyWhenAnnouncementFails() throws Exception {
        when(bridge.sendCommand(eq("players/cmd/play_announcement"), any(), any()))
                .thenReturn(CompletableFuture.failedFuture(new RuntimeException("MA error 10: unavailable")));
        URLAudioStream stream = mock(URLAudioStream.class);
        when(stream.getURL()).thenReturn("http://example.com/tts.mp3");

        sink.processAndComplete(stream).join();

        verify(bridge).sendCommand(eq("players/cmd/play_announcement"), any(), any());
    }

    @Test
    public void testAnnouncementWaitsLongerThanOtherCommandsAndTimeoutDoesNotThrow() throws Exception {
        when(bridge.sendCommand(eq("players/cmd/play_announcement"), any(), any()))
                .thenReturn(CompletableFuture.failedFuture(new TimeoutException("No reply")));
        URLAudioStream stream = mock(URLAudioStream.class);
        when(stream.getURL()).thenReturn("http://example.com/tts.mp3");

        sink.processAndComplete(stream).join();

        verify(bridge).sendCommand(eq("players/cmd/play_announcement"), any(),
                argThat(timeout -> timeout.compareTo(MusicAssistantWebSocketClient.COMMAND_TIMEOUT) > 0));
    }

    @Test
    public void testProcessServedStreamWithNullCallbackUrlLogsWarningAndClosesStream() throws Exception {
        when(handler.getCallbackUrl()).thenReturn(null);
        AudioStream stream = mock(AudioStream.class);

        sink.processAndComplete(stream).join();

        verify(bridge, never()).sendCommand(anyString(), any(), any());
        verify(stream).close();
    }

    @Test
    public void testProcessWithNullBridgeHandlerClosesStreamAndDoesNotThrow() throws Exception {
        when(handler.getBridgeHandler()).thenReturn(null);
        URLAudioStream stream = mock(URLAudioStream.class);
        when(stream.getURL()).thenReturn("http://example.com/tts.mp3");

        sink.processAndComplete(stream).join();

        verify(bridge, never()).sendCommand(anyString(), any(), any());
        verify(stream).close();
    }

    @Test
    public void testGetIdReturnsThingUID() {
        assertEquals(thingUID.toString(), sink.getId());
    }

    @Test
    public void testGetVolumeReturnsPlayerCachedVolume() throws IOException {
        assertEquals(new PercentType(50), sink.getVolume());
    }

    @Test
    public void testSetVolumeStoresLocallyDoesNotSendCommand() throws IOException {
        sink.setVolume(new PercentType(60));
        verify(bridge, never()).sendCommand(anyString(), any(), any());
    }

    @Test
    public void testGetSupportedFormatsIncludesMp3AndWav() {
        var formats = sink.getSupportedFormats();
        assertEquals(true, formats.contains(AudioFormat.MP3));
        assertEquals(true, formats.contains(AudioFormat.WAV));
    }

    @Test
    public void testExactJsonKeyNames() throws Exception {
        URLAudioStream stream = mock(URLAudioStream.class);
        when(stream.getURL()).thenReturn("http://example.com/test.mp3");
        sink.setVolume(new PercentType(80));

        sink.processAndComplete(stream).join();

        verify(bridge).sendCommand(eq("players/cmd/play_announcement"), argThat(args -> {
            // Verify EXACT key names - MA silently drops unrecognized args with no error
            boolean hasPlayerId = args.has("player_id"); // NOT "playerId"
            boolean hasUrl = args.has("url"); // NOT "audioUrl", "announcement_url"
            boolean hasVolume = args.has("volume_level"); // NOT "volume", "volumeLevel"
            boolean hasPreAnnounce = args.has("pre_announce"); // NOT "preAnnounce"
            boolean noExtraKeys = args.size() == 4; // Only these 4 keys
            return hasPlayerId && hasUrl && hasVolume && hasPreAnnounce && noExtraKeys;
        }), any());
    }
}
