#!/usr/bin/env bash
set -euo pipefail

export JAVA_HOME="${JAVA_HOME_17_X64:?Se requiere JDK 17}"
export PATH="$JAVA_HOME/bin:$PATH"
export FIREBASE_PROJECT_ID=demo-deepsource
export FIREBASE_AUTH_EMULATOR_HOST=127.0.0.1:9099
export FIRESTORE_EMULATOR_HOST=127.0.0.1:8080
export DS_FCM_ENABLED=false
export SERVER_ADDRESS=127.0.0.1
export DS_TEST_PROJECTS_PORT=18081 DS_TEST_TASKS_PORT=18082
export DS_TEST_EVIDENCE_DIR="$(mktemp -d)"

services=()
stop_services() {
    for pid in "${services[@]}"; do
        kill "$pid" 2>/dev/null || true
        wait "$pid" 2>/dev/null || true
    done
    services=()
}
trap stop_services EXIT

wait_for_service() {
    local name="$1" port="$2" pid="$3" status
    for ((attempt = 0; attempt < 60; attempt++)); do
        kill -0 "$pid" 2>/dev/null || break
        status="$(curl --silent --output /dev/null --write-out '%{http_code}' --max-time 2 \
            "http://127.0.0.1:$port/api/v1/$name")" || status=000
        if [[ "$status" == 401 ]]; then
            return 0
        fi
        sleep 1
    done
    echo "Error: $name no respondió con 401 en loopback." >&2
    return 1
}

for name in projects tasks; do
    junit_start="$(mktemp)"
    bash gradlew -p "backend/$name" test --rerun bootJar
    python3 -B scripts/security/verify_junit.py "$name" "backend/$name/build/test-results/test" "$junit_start"
done

for run in first restart; do
    PORT="$DS_TEST_PROJECTS_PORT" java -jar backend/projects/build/libs/projects.jar \
        > "$DS_TEST_EVIDENCE_DIR/projects-$run.log" 2>&1 &
    services+=("$!")
    PORT="$DS_TEST_TASKS_PORT" java -jar backend/tasks/build/libs/tasks.jar \
        > "$DS_TEST_EVIDENCE_DIR/tasks-$run.log" 2>&1 &
    services+=("$!")
    wait_for_service projects "$DS_TEST_PROJECTS_PORT" "${services[0]}"
    wait_for_service tasks "$DS_TEST_TASKS_PORT" "${services[1]}"
    args=()
    if [[ "$run" == restart ]]; then
        args+=(--verify-restart)
    fi
    node scripts/Test-FirestoreIntegration.mjs "${args[@]}"
    stop_services
done
