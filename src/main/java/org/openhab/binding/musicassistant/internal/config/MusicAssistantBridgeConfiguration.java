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
package org.openhab.binding.musicassistant.internal.config;

import org.eclipse.jdt.annotation.NonNullByDefault;

/**
 * The {@link MusicAssistantBridgeConfiguration} class contains fields mapping bridge configuration parameters.
 *
 * @author William Welliver - Initial contribution
 */
@NonNullByDefault
public class MusicAssistantBridgeConfiguration {

    public String hostname = "";
    public int port = 8095;
    public String token = "";
    public String callbackUrl = "";
    public boolean preAnnounce;

    public boolean isValid() {
        return port > 0 && !hostname.isBlank() && !token.isBlank();
    }
}
