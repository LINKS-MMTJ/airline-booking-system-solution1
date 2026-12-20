package com.airline.coordinator;

import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/** The set of airline servers known to the coordinator, keyed by airline code. */
public final class AirlineCluster {
    private final Map<String, AirlineGateway> gateways = new LinkedHashMap<>();

    public AirlineCluster(Collection<? extends AirlineGateway> gateways) {
        for (AirlineGateway gateway : gateways) {
            if (this.gateways.put(gateway.code(), gateway) != null) {
                throw new IllegalArgumentException("Duplicate airline code: " + gateway.code());
            }
        }
    }

    public Collection<AirlineGateway> gateways() {
        return Collections.unmodifiableCollection(gateways.values());
    }

    public boolean contains(String code) {
        return gateways.containsKey(code);
    }

    /** Returns the gateway for a known airline code, or null when unknown. */
    public AirlineGateway find(String code) {
        return gateways.get(code);
    }

    public Collection<String> codes() {
        return Collections.unmodifiableSet(gateways.keySet());
    }
}
