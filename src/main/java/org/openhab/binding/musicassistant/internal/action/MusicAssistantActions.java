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

import java.lang.reflect.Type;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.CancellationException;
import java.util.concurrent.ExecutionException;
import java.util.stream.Collectors;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.openhab.binding.musicassistant.internal.api.dto.ItemMappingDto;
import org.openhab.binding.musicassistant.internal.api.dto.MediaItemDto;
import org.openhab.binding.musicassistant.internal.api.dto.MediaItemImageDto;
import org.openhab.binding.musicassistant.internal.handler.MusicAssistantBridgeHandler;
import org.openhab.binding.musicassistant.internal.handler.MusicAssistantPlayerHandler;
import org.openhab.core.automation.annotation.ActionInput;
import org.openhab.core.automation.annotation.ActionOutput;
import org.openhab.core.automation.annotation.ActionOutputs;
import org.openhab.core.automation.annotation.RuleAction;
import org.openhab.core.thing.binding.ThingActions;
import org.openhab.core.thing.binding.ThingActionsScope;
import org.openhab.core.thing.binding.ThingHandler;
import org.osgi.service.component.annotations.Component;
import org.osgi.service.component.annotations.ServiceScope;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.google.gson.Gson;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.reflect.TypeToken;

/**
 * Thing actions of a player to browse and search Music Assistant and play what they find.
 *
 * @author Dan Cunningham - Initial contribution
 */
@Component(scope = ServiceScope.PROTOTYPE, service = MusicAssistantActions.class)
@ThingActionsScope(name = "musicassistant")
@NonNullByDefault
public class MusicAssistantActions implements ThingActions {

    private static final Duration TIMEOUT = Duration.ofSeconds(30);
    private static final Set<String> QUEUE_OPTIONS = Set.of("play", "replace", "next", "replace_next", "add");
    private static final Type ITEMS_TYPE = new TypeToken<List<MediaItemDto>>() {
    }.getType();
    private static final int IMAGE_SIZE = 256;
    // First schema versions that take these arguments; older servers ignore them, so we apply them here.
    private static final int SEARCH_PROVIDERS_SCHEMA = 35;
    private static final int BROWSE_PAGING_SCHEMA = 94;
    private static final Map<String, Object> NO_ITEMS = Map.of("items", List.of());

    private final Logger logger = LoggerFactory.getLogger(MusicAssistantActions.class);
    private final Gson gson = new Gson();

    private @Nullable MusicAssistantPlayerHandler handler;

    @Override
    public void setThingHandler(@Nullable ThingHandler handler) {
        this.handler = handler instanceof MusicAssistantPlayerHandler playerHandler ? playerHandler : null;
    }

    @Override
    public @Nullable ThingHandler getThingHandler() {
        return handler;
    }

    public Map<String, Object> browse(@Nullable String path) {
        return browse(path, null, null);
    }

    @RuleAction(label = "@text/action.browse.label", description = "@text/action.browse.description")
    public @ActionOutputs({
            @ActionOutput(name = "items", label = "@text/action.output.items.label", description = "@text/action.output.items.description", type = "java.util.List") }) Map<String, Object> browse(
                    @ActionInput(name = "path", label = "@text/action.browse.input.path.label", description = "@text/action.browse.input.path.description", type = "java.lang.String") @Nullable String path,
                    @ActionInput(name = "limit", label = "@text/action.input.limit.label", description = "@text/action.browse.input.limit.description", type = "java.lang.Integer") @Nullable Integer limit,
                    @ActionInput(name = "offset", label = "@text/action.browse.input.offset.label", description = "@text/action.browse.input.offset.description", type = "java.lang.Integer") @Nullable Integer offset) {
        MusicAssistantPlayerHandler player = handler;
        MusicAssistantBridgeHandler bridge = bridgeOf(player);
        if (player == null || bridge == null) {
            return NO_ITEMS;
        }

        JsonObject args = new JsonObject();
        args.addProperty("path", path == null || path.isBlank() ? "root" : path.trim());
        // Live sources, such as a line-in, are listed for the player they belong to.
        args.addProperty("player_id", player.getPlayerId());
        if (limit != null) {
            args.addProperty("limit", limit);
        }
        if (offset != null) {
            args.addProperty("offset", offset);
        }

        JsonElement result = request(bridge, "music/browse", args);
        if (result == null || !result.isJsonArray()) {
            return NO_ITEMS;
        }
        try {
            @Nullable
            List<MediaItemDto> items = gson.fromJson(result, ITEMS_TYPE);
            List<MediaItemDto> listed = items != null ? items : List.of();
            if (bridge.getSchemaVersion() < BROWSE_PAGING_SCHEMA) {
                listed = page(listed, limit, offset);
            }
            return Map.of("items", toEntries(listed, bridge.getServerUrl(), bridge.getLoadedProviders()));
        } catch (JsonParseException e) {
            logger.warn("Unexpected browse result from Music Assistant: {}", e.getMessage());
            return NO_ITEMS;
        }
    }

    // Pages the way MA does, with the ".." entry counted.
    private static List<MediaItemDto> page(List<MediaItemDto> items, @Nullable Integer limit,
            @Nullable Integer offset) {
        int from = Math.min(offset != null ? Math.max(offset, 0) : 0, items.size());
        int to = limit != null ? Math.min(from + Math.max(limit, 0), items.size()) : items.size();
        return items.subList(from, to);
    }

    public Map<String, Object> search(@Nullable String query) {
        return search(query, null, null, null, null);
    }

    public Map<String, Object> search(@Nullable String query, @Nullable String mediaTypes, @Nullable Integer limit) {
        return search(query, mediaTypes, limit, null, null);
    }

    public Map<String, Object> search(@Nullable String query, @Nullable String mediaTypes, @Nullable Integer limit,
            @Nullable String providers) {
        return search(query, mediaTypes, limit, providers, null);
    }

    @RuleAction(label = "@text/action.search.label", description = "@text/action.search.description")
    public @ActionOutputs({
            @ActionOutput(name = "items", label = "@text/action.output.items.label", description = "@text/action.output.items.description", type = "java.util.List") }) Map<String, Object> search(
                    @ActionInput(name = "query", label = "@text/action.search.input.query.label", description = "@text/action.search.input.query.description", type = "java.lang.String", required = true) @Nullable String query,
                    @ActionInput(name = "mediaTypes", label = "@text/action.search.input.media-types.label", description = "@text/action.search.input.media-types.description", type = "java.lang.String") @Nullable String mediaTypes,
                    @ActionInput(name = "limit", label = "@text/action.input.limit.label", description = "@text/action.search.input.limit.description", type = "java.lang.Integer") @Nullable Integer limit,
                    @ActionInput(name = "providers", label = "@text/action.search.input.providers.label", description = "@text/action.search.input.providers.description", type = "java.lang.String") @Nullable String providers,
                    @ActionInput(name = "playable", label = "@text/action.search.input.playable.label", description = "@text/action.search.input.playable.description", type = "java.lang.Boolean") @Nullable Boolean playable) {
        if (query == null || query.isBlank()) {
            logger.warn("Search needs a query");
            return NO_ITEMS;
        }
        MusicAssistantBridgeHandler bridge = bridgeOf(handler);
        if (bridge == null) {
            return NO_ITEMS;
        }

        JsonObject args = new JsonObject();
        args.addProperty("search_query", query.trim());
        if (mediaTypes != null && !mediaTypes.isBlank()) {
            args.add("media_types", commaList(mediaTypes.toLowerCase(Locale.ROOT)));
        }
        if (limit != null) {
            args.addProperty("limit", limit);
        }
        JsonArray providerList = commaList(providers != null ? providers : "");
        if (!providerList.isEmpty()) {
            // Provider domains or account instance ids; "library" is MA's own library.
            args.add("providers", providerList);
        }

        JsonElement result = request(bridge, "music/search", args);
        if (result == null || !result.isJsonObject()) {
            return NO_ITEMS;
        }
        try {
            // MA groups the results by media type; one list is easier to show.
            List<MediaItemDto> items = new ArrayList<>();
            for (Map.Entry<String, JsonElement> group : result.getAsJsonObject().entrySet()) {
                if (group.getValue().isJsonArray()) {
                    List<MediaItemDto> groupItems = gson.fromJson(group.getValue(), ITEMS_TYPE);
                    if (groupItems != null) {
                        items.addAll(groupItems);
                    }
                }
            }
            if (!providerList.isEmpty() && bridge.getSchemaVersion() < SEARCH_PROVIDERS_SCHEMA) {
                Set<String> wanted = new HashSet<>();
                providerList.forEach(provider -> wanted.add(provider.getAsString()));
                items.removeIf(item -> !isFrom(item, wanted));
            }
            List<Map<String, Object>> entries = toEntries(items, bridge.getServerUrl(), bridge.getLoadedProviders());
            if (Boolean.TRUE.equals(playable)) {
                entries = entries.stream().filter(entry -> Boolean.TRUE.equals(entry.get("playable"))).toList();
            }
            return Map.of("items", entries);
        } catch (JsonParseException e) {
            logger.warn("Unexpected search result from Music Assistant: {}", e.getMessage());
            return NO_ITEMS;
        }
    }

    // A provider is named by its domain or by an account's instance id, such as spotify--abc.
    private static boolean isFrom(@Nullable MediaItemDto item, Set<String> providers) {
        String provider = item != null ? item.provider : null;
        return provider != null
                && providers.stream().anyMatch(wanted -> provider.equals(wanted) || provider.startsWith(wanted + "--"));
    }

    public boolean playMedia(@Nullable String uri) {
        return playMedia(uri, null);
    }

    @RuleAction(label = "@text/action.play-media.label", description = "@text/action.play-media.description")
    public @ActionOutput(name = "result", label = "@text/action.play-media.output.result.label", type = "java.lang.Boolean") boolean playMedia(
            @ActionInput(name = "uri", label = "@text/action.play-media.input.uri.label", description = "@text/action.play-media.input.uri.description", type = "java.lang.String", required = true) @Nullable String uri,
            @ActionInput(name = "option", label = "@text/action.play-media.input.option.label", description = "@text/action.play-media.input.option.description", type = "java.lang.String") @Nullable String option) {
        if (uri == null || uri.isBlank()) {
            logger.warn("Play media needs a URI");
            return false;
        }
        String queueOption = option == null || option.isBlank() ? null : option.trim().toLowerCase(Locale.ROOT);
        if (queueOption != null && !QUEUE_OPTIONS.contains(queueOption)) {
            logger.warn("Unknown play option '{}', use one of {}", option, QUEUE_OPTIONS);
            return false;
        }
        MusicAssistantPlayerHandler player = handler;
        if (player == null || bridgeOf(player) == null) {
            return false;
        }

        try {
            player.playMedia(uri.trim(), queueOption).get();
            return true;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (ExecutionException | CancellationException e) {
            // A dropped connection cancels what is waiting for an answer.
            logger.warn("Playing {} failed: {}", uri, messageOf(e));
        }
        return false;
    }

    private @Nullable MusicAssistantBridgeHandler bridgeOf(@Nullable MusicAssistantPlayerHandler player) {
        MusicAssistantBridgeHandler bridge = player != null ? player.getBridgeHandler() : null;
        if (bridge == null) {
            logger.warn("The player is not connected to a Music Assistant server");
        }
        return bridge;
    }

    private @Nullable JsonElement request(MusicAssistantBridgeHandler bridge, String command, JsonObject args) {
        try {
            return bridge.sendCommand(command, args, TIMEOUT).get();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (ExecutionException | CancellationException e) {
            logger.warn("Music Assistant command {} failed: {}", command, messageOf(e));
        }
        return null;
    }

    private static JsonArray commaList(String value) {
        JsonArray list = new JsonArray();
        Arrays.stream(value.split(",")).map(String::trim).filter(item -> !item.isEmpty()).forEach(list::add);
        return list;
    }

    private static @Nullable String messageOf(Exception e) {
        Throwable cause = e instanceof ExecutionException ? e.getCause() : null;
        return cause != null ? cause.getMessage() : e.getMessage();
    }

    static List<Map<String, Object>> toEntries(List<MediaItemDto> items, String serverUrl,
            Set<String> loadedProviders) {
        return items.stream().filter(Objects::nonNull).map(item -> toEntry(item, serverUrl, loadedProviders)).toList();
    }

    private static Map<String, Object> toEntry(MediaItemDto item, String serverUrl, Set<String> loadedProviders) {
        Map<String, Object> entry = new LinkedHashMap<>();
        putIfSet(entry, "name", item.name);
        putIfSet(entry, "type", item.mediaType);
        putIfSet(entry, "uri", item.uri);
        putIfSet(entry, "path", item.path);
        Boolean playable = item.isPlayable;
        entry.put("playable",
                (playable != null ? playable : !"folder".equals(item.mediaType)) && isAvailable(item, loadedProviders));
        putIfSet(entry, "image", imageUrl(image(item), serverUrl));
        List<ItemMappingDto> artists = item.artists;
        if (artists != null) {
            putIfSet(entry, "artist", artists.stream().map(artist -> artist.name).filter(Objects::nonNull)
                    .collect(Collectors.joining(", ")));
        }
        return entry;
    }

    // As in MA: an item plays when one of its providers has it and that provider is loaded.
    private static boolean isAvailable(MediaItemDto item, Set<String> loadedProviders) {
        Boolean available = item.available;
        if (available != null) {
            return available;
        }
        List<MediaItemDto.ProviderMapping> mappings = item.providerMappings;
        return mappings == null || mappings.isEmpty()
                || mappings.stream().anyMatch(mapping -> mapping.available && (loadedProviders.isEmpty()
                        || mapping.providerInstance == null || loadedProviders.contains(mapping.providerInstance)));
    }

    private static @Nullable MediaItemImageDto image(MediaItemDto item) {
        MediaItemImageDto own = item.image;
        if (own != null) {
            return own;
        }
        MediaItemDto.Metadata metadata = item.metadata;
        List<MediaItemImageDto> images = metadata != null ? metadata.images : null;
        if (images != null && !images.isEmpty()) {
            return images.stream().filter(image -> "thumb".equals(image.type)).findFirst().orElse(images.get(0));
        }
        // A track without its own art shows its album's.
        MediaItemDto album = item.album;
        return album != null ? image(album) : null;
    }

    static @Nullable String imageUrl(@Nullable MediaItemImageDto image, String serverUrl) {
        String path = image != null ? image.path : null;
        if (image == null || path == null || path.isBlank()) {
            return null;
        }
        if (image.remotelyAccessible) {
            return path;
        }
        // Anything else only Music Assistant can read, so it hands it out through its image proxy.
        String proxyId = image.proxyId;
        if (proxyId != null) {
            return serverUrl + "/imageproxy/" + proxyId + "?size=" + IMAGE_SIZE;
        }
        // Older servers need the provider to read the image.
        String provider = image.provider;
        if (provider == null || provider.isBlank()) {
            return null;
        }
        return serverUrl + "/imageproxy?path=" + encode(path) + "&provider=" + encode(provider) + "&size=" + IMAGE_SIZE;
    }

    private static String encode(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8);
    }

    private static void putIfSet(Map<String, Object> entry, String key, @Nullable String value) {
        if (value != null && !value.isEmpty()) {
            entry.put(key, value);
        }
    }
}
