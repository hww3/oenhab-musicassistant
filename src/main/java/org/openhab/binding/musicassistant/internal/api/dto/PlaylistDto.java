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
 * DTO representing a Music Assistant playlist as returned by the
 * {@code music/playlists/library_items} command.
 *
 * @author William Welliver - Initial contribution
 */
@NonNullByDefault({})
public class PlaylistDto {

    @SerializedName("item_id")
    public @Nullable String itemId;

    public @Nullable String name;

    public @Nullable String uri;
}
