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
package org.openhab.binding.musicassistant.internal.api.dto;

import java.util.List;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;

import com.google.gson.annotations.SerializedName;

/**
 * DTO for an entry of a Music Assistant browse listing or search result: a media item, an
 * {@code ItemMapping} or a {@code BrowseFolder}.
 *
 * @author Dan Cunningham - Initial contribution
 */
@NonNullByDefault({})
public class MediaItemDto {

    public @Nullable String name;

    public @Nullable String uri;

    // Only folders have one; browse it to list what is inside.
    public @Nullable String path;

    @SerializedName("media_type")
    public @Nullable String mediaType;

    // Instance id of the provider the item comes from, or "library".
    public @Nullable String provider;

    @SerializedName("is_playable")
    public @Nullable Boolean isPlayable;

    // Set on item mappings; full media items have it per provider instead.
    public @Nullable Boolean available;

    @SerializedName("provider_mappings")
    public @Nullable List<ProviderMapping> providerMappings;

    // Folders and item mappings carry one image; full media items carry theirs in the metadata.
    public @Nullable MediaItemImageDto image;

    public @Nullable Metadata metadata;

    public @Nullable List<ItemMappingDto> artists;

    public @Nullable MediaItemDto album;

    public static class Metadata {
        public @Nullable List<MediaItemImageDto> images;
    }

    public static class ProviderMapping {
        public boolean available = true;

        @SerializedName("provider_instance")
        public @Nullable String providerInstance;
    }
}
