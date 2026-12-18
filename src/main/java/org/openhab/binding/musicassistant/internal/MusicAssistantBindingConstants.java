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
package org.openhab.binding.musicassistant.internal;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.openhab.core.thing.ThingTypeUID;

/**
 * The {@link MusicAssistantBindingConstants} class defines common constants, which are
 * used across the whole binding.
 *
 * @author William Welliver - Initial contribution
 */
@NonNullByDefault
public class MusicAssistantBindingConstants {

    private static final String BINDING_ID = "musicassistant";

    // Thing Type UIDs
    public static final ThingTypeUID THING_TYPE_BRIDGE = new ThingTypeUID(BINDING_ID, "server");
    public static final ThingTypeUID THING_TYPE_PLAYER = new ThingTypeUID(BINDING_ID, "player");

    // Discovery
    public static final String SERVICE_TYPE = "_mass._tcp.local.";
    public static final int MIN_SUPPORTED_SCHEMA_VERSION = 28;
    // Schema the binding was tested against; a server whose minimum is higher no longer speaks it.
    public static final int API_SCHEMA_VERSION = 128;
    // Sentinel error_code for a locally-synthesized apiResponse error frame (the request could not
    // be sent at all - not connected, malformed JSON, etc.) so a client watching apiResponse can
    // tell "this will never get a real MA response" apart from a genuine MA-side error. Real MA
    // error_code values are always non-negative, so a negative sentinel can never collide.
    public static final int API_REQUEST_CLIENT_ERROR_CODE = -1;

    // Player Channels
    public static final String CHANNEL_POWER = "power";
    public static final String CHANNEL_VOLUME = "volume";
    public static final String CHANNEL_MUTE = "mute";
    public static final String CHANNEL_CONTROL = "control";
    public static final String CHANNEL_STOP = "stop";
    public static final String CHANNEL_STATE = "state";
    public static final String CHANNEL_CURRENT_TITLE = "currentTitle";
    public static final String CHANNEL_CURRENT_ARTIST = "currentArtist";
    public static final String CHANNEL_CURRENT_ALBUM = "currentAlbum";
    public static final String CHANNEL_CURRENT_IMAGE = "currentImage";
    public static final String CHANNEL_ALBUM_ART = "albumArt";
    public static final String CHANNEL_DURATION = "duration";
    public static final String CHANNEL_ELAPSED = "elapsed";
    public static final String CHANNEL_SEEK = "seek";
    public static final String CHANNEL_SHUFFLE = "shuffle";
    public static final String CHANNEL_REPEAT = "repeat";
    public static final String CHANNEL_NEXT_TRACK_TITLE = "nextTrackTitle";
    public static final String CHANNEL_NEXT_TRACK_ARTIST = "nextTrackArtist";
    public static final String CHANNEL_NEXT_TRACK_ALBUM = "nextTrackAlbum";
    public static final String CHANNEL_PREVIOUS_TRACK_TITLE = "previousTrackTitle";
    public static final String CHANNEL_PREVIOUS_TRACK_ARTIST = "previousTrackArtist";
    public static final String CHANNEL_PREVIOUS_TRACK_ALBUM = "previousTrackAlbum";
    public static final String CHANNEL_PLAYLIST = "playlist";
    public static final String CHANNEL_GROUP_LEADER = "groupLeader";
    public static final String CHANNEL_GROUP_MEMBERS = "groupMembers";

    // Bridge Channels
    public static final String CHANNEL_STATUS = "status";
    public static final String CHANNEL_VERSION = "version";
    public static final String CHANNEL_PLAYER_COUNT = "playerCount";
    public static final String CHANNEL_API_REQUEST = "apiRequest";
    public static final String CHANNEL_API_RESPONSE = "apiResponse";

    // Thing Properties
    public static final String PROPERTY_SERVER_ID = "serverId";
    public static final String PROPERTY_PLAYER_ID = "playerId";
    public static final String PROPERTY_PROVIDER = "provider";
    public static final String PROPERTY_PLAYER_TYPE = "playerType";

    // Player type of a group player created in Music Assistant
    public static final String PLAYER_TYPE_GROUP = "group";
    public static final String PROPERTY_MODEL = "model";
    public static final String PROPERTY_MANUFACTURER = "manufacturer";
}
