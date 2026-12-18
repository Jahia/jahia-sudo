#!/bin/bash
# Builds the image of the Cypress container. Build the module first: mvn clean install
cd "$(dirname "$(readlink -f "$0")")" || exit 1
source ./set-env.sh

# The Cypress container installs every *-SNAPSHOT.jar of ./artifacts. A jar of an earlier
# build must not stay there, so the folder holds the jar of ../target and nothing else.
mkdir -p ./artifacts
rm -f ./artifacts/*.jar
if ! cp ../target/*-SNAPSHOT.jar ./artifacts/; then
  echo "No module to test in ../target: run 'mvn clean install' in the folder of the module" >&2
  exit 1
fi

echo "== Build of the image ${TESTS_IMAGE}"
docker build --tag "${TESTS_IMAGE}" .
