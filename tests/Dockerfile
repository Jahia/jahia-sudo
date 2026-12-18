FROM cypress/base:26.15.0

# corepack gives the version of Yarn that package.json names.
ENV COREPACK_ENABLE_DOWNLOAD_PROMPT=0
RUN apt-get update \
    && apt-get install -y --no-install-recommends curl ca-certificates \
    && rm -rf /var/lib/apt/lists/* \
    && corepack enable

RUN adduser --disabled-password jahians

USER jahians
WORKDIR /home/jahians

COPY --chown=jahians:jahians package.json yarn.lock .yarnrc.yml /home/jahians/

RUN mkdir -p /home/jahians/run-artifacts /home/jahians/results

# The lockfile decides every version: the build fails if it does not fit package.json.
RUN CI=true yarn install --immutable \
    && /home/jahians/node_modules/.bin/cypress install

COPY --chown=jahians:jahians . /home/jahians

CMD ["/bin/bash", "-c", "/home/jahians/env.run.sh"]
