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

import static org.openhab.binding.musicassistant.internal.MusicAssistantBindingConstants.*;

import java.util.Set;

import javax.jmdns.ServiceInfo;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.openhab.core.config.discovery.DiscoveryResult;
import org.openhab.core.config.discovery.DiscoveryResultBuilder;
import org.openhab.core.config.discovery.mdns.MDNSDiscoveryParticipant;
import org.openhab.core.thing.ThingTypeUID;
import org.openhab.core.thing.ThingUID;
import org.osgi.service.component.annotations.Component;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * This class identifies Music Assistant servers by their mDNS service information.
 *
 * @author William Welliver - Initial contribution
 */
@Component(service = MDNSDiscoveryParticipant.class, configurationPid = "discovery.mdns.musicassistant")
@NonNullByDefault
public class MusicAssistantMDNSDiscoveryParticipant implements MDNSDiscoveryParticipant {

    private final Logger logger = LoggerFactory.getLogger(MusicAssistantMDNSDiscoveryParticipant.class);

    @Override
    public Set<ThingTypeUID> getSupportedThingTypeUIDs() {
        return Set.of(THING_TYPE_BRIDGE);
    }

    @Override
    public String getServiceType() {
        return SERVICE_TYPE;
    }

    @Override
    public @Nullable ThingUID getThingUID(@Nullable ServiceInfo service) {
        if (service == null) {
            return null;
        }
        // Use the service name (which is the server_id) as the thing UID
        return new ThingUID(THING_TYPE_BRIDGE, service.getName());
    }

    @Override
    public @Nullable DiscoveryResult createResult(ServiceInfo service) {
        ThingUID thingUID = getThingUID(service);
        if (thingUID == null) {
            return null;
        }

        // Extract host and port from ServiceInfo
        String[] hostAddresses = service.getHostAddresses();
        if (hostAddresses.length == 0) {
            logger.debug("No host addresses found for MA service: {}", service.getName());
            return null;
        }
        String hostname = hostAddresses[0];
        int port = service.getPort();

        logger.debug("Discovered Music Assistant server: {} at {}:{}", service.getName(), hostname, port);

        return DiscoveryResultBuilder.create(thingUID).withProperty("hostname", hostname).withProperty("port", port)
                .withProperty(PROPERTY_SERVER_ID, service.getName()).withRepresentationProperty(PROPERTY_SERVER_ID)
                .withLabel("Music Assistant (" + hostname + ")").build();
    }
}
