#!/bin/bash
# Starts Jahia in Docker, then the Cypress container, which installs the module and runs the specs.
#   bash ci.startup.sh           runs the whole suite; the exit status is the one of the suite
#   bash ci.startup.sh notests   starts Jahia and Mailpit only
cd "$(dirname "$(readlink -f "$0")")" || exit 1
source ./set-env.sh

echo "== MANIFEST: ${MANIFEST}"
echo "== TESTS_IMAGE: ${TESTS_IMAGE}"
echo "== JAHIA_IMAGE: ${JAHIA_IMAGE}"
echo "== MODULE_ID: ${MODULE_ID}"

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

echo "== Start of Jahia"
# A Jahia of an earlier run can hold a configuration that refuses root, and the specs act as
# root: each run starts from a new Jahia.
docker compose up --detach --force-recreate --renew-anon-volumes jahia mailpit || exit 1
if [[ "$1" == "notests" ]]; then
  exit 0
fi

echo "== Start of the tests"
docker compose up --exit-code-from cypress cypress
