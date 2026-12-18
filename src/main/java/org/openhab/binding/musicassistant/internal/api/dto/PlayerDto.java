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
 * DTO representing a Music Assistant player.
 *
 * @author William Welliver - Initial contribution
 */
@NonNullByDefault({})
public class PlayerDto {

    @SerializedName("player_id")
    public String playerId = "";

    public String name = "";

    public boolean available;

    public boolean enabled;

    @SerializedName("hide_in_ui")
    public boolean hideInUi;

    // A web or app client that plays only for itself.
    @SerializedName("private")
    public boolean isPrivate;

    // Ids of players MA merged into this one; it still answers to them.
    @SerializedName("legacy_ids")
    public List<String> legacyIds = List.of();

    // This player first when it leads a sync group; the members of a group player.
    @SerializedName("group_members")
    public List<String> groupMembers = List.of();

    @SerializedName("can_group_with")
    public List<String> canGroupWith = List.of();

    @SerializedName("synced_to")
    public @Nullable String syncedTo;

    @SerializedName("active_group")
    public @Nullable String activeGroup;

    public @Nullable Boolean powered;

    @SerializedName("playback_state")
    public String playbackState = "idle";

    @SerializedName("volume_level")
    public @Nullable Integer volumeLevel;

    @SerializedName("volume_muted")
    public @Nullable Boolean volumeMuted;

    // A queue id when MA is playing; already resolved to the leader's source for synced/grouped players.
    @SerializedName("active_source")
    public @Nullable String activeSource;

    @SerializedName("current_media")
    public @Nullable PlayerMediaDto currentMedia;

    public String provider = "";

    public String type = "";

    @SerializedName("device_info")
    public @Nullable DeviceInfoDto deviceInfo;
}
