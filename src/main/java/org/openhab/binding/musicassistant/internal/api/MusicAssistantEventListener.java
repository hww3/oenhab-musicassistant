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

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.openhab.binding.musicassistant.internal.api.dto.EventMessageDto;
import org.openhab.binding.musicassistant.internal.api.dto.ServerInfoMessageDto;

/**
 * Listener interface for bridge-level Music Assistant server events.
 *
 * @author William Welliver - Initial contribution
 */
@NonNullByDefault
public interface MusicAssistantEventListener {

    /**
     * Called when server information is received.
     *
     * @param serverInfo the server information
     */
    void onServerInfoReceived(ServerInfoMessageDto serverInfo);

    /**
     * Called when an event message is received.
     *
     * @param event the event message
     */
    void onEventReceived(EventMessageDto event);

    /**
     * Called when connection to the server is established.
     */
    void onConnectionEstablished();

    /**
     * Called when a connection error occurs.
     *
     * @param cause the exception that caused the error
     */
    void onConnectionError(Throwable cause);

    /**
     * Called when authentication fails.
     *
     * @param reason the reason for authentication failure
     */
    void onAuthFailed(String reason);

    /**
     * Called when a response is received for a message sent via
     * {@link MusicAssistantWebSocketClient#sendRaw}, matched by {@code message_id}. Fired exactly
     * once per matching response, then the id is forgotten.
     *
     * @param rawJson the full raw JSON response text exactly as received from the server
     */
    void onRawResponseReceived(String rawJson);
}
