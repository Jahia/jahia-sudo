#!/bin/bash
# The Cypress container of the cluster stack runs this script once for each phase that
# ci.startup.cluster.sh asks for, in the variable CLUSTER_PHASE:
#   setup       waits for both nodes, runs the manifest on each one and installs the module
#   <a name>    runs the cluster specs whose file name starts with this name, for example
#               "elevation" runs cypress/cluster/elevation*.cy.ts
cd "$(dirname "$(readlink -f "$0")")" || exit 1

PATIENCE_SECONDS="${PATIENCE_SECONDS:-600}"
PROCESSING_URL="${JAHIA_URL:-http://jahia:8080}"
BROWSING_URL="${CYPRESS_JAHIA_BROWSING_URL:-http://jahia-browsing:8080}"
MANIFEST="${MANIFEST:-provisioning-manifest-cluster.yml}"
CLUSTER_PHASE="${CLUSTER_PHASE:-setup}"

stamp() {
  date +'%d %B %Y - %k:%M:%S'
  return 0
}

# Sends one request to the provisioning API of a node as root. curl reads the password from a
# pipe, so the password is not in the list of the processes.
provision() {
  local node_url="$1"
  shift
  local escaped
  escaped=$(printf '%s' "${SUPER_USER_PASSWORD}" | sed -e 's/\\/\\\\/g' -e 's/"/\\"/g')
  curl --silent --show-error --fail-with-body --max-time 600 \
    --config <(printf 'user = "root:%s"\n' "${escaped}") \
    --request POST "${node_url}/modules/api/provisioning" "$@"
  return $?
}

fail() {
  local reason="$1"
  echo "$(stamp) == ${reason}" >&2
  mkdir -p ./results
  echo "failure" > ./results/test_failure
  return 1
}

wait_for() {
  local node_url="$1"
  local start=${SECONDS}
  until [[ $(curl --silent --max-time 10 --output /dev/null --write-out '%{http_code}' "${node_url}/cms/login") -eq 200 ]]; do
    if (( SECONDS - start > PATIENCE_SECONDS )); then
      fail "${node_url} did not answer in ${PATIENCE_SECONDS} seconds"
      return 1
    fi
    sleep 5
  done
  echo "$(stamp) == ${node_url} answered after $(( SECONDS - start )) seconds"
  return 0
}

run_manifest() {
  local node_url="$1"
  local assets=()
  local asset
  for asset in ./assets/*; do
    [[ -f "${asset}" ]] && assets+=(--form "file=@${asset}")
  done
  echo "$(stamp) == Manifest ${MANIFEST} on ${node_url}"
  provision "${node_url}" --form "script=@./${MANIFEST};type=text/yaml" "${assets[@]}" \
    || { fail "${node_url} refused the manifest"; return 1; }
  echo
  return 0
}

install_module() {
  local node_url="$1"
  local module name
  for module in ./artifacts/*-SNAPSHOT.jar; do
    [[ -f "${module}" ]] || { fail "No module in ./artifacts: run ci.build.sh after 'mvn clean install'"; return 1; }
    name=$(basename "${module}")
    echo "$(stamp) == Install of ${name} on ${node_url}"
    provision "${node_url}" --form "script=[{\"installOrUpgradeBundle\":\"${name}\",\"forceUpdate\":true}]" \
      --form "file=@${module}" || { fail "${node_url} refused the module ${name}"; return 1; }
    echo
  done
  return 0
}

# Prints the user that a node sees for a session cookie.
user_of() {
  local node_url="$1"
  local cookie="$2"
  curl --silent --max-time 20 --header "Origin: ${node_url}" --header "Content-Type: application/json" \
    --cookie "${cookie}" --data '{"query":"query { currentUser { name } }"}' "${node_url}/modules/graphql" \
    | sed -n 's/.*"name":"\([^"]*\)".*/\1/p'
  return 0
}

# Signs root in on the processing node, and prints the session cookie that the node sets. curl
# reads the password from a pipe, so the password is not in the list of the processes.
root_session() {
  printf '%s' "${SUPER_USER_PASSWORD}" \
    | curl --silent --max-time 20 --output /dev/null --dump-header - --data-urlencode "username=root" \
      --data-urlencode "password@-" "${PROCESSING_URL}/cms/login" \
    | sed -n 's/^[Ss]et-[Cc]ookie: \(DISTRIBUTED_JSESSIONID=[^;]*\).*/\1/p' | tail -n 1
  return 0
}

# distributed-sessions shares the sessions some time after its start: the specs need it.
wait_for_shared_sessions() {
  local start=${SECONDS}
  local cookie
  while true; do
    cookie=$(root_session)
    if [[ -n "${cookie}" && "$(user_of "${BROWSING_URL}" "${cookie}")" == "root" ]]; then
      echo "$(stamp) == The nodes share the sessions after $(( SECONDS - start )) seconds"
      return 0
    fi
    if (( SECONDS - start > PATIENCE_SECONDS )); then
      fail "The browsing node does not know a session of the processing node after ${PATIENCE_SECONDS} seconds"
      return 1
    fi
    sleep 5
  done
}

setup() {
  wait_for "${PROCESSING_URL}" && wait_for "${BROWSING_URL}" || return 1
  run_manifest "${PROCESSING_URL}" && run_manifest "${BROWSING_URL}" || return 1
  # The processing node installs the module for the whole cluster.
  install_module "${PROCESSING_URL}" || return 1
  wait_for_shared_sessions || return 1
  echo "success" > ./results/test_success
  return 0
}

run_specs() {
  local pattern="cypress/cluster/${CLUSTER_PHASE}*.cy.ts"
  echo "$(stamp) == Cluster specs ${pattern}"
  # Each phase runs in a new container: the folder of the reports starts empty.
  mkdir -p ./results/reports
  if NO_COLOR=1 yarn cypress run --config "specPattern=cypress/cluster/**/*.cy.ts" --spec "${pattern}"; then
    echo "success" > ./results/test_success
  else
    echo "failure" > ./results/test_failure
  fi
  yarn report:merge && yarn report:html
  [[ -e ./results/test_success ]]
  return $?
}

mkdir -p ./results ./run-artifacts
rm -f ./results/test_success ./results/test_failure
if [[ "${CLUSTER_PHASE}" == "setup" ]]; then
  setup
else
  run_specs
fi
