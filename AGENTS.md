# Agent guide

Sudo for Jahia is a Jahia module. A signed-in user acts as another account for a limited time, after
a new proof of identity. Read `README.md` first: it holds the behaviour, the configuration and the
limits. This file does not repeat it.

## Layout

The Java sources are in `src/main/java/org/jahia/community/sudo/`.

| Package | Role |
| -- | -- |
| `admin` | The settings API: `SettingsAdminService` reads and saves the settings. `SettingsValidator` checks a form, and `JcrAccessCheck` checks the permission `adminSudo`. `ConfigChangeTracker`, `ChangeNotifier`, `ChangeMail` and `SettingsSnapshot` follow each change and send its mail. `ClusterChanges` and `UnannouncedChanges` name the author of a change that another node saved. `ConfigChange` holds one change and its origin. |
| `audit` | `SudoAudit` writes each audit event with cleaned, quoted values. `AuditList` holds a list that is already written, and `Silenced` adds the count of lines left out. `SafeText` names the characters that the audit and the mail replace. `SecurityEvents` posts the main facts on the OSGi event bus, for a SIEM. |
| `cluster` | The messages between the nodes of a cluster. `SudoCluster` sends and receives them on the cluster topic of Jahia. `ClusterMessage`, `MessageKind`, `EpochReason` and `MessageFields` define and validate them. `IgnoredMessages` limits the audit of the messages that the module ignores. `ClusterRole` tells the node and the processing node. |
| `command` | The Karaf commands `sudo:status` and `sudo:revoke-all`. |
| `config` | `SudoSettings` reads the configuration and gathers the warnings, which `IssueCode` names. `FilePlaceholders` finds the placeholders that the file writes, and audits a file that it cannot read. `KarafDataFile` keeps a small file in the data directory of Karaf. |
| `elevation` | `ElevationService` grants, resolves and ends an elevation. `Elevation` is the text in the HTTP session, with its revision, epoch and random identifier. `Revocation` holds the epoch of the node, the elevations that ended one by one (`EndedElevations`) and the recent grants of each user (`GrantLedger`). `RevocationStore` keeps them in a file, which `Revocation` writes outside its lock. `ClusterElevations` applies the messages of the other nodes. |
| `filter` | `SudoFilter` switches the identity. `ShiroSessionFilter` clears the Shiro login. |
| `graphql` | The field `sudo` of the query type and of the mutation type: the elevation, `targets`, `settings` and `saveSettings`. The `Gql*` classes are the types of the settings API. |
| `policy` | The rules that name who may act as which target account. |
| `proof` | The verifiers of the `password` proof and of the `totp` proof. |
| `rootlogin` | The rules of the direct login of root, and the address of a client. |
| `throttle` | `AttemptLimiter` counts the proof attempts, with the failures that other nodes tell. |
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
- `tests/` holds the end-to-end tests: Cypress, in a Docker stack. `tests/docker-compose.cluster.yml`
  starts a cluster of two nodes, and the specs of the cluster are in `tests/cypress/cluster/`.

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

The cluster suite uses the same image and the same licence. It starts two Jahia nodes, so run it
alone:

```bash
cd tests
bash ci.build.sh
bash ci.startup.cluster.sh
source ./set-env.cluster.sh && docker compose down --volumes
```

`ci.startup.cluster.sh` runs the specs in phases, and it restarts or stops a node between two
phases. It writes the reports to `tests/results/cluster/<date and time>/<phase>`.

## Invariants

A change must keep each of these rules.

- The elevation state lives in the HTTP session only. The module writes no state in the JCR. It keeps
  two small files in the data directory of Karaf: `revocation.properties` and
  `last-settings.properties`.
- The HTTP session always holds the real user, never the target account.
- Every request checks the elevation again, and also the rule.
- Nothing keeps the target identity beyond one request.
- For this reason the Shiro login of the access check is removed from the HTTP session.
- For this reason a WebSocket handshake is not elevated.
- A proof is always about the real user. The module looks for a rule before it checks a proof.
- A request that brings its own credentials is never elevated.
- Every refusal and every grant goes through `SudoAudit`, with cleaned values. `SudoAudit` writes a
  value bare only when it is not empty and it is not `-`. Each character of it is printable ASCII
  (U+0021 to U+007E), and it is not `=`, `"`, `\`, `(` or `)`. In a list, `,`, `[` and `]` are excluded too.
  It quotes any other value, with a backslash before `\` and `"`: a non-ASCII name is quoted, and the
  text `-` is written `"-"`. This is what keeps a blank-looking letter or a lookalike of `=` from faking
  a field. A caller cannot skip this. A module-built text
  with spaces or `=` is never one value: write separate `{}` fields, with the key in the format. Use
  `SudoAudit.list` for a list: its result is not quoted again. Use `SudoAudit.cleanText` outside an
  audit line.
- `SecurityEvents` never gets a proof or the value of a setting. An event that a client can repeat at
  will has a limit, and one node of a cluster posts each fact. A new event type goes into the table of
  the README.
- The audit never cuts a value without saying so: a value over 200 characters ends with `(+N)`, after
  the closing quote when it is quoted. The lines `REQUEST`, `ACCESS_CHECK`, `WEBSOCKET_NOT_ELEVATED` and
  `ROOT_LOGIN_REFUSED` have the raw `uri` and the `mapped-path`, which `RequestPaths` builds. The key `path` always means the JCR path of a user. A list that `SudoAudit.list` writes holds each item whole or counts it in `(+N more)`.
- The audit writes at most 10 refusals a minute for requests with no signed-in user. The next line adds
  `silenced`. The refusal of a signed-in user is always written.
- The audit log never holds a proof.
- The rules of the root login apply in the valve and in the servlet filter.
- A value that the module cannot use never gives more access. A value with a placeholder `${` is
  such a value. An empty value of a key that is in the configuration is such a value too. Only a
  key that is not there takes its default. This rule must not depend on a second read of the file.
- A number that the module cannot use takes its strictest value: the shortest duration, the fewest
  attempts, the longest window and the oldest minimum age.
- A save of the page writes no empty value. A field that the user empties removes its key.
- A save never turns a value that the module refuses into its default. A key that the file holds
  with an empty value stays, and the save is refused. This lasts until the user gives a value,
  removes its rule or names the key in `removeKeys`.
- A save removes only a key that the page shows. The page always writes the target and the proofs
  of a rule: an empty field never means `root` or `password`.
- A name or a target account holds no character of the Unicode categories Cc, Cf, Zl and Zp. The
  audit and the mail replace these characters through `SafeText`.
- The settings API checks the permission `adminSudo` before it reads the configuration, and before
  it reads the arguments of a save. A `null` item or a list of more than 1000 items is `INVALID` for
  a user with the permission. A user without it gets `Access denied`.
- A field that a request of the settings API omits keeps its stored value. A removal is explicit.
- A refusal of the settings API reveals nothing: the answer is `Access denied`.
- The page and the file use the same validation: `SettingsValidator` reads the form with
  `SudoSettings`.
- A save needs the revision that the page read, and a risky change needs a confirmation. A change of
  the address that the allowed addresses of root are compared with is a risky change. Compare the
  address that `ClientAddressSource` reads before and after the save, never the text of the keys.
- The file `karaf/etc/org.jahia.community.sudo.cfg` stays the source of truth. A save goes through
  the ConfigurationAdmin and keeps what the module does not know.
- A key that the file writes with a placeholder stays as the file writes it.
- The mail and the audit never cut a value or a list without saying so. A failure of the mail never
  blocks a save, and it leaves an audit line.
- The audit log names the changed keys, never their values.
- A default `.cfg` file starts with the line `# default configuration - won't be overridden`.
- An elevation carries the revision of the settings and the revocation epoch. A node honours it only
  when the revision equals its own and the epoch is not older than its own.
- An elevation carries a random identifier of 128 bits. The module can end one elevation before its
  expiry, for a reason that a later request may not see again. Every node then remembers the
  identifier until the expiry. A node refuses the record if a write of the session brings it back. A
  full list moves the epoch: the list never forgets an end.
- A user gets 10 grants at most on each node in the duration of an elevation plus 120 seconds, also
  across a restart. Each node checks the budget before the other nodes hear the grant, so the bound
  is for each node. One user adds at most 10 ends to the list for each node. With N nodes, a full list
  needs at least 4096 / (10 × N) users, rounded up. This is 410 users on a single server, and 205
  users with 2 nodes.
  The direct login of root has no budget. Only a revocation gives the budgets back.
- The state file and the messages name a user of the budget by the SHA-256 digest of its path. Every
  line that `RevocationStore` writes, and every field of every message, reads back whole. A message
  that would pass 2048 characters is not built, and never cut.
- A request never waits for a write of the file of revocation state. No file is written under the
  lock of `Revocation`.
- State that the module cannot read ends every elevation. This covers a missing file, a file that is
  not valid and a Karaf with no data directory. It also covers an epoch more than one day in the
  future. A state that the module cannot write is removed, and `sudo:revoke-all` fails.
- A cluster message never grants, extends or unlocks anything. It ends elevations, counts a failed
  proof, counts a grant, names the author of a change or acknowledges a revocation. A revocation
  also gives the budgets of grants back, on each node whose epoch it moves.
- A node of a cluster that cannot hear the revocations of the other nodes grants and honours no
  elevation. This holds from its start until another node answered, while it cannot listen, and
  while its messages fail. Messages that fail for 15 seconds make the node unavailable. With
  `rootLogin = deny` and no key `rootLogin.allowedIps`, an unavailable node then ignores deny, so
  root is never locked out. With the key, even empty or with addresses that the module refuses,
  deny is kept. `RootLoginSettings.namesAllowedIps` is the only test of this. The audit line names
  the case.
- What the messages of other nodes cost a node is bounded: audit lines, writes of the state file and
  answers.
- A cluster message is input: validate it, bound it and clean it before any component reads it. A
  message that is not valid is ignored, with an audit line at most once a minute.
- On a single server, the module sends no message and writes no line about the cluster. A node of a
  cluster writes `ENDED_NOT_ANNOUNCED` for each end that did not leave, also with no connection to the
  topic (`isClusterOn`, not `isActive`).
- `GRANT_NOT_STORABLE` names both paths: `path` of the user and `target-path` of the target account.
- A valid proof is never sent to the other nodes. A failed proof counts on every node, and it never
  blocks root.
- Only the processing node sends the mail about a change. A single server is its own processing node.
- The first file of a fresh installation is the start of the module, not a change: it writes no
  `SETTINGS_CHANGED` and sends no mail. This holds only for a module that started with no key of its own
  and with no snapshot. No snapshot means a missing `last-settings.properties`, a file that cannot be
  read, or a Karaf with no data directory. A readable snapshot means that the first file is a change. Every later change is reported, also the
  removal of the file.
- A caller who is not signed in gets `NOT_SESSION_AUTHENTICATED` before any other refusal, also when the
  module is disabled.
- A rule that names a group trusts whoever manages the group, and the module writes no audit line when a
  membership changes. Say so wherever the docs describe such a rule.

## Conventions for tests

- The unit tests use JUnit 4 and Mockito.
- Write the test first, and see it fail.
- The front-end tests use Vitest, and they sit next to the code, in `*.test.js` and `*.test.jsx`.
- A behaviour that a user sees gets a Cypress spec in `tests/cypress/e2e/`.
- Each spec uses at least one account that is not root and not a privileged user.
- A behaviour that needs two nodes gets a spec in `tests/cypress/cluster/`. The cluster suite does not
  cover a restart of a node with an elevation, so cover that in a unit test.
- Run `ci.build.sh` again after each change of the module or of a file in `tests/`.

## Never commit

- A `.env` file, in `tests/` or anywhere else.
- A licence, a password, a token or a key.
- The folder `target/` and the folder `tests/results/`.
