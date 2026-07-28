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

/**
 * DTO representing a Music Assistant {@code ItemMapping} - a lightweight reference to another
 * media item (e.g. an artist or album referenced from a track), carrying only its display name
 * rather than full metadata.
 *
 * @author William Welliver - Initial contribution
 */
@NonNullByDefault({})
public class ItemMappingDto {

    public @Nullable String name;
}
