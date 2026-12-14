package com.teknuro.bridge.observability;

import com.teknuro.bridge.connector.ConnectorManifest;
import java.util.Map;
import org.springframework.boot.actuate.info.Info;
import org.springframework.boot.actuate.info.InfoContributor;

/** SPEC §5.5: {@code /actuator/info} shows the connector's id, version and synthetic flag. Never endpoints or credentials. */
public final class ConnectorInfoContributor implements InfoContributor {

    private final ConnectorManifest manifest;

    public ConnectorInfoContributor(ConnectorManifest manifest) {
        this.manifest = manifest;
    }

    @Override
    public void contribute(Info.Builder builder) {
        builder.withDetail("connector", Map.of("id", manifest.id(), "version", manifest.version(), "synthetic", manifest.synthetic()));
    }
}
