# Agent guide

Sudo for Jahia is a Jahia module. A signed-in user acts as another account for a limited time, after
a new proof of identity. Read `README.md` first: it holds the behaviour, the configuration and the
limits. This file does not repeat it.

## Layout

The Java sources are in `src/main/java/org/jahia/community/sudo/`.

| Package | Role |
| -- | -- |
| `admin` | The settings API: `SettingsAdminService` reads and saves the settings. `SettingsValidator` checks a form, and `JcrAccessCheck` checks the permission `adminSudo`. `ConfigChangeTracker`, `ChangeNotifier`, `ChangeMail` and `SettingsSnapshot` follow each change and send its mail. |
| `audit` | `SudoAudit` writes each audit event with cleaned values. `SafeText` names the characters that the audit and the mail replace. |
| `command` | The Karaf commands `sudo:status` and `sudo:revoke-all`. |
| `config` | `SudoSettings` reads the configuration and gathers the warnings, which `IssueCode` names. `FilePlaceholders` finds the placeholders that the file writes, and audits a file that it cannot read. |
| `elevation` | `ElevationService` grants, resolves and ends an elevation. |
| `filter` | `SudoFilter` switches the identity. `ShiroSessionFilter` clears the Shiro login. |
| `graphql` | The field `sudo` of the query type and of the mutation type: the elevation, `targets`, `settings` and `saveSettings`. The `Gql*` classes are the types of the settings API. |
| `policy` | The rules that name who may act as which target account. |
| `proof` | The verifiers of the `password` proof and of the `totp` proof. |
| `rootlogin` | The rules of the direct login of root, and the address of a client. |
| `throttle` | The count of the proof attempts. |
| `valve` | `SudoAuthValve`, the first valve of the authentication pipeline. |

The front end is in `src/javascript/`:

| Folder | Role |
| -- | -- |
| `SudoNav` | The entry of the navigation bar, and the dialogs to start and end an elevation. |
| `SudoSettings` | The settings page of the server administration. |
| `testing` | Mocks and data for the front-end tests. |

`JahiaSudo.register.jsx` registers the entry (`nav-root-profile:2`) and the page
(`administration-server-usersAndRoles:80`). The tests find elements through the attribute
`data-sel-role`, with names that start with `jahia-sudo`.

Other files:

- `src/main/resources/META-INF/configurations/` holds the default `.cfg` file.
- `src/main/resources/javascript/locales/` holds the texts, in English and in French. A plural text
  has the keys `key_one` and `key_other` of i18next v4, and the key `key_plural` of i18next v3.
  Keep both.
- `src/main/import/permissions.xml` declares the permission `adminSudo`. Jahia imports it once for
  each version of the module: change the version when this file changes.
- `src/test/java/` holds the unit tests.
- `tests/` holds the end-to-end tests: Cypress, in a Docker stack.

## Build and test

Build the module with a JDK 17 or later: the `frontend-maven-plugin` needs it. The bytecode stays at
Java 11. The build needs network access to download Node and Yarn. It runs the Java tests, then
`yarn lint`, `yarn test` and the webpack build:

```bash
JAVA_HOME=/path/to/jdk-17 mvn clean install
```

`-DskipTests` also skips the front-end tests. A first build installs Node and Yarn in the folder
`node/`. After it, run the front-end checks alone from the folder of the module:

```bash
PATH="$PWD/node:$PWD/node/yarn/dist/bin:$PATH" yarn lint
PATH="$PWD/node:$PWD/node/yarn/dist/bin:$PATH" yarn test
```

Vitest writes `target/coverage/lcov.info`, which SonarQube reads.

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
- A value that the module cannot use never gives more access. A value with a placeholder `${` is
  such a value. An empty value of a key that is in the configuration is such a value too. Only a
  key that is not there takes its default. This rule must not depend on a second read of the file.
- A save of the page writes no empty value. It removes the key instead.
- A name or a target account holds no character of the Unicode categories Cc, Cf, Zl and Zp. The
  audit and the mail replace these characters through `SafeText`.
- The settings API checks the permission `adminSudo` before it reads the configuration.
- A refusal of the settings API reveals nothing: the answer is `Access denied`.
- The page and the file use the same validation: `SettingsValidator` reads the form with
  `SudoSettings`.
- A save needs the revision that the page read, and a risky change needs a confirmation.
- The file `karaf/etc/org.jahia.community.sudo.cfg` stays the source of truth. A save goes through
  the ConfigurationAdmin and keeps what the module does not know.
- A key that the file writes with a placeholder stays as the file writes it.
- The mail and the audit never cut a value or a list without saying so. A failure of the mail never
  blocks a save, and it leaves an audit line.
- The audit log names the changed keys, never their values.
- A default `.cfg` file starts with the line `# default configuration - won't be overridden`.

## Conventions for tests

- The unit tests use JUnit 4 and Mockito.
- Write the test first, and see it fail.
- The front-end tests use Vitest, and they sit next to the code, in `*.test.js` and `*.test.jsx`.
- A behaviour that a user sees gets a Cypress spec in `tests/cypress/e2e/`.
- Each spec uses at least one account that is not root and not a privileged user.
- Run `ci.build.sh` again after each change of the module or of a file in `tests/`.

## Never commit

- A `.env` file, in `tests/` or anywhere else.
- A licence, a password, a token or a key.
- The folder `target/` and the folder `tests/results/`.
