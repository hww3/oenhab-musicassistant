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

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.List;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.junit.jupiter.api.Test;
import org.openhab.core.thing.Channel;
import org.openhab.core.thing.ChannelUID;
import org.openhab.core.thing.ThingUID;
import org.openhab.core.types.StateDescription;
import org.openhab.core.types.StateOption;

/**
 * Tests for {@link MusicAssistantDynamicStateDescriptionProvider}.
 *
 * @author William Welliver - Initial contribution
 */
@NonNullByDefault
public class MusicAssistantDynamicStateDescriptionProviderTest {

    @Test
    public void testGetStateDescriptionReturnsNullWhenNoOptionsSet() {
        MusicAssistantDynamicStateDescriptionProvider provider = new MusicAssistantDynamicStateDescriptionProvider();
        Channel channel = mock(Channel.class);
        when(channel.getUID())
                .thenReturn(new ChannelUID(new ThingUID("musicassistant", "player", "bridge1", "playerA"), "playlist"));

        assertNull(provider.getStateDescription(channel, null, null));
    }

    @Test
    public void testGetStateDescriptionReturnsConfiguredOptions() {
        MusicAssistantDynamicStateDescriptionProvider provider = new MusicAssistantDynamicStateDescriptionProvider();
        ChannelUID channelUID = new ChannelUID(new ThingUID("musicassistant", "player", "bridge1", "playerA"),
                "playlist");
        Channel channel = mock(Channel.class);
        when(channel.getUID()).thenReturn(channelUID);

        provider.setStateOptions(channelUID, List.of(new StateOption("uri1", "Name 1")));

        StateDescription description = provider.getStateDescription(channel, null, null);

        assertNotNull(description);
        assertEquals(1, description.getOptions().size());
        assertEquals("uri1", description.getOptions().get(0).getValue());
        assertEquals("Name 1", description.getOptions().get(0).getLabel());
    }

    @Test
    public void testDifferentChannelUidsKeepIndependentOptionLists() {
        MusicAssistantDynamicStateDescriptionProvider provider = new MusicAssistantDynamicStateDescriptionProvider();
        ChannelUID channelUidA = new ChannelUID(new ThingUID("musicassistant", "player", "bridge1", "playerA"),
                "playlist");
        ChannelUID channelUidB = new ChannelUID(new ThingUID("musicassistant", "player", "bridge1", "playerB"),
                "playlist");
        Channel channelA = mock(Channel.class);
        Channel channelB = mock(Channel.class);
        when(channelA.getUID()).thenReturn(channelUidA);
        when(channelB.getUID()).thenReturn(channelUidB);

        provider.setStateOptions(channelUidA, List.of(new StateOption("uri1", "Name 1")));
        provider.setStateOptions(channelUidB, List.of(new StateOption("uri2", "Name 2")));

        StateDescription descriptionA = provider.getStateDescription(channelA, null, null);
        StateDescription descriptionB = provider.getStateDescription(channelB, null, null);

        assertNotNull(descriptionA);
        assertNotNull(descriptionB);
        assertEquals(1, descriptionA.getOptions().size());
        assertEquals(1, descriptionB.getOptions().size());
        assertEquals("uri1", descriptionA.getOptions().get(0).getValue());
        assertEquals("Name 1", descriptionA.getOptions().get(0).getLabel());
        assertEquals("uri2", descriptionB.getOptions().get(0).getValue());
        assertEquals("Name 2", descriptionB.getOptions().get(0).getLabel());
    }
}
