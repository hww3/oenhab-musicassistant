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

    @SerializedName("next_item")
    public @Nullable QueueItemDto nextItem;
}
