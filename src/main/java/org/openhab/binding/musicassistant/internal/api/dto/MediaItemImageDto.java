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
 * DTO representing a Music Assistant {@code MediaItemImage}.
 *
 * @author Dan Cunningham - Initial contribution
 */
@NonNullByDefault({})
public class MediaItemImageDto {

    public @Nullable String type;

    // A URL when remotely accessible, otherwise something only the provider can read.
    public @Nullable String path;

    public @Nullable String provider;

    @SerializedName("remotely_accessible")
    public boolean remotelyAccessible;

    // Set by newer servers; older ones take the path and provider instead.
    @SerializedName("proxy_id")
    public @Nullable String proxyId;
}
