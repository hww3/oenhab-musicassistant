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

    public @Nullable Boolean powered;

    @SerializedName("playback_state")
    public String playbackState = "idle";

    @SerializedName("volume_level")
    public @Nullable Integer volumeLevel;

    @SerializedName("volume_muted")
    public @Nullable Boolean volumeMuted;

    @SerializedName("elapsed_time")
    public @Nullable Double elapsedTime;

    @SerializedName("elapsed_time_last_updated")
    public @Nullable Double elapsedTimeLastUpdated;

    @SerializedName("current_media")
    public @Nullable PlayerMediaDto currentMedia;

    public String provider = "";

    public String type = "";

    @SerializedName("device_info")
    public @Nullable DeviceInfoDto deviceInfo;
}
