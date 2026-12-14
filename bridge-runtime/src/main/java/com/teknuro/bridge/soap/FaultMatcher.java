package com.teknuro.bridge.soap;

import com.teknuro.bridge.connector.ConnectorManifest.Fault;
import java.util.List;
import java.util.Optional;
import javax.xml.namespace.QName;

/** SPEC §5.3, A5: the operation's {@code faults:} entry whose {@code match} is exactly the fault's detail element. */
public final class FaultMatcher {

    private FaultMatcher() {}

    public static Optional<Fault> match(List<Fault> faults, QName detailElement) {
        if (faults == null || detailElement == null) return Optional.empty();
        return faults.stream().filter(f -> QName.valueOf(f.match()).equals(detailElement)).findFirst();
    }
}
