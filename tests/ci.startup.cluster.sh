#!/bin/bash
# Starts a Jahia cluster of two nodes in Docker, installs the module, then runs the cluster specs
# of cypress/cluster in phases. Between two phases, the script restarts or stops a node.
#   bash ci.startup.cluster.sh           runs every phase; the exit status is 0 if all passed
#   bash ci.startup.cluster.sh notests   starts the cluster and installs the module only
# Build the image first: mvn clean install, then bash ci.build.sh. The reports of each run go to a
# new folder tests/results/cluster/<date>/<phase>. To remove the stack:
#   source ./set-env.cluster.sh && docker compose down --volumes
cd "$(dirname "$(readlink -f "$0")")" || exit 1
source ./set-env.cluster.sh

RESULTS="./results/cluster/$(date +%Y%m%d-%H%M%S)"
FAILED_PHASES=()

stamp() {
  date +'%d %B %Y - %k:%M:%S'
  return 0
}

# Waits until a node answers on its port of this machine.
wait_node() {
  local port="$1"
  local start=${SECONDS}
  until [[ $(curl --silent --max-time 10 --output /dev/null --write-out '%{http_code}' "http://127.0.0.1:${port}/cms/login") -eq 200 ]]; do
    if (( SECONDS - start > CLUSTER_PATIENCE_SECONDS )); then
      echo "$(stamp) == The node on port ${port} did not answer in ${CLUSTER_PATIENCE_SECONDS} seconds" >&2
      return 1
    fi
    sleep 5
  done
  echo "$(stamp) == The node on port ${port} answered after $(( SECONDS - start )) seconds"
  return 0
}

# Runs one phase in a new Cypress container, and copies its results.
#   run_phase <phase> <first letters of the specs> [URL of the node that Cypress names as its base]
run_phase() {
  local phase="$1"
  local specs="$2"
  local base_url="${3:-http://jahia:8080}"
  local container="${COMPOSE_PROJECT_NAME}-cypress-${phase}"
  echo "$(stamp) == Phase ${phase}"
  # A container of an interrupted run would hold the name.
  docker rm "${container}" > /dev/null 2>&1
  docker compose run --name "${container}" --no-deps -e CLUSTER_PHASE="${specs}" -e JAHIA_URL="${base_url}" cypress
  local status=$?
  mkdir -p "${RESULTS}/${phase}"
  docker cp "${container}:/home/jahians/results/." "${RESULTS}/${phase}/" > /dev/null 2>&1 \
    || echo "No result to copy for the phase ${phase}" >&2
  docker rm "${container}" > /dev/null 2>&1
  if (( status != 0 )); then
    FAILED_PHASES+=("${phase}")
  fi
  return "${status}"
}

restart_node() {
  local service="$1"
  local port="$2"
  echo "$(stamp) == Restart of ${service}"
  docker compose restart "${service}" && wait_node "${port}"
  return $?
}

if [[ -z "${JAHIA_LICENSE}" ]]; then
  if [[ -f /tmp/license.xml ]]; then
    echo "== JAHIA_LICENSE is not set: the licence of /tmp/license.xml is used"
    JAHIA_LICENSE=$(base64 --wrap=0 /tmp/license.xml)
    export JAHIA_LICENSE
  else
    echo "No Jahia licence: set JAHIA_LICENSE (base64), or put the licence in /tmp/license.xml" >&2
    exit 1
  fi
fi

echo "== JAHIA_IMAGE: ${JAHIA_IMAGE}, TESTS_IMAGE: ${TESTS_IMAGE}, project: ${COMPOSE_PROJECT_NAME}"
mkdir -p "${RESULTS}"

echo "$(stamp) == Start of the cluster"
# Each run starts from a new cluster: a run before can leave a configuration that refuses root.
# Every container of a run before goes first. A browsing node that still runs would join the new
# processing node, and Cellar would give it the state of the old cluster.
docker compose down --volumes --remove-orphans || exit 1
docker compose up --detach --force-recreate --renew-anon-volumes mariadb mailpit jahia || exit 1
wait_node "${CLUSTER_PROCESSING_PORT}" || exit 1
# The browsing node joins once the processing node runs.
docker compose up --detach --force-recreate --renew-anon-volumes jahia-browsing || exit 1
wait_node "${CLUSTER_BROWSING_PORT}" || exit 1
run_phase setup setup || exit 1
if [[ "$1" == "notests" ]]; then
  exit 0
fi

run_phase live live
run_phase restart-before restart-before
restart_node jahia-browsing "${CLUSTER_BROWSING_PORT}" && run_phase restart-browsing restart-check
restart_node jahia "${CLUSTER_PROCESSING_PORT}" && run_phase restart-processing restart-check
echo "$(stamp) == Stop of the processing node"
docker compose stop jahia
run_phase down-before down-before http://jahia-browsing:8080
docker compose start jahia && wait_node "${CLUSTER_PROCESSING_PORT}" && run_phase down-after down-after

if (( ${#FAILED_PHASES[@]} > 0 )); then
  echo "$(stamp) == Failed phases: ${FAILED_PHASES[*]}" >&2
  exit 1
fi
echo "$(stamp) == Every cluster phase passed"
