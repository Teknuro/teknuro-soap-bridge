package com.teknuro.bridge.http;

import com.teknuro.bridge.BridgePipeline;
import com.teknuro.bridge.connector.ConnectorManifest;
import jakarta.servlet.http.HttpServletRequest;
import java.lang.reflect.Method;
import java.util.Map;
import org.springframework.web.bind.annotation.RequestMethod;
import org.springframework.web.servlet.mvc.method.RequestMappingInfo;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;

/**
 * Registers exactly the manifest's routes with Spring MVC (SPEC §5.2: no generic "call any operation"
 * endpoint). Sees the manifest only, never the endpoint configuration (SPEC §7.3).
 */
public final class OperationRouter {

    private static final Method HANDLE;

    static {
        try {
            HANDLE = BridgeController.class.getMethod("handle", Map.class, Map.class, HttpServletRequest.class);
        } catch (NoSuchMethodException e) {
            throw new ExceptionInInitializerError(e);
        }
    }

    public OperationRouter(RequestMappingHandlerMapping mapping, ConnectorManifest manifest, BridgePipeline pipeline, HttpLimits limits) {
        for (ConnectorManifest.Operation op : manifest.operations()) {
            RequestMappingInfo route = RequestMappingInfo.paths(op.http().path())
                    .methods(RequestMethod.valueOf(op.http().method()))
                    .options(mapping.getBuilderConfiguration())
                    .build();
            mapping.registerMapping(route, new BridgeController(op.id(), pipeline, limits.maxBodyBytes()), HANDLE);
        }
    }
}
