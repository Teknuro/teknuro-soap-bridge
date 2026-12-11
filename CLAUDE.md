# teknuro-soap-bridge

Read SPEC.md and CONSTRAINTS.md before writing code. Do not weaken CONSTRAINTS.md to make a change pass; fix the code or route it through a tracked exception.

Before handing work back, run `scripts/check.sh task`.

## JDK

Java 25 is required. `scripts/check.sh` uses `$JAVA_HOME`, or the path in `.java-home` (gitignored, one line, machine-specific). For a direct Maven call: `export JAVA_HOME="$(cat .java-home)"` before `./mvnw`. Don't rely on bare `java`: macOS's `/usr/bin/java` stub can't find JDKs from inside the agent sandbox.
