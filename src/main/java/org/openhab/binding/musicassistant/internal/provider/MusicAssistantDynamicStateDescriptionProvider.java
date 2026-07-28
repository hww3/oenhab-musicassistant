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
package org.openhab.binding.musicassistant.internal.provider;

import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.openhab.core.thing.Channel;
import org.openhab.core.thing.ChannelUID;
import org.openhab.core.thing.type.DynamicStateDescriptionProvider;
import org.openhab.core.types.StateDescription;
import org.openhab.core.types.StateDescriptionFragmentBuilder;
import org.openhab.core.types.StateOption;
import org.osgi.service.component.annotations.Component;
import org.osgi.service.component.annotations.Deactivate;

/**
 * Supplies a dynamic list of playlist name/URI options for the "playlist" channel of Music
 * Assistant player things. The bridge handler fetches the library playlist list and each player
 * handler pushes the resulting options into this provider, keyed by its own {@link ChannelUID}
 * (which encodes the owning Thing), so multiple player things sharing one bridge each get an
 * independent, correctly-scoped dropdown.
 *
 * @author William Welliver - Initial contribution
 */
@Component(service = { DynamicStateDescriptionProvider.class, MusicAssistantDynamicStateDescriptionProvider.class })
@NonNullByDefault
public class MusicAssistantDynamicStateDescriptionProvider implements DynamicStateDescriptionProvider {

    private final Map<ChannelUID, List<StateOption>> channelOptions = new ConcurrentHashMap<>();

    /**
     * Sets (replacing any previous value) the list of selectable {@link StateOption}s for the
     * given channel.
     *
     * @param channelUID the channel to set options for
     * @param options the new list of options
     */
    public void setStateOptions(ChannelUID channelUID, List<StateOption> options) {
        channelOptions.put(channelUID, options);
    }

    @Override
    public @Nullable StateDescription getStateDescription(Channel channel,
            @Nullable StateDescription originalStateDescription, @Nullable Locale locale) {
        List<StateOption> options = channelOptions.get(channel.getUID());
        if (options == null) {
            return null;
        }

        StateDescriptionFragmentBuilder builder = originalStateDescription == null
                ? StateDescriptionFragmentBuilder.create()
                : StateDescriptionFragmentBuilder.create(originalStateDescription);
        return builder.withOptions(options).build().toStateDescription();
    }

    @Deactivate
    public void deactivate() {
        channelOptions.clear();
    }
}
