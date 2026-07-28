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

/**
 * DTO representing the {@code media_item} (a Music Assistant {@code Track}) of a queue item.
 * Unlike {@link PlayerMediaDto}, artist and album are not pre-flattened to strings by the server
 * here - they arrive as {@link ItemMappingDto} references, which are flattened by the caller.
 *
 * @author William Welliver - Initial contribution
 */
@NonNullByDefault({})
public class TrackDto {

    public @Nullable String name;

    public @Nullable List<ItemMappingDto> artists;

    public @Nullable ItemMappingDto album;

    public @Nullable Integer duration;
}
