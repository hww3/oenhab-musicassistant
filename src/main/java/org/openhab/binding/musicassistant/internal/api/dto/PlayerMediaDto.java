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
 * DTO representing the currently playing media on a Music Assistant player.
 *
 * @author William Welliver - Initial contribution
 */
@NonNullByDefault({})
public class PlayerMediaDto {

    public String uri = "";

    public @Nullable String title;

    public @Nullable String artist;

    public @Nullable String album;

    @SerializedName("image_url")
    public @Nullable String imageUrl;

    public @Nullable Integer duration;

    @SerializedName("elapsed_time")
    public @Nullable Double elapsedTime;

    // Server clock, seconds since epoch.
    @SerializedName("elapsed_time_last_updated")
    public @Nullable Double elapsedTimeLastUpdated;
}
