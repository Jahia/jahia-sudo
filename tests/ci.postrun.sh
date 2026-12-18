#!/bin/bash
# Copies what a run left in the containers into ./results: the reports, the screenshots, the
# videos of the specs that failed, and the log of Jahia. It does not stop the containers.
# To remove them: docker compose down --volumes
cd "$(dirname "$(readlink -f "$0")")" || exit 1
source ./set-env.sh

mkdir -p ./results
# The verdict of an earlier run must not stay next to the new one. The screenshots and the
# videos of an earlier run stay: delete the folder ./results to start from nothing.
rm -f ./results/test_success ./results/test_failure
docker compose cp cypress:/home/jahians/results/. ./results/ || echo "No result to copy from the Cypress container" >&2
docker compose logs --no-color jahia > ./results/jahia.log 2>&1
docker compose logs --no-color mailpit > ./results/mailpit.log 2>&1
