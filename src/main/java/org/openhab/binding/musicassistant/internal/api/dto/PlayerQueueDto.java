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
 * DTO representing a Music Assistant player queue.
 *
 * @author William Welliver - Initial contribution
 */
@NonNullByDefault({})
public class PlayerQueueDto {

    @SerializedName("queue_id")
    public String queueId = "";

    @SerializedName("shuffle_enabled")
    public boolean shuffleEnabled;

    @SerializedName("repeat_mode")
    public String repeatMode = "off";

    // Per-track elapsed time in media-time, maintained server-side. Unlike Player.elapsed_time
    // (which is the player's raw, cumulative stream position and never resets at track
    // boundaries during flow-mode/gapless playback), this field is rebased to the current
    // queue item's own position on every track advance and must be preferred whenever available.
    @SerializedName("elapsed_time")
    public @Nullable Double elapsedTime;

    @SerializedName("elapsed_time_last_updated")
    public @Nullable Double elapsedTimeLastUpdated;

    // Ships fully populated in every queue_updated push event (server-computed, not a stub
    // reference), so no extra API call is needed to read next-track info. Null once the queue
    // is at its last item (unless repeat mode is "all").
    @SerializedName("next_item")
    public @Nullable QueueItemDto nextItem;
}
