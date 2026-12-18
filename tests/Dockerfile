FROM cypress/base:22.15.1

# corepack gives the version of Yarn that package.json names.
ENV COREPACK_ENABLE_DOWNLOAD_PROMPT=0
RUN apt-get update \
    && apt-get install -y --no-install-recommends curl ca-certificates \
    && rm -rf /var/lib/apt/lists/* \
    && corepack enable

RUN adduser --disabled-password jahians

USER jahians
WORKDIR /home/jahians

# The files of the image belong to root: the user jahians reads them and writes only in its own
# folders (node_modules, results, run-artifacts). Each file is named, so that nothing else of the
# folder, such as a local file .env, can go into the image. --chmod makes them readable whatever
# the umask of the checkout.
COPY --chmod=644 package.json yarn.lock .yarnrc.yml /home/jahians/

RUN mkdir -p /home/jahians/run-artifacts /home/jahians/results

# The lockfile decides every version: the build fails if it does not fit package.json.
RUN CI=true yarn install --immutable \
    && /home/jahians/node_modules/.bin/cypress install

COPY --chmod=644 cypress.config.ts tsconfig.json reporter-config.json set-env.sh provisioning-manifest-build.yml /home/jahians/
# The cluster stack (docker-compose.cluster.yml) runs env.run.cluster.sh with its own manifest.
COPY --chmod=644 provisioning-manifest-cluster.yml /home/jahians/
COPY --chmod=755 env.run.sh env.run.cluster.sh /home/jahians/
COPY --chmod=755 cypress /home/jahians/cypress
COPY --chmod=755 assets /home/jahians/assets
COPY --chmod=755 artifacts /home/jahians/artifacts

CMD ["/bin/bash", "-c", "/home/jahians/env.run.sh"]
