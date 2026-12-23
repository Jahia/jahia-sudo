#!/bin/bash
# Settings of the test stack. Source this file: source set-env.sh
#
# The values below are fixtures for a throwaway Jahia in Docker. Never use them elsewhere.
# A variable that the shell already holds keeps its value. A file .env, which is not
# committed, comes before both: write there what differs on your machine, for example the
# image or the licence. The file .env.example is a template for it. A line of .env such as
# NAME=${NAME:-value} keeps a value that the shell holds, and a line NAME=value replaces it.

# The file .env comes first, so a value that depends on another one follows it: the URL of
# Jahia follows a port that .env gives.
if [[ -f .env ]]; then
  set -a
  source .env
  set +a
fi

# The provisioning manifest that the tests send to Jahia. A name that holds "build" also
# installs every *-SNAPSHOT.jar of ./artifacts, which ci.build.sh fills from ../target.
export MANIFEST="${MANIFEST:-provisioning-manifest-build.yml}"
# The image that ci.build.sh builds for the Cypress container.
export TESTS_IMAGE="${TESTS_IMAGE:-jahia/jahia-sudo:latest}"
# The Jahia under test. The module is built against Jahia 8.2.3.0.
export JAHIA_IMAGE="${JAHIA_IMAGE:-jahia/jahia-ee:8.2.3.0}"
export JAHIA_CLUSTER_ENABLED="${JAHIA_CLUSTER_ENABLED:-false}"
export MODULE_ID="${MODULE_ID:-jahia-sudo}"
# The port of this machine on which Jahia answers. Change it when another program holds 8080.
export JAHIA_HOST="${JAHIA_HOST:-localhost}"
export JAHIA_PORT="${JAHIA_PORT:-8080}"
# Where the tests reach Jahia when Cypress runs on this machine: the port above, so a script
# never talks to another Jahia that holds 8080. In Docker, the Compose file gives the Cypress
# container the address of the Jahia container.
export JAHIA_URL="${JAHIA_URL:-http://${JAHIA_HOST}:${JAHIA_PORT}}"
export JAHIA_USERNAME="${JAHIA_USERNAME:-root}"
export JAHIA_PASSWORD="${JAHIA_PASSWORD:-root1234}"
export SUPER_USER_PASSWORD="${SUPER_USER_PASSWORD:-root1234}"
# Mailpit receives the mails of Jahia (docker-compose.yml). Its ports on this machine: change
# them when another program, or another stack, holds them. 1025 and 8025 are often taken.
export MAILPIT_IMAGE="${MAILPIT_IMAGE:-axllent/mailpit:v1.27}"
export MAILPIT_UI_PORT="${MAILPIT_UI_PORT:-18025}"
export MAILPIT_SMTP_PORT="${MAILPIT_SMTP_PORT:-11025}"
# Where the specs read the mails when Cypress runs on this machine. In Docker, the Compose file
# gives the Cypress container the address of the Mailpit container.
export CYPRESS_MAILPIT_URL="${CYPRESS_MAILPIT_URL:-http://localhost:${MAILPIT_UI_PORT}}"
# Only needed for a manifest that downloads a module from a private Maven repository.
export NEXUS_USERNAME="${NEXUS_USERNAME:-}"
export NEXUS_PASSWORD="${NEXUS_PASSWORD:-}"
# JAHIA_LICENSE is a Jahia licence in base64, on one line: base64 --wrap=0 license.xml
# When it is not set, ci.startup.sh reads /tmp/license.xml.
