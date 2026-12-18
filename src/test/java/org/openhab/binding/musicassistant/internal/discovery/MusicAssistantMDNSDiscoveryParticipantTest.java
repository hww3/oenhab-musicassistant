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
package org.openhab.binding.musicassistant.internal.discovery;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.openhab.binding.musicassistant.internal.MusicAssistantBindingConstants.*;

import javax.jmdns.ServiceInfo;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.junit.jupiter.api.Test;
import org.openhab.core.config.discovery.DiscoveryResult;
import org.openhab.core.thing.ThingUID;

/**
 * @author William Welliver - Initial contribution
 */
@NonNullByDefault
public class MusicAssistantMDNSDiscoveryParticipantTest {

    private final MusicAssistantMDNSDiscoveryParticipant participant = new MusicAssistantMDNSDiscoveryParticipant();

    @Test
    public void testGetServiceType() {
        assertEquals("_mass._tcp.local.", participant.getServiceType());
    }

    @Test
    public void testGetSupportedThingTypeUIDs() {
        assertTrue(participant.getSupportedThingTypeUIDs().contains(THING_TYPE_BRIDGE));
    }

    @Test
    public void testGetThingUID() {
        ServiceInfo serviceInfo = mock(ServiceInfo.class);
        when(serviceInfo.getName()).thenReturn("a1a1d54612a24d46b1f10ac7753a1746");

        ThingUID uid = participant.getThingUID(serviceInfo);

        assertNotNull(uid);
        assertEquals(new ThingUID(THING_TYPE_BRIDGE, "a1a1d54612a24d46b1f10ac7753a1746"), uid);
    }

    @SuppressWarnings("null")
    @Test
    public void testGetThingUIDWithNullService() {
        assertNull(participant.getThingUID(null));
    }

    @Test
    public void testCreateResult() {
        ServiceInfo serviceInfo = mock(ServiceInfo.class);
        when(serviceInfo.getName()).thenReturn("a1a1d54612a24d46b1f10ac7753a1746");
        when(serviceInfo.getHostAddresses()).thenReturn(new String[] { "192.168.1.183" });
        when(serviceInfo.getPort()).thenReturn(8095);

        DiscoveryResult result = participant.createResult(serviceInfo);

        assertNotNull(result);
        assertEquals("192.168.1.183", result.getProperties().get("hostname"));
        assertEquals(8095, result.getProperties().get("port"));
        assertEquals("a1a1d54612a24d46b1f10ac7753a1746", result.getProperties().get(PROPERTY_SERVER_ID));
        assertEquals(PROPERTY_SERVER_ID, result.getRepresentationProperty());
        assertEquals(THING_TYPE_BRIDGE, result.getThingTypeUID());
    }

    @Test
    public void testCreateResultWithNoHostAddressesReturnsNull() {
        ServiceInfo serviceInfo = mock(ServiceInfo.class);
        when(serviceInfo.getName()).thenReturn("a1a1d54612a24d46b1f10ac7753a1746");
        when(serviceInfo.getHostAddresses()).thenReturn(new String[0]);

        DiscoveryResult result = participant.createResult(serviceInfo);

        assertNull(result);
    }
}
