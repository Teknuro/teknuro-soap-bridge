# Third-party licences

Runtime dependencies of `bridge-runtime` and the synthetic connector (Maven `compile` and `runtime` scope), with the licence each declares in its POM. Generated from `./mvnw dependency:list -DincludeScope=runtime` and the POMs in the local repository on 2026-12-14; `wsdl4j` and `xml-resolver` declare none in their POM and are listed with their known licences (CPL-1.0, Apache-2.0).

None of these is copied into this repository. They are downloaded by Maven at build time, and bundled unmodified in the executable jar and the container image, where each jar keeps its own licence and notice files. Test-only dependencies (WireMock, JUnit, AssertJ, OpenTelemetry SDK testing) are not distributed and are not listed.

| Artifact | Licence |
|---|---|
| `ch.qos.logback:logback-classic:1.6.6` | EPL-2.0 OR LGPL-2.1-only |
| `ch.qos.logback:logback-core:1.6.6` | EPL-2.0 OR LGPL-2.1-only |
| `com.ethlo.time:itu:1.17.0` | Apache-2.0 |
| `com.fasterxml.jackson.core:jackson-annotations:2.21` | Apache-2.0 |
| `com.fasterxml.woodstox:woodstox-core:7.3.0` | Apache-2.0 |
| `com.google.guava:failureaccess:1.0.3` | Apache-2.0 |
| `com.google.guava:guava:33.8.0-jre` | Apache-2.0 |
| `com.networknt:json-schema-validator:3.0.9` | Apache-2.0 |
| `com.squareup.okhttp3:okhttp-jvm:5.5.1` | Apache-2.0 |
| `com.squareup.okio:okio-jvm:3.18.1` | Apache-2.0 |
| `com.sun.istack:istack-commons-runtime:4.1.2` | EDL-1.0 (BSD-3-Clause) |
| `com.sun.xml.messaging.saaj:saaj-impl:3.0.6` | EDL-1.0 (BSD-3-Clause) |
| `commons-codec:commons-codec:1.22.1` | Apache-2.0 |
| `commons-logging:commons-logging:1.4.0` | Apache-2.0 |
| `io.micrometer:context-propagation:1.2.1` | Apache-2.0 |
| `io.micrometer:micrometer-commons:1.18.0` | Apache-2.0 |
| `io.micrometer:micrometer-core:1.18.0` | Apache-2.0 |
| `io.micrometer:micrometer-jakarta9:1.18.0` | Apache-2.0 |
| `io.micrometer:micrometer-observation:1.18.0` | Apache-2.0 |
| `io.micrometer:micrometer-registry-otlp:1.18.0` | Apache-2.0 |
| `io.micrometer:micrometer-registry-prometheus:1.18.0` | Apache-2.0 |
| `io.micrometer:micrometer-tracing-bridge-otel:1.8.0` | Apache-2.0 |
| `io.micrometer:micrometer-tracing:1.8.0` | Apache-2.0 |
| `io.opentelemetry.semconv:opentelemetry-semconv:1.45.0` | Apache-2.0 |
| `io.opentelemetry:opentelemetry-api:1.68.0` | Apache-2.0 |
| `io.opentelemetry:opentelemetry-common:1.68.0` | Apache-2.0 |
| `io.opentelemetry:opentelemetry-context:1.68.0` | Apache-2.0 |
| `io.opentelemetry:opentelemetry-exporter-common:1.68.0` | Apache-2.0 |
| `io.opentelemetry:opentelemetry-exporter-otlp-common:1.68.0` | Apache-2.0 |
| `io.opentelemetry:opentelemetry-exporter-otlp:1.68.0` | Apache-2.0 |
| `io.opentelemetry:opentelemetry-exporter-sender-okhttp:1.68.0` | Apache-2.0 |
| `io.opentelemetry:opentelemetry-extension-trace-propagators:1.68.0` | Apache-2.0 |
| `io.opentelemetry:opentelemetry-sdk-common:1.68.0` | Apache-2.0 |
| `io.opentelemetry:opentelemetry-sdk-logs:1.68.0` | Apache-2.0 |
| `io.opentelemetry:opentelemetry-sdk-metrics:1.68.0` | Apache-2.0 |
| `io.opentelemetry:opentelemetry-sdk-trace:1.68.0` | Apache-2.0 |
| `io.opentelemetry:opentelemetry-sdk:1.68.0` | Apache-2.0 |
| `io.prometheus:prometheus-metrics-config:1.10.0` | Apache-2.0 |
| `io.prometheus:prometheus-metrics-core:1.10.0` | Apache-2.0 |
| `io.prometheus:prometheus-metrics-exposition-formats:1.10.0` | Apache-2.0 |
| `io.prometheus:prometheus-metrics-exposition-textformats:1.10.0` | Apache-2.0 |
| `io.prometheus:prometheus-metrics-model:1.10.0` | Apache-2.0 |
| `io.prometheus:prometheus-metrics-tracer-common:1.10.0` | Apache-2.0 |
| `jakarta.activation:jakarta.activation-api:2.1.4` | EDL-1.0 (BSD-3-Clause) |
| `jakarta.annotation:jakarta.annotation-api:3.0.0` | EPL-2.0 OR GPL-2.0-with-classpath-exception |
| `jakarta.mail:jakarta.mail-api:2.1.5` | EPL-2.0 OR GPL-2.0-with-classpath-exception OR EDL-1.0 |
| `jakarta.xml.bind:jakarta.xml.bind-api:4.0.5` | EDL-1.0 (BSD-3-Clause) |
| `jakarta.xml.soap:jakarta.xml.soap-api:3.0.2` | EDL-1.0 (BSD-3-Clause) |
| `jakarta.xml.ws:jakarta.xml.ws-api:4.0.3` | EDL-1.0 (BSD-3-Clause) |
| `javax.cache:cache-api:1.1.1` | Apache-2.0 |
| `net.sf.saxon:Saxon-HE:13.1` | MPL-2.0 |
| `org.apache.commons:commons-secure-xml:1.1.0` | Apache-2.0 |
| `org.apache.cxf:cxf-core:4.2.5` | Apache-2.0 |
| `org.apache.cxf:cxf-rt-bindings-soap:4.2.5` | Apache-2.0 |
| `org.apache.cxf:cxf-rt-bindings-xml:4.2.5` | Apache-2.0 |
| `org.apache.cxf:cxf-rt-databinding-jaxb:4.2.5` | Apache-2.0 |
| `org.apache.cxf:cxf-rt-frontend-jaxws:4.2.5` | Apache-2.0 |
| `org.apache.cxf:cxf-rt-frontend-simple:4.2.5` | Apache-2.0 |
| `org.apache.cxf:cxf-rt-security-saml:4.2.5` | Apache-2.0 |
| `org.apache.cxf:cxf-rt-security:4.2.5` | Apache-2.0 |
| `org.apache.cxf:cxf-rt-transports-http:4.2.5` | Apache-2.0 |
| `org.apache.cxf:cxf-rt-ws-addr:4.2.5` | Apache-2.0 |
| `org.apache.cxf:cxf-rt-ws-policy:4.2.5` | Apache-2.0 |
| `org.apache.cxf:cxf-rt-ws-security:4.2.5` | Apache-2.0 |
| `org.apache.cxf:cxf-rt-wsdl:4.2.5` | Apache-2.0 |
| `org.apache.logging.log4j:log4j-api:2.26.1` | Apache-2.0 |
| `org.apache.logging.log4j:log4j-to-slf4j:2.26.1` | Apache-2.0 |
| `org.apache.neethi:neethi:3.2.4` | Apache-2.0 |
| `org.apache.santuario:xmlsec:4.0.4` | Apache-2.0 |
| `org.apache.tomcat.embed:tomcat-embed-core:11.0.27` | Apache-2.0 |
| `org.apache.tomcat.embed:tomcat-embed-el:11.0.27` | Apache-2.0 |
| `org.apache.tomcat.embed:tomcat-embed-websocket:11.0.27` | Apache-2.0 |
| `org.apache.ws.xmlschema:xmlschema-core:2.3.3` | Apache-2.0 |
| `org.apache.wss4j:wss4j-bindings:4.0.3` | Apache-2.0 |
| `org.apache.wss4j:wss4j-policy:4.0.3` | Apache-2.0 |
| `org.apache.wss4j:wss4j-ws-security-common:4.0.3` | Apache-2.0 |
| `org.apache.wss4j:wss4j-ws-security-dom:4.0.3` | Apache-2.0 |
| `org.apache.wss4j:wss4j-ws-security-policy-stax:4.0.3` | Apache-2.0 |
| `org.apache.wss4j:wss4j-ws-security-stax:4.0.3` | Apache-2.0 |
| `org.codehaus.woodstox:stax2-api:4.3.1` | BSD-2-Clause |
| `org.cryptacular:cryptacular:1.3.0` | Apache-2.0 OR LGPL-3.0 |
| `org.eclipse.angus:angus-activation:2.0.3` | EDL-1.0 (BSD-3-Clause) |
| `org.eclipse.angus:angus-mail:2.0.5` | EPL-2.0 OR GPL-2.0-with-classpath-exception OR EDL-1.0 |
| `org.ehcache:ehcache:3.12.0` | Apache-2.0 |
| `org.glassfish.jaxb:jaxb-core:4.0.9` | EDL-1.0 (BSD-3-Clause) |
| `org.glassfish.jaxb:jaxb-runtime:4.0.9` | EDL-1.0 (BSD-3-Clause) |
| `org.glassfish.jaxb:txw2:4.0.9` | EDL-1.0 (BSD-3-Clause) |
| `org.hdrhistogram:HdrHistogram:2.2.2` | CC0-1.0 OR BSD-2-Clause |
| `org.jasypt:jasypt:1.9.3` | Apache-2.0 |
| `org.jetbrains.kotlin:kotlin-stdlib:2.4.21` | Apache-2.0 |
| `org.jetbrains:annotations:13.0` | Apache-2.0 |
| `org.jspecify:jspecify:1.0.1` | Apache-2.0 |
| `org.jvnet.staxex:stax-ex:2.1.0` | EDL-1.0 (BSD-3-Clause) |
| `org.ow2.asm:asm:9.11.1` | BSD-3-Clause |
| `org.slf4j:jul-to-slf4j:2.0.20` | MIT |
| `org.slf4j:slf4j-api:2.0.20` | MIT |
| `org.snakeyaml:snakeyaml-engine:3.0.1` | Apache-2.0 |
| `org.springframework.boot:spring-boot-actuator-autoconfigure:4.2.0` | Apache-2.0 |
| `org.springframework.boot:spring-boot-actuator:4.2.0` | Apache-2.0 |
| `org.springframework.boot:spring-boot-autoconfigure:4.2.0` | Apache-2.0 |
| `org.springframework.boot:spring-boot-health:4.2.0` | Apache-2.0 |
| `org.springframework.boot:spring-boot-http-converter:4.2.0` | Apache-2.0 |
| `org.springframework.boot:spring-boot-jackson:4.2.0` | Apache-2.0 |
| `org.springframework.boot:spring-boot-micrometer-metrics:4.2.0` | Apache-2.0 |
| `org.springframework.boot:spring-boot-micrometer-observation:4.2.0` | Apache-2.0 |
| `org.springframework.boot:spring-boot-micrometer-tracing-opentelemetry:4.2.0` | Apache-2.0 |
| `org.springframework.boot:spring-boot-micrometer-tracing:4.2.0` | Apache-2.0 |
| `org.springframework.boot:spring-boot-opentelemetry:4.2.0` | Apache-2.0 |
| `org.springframework.boot:spring-boot-servlet:4.2.0` | Apache-2.0 |
| `org.springframework.boot:spring-boot-starter-actuator:4.2.0` | Apache-2.0 |
| `org.springframework.boot:spring-boot-starter-jackson:4.2.0` | Apache-2.0 |
| `org.springframework.boot:spring-boot-starter-logging:4.2.0` | Apache-2.0 |
| `org.springframework.boot:spring-boot-starter-micrometer-metrics:4.2.0` | Apache-2.0 |
| `org.springframework.boot:spring-boot-starter-opentelemetry:4.2.0` | Apache-2.0 |
| `org.springframework.boot:spring-boot-starter-tomcat-runtime:4.2.0` | Apache-2.0 |
| `org.springframework.boot:spring-boot-starter-tomcat:4.2.0` | Apache-2.0 |
| `org.springframework.boot:spring-boot-starter-webmvc:4.2.0` | Apache-2.0 |
| `org.springframework.boot:spring-boot-starter:4.2.0` | Apache-2.0 |
| `org.springframework.boot:spring-boot-tomcat:4.2.0` | Apache-2.0 |
| `org.springframework.boot:spring-boot-web-server:4.2.0` | Apache-2.0 |
| `org.springframework.boot:spring-boot-webmvc:4.2.0` | Apache-2.0 |
| `org.springframework.boot:spring-boot:4.2.0` | Apache-2.0 |
| `org.springframework:spring-aop:7.1.0` | Apache-2.0 |
| `org.springframework:spring-beans:7.1.0` | Apache-2.0 |
| `org.springframework:spring-context:7.1.0` | Apache-2.0 |
| `org.springframework:spring-core:7.1.0` | Apache-2.0 |
| `org.springframework:spring-expression:7.1.0` | Apache-2.0 |
| `org.springframework:spring-web:7.1.0` | Apache-2.0 |
| `org.springframework:spring-webmvc:7.1.0` | Apache-2.0 |
| `org.xmlresolver:xmlresolver:6.1.0` | Apache-2.0 |
| `org.yaml:snakeyaml:2.7` | Apache-2.0 |
| `tools.jackson.core:jackson-core:3.1.8` | Apache-2.0 |
| `tools.jackson.core:jackson-databind:3.1.8` | Apache-2.0 |
| `tools.jackson.dataformat:jackson-dataformat-yaml:3.1.8` | Apache-2.0 |
| `wsdl4j:wsdl4j:1.6.3` | CPL-1.0 |
| `xml-resolver:xml-resolver:1.2` | Apache-2.0 |

Summary: Apache-2.0 (112), EDL-1.0 (BSD-3-Clause) (11), EPL-2.0 OR LGPL-2.1-only (2), EPL-2.0 OR GPL-2.0-with-classpath-exception OR EDL-1.0 (2), MIT (2), EPL-2.0 OR GPL-2.0-with-classpath-exception (1), MPL-2.0 (1), BSD-2-Clause (1), Apache-2.0 OR LGPL-3.0 (1), CC0-1.0 OR BSD-2-Clause (1), BSD-3-Clause (1), CPL-1.0 (1).
