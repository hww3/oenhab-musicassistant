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

import com.google.gson.annotations.SerializedName;

/**
 * DTO for the server info message received upon WebSocket connection.
 *
 * @author William Welliver - Initial contribution
 */
@NonNullByDefault({})
public class ServerInfoMessageDto {

    @SerializedName("server_id")
    public String serverId = "";

    @SerializedName("server_version")
    public String serverVersion = "";

    @SerializedName("schema_version")
    public int schemaVersion;

    @SerializedName("min_supported_schema_version")
    public int minSupportedSchemaVersion;

    public String status = "";

    // The address set in Music Assistant for reaching it.
    @SerializedName("base_url")
    public String baseUrl = "";
}
