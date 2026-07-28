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

import static org.openhab.binding.musicassistant.internal.MusicAssistantBindingConstants.*;

import java.util.Set;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.openhab.binding.musicassistant.internal.handler.MusicAssistantBridgeHandler;
import org.openhab.binding.musicassistant.internal.handler.MusicAssistantPlayerHandler;
import org.openhab.binding.musicassistant.internal.provider.MusicAssistantDynamicStateDescriptionProvider;
import org.openhab.core.io.net.http.WebSocketFactory;
import org.openhab.core.thing.Bridge;
import org.openhab.core.thing.Thing;
import org.openhab.core.thing.ThingTypeUID;
import org.openhab.core.thing.binding.BaseThingHandlerFactory;
import org.openhab.core.thing.binding.ThingHandler;
import org.openhab.core.thing.binding.ThingHandlerFactory;
import org.osgi.service.component.annotations.Activate;
import org.osgi.service.component.annotations.Component;
import org.osgi.service.component.annotations.Reference;

/**
 * The {@link MusicAssistantHandlerFactory} is responsible for creating things and thing
 * handlers.
 *
 * @author William Welliver - Initial contribution
 */
@NonNullByDefault
@Component(configurationPid = "binding.musicassistant", service = ThingHandlerFactory.class)
public class MusicAssistantHandlerFactory extends BaseThingHandlerFactory {

    private static final Set<ThingTypeUID> SUPPORTED_THING_TYPES_UIDS = Set.of(THING_TYPE_BRIDGE, THING_TYPE_PLAYER);

    private final WebSocketFactory webSocketFactory;
    private final MusicAssistantDynamicStateDescriptionProvider stateDescriptionProvider;

    @Activate
    public MusicAssistantHandlerFactory(final @Reference WebSocketFactory webSocketFactory,
            final @Reference MusicAssistantDynamicStateDescriptionProvider stateDescriptionProvider) {
        this.webSocketFactory = webSocketFactory;
        this.stateDescriptionProvider = stateDescriptionProvider;
    }

    @Override
    public boolean supportsThingType(ThingTypeUID thingTypeUID) {
        return SUPPORTED_THING_TYPES_UIDS.contains(thingTypeUID);
    }

    @Override
    protected @Nullable ThingHandler createHandler(Thing thing) {
        ThingTypeUID thingTypeUID = thing.getThingTypeUID();

        if (THING_TYPE_BRIDGE.equals(thingTypeUID)) {
            return new MusicAssistantBridgeHandler((Bridge) thing, webSocketFactory);
        } else if (THING_TYPE_PLAYER.equals(thingTypeUID)) {
            return new MusicAssistantPlayerHandler(thing, stateDescriptionProvider);
        }

        return null;
    }
}
