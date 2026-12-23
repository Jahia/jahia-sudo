#!/bin/bash
# Settings of the cluster stack (docker-compose.cluster.yml). Source this file:
#   source set-env.cluster.sh
#
# It reads set-env.sh first, so the image, the licence and the password are the ones of the
# single-node stack, and a file .env applies here too. The values below are fixtures for a
# throwaway cluster in Docker. Never use them elsewhere. A variable that the shell already holds
# keeps its value.
source ./set-env.sh

# The Compose project of the cluster: its own containers, beside those of the single-node stack.
export COMPOSE_PROJECT_NAME="${CLUSTER_PROJECT_NAME:-jahia-sudo-cluster}"
export COMPOSE_FILE="docker-compose.cluster.yml"
# The provisioning manifest of the cluster: the one of the single-node stack, plus
# distributed-sessions.
export CLUSTER_MANIFEST="${CLUSTER_MANIFEST:-provisioning-manifest-cluster.yml}"
export MARIADB_IMAGE="${MARIADB_IMAGE:-mariadb:10-focal}"
export CLUSTER_DB_PASSWORD="${CLUSTER_DB_PASSWORD:-jahia}"
export CLUSTER_DB_ROOT_PASSWORD="${CLUSTER_DB_ROOT_PASSWORD:-root1234}"
# The identifiers of the nodes in the cluster (cluster.node.serverId). The specs read them in the
# audit log and in the mail.
export CLUSTER_PROCESSING_ID="${CLUSTER_PROCESSING_ID:-sudo-processing}"
export CLUSTER_BROWSING_ID="${CLUSTER_BROWSING_ID:-sudo-browsing}"
export CLUSTER_NODE_HEAP="${CLUSTER_NODE_HEAP:-3g}"
# The ports of this machine, on 127.0.0.1 only. They differ from those of the single-node stack,
# so both can run, but run one stack at a time: two Jahia nodes are heavy.
export CLUSTER_PROCESSING_PORT="${CLUSTER_PROCESSING_PORT:-8092}"
export CLUSTER_BROWSING_PORT="${CLUSTER_BROWSING_PORT:-8093}"
export CLUSTER_MAILPIT_UI_PORT="${CLUSTER_MAILPIT_UI_PORT:-18027}"
export CLUSTER_MAILPIT_SMTP_PORT="${CLUSTER_MAILPIT_SMTP_PORT:-11027}"
# How long a script waits for a node to answer after a start or a restart.
export CLUSTER_PATIENCE_SECONDS="${CLUSTER_PATIENCE_SECONDS:-600}"
