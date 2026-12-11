#!/usr/bin/env bash
# Convenience wrapper for the CONSTRAINTS.md stages. CONSTRAINTS.md is canonical: if this script
# and its "Where each check runs" table disagree, the table wins and this script gets fixed.
#
# Usage: scripts/check.sh fast|task|full
#   fast  edit loop      compile, C9 + Floor (FloorGuard), C13 gitleaks staged      budget <= 20 s
#   task  hand-back      fast + clean verify (C1, C3-C12 suites) + RequiredTests     budget <= 3 min
#   full  CI             task + C5 Redocly, C7 xmllint, C14 gitleaks history,
#                        C15 trivy fs, C16 image build + trivy image, C17 smoke      budget <= 15 min
#
# Env: GUARD_BASE   base ref for FloorGuard (default: origin/main, else main)
#      IMAGE        image tag for C16/C17 (default: teknuro-soap-bridge:ci)
#      CONNECTOR    connector baked into the image (default: synthetic-person)
# Needs bash 4+ (mapfile).
set -euo pipefail

# Pinned tool versions. Bumping one is its own commit.
GITLEAKS_VERSION="8.30.1"
TRIVY_VERSION="0.77.0"
REDOCLY_IMAGE="redocly/cli:2.91.0"

stage="${1:-}"
case "$stage" in fast|task|full) ;; *) echo "usage: $0 fast|task|full" >&2; exit 2 ;; esac

ROOT="$(git rev-parse --show-toplevel)"
cd "$ROOT"
IMAGE="${IMAGE:-teknuro-soap-bridge:ci}"
CONNECTOR="${CONNECTOR:-synthetic-person}"

# JDK: $JAVA_HOME if set, else the machine-local path in .java-home (gitignored, see CLAUDE.md).
if [[ -z "${JAVA_HOME:-}" && -f .java-home ]]; then
  JAVA_HOME="$(<.java-home)"
  export JAVA_HOME
fi
[[ -n "${JAVA_HOME:-}" ]] && export PATH="$JAVA_HOME/bin:$PATH"

step() { printf '\n==> %s\n' "$*"; }
die()  { echo "check: $*" >&2; exit 1; }

# Single-file Java scripts need a local JDK (the same one Maven needs).
run_java() {
  java -version >/dev/null 2>&1 || die "no JDK: set JAVA_HOME or put a JDK 25 path in .java-home (see CLAUDE.md)"
  java "$@"
}

require_version() { # tool expected actual
  [[ "$3" == *"$2"* ]] || die "$1 $2 expected, found '$3'. Install the pinned version or bump the pin in its own commit."
}

guard_base() {
  if [[ -n "${GUARD_BASE:-}" ]]; then echo "$GUARD_BASE"
  elif git rev-parse -q --verify origin/main >/dev/null; then echo origin/main
  else echo main
  fi
}

# Maven modules touched since HEAD (tracked + untracked). "ALL" when the root pom changed.
changed_modules() {
  { git diff --name-only HEAD -- 2>/dev/null; git ls-files --others --exclude-standard; } |
    while IFS= read -r f; do
      case "$f" in
        pom.xml) echo ALL ;;
        connectors/*/*) m="$(cut -d/ -f1-2 <<<"$f")"; [[ -f "$m/pom.xml" ]] && echo "$m" ;;
        */*) m="${f%%/*}"; [[ -f "$m/pom.xml" ]] && echo "$m" ;;
      esac
    done | sort -u
}

fast() {
  if [[ ! -f pom.xml ]]; then
    step "compile: skipped, no pom.xml yet"
  else
    mapfile -t mods < <(changed_modules)
    if (( ${#mods[@]} == 0 )); then
      step "compile: no changed modules"
    elif [[ " ${mods[*]} " == *" ALL "* ]]; then
      step "compile (root pom changed: all modules)"
      ./mvnw -B -q -o compile
    else
      step "compile: ${mods[*]}"
      ./mvnw -B -q -o -pl "$(IFS=,; echo "${mods[*]}")" -am compile
    fi
  fi

  step "C9 + C18 floor guard (base: $(guard_base))"
  run_java scripts/FloorGuard.java --base "$(guard_base)"

  step "C13 gitleaks (staged)"
  require_version gitleaks "$GITLEAKS_VERSION" "$(gitleaks version)"
  gitleaks git --staged --redact --no-banner
}

task() {
  fast
  [[ -f pom.xml ]] || die "no pom.xml: nothing to verify yet"

  step "C1 clean build + C3-C12 test suites"
  ./mvnw -B -ntp clean verify

  step "C3 + C4 required tests"
  run_java scripts/RequiredTests.java
}

full() {
  task

  step "C5 OpenAPI lint (Redocly)"
  mapfile -t specs < <(git ls-files --cached --others --exclude-standard 'connectors/*/src/main/resources/connector/*/openapi.yaml')
  (( ${#specs[@]} > 0 )) || die "no connector openapi.yaml found"
  docker run --rm -v "$ROOT:/spec" "$REDOCLY_IMAGE" lint "${specs[@]/#//spec/}"

  step "C7 golden SOAP payloads vs XSD (xmllint)"
  local found=0
  for dir in connectors/*/; do
    local id xsds goldens
    id="$(basename "$dir")"
    mapfile -t xsds < <(git ls-files --cached --others --exclude-standard "connectors/$id/src/main/resources/connector/$id/xsd/*.xsd")
    mapfile -t goldens < <(git ls-files --cached --others --exclude-standard "connectors/$id/src/test/resources/golden/*/soap-*.xml")
    (( ${#goldens[@]} > 0 )) || continue
    (( ${#xsds[@]} == 1 )) || die "$id: expected exactly one XSD for xmllint, found ${#xsds[@]} (add one schema that imports the rest)"
    xmllint --noout --nonet --schema "${xsds[0]}" "${goldens[@]}"
    found=1
  done
  (( found )) || die "no golden SOAP payloads found"

  step "C14 gitleaks (history)"
  gitleaks git --redact --no-banner

  step "C15 trivy fs (vuln + misconfig, HIGH/CRITICAL)"
  require_version trivy "$TRIVY_VERSION" "$(trivy --version)"
  trivy fs --scanners vuln,misconfig --severity HIGH,CRITICAL --exit-code 1 .

  step "C16 image build + trivy image"
  docker build --build-arg CONNECTOR="$CONNECTOR" -t "$IMAGE" .
  trivy image --scanners vuln,secret --severity HIGH,CRITICAL --ignore-unfixed --exit-code 1 "$IMAGE"

  step "C17 container smoke"
  IMAGE="$IMAGE" scripts/smoke.sh
}

"$stage"
step "check $stage: passed"
