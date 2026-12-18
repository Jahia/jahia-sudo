# Agent guide

Sudo for Jahia is a Jahia module. A signed-in user acts as another account for a limited time, after
a new proof of identity. Read `README.md` first: it holds the behaviour, the configuration and the
limits. This file does not repeat it.

## Layout

The Java sources are in `src/main/java/org/jahia/community/sudo/`.

| Package | Role |
| -- | -- |
| `audit` | `SudoAudit` writes each audit event with cleaned values. |
| `command` | The Karaf commands `sudo:status` and `sudo:revoke-all`. |
| `config` | `SudoSettings` reads the configuration file and gathers the warnings. |
| `elevation` | `ElevationService` grants, resolves and ends an elevation. |
| `filter` | `SudoFilter` switches the identity. `ShiroSessionFilter` clears the Shiro login. |
| `graphql` | The field `sudo` of the query type and of the mutation type. |
| `policy` | The rules that name who may act as which target account. |
| `proof` | The verifiers of the `password` proof and of the `totp` proof. |
| `rootlogin` | The rules of the direct login of root, and the address of a client. |
| `throttle` | The count of the proof attempts. |
| `valve` | `SudoAuthValve`, the first valve of the authentication pipeline. |

Other files:

- `src/main/resources/META-INF/configurations/` holds the default `.cfg` file.
- `src/test/java/` holds the unit tests.
- `tests/` holds the end-to-end tests: Cypress, in a Docker stack.

## Build and test

Build the module with Java 11. The unit tests run with the build:

```bash
JAVA_HOME=/path/to/jdk-11 mvn clean install
```

Run the end-to-end tests. They need Docker and a Jahia licence:

```bash
mvn clean install
cd tests
bash ci.build.sh
bash ci.startup.sh
bash ci.postrun.sh
source ./set-env.sh && docker compose down --volumes
```

## Invariants

A change must keep each of these rules.

- The elevation state lives in the HTTP session only. The module writes nothing in the JCR.
- The HTTP session always holds the real user, never the target account.
- Every request checks the elevation again, and also the rule.
- Nothing keeps the target identity beyond one request.
- For this reason the Shiro login of the access check is removed from the HTTP session.
- For this reason a WebSocket handshake is not elevated.
- A proof is always about the real user. The module looks for a rule before it checks a proof.
- A request that brings its own credentials is never elevated.
- Every refusal and every grant goes through `SudoAudit`, with cleaned values.
- The audit log never holds a proof.
- The rules of the root login apply in the valve and in the servlet filter.
- A value that the module cannot use never gives more access.
- A default `.cfg` file starts with the line `# default configuration - won't be overridden`.

## Conventions for tests

- The unit tests use JUnit 4 and Mockito.
- Write the test first, and see it fail.
- A behaviour that a user sees gets a Cypress spec in `tests/cypress/e2e/`.
- Each spec uses at least one account that is not root and not a privileged user.
- Run `ci.build.sh` again after each change of the module or of a file in `tests/`.

## Never commit

- A `.env` file, in `tests/` or anywhere else.
- A licence, a password, a token or a key.
- The folder `target/` and the folder `tests/results/`.
