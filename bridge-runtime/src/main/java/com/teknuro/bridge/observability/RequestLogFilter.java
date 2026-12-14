package com.teknuro.bridge.observability;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.spi.LoggingEventBuilder;
import org.springframework.web.filter.OncePerRequestFilter;
import org.springframework.web.servlet.HandlerMapping;

/**
 * SPEC §6: exactly one INFO summary line per request. Runs inside {@code CorrelationIdFilter}, so the MDC
 * carries {@code correlationId}. Logs the route <em>template</em>, never the raw path, query, headers or
 * bodies: path parameters may be personal data.
 */
public class RequestLogFilter extends OncePerRequestFilter {

    /** Set by the controller: the connector operation id. */
    public static final String OPERATION = RequestLogFilter.class.getName() + ".operation";
    /** Set by the problem handler: the SPEC §6 outcome for a failed request. */
    public static final String OUTCOME = RequestLogFilter.class.getName() + ".outcome";

    /** Set by the controller: the SOAP call's duration in ms, when one was made. */
    public static final String UPSTREAM_DURATION = RequestLogFilter.class.getName() + ".upstreamDuration";

    private static final Logger LOG = LoggerFactory.getLogger(RequestLogFilter.class);

    private final String connector;

    public RequestLogFilter(String connector) {
        this.connector = connector;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        long start = System.nanoTime();
        int status = 500;
        try {
            chain.doFilter(request, response);
            status = response.getStatus();
        } finally {
            LoggingEventBuilder line = LOG.atInfo()
                    .addKeyValue("connector", connector)
                    .addKeyValue("http.method", request.getMethod())
                    .addKeyValue("http.status", status)
                    .addKeyValue("outcome", outcome(request, status))
                    .addKeyValue("durationMs", (System.nanoTime() - start) / 1_000_000);
            Object operation = request.getAttribute(OPERATION);
            if (operation != null) line = line.addKeyValue("operation", operation);
            Object upstream = request.getAttribute(UPSTREAM_DURATION);
            if (upstream != null) line = line.addKeyValue("upstreamDurationMs", upstream);
            Object route = request.getAttribute(HandlerMapping.BEST_MATCHING_PATTERN_ATTRIBUTE);
            if (route != null) line = line.addKeyValue("http.route", route);
            line.log("request completed");
        }
    }

    private static Object outcome(HttpServletRequest request, int status) {
        Object outcome = request.getAttribute(OUTCOME);
        if (outcome != null) return outcome;
        return status < 400 ? "success" : "error";
    }
}
