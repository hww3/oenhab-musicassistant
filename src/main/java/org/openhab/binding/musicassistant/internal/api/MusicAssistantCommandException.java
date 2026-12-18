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

/**
 * An error result returned by the Music Assistant server for a command.
 *
 * @author Dan Cunningham - Initial contribution
 */
@NonNullByDefault
public class MusicAssistantCommandException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    private final int errorCode;

    public MusicAssistantCommandException(int errorCode, String details) {
        super("MA error " + errorCode + ": " + details);
        this.errorCode = errorCode;
    }

    public int getErrorCode() {
        return errorCode;
    }
}
