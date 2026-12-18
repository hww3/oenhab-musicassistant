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
package org.openhab.binding.musicassistant.internal.action;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.openhab.binding.musicassistant.internal.api.MusicAssistantCommandException;
import org.openhab.binding.musicassistant.internal.handler.MusicAssistantBridgeHandler;
import org.openhab.binding.musicassistant.internal.handler.MusicAssistantPlayerHandler;

import com.google.gson.JsonElement;
import com.google.gson.JsonNull;
import com.google.gson.JsonParser;

/**
 * Tests for {@link MusicAssistantActions}.
 *
 * @author Dan Cunningham - Initial contribution
 */
@NonNullByDefault
public class MusicAssistantActionsTest {

    private static final String SERVER_URL = "http://ma:8095";

    private MusicAssistantPlayerHandler player = mock(MusicAssistantPlayerHandler.class);
    private MusicAssistantBridgeHandler bridge = mock(MusicAssistantBridgeHandler.class);
    private MusicAssistantActions actions = new MusicAssistantActions();

    @BeforeEach
    public void setUp() {
        player = mock(MusicAssistantPlayerHandler.class);
        bridge = mock(MusicAssistantBridgeHandler.class);
        when(player.getBridgeHandler()).thenReturn(bridge);
        when(player.getPlayerId()).thenReturn("kitchen");
        when(bridge.getServerUrl()).thenReturn(SERVER_URL);
        when(bridge.getSchemaVersion()).thenReturn(128);
        actions = new MusicAssistantActions();
        actions.setThingHandler(player);
    }

    private void reply(String command, String json) {
        when(bridge.sendCommand(eq(command), any(), any(Duration.class)))
                .thenReturn(CompletableFuture.completedFuture(JsonParser.parseString(json)));
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> items(Map<String, Object> result) {
        return (List<Map<String, Object>>) Objects.requireNonNull(result.get("items"));
    }

    @Test
    public void testBrowseListsTopLevelForPlayer() {
        reply("music/browse", "[]");

        actions.browse(null);

        verify(bridge).sendCommand(eq("music/browse"),
                argThat(args -> "root".equals(args.get("path").getAsString())
                        && "kitchen".equals(args.get("player_id").getAsString()) && !args.has("limit")
                        && !args.has("offset")),
                any(Duration.class));
    }

    @Test
    public void testBrowsePassesPaging() {
        reply("music/browse", "[]");

        actions.browse("spotify--abc://playlists", 50, 100);

        verify(bridge).sendCommand(eq("music/browse"),
                argThat(args -> "spotify--abc://playlists".equals(args.get("path").getAsString())
                        && args.get("limit").getAsInt() == 50 && args.get("offset").getAsInt() == 100),
                any(Duration.class));
    }

    @Test
    public void testBrowseMapsFoldersAndItems() {
        reply("music/browse", """
                [
                  {"item_id": "back", "provider": "spotify--abc", "name": "..", "media_type": "folder",
                   "path": "spotify--abc://", "is_playable": false},
                  {"item_id": "1", "provider": "library", "name": "So What", "uri": "library://track/1",
                   "media_type": "track", "is_playable": true,
                   "metadata": {"images": [
                     {"type": "fanart", "path": "http://img/fanart.jpg", "provider": "x", "remotely_accessible": true},
                     {"type": "thumb", "path": "http://img/thumb.jpg", "provider": "x", "remotely_accessible": true}]},
                   "artists": [{"name": "Miles Davis"}, {"name": "John Coltrane"}]},
                  {"item_id": "2", "provider": "library", "name": "Blue in Green", "uri": "library://track/2",
                   "media_type": "track",
                   "album": {"name": "Kind of Blue", "image": {"type": "thumb", "path": "/music/cover.jpg",
                     "provider": "filesystem--1", "proxy_id": "abc123"}}}
                ]
                """);

        List<Map<String, Object>> items = items(actions.browse(""));

        assertEquals(3, items.size());
        assertEquals(Map.of("name", "..", "type", "folder", "path", "spotify--abc://", "playable", false),
                items.get(0));
        assertEquals("library://track/1", items.get(1).get("uri"));
        assertEquals(true, items.get(1).get("playable"));
        assertEquals("http://img/thumb.jpg", items.get(1).get("image"));
        assertEquals("Miles Davis, John Coltrane", items.get(1).get("artist"));
        // No is_playable field: anything but a folder plays.
        assertEquals(true, items.get(2).get("playable"));
        assertEquals(SERVER_URL + "/imageproxy/abc123?size=256", items.get(2).get("image"));
    }

    @Test
    public void testImageUrlOfOlderServerCarriesPathAndProvider() {
        reply("music/browse", """
                [{"name": "Jazz", "media_type": "folder", "path": "filesystem--1://Jazz",
                  "image": {"type": "thumb", "path": "/music/Jazz & Blues/folder.jpg", "provider": "filesystem--1"}}]
                """);

        List<Map<String, Object>> items = items(actions.browse("filesystem--1://"));

        assertEquals(false, items.get(0).get("playable"));
        assertEquals(
                SERVER_URL + "/imageproxy?path=%2Fmusic%2FJazz+%26+Blues%2Ffolder.jpg&provider=filesystem--1&size=256",
                items.get(0).get("image"));
    }

    @Test
    public void testBrowseReturnsNoItemsWhenCommandFails() {
        when(bridge.sendCommand(eq("music/browse"), any(), any(Duration.class)))
                .thenReturn(CompletableFuture.failedFuture(new MusicAssistantCommandException(999, "boom")));

        assertTrue(items(actions.browse("x://")).isEmpty());
    }

    @Test
    public void testBrowseReturnsNoItemsWhenConnectionDrops() {
        // A dropped connection cancels what is waiting, which get() throws as is.
        CompletableFuture<JsonElement> cancelled = new CompletableFuture<>();
        cancelled.completeExceptionally(new CancellationException("Connection closed"));
        when(bridge.sendCommand(eq("music/browse"), any(), any(Duration.class))).thenReturn(cancelled);

        assertTrue(items(actions.browse("x://")).isEmpty());
    }

    @Test
    public void testBrowseReturnsNoItemsWithoutServer() {
        when(player.getBridgeHandler()).thenReturn(null);

        assertTrue(items(actions.browse(null)).isEmpty());
    }

    @Test
    public void testBrowsePagesItselfOnServersThatListWholeFolders() {
        when(bridge.getSchemaVersion()).thenReturn(93);
        reply("music/browse", """
                [{"name": "..", "media_type": "folder", "path": "x://"},
                 {"name": "A", "uri": "x://track/a", "media_type": "track"},
                 {"name": "B", "uri": "x://track/b", "media_type": "track"},
                 {"name": "C", "uri": "x://track/c", "media_type": "track"}]
                """);

        List<Map<String, Object>> items = items(actions.browse("x://", 2, 1));

        assertEquals(List.of("A", "B"), items.stream().map(item -> item.get("name")).toList());
    }

    @Test
    public void testItemsOfProvidersMusicAssistantHasNotLoadedAreNotPlayable() {
        when(bridge.getLoadedProviders()).thenReturn(Set.of("spotify", "spotify--1"));
        reply("music/browse", """
                [{"name": "Gone", "uri": "library://track/1", "media_type": "track",
                  "provider_mappings": [{"available": true, "provider_instance": "tidal--2"}]},
                 {"name": "Kept", "uri": "library://track/2", "media_type": "track",
                  "provider_mappings": [{"available": true, "provider_instance": "tidal--2"},
                                        {"available": true, "provider_instance": "spotify--1"}]}]
                """);

        List<Map<String, Object>> items = items(actions.browse("library://"));

        assertEquals(List.of(false, true), items.stream().map(item -> item.get("playable")).toList());
    }

    @Test
    public void testOlderServerImageWithoutProviderHasNoUrl() {
        reply("music/browse", """
                [{"name": "Jazz", "media_type": "folder", "path": "filesystem--1://Jazz",
                  "image": {"type": "thumb", "path": "/music/Jazz/folder.jpg"}}]
                """);

        assertFalse(items(actions.browse("filesystem--1://")).get(0).containsKey("image"));
    }

    @Test
    public void testSearchFlattensResultGroups() {
        reply("music/search", """
                {"artists": [{"name": "Miles Davis", "uri": "library://artist/1", "media_type": "artist"}],
                 "albums": [],
                 "tracks": [{"name": "So What", "uri": "library://track/1", "media_type": "track"}],
                 "unexpected": 5}
                """);

        List<Map<String, Object>> items = items(actions.search(" miles ", " Track, ARTIST ,", 3));

        assertEquals(List.of("library://artist/1", "library://track/1"),
                items.stream().map(item -> item.get("uri")).toList());
        verify(bridge).sendCommand(eq("music/search"),
                argThat(args -> "miles".equals(args.get("search_query").getAsString())
                        && JsonParser.parseString("[\"track\",\"artist\"]").equals(args.get("media_types"))
                        && args.get("limit").getAsInt() == 3),
                any(Duration.class));
    }

    @Test
    public void testSearchWithoutTypesSearchesAll() {
        reply("music/search", "{}");

        actions.search("miles");

        verify(bridge).sendCommand(eq("music/search"),
                argThat(args -> !args.has("media_types") && !args.has("limit") && !args.has("providers")),
                any(Duration.class));
    }

    @Test
    public void testSearchLimitedToProviders() {
        reply("music/search", "{}");

        actions.search("chillwave", null, null, " library, spotify--zKjJxtLN ");

        verify(bridge).sendCommand(eq("music/search"), argThat(
                args -> JsonParser.parseString("[\"library\",\"spotify--zKjJxtLN\"]").equals(args.get("providers"))),
                any(Duration.class));
    }

    @Test
    public void testSearchKeepsOnlyTheProvidersAskedForOnServersThatSearchThemAll() {
        when(bridge.getSchemaVersion()).thenReturn(34);
        reply("music/search", """
                {"albums": [
                  {"name": "Saved", "uri": "library://album/1", "media_type": "album", "provider": "library"},
                  {"name": "Spotify", "uri": "spotify--z://album/2", "media_type": "album", "provider": "spotify--z"},
                  {"name": "Tidal", "uri": "tidal--t://album/3", "media_type": "album", "provider": "tidal--t"}]}
                """);

        List<Map<String, Object>> items = items(actions.search("x", null, null, "library,spotify"));

        assertEquals(List.of("Saved", "Spotify"), items.stream().map(item -> item.get("name")).toList());
    }

    @Test
    public void testSearchMarksItemsNoProviderCanStreamAsNotPlayable() {
        reply("music/search", """
                {"tracks": [
                  {"name": "Gone", "uri": "spotify--1://track/1", "media_type": "track",
                   "provider_mappings": [{"available": false}, {"available": false}]},
                  {"name": "Kept", "uri": "library://track/2", "media_type": "track",
                   "provider_mappings": [{"available": false}, {"available": true}]}],
                 "albums": [{"name": "Gone Too", "uri": "spotify--1://album/3", "media_type": "album",
                   "available": false}]}
                """);

        List<Map<String, Object>> items = items(actions.search("gone"));

        assertEquals(List.of(false, true, false), items.stream().map(item -> item.get("playable")).toList());
    }

    @Test
    public void testSearchCanLeaveOutWhatCannotPlay() {
        reply("music/search", """
                {"tracks": [
                  {"name": "Gone", "uri": "spotify--1://track/1", "media_type": "track",
                   "provider_mappings": [{"available": false}]},
                  {"name": "Kept", "uri": "library://track/2", "media_type": "track"}]}
                """);

        List<Map<String, Object>> items = items(actions.search("gone", null, null, null, true));

        assertEquals(List.of("library://track/2"), items.stream().map(item -> item.get("uri")).toList());
    }

    @Test
    public void testSearchNeedsQuery() {
        assertTrue(items(actions.search(" ")).isEmpty());

        verify(bridge, never()).sendCommand(any(), any(), any(Duration.class));
    }

    @Test
    public void testPlayMediaReportsDroppedConnection() {
        CompletableFuture<JsonElement> cancelled = new CompletableFuture<>();
        cancelled.completeExceptionally(new CancellationException("Connection closed"));
        when(player.playMedia("library://album/7", null)).thenReturn(cancelled);

        assertFalse(actions.playMedia("library://album/7"));
    }

    @Test
    public void testPlayMediaPassesOption() {
        when(player.playMedia("library://album/7", "replace"))
                .thenReturn(CompletableFuture.completedFuture((JsonElement) JsonNull.INSTANCE));

        assertTrue(actions.playMedia(" library://album/7 ", "Replace"));
    }

    @Test
    public void testPlayMediaLeavesOptionToServer() {
        when(player.playMedia(eq("library://album/7"), isNull()))
                .thenReturn(CompletableFuture.completedFuture((JsonElement) JsonNull.INSTANCE));

        assertTrue(actions.playMedia("library://album/7"));
    }

    @Test
    public void testPlayMediaRejectsUnknownOption() {
        assertFalse(actions.playMedia("library://album/7", "shuffle"));

        verify(player, never()).playMedia(any(), any());
    }

    @Test
    public void testPlayMediaReportsServerError() {
        when(player.playMedia("library://album/7", null))
                .thenReturn(CompletableFuture.failedFuture(new MusicAssistantCommandException(999, "boom")));

        assertFalse(actions.playMedia("library://album/7"));
    }
}
