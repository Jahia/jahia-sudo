#!/bin/bash
# Waits for Jahia, installs the module, then runs the specs. The Cypress container runs this
# script. Run it on your machine after "bash ci.startup.sh notests" to test without the container.
cd "$(dirname "$(readlink -f "$0")")" || exit 1
source ./set-env.sh

PATIENCE_SECONDS=300
PROVISIONING_URL="${JAHIA_URL}/modules/api/provisioning"

stamp() {
  date +'%d %B %Y - %k:%M:%S'
  return 0
}

# Sends one request to the provisioning API as root. curl reads the password from a pipe, so
# the password is not in the list of the processes.
provision() {
  local escaped
  escaped=$(printf '%s' "${SUPER_USER_PASSWORD}" | sed -e 's/\\/\\\\/g' -e 's/"/\\"/g')
  curl --silent --show-error --fail-with-body --max-time 600 \
    --config <(printf 'user = "root:%s"\n' "${escaped}") \
    --request POST "${PROVISIONING_URL}" "$@"
  return $?
}

# Writes the reason and the mark of a failure. The caller stops the script.
fail() {
  local reason="$1"
  echo "$(stamp) == ${reason}" >&2
  mkdir -p ./results
  echo "failure" > ./results/test_failure
  return 1
}

mkdir -p ./results ./run-artifacts
rm -f ./results/test_success ./results/test_failure

echo "$(stamp) == Jahia: ${JAHIA_URL}, manifest: ${MANIFEST}, module: ${MODULE_ID}"
echo "$(stamp) == Wait for Jahia"
START_TIME=${SECONDS}
until [[ $(curl --silent --max-time 10 --output /dev/null --write-out '%{http_code}' "${JAHIA_URL}/cms/login") -eq 200 ]]; do
  if (( SECONDS - START_TIME > PATIENCE_SECONDS )); then
    fail "Jahia did not start in ${PATIENCE_SECONDS} seconds"
    exit 1
  fi
  sleep 5
done
echo "$(stamp) == Jahia answered after $(( SECONDS - START_TIME )) seconds"

echo "$(stamp) == Run of the manifest ${MANIFEST}"
cp "${MANIFEST}" ./run-artifacts/ || { fail "The manifest ${MANIFEST} is missing"; exit 1; }
# The manifest names files of ./assets: each one goes with the request.
shopt -s nullglob
ASSETS=()
for asset in ./assets/*; do
  ASSETS+=(--form "file=@${asset}")
done
shopt -u nullglob
provision --form "script=@./run-artifacts/$(basename "${MANIFEST}");type=text/yaml" "${ASSETS[@]}" \
  || { fail "Jahia refused the manifest. A run that failed can leave a configuration that refuses root: start a new Jahia with 'bash ci.startup.sh notests'"; exit 1; }
echo

shopt -s nullglob
MODULES=(./artifacts/*-SNAPSHOT.jar)
shopt -u nullglob
if (( ${#MODULES[@]} == 0 )); then
  fail "No module in ./artifacts: run ci.build.sh after 'mvn clean install'"
  exit 1
fi
for module in "${MODULES[@]}"; do
  name=$(basename "${module}")
  echo "$(stamp) == Install of ${name}"
  provision --form "script=[{\"installOrUpgradeBundle\":\"${name}\",\"forceUpdate\":true}]" \
    --form "file=@${module}" || { fail "Jahia refused the module ${name}"; exit 1; }
  echo
done

echo "$(stamp) == Run of the specs"
rm -rf ./results/reports
mkdir -p ./results/reports
if NO_COLOR=1 yarn e2e:ci; then
  echo "$(stamp) == Every spec passed"
  echo "success" > ./results/test_success
else
  echo "$(stamp) == One spec or more failed"
  echo "failure" > ./results/test_failure
fi
yarn report:merge && yarn report:html

[[ -e ./results/test_success ]]
