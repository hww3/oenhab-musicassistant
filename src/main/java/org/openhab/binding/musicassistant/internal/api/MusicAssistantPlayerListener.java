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
package org.openhab.binding.musicassistant.internal.api;

import java.util.List;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.openhab.binding.musicassistant.internal.api.dto.PlayerDto;
import org.openhab.binding.musicassistant.internal.api.dto.PlayerQueueDto;
import org.openhab.binding.musicassistant.internal.api.dto.PlaylistDto;

/**
 * Listener interface for Music Assistant player state updates.
 *
 * @author William Welliver - Initial contribution
 */
@NonNullByDefault
public interface MusicAssistantPlayerListener {

    /**
     * Called when a player is updated.
     *
     * @param player the updated player information
     */
    void onPlayerUpdated(PlayerDto player);

    /**
     * Called when a player is removed.
     *
     * @param playerId the ID of the removed player
     */
    void onPlayerRemoved(String playerId);

    /**
     * Called when a player's queue is updated.
     *
     * @param queue the updated queue information
     */
    void onQueueUpdated(PlayerQueueDto queue);

    /**
     * Called when the server pushes a corrected/authoritative elapsed-time value for the queue,
     * typically after a seek or position-jump correction. The value represents the elapsed time
     * at the moment this event was received (i.e. "now").
     *
     * @param elapsedTime the elapsed time in seconds at the moment this event was received
     */
    void onQueueTimeUpdated(double elapsedTime);

    /**
     * Called when the bridge's library playlist list has been fetched or refreshed.
     *
     * @param playlists the current list of library playlists
     */
    void onPlaylistsUpdated(List<PlaylistDto> playlists);
}
