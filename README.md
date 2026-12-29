# Sudo for Jahia

Sudo for Jahia is a Jahia module that lets a signed-in user act as another account for a limited
time. The user must first prove their identity again.

With this module, you can do these things:

- Give administration rights to named users or groups, and keep the password of the root account
  secret.
- Limit each use of those rights to a fixed time, which is 15 minutes by default.
- Record each elevation and each elevated request in an audit log, with the name of the real user.
- Refuse the direct login of the root account, so that a user reaches root through an elevation
  only.
- Start and end an elevation from an entry in the navigation bar of Jahia.
- Edit the settings of the module in the server administration, and tell the administrator by mail
  when they change.

Build the module with a JDK 17 or later. The Java bytecode stays at Java 11:

```bash
JAVA_HOME=/path/to/jdk-17 mvn clean install
```

The build also builds the front end. See [Build](#build).

## Status

The version is `1.0.2-SNAPSHOT`. The module has unit tests and front-end tests. It also has
end-to-end tests in Docker, for one Jahia server and for a cluster of two nodes.

The module has an entry in the navigation bar, a settings page in the server administration, and a
mail about each change of the configuration. It protects the GraphQL API, the system tools and the
WebSockets of Jahia. It works in a Jahia cluster: see [Cluster](#cluster). The end-to-end tests of
one server passed on Jahia 8.2.3.0 and on Jahia 8.2.4.0-SNAPSHOT. See [Tests](#tests).

The SonarQube analysis of the module passes the Quality Gate, with no open issue. It reports one
security hotspot, on the constant that holds the name of the proof type `password`. The hotspot was
reviewed: the value is the name of a type of proof, not a secret. Do not install the module on a
production server before these steps are done:

- a test of a cluster with more than two nodes and a real load balancer,
- a test behind a reverse proxy,
- a test on Jahia 8.2.3.1 to 8.2.3.7,
- for the `totp` proof, a release of the MFA modules that provides the service `MfaStepUpVerifier`,
- a test of the `totp` proof on a Jahia server,
- a check of the user interface with a screen reader,
- a security audit,
- a release version.

The module is a community module, so it has no Jahia module signature.

## Requirements

- Jahia 8.2.3.0 or later.
- The module `graphql-dxm-provider`.
- For the `totp` proof only: the MFA modules `mfa-factors-extensions` and `mfa-factors-totp`, in
  version 0.5.0 or later. The build of this module uses
  `org.jahia.community:mfa-factors-extensions:0.5.0`, with the scope `provided`. The module imports
  the package `org.jahia.modules.upa.mfa.extensions` from version 0.5, so an earlier version of the
  MFA modules gives no `totp` proof.
- For the mail about a change: the mail settings of Jahia, with the mail service switched on.
- In a cluster: the replication of the configuration by Jahia, and clocks that are synchronized. See
  [Cluster](#cluster).
- To build the module: a JDK 17 or later, and network access. See [Build](#build).

## Terms

- **Elevation**: the time during which the requests of an HTTP session run as another account.
- **Real user**: the user that signed in.
- **Target account**: the account that the real user acts as during an elevation.
- **Proof**: what the real user gives to prove their identity again.
- **Rule**: one entry of the configuration that names who may act as which target account.
- **Revision**: a hash of the values that the module reads. Every node computes the same revision
  from the same settings. The settings page sends it back with a save. On one node, a save then never
  overwrites a change that the page did not show. A cluster adds a limit: see [Limits](#limits).
- **Revocation epoch**: a number that each node keeps. A revocation or a change of the settings moves
  it forward, and an elevation that carries an older epoch ends.
- **Processing node**: the node of a cluster that Jahia names for the background work. It is the
  only node that sends the mail about a change. A single server is its own processing node.

## How an elevation works

1. A user signs in to Jahia as usual.
2. The user gives a proof in the dialog of the navigation bar, or calls the GraphQL mutation
   `sudo.elevate`.
3. The module looks for a rule that lets this user act as the target account with this type of proof.
4. The module checks the proof. The proof is always about the real user, never about the target
   account.
5. The module stores the elevation in the HTTP session of the user.
6. During the elevation, each request of this HTTP session runs as the target account. The
   exception is a request that asks to upgrade to a WebSocket. This request runs as the real user.
7. The elevation ends at its time limit. Activity does not extend it.

An elevation also ends in each of these cases:

- The user calls the GraphQL mutation `sudo.drop`.
- The user signs out, or the HTTP session ends.
- An operator changes the configuration of the module, from the file or from the settings page.
- An operator runs the Karaf command `sudo:revoke-all`.
- The module starts, and the settings changed while it was stopped.
- The module starts, and it cannot read its saved state. See
  [Restart of the module](#restart-of-the-module).
- The real user does not match the rule any more, for example after a removal from a group.
- The account of the real user or the target account is locked or deleted.

The module writes nothing in the JCR for an elevation. The elevation is one attribute of the HTTP
session, and the HTTP session always holds the real user. The attribute is a plain text, so it stays
readable on every node of a cluster. A servlet filter, `SudoFilter`, changes
the identity of each request after the session filter of the Jahia core. The same servlet filter
restores the real user at the end of the request.

A second servlet filter, `SudoShiroSessionFilter`, runs before the Shiro filter of the core, which
guards the system tools. Up to Jahia 8.2.3.7, Shiro keeps the login of its access check in the HTTP
session. The module removes this login before and after each request. The system tools then follow
the elevation on every request. They also follow the rules of the root login. The core does the
same by itself from Jahia 8.2.3.8.

On Jahia 8.2.3.8 and later, the filter finds nothing to remove. The filter does not read the
configuration, so it also runs when `enabled` is `false`. It only removes a login that Shiro
stored, and it never creates an HTTP session.

A request that asks to upgrade to a WebSocket is never elevated. The request has an `Upgrade`
header with the token `websocket`.

Jahia keeps the user of the handshake for the life of the socket,
and no later request passes through the module. The handshake therefore runs as the real user, so
a socket, for example the GraphQL endpoint `/modules/graphqlws`, never holds the target account. The
user interface of Jahia keeps working during an elevation. The rules of the root login still apply
to the handshake. During an elevation, a GraphQL subscription shows the view of the real user.

From Jahia 8.2.4, a user outside the group `privileged` gets no GraphQL socket at all. This is true
with or without an elevation. The server closes the socket with the code 1008.

Jahia chooses the API access of a request before this servlet filter, for the real user. The
servlet filter makes Jahia choose it again for the target account. A user who is not a privileged
user therefore gets the GraphQL API of the target account during an elevation.

### Restart of the module

A restart of the module or of the node keeps each elevation that is still valid. The module keeps its
revocation state in the file `karaf/data/jahia-sudo/revocation.properties`. The state holds the
revocation epoch and the revision of the settings that the module read last. It also holds the
elevations that the module ended one by one, until they expire. See
[An elevation that ends alone](#an-elevation-that-ends-alone).

The state also holds the recent grants of each user, so a restart does not give a user the budget
back. See [Budget of grants](#budget-of-grants). The file is outside the JCR, outside `karaf/etc` and
outside the data of the bundle, so an upgrade of the module keeps it.

A request never waits for this file. The module writes it outside the lock that the requests take.
A revocation and a change of the settings are in the file before the command or the save ends. A
thread of the module writes the other changes one second later at most. These are an end of one
elevation, an epoch of another node and a grant.

Many changes in one second give one write. When the module stops, it writes what waits.

A crash of the node within this second loses these changes from the file of this node:

- In a cluster, the other nodes still hold the identifier of an ended elevation: they got the
  message `ended` at the time of the end. They send it back to the node after its start, with the
  answer to its question and with their timer. See
  [An elevation that ends alone](#an-elevation-that-ends-alone). The node can lose the grants of the
  last second for its own count, and the other nodes keep them.
- On a single server, the elevation lives in the HTTP session, in the memory of Tomcat. Jahia keeps
  no session across a restart of Tomcat: its web application sets `<Manager pathname="" />`. A crash
  therefore ends the HTTP session, with its elevation, and an ended elevation that the file lost
  cannot come back. A server can keep its sessions in a store. On such a server, only the epoch
  is sure to be in the file, because a revocation never waits.

A restart ends every elevation in these cases:

- The settings changed while the module was stopped. The revision differs from the saved one.
- The module cannot read its state. A doubt ends an elevation. This happens at the first start, on a
  new node, and after someone emptied the Karaf data directory. It also happens when the file is not
  valid, and when Karaf names no data directory. The module writes a warning in the log.

- The file holds an epoch that is not a number, or an epoch more than one day ahead of the clock of
  the node. The largest number is such an epoch. The module treats the file as one that it cannot
  read: every elevation ends, and the epoch starts again at the time of the start.

An upgrade from the earlier format of an elevation ends the elevations once, because the module does
not read the earlier format.

If the module cannot write the file, it writes the audit line `REVOCATION_STATE_FAILED`, and
`sudo:revoke-all` fails with an error. The module then removes the old file, so that the next start
ends every elevation instead of reading an older epoch. The audit line says which case applies:
`next-start=ends-every-elevation` when the old file is gone, `next-start=may-miss-this-change` when
the module cannot remove it either. See [Audit log](#audit-log).

Someone who can write in the Karaf data directory can put back an older copy of the file. The next
start then reads an older epoch, and can honour an elevation that a revocation ended, until the
elevation expires. This is within what such a person can already do: they can also change the
configuration and the code of the server.

## Configuration

The configuration file is `karaf/etc/org.jahia.community.sudo.cfg`. It stays the source of truth.
Jahia applies a change of this file at once, with no restart, and the change ends every elevation.
An administrator can also edit the settings on [a page of the server administration](#settings-page).

| Key | Default | Meaning |
| -- | -- | -- |
| `enabled` | `true` | The value `false` switches the module off. Users stay signed in as themselves. |
| `elevation.durationSeconds` | `900` | An elevation lasts this number of seconds, from 30 to 3600. |
| `elevation.maxAttempts` | `3` | A user may try this number of proofs in one window, from 1 to 10. |
| `elevation.attemptWindowSeconds` | `600` | The window lasts this number of seconds, from 60 to 86400. |
| `proof.factorMinAgeSeconds` | `86400` | The `totp` proof accepts an authenticator that is at least this number of seconds old, from 0 to 2592000. |
| `rule.<id>.users` | none | The rule names these users, separated by commas. |
| `rule.<id>.groups` | none | The rule names the members of these groups, separated by commas. |
| `rule.<id>.target` | `root` | The rule gives access to this target account. |
| `rule.<id>.proofs` | `password` | The rule accepts these types of proof, separated by commas. |
| `rootLogin` | `allow` | The value `deny` refuses the direct login of the root account. |
| `rootLogin.allowedIps` | none | Root may still sign in directly from these addresses when `rootLogin` is `deny`. |
| `rootLogin.clientIpHeader` | none | The name of the header in which a reverse proxy writes the address of the client. |
| `rootLogin.clientIpPosition` | `last` | The place of the address in this header: `first`, `last`, or a number counted from the end. |
| `rootLogin.trustContainerAddress` | `false` | The value `true` accepts the address that Tomcat gives for a request that its `RemoteIpValve` marked. |
| `notification.configChange` | `true` | The value `true` sends a mail to the administrator when the configuration changes. See [Notification of a change](#notification-of-a-change). |

A value that the module cannot use never gives more access. A number that the module cannot use is
empty, is not a number, or is out of range. Such a number becomes its strictest value:

- the shortest elevation, 30 seconds;
- the fewest proofs, 1;
- the longest window, 86400 seconds;
- the oldest authenticator, 2592000 seconds.

A rule that is not valid is left out. The module writes one warning in the log for each such value,
and the Karaf command `sudo:status` and the settings page show the same warnings.

The default of the table applies to a key that is not in the file. A key that is in the file with an
empty value is a value that the module cannot use. To use the default, leave the key out. An empty
value has the same effect as a wrong value of the same key:

- An empty `rule.<id>.target` or `rule.<id>.proofs` skips the rule. It never means root or
  `password`.
- An empty `rule.<id>.users` or `rule.<id>.groups` adds nobody to the rule.
- An empty `rootLogin` lets root sign in directly, as for any mode that the module cannot read. This
  keeps a mistake from locking root out.
- An empty `rootLogin.allowedIps` allows no address.
- An empty `rootLogin.clientIpHeader`, or an empty `rootLogin.clientIpPosition` with a header, makes
  the address of each client unknown. Under `deny`, root is then refused from every address.
- An empty `enabled` switches the module off, an empty number takes its strictest value, an empty
  `rootLogin.trustContainerAddress` is `false`, and an empty `notification.configChange` is `true`.

A value that holds `${` is a placeholder for Felix FileInstall, which resolves it when it reads the
file. An unknown variable then becomes an empty value, which the module refuses as described above.
The module also reads the file again to find the placeholder and to name it in the warning:

- A key with a value that holds `${` is not used, and the module writes a warning.
- An entry of a list that holds `${` is ignored.
- A rule with a target that holds `${` is skipped.
- The settings page refuses a value that holds `${`.

If the module cannot read the file again, the empty value stays, and the module still refuses it.
The audit log then shows the line `CONFIG_FILE_UNREADABLE`.

A user name, a group name and a target account cannot hold `|`. They cannot hold a character of one of
these four Unicode categories either:

- `Cc`: the control characters.
- `Cf`: the format characters. They include the characters that change the direction of the text
  and the soft hyphen (U+00AD). They also include the zero-width space (U+200B), the zero-width
  joiners (U+200C and U+200D), the word joiner (U+2060) and the byte order mark (U+FEFF).
- `Zl`: the line separator (U+2028).
- `Zp`: the paragraph separator (U+2029).

Such a name is refused as a name that holds characters that are not allowed. The module does not
refuse other characters that look empty or look like another character. Examples are the space
U+00A0, the Hangul filler U+3164 and a letter of another script. The audit log and the mail replace
the four categories, and also each half of a surrogate pair. The categories come from the Unicode
data of the JVM, so two JVMs of different versions can class a recent character in a different way.

A key that the file writes with a placeholder that resolves to a value is used. A save of the
settings page keeps such a key as it is, and the page cannot change it. Change it in the file.

The module counts each proof that it checks. After `elevation.maxAttempts` attempts, the module
refuses each elevation of this user until the window ends. A valid proof clears the count. The
module never locks an account. In a cluster, a wrong proof on one node counts on every node. See
[Failed proofs](#failed-proofs).

### Rules

Without a rule, nobody can start an elevation.

- `<id>` is a name that you choose. It holds letters, digits, `-` and `_`.
- In `users`, a name such as `alice` means the global user of that name. A JCR path such as
  `/sites/acme/users/bob` means the user at that path.
- In `groups`, `sudoers` means a global group, and `editors:acme` means the group `editors` of the
  site `acme`.
- The module ignores the groups `guest`, `users` and `site-users`, because these groups hold every
  user.

A rule that names a group gives its target account to whoever manages that group. A site
administrator manages the groups of a site. A rule with `editors:acme` therefore gives its target
account to each person that a site administrator of `acme` adds to the group `editors`. The module writes no
audit line when the members of a group change, so its log does not show such a change. Name a group
in a rule only when each person who manages it may also act as the target account. Review the members
of such a group often.

The members of the global group `sudoers` may act as root with their own password:

```properties
rule.admins.groups = sudoers
```

The user `alice` may act as the account `deployer` with a one-time code:

```properties
rule.deploy.users = alice
rule.deploy.target = deployer
rule.deploy.proofs = totp
```

## Proofs

| Proof | What the user gives | Limits |
| -- | -- | -- |
| `password` | The user gives their own Jahia password. | A user that has no password in Jahia cannot use this proof. |
| `totp` | The user gives a 6-digit code from their authenticator application. | The user must be a global user with a TOTP factor in the MFA modules. |

The `password` proof writes nothing in the JCR.

The `password` proof needs the Jahia setting `jahia.user.passwordUpdate.currentPasswordRequired`
at its default value, `true`. With the value `false`, a user can set a new password without the
current password. A person who holds the HTTP session of a user could then choose the password. In
this case, the module refuses the `password` proof for every user and writes a warning in the log.

The `totp` proof needs the MFA modules. The MFA modules check the code and record it as used, so
each accepted code costs one write in the JCR. The MFA modules also count the wrong codes in the
JCR. This count allows 5 wrong codes in 10 minutes for each user, and the TOTP management operations
of the MFA modules use the same count. The `totp` proof refuses a backup code.

### Age of an authenticator

In the MFA modules, a signed-in user who has no authenticator can enroll one with no other proof
than the HTTP session. A person who holds the HTTP session of a user can therefore enroll an
authenticator of their own. For this reason, the `totp` proof accepts an authenticator only when
both conditions are true:

- The user enrolled the authenticator before the current HTTP session started.
- The user enrolled the authenticator at least `proof.factorMinAgeSeconds` seconds ago. The default
  is one day.

A user who enrolls an authenticator must wait for this time, and then sign in again, before the
`totp` proof accepts it. The module answers `PROOF_FAILED` until then, and the log of the MFA
modules gives the reason.

The MFA modules record the date of an enrollment in the same version that provides
`MfaStepUpVerifier`. An authenticator that has no date counts as old enough.

The value `0` keeps the first condition only. Some users can open a new HTTP session without
their password, for example with a remember-me cookie, a token or single sign-on. A person who
holds such a means passes the first condition. Keep a value above `0` where users have such a
means.

The two conditions delay the misuse of an HTTP session. An authenticator that another person
enrolled earlier still passes them, so the `totp` proof is weaker than the `password` proof. Use
the `totp` proof for users who have no password in Jahia.

## User interface

The module adds an entry to the navigation bar of Jahia. The entry is in the profile group, after
the profile entry. Its texts are in English and in French.

The entry shows to a user in one of these two cases:

- A rule names the user, with at least one proof that the server can check now.
- The session of the user is elevated.

In each other case, the entry shows nothing. It also shows nothing while the state is unknown, or
when the server does not answer. A failure of the entry stays inside the entry, so the rest of the
navigation bar keeps working.

To start an elevation, the user opens the entry. The dialog lists the data of the GraphQL field
`sudo.targets`:

- The user chooses the account to act as, if the rules name more than one.
- The user chooses the type of proof, if the rules accept more than one.
- The user gives the proof and starts the elevation. The dialog says that the page reloads at the
  start. A wrong proof keeps the dialog open, shows the reason and empties the field.
- The dialog never offers a proof that the server cannot check, for example `totp` without the MFA
  modules.

During an elevation, the entry shows the target account and the minutes that are left. The count
changes once a minute. The dialog of the entry shows the real user, the target account and the time
left. A button ends the elevation. In the last minute, a notice tells the user that the page reloads
soon, and that the user must save their work.

The page reloads when an elevation starts, when it ends, and when its time is over. The reload
builds the whole interface again for the account that the session now acts as. During an elevation,
the header of the page can still show the real user, because Jahia builds it from the HTTP session.

The texts are in `src/main/resources/javascript/locales`, one file for each language. Each plural
text has the keys `key_one` and `key_other` of i18next v4, and the key `key_plural` of i18next v3.

The interface was checked with automated tests and with measurements. A person has not checked it
with a screen reader.

## Settings page

An administrator edits the settings on a page of the server administration. The menu path is
Administration > Server > Users and Roles > Sudo. The address is
`/jahia/administration/jahia-sudo-settings`. The user needs the permission
[`adminSudo`](#permission-adminsudo).

The page edits every key of the configuration: the general settings, the rules, the direct login of
root and the mail about a change. The page shows the settings as the configuration holds them, and
the warnings of the module. A value that the module refuses shows on its field as an error when the
page opens, with the words of the module. The page never shows another value instead: an empty
target stays empty, and a mode or a number that the module cannot read shows empty.

Each rule names its target and its proofs. A new rule starts with `root` and `password`, written in
its fields. A rule can have no `target` key or no `proofs` key in the file. The module then uses
these defaults, and the page shows them.

The buttons "Save the settings" and "Undo my changes" are in the header of the page. The Enter key in a field saves too. The fields are frozen while a save runs.

A save works in this order:

1. The module checks the permission `adminSudo`.
2. The module compares the revision that the page read with the revision of the configuration now. If
   they differ, the save ends with the status `CONFLICT`, and nothing is written. The page then
   offers to load the settings again.
3. The module checks the values with the code that reads the file. The page therefore refuses each
   value that the module would ignore or replace, such as an allowed address that the module cannot
   read. It shows the error on the field. A value may hold 2000 characters at most.
4. The module asks for a confirmation of a risky change. The page shows a dialog for each one:
   - `rootLogin = deny`, when the configuration does not deny root yet.
   - No rule, when the configuration holds a rule now.
   - Another address for the allowed addresses of root. Root is denied with allowed addresses, and
     the save changes the address that the module compares with them. This address is the network
     peer, an address of a header at its place, or the address that the container gives. The module
     compares the address that it reads before the save with the one that it reads after it, not
     the text of the keys. A header name in another case, or `1` instead of `last`, is the same
     address. The removal of a key counts, and so does a value typed over a value that the module
     cannot use. The dialog names the address that the module compares after the save.
5. The module refuses a save that would turn a value that the module refuses into its default. The
   file can hold a key with an empty value, for example `rule.ops.target =`. The module refuses
   such a value, and the page shows it as an empty field with the error `EMPTY_IN_FILE`. A save of
   any field then ends with the status `INVALID` and leaves the file as it is, until the user does
   one of these:
   - gives the field a value, for example `root` for a target;
   - removes the rule that holds the key;
   - for a list or for the header of the client address, checks the box "Remove the key from the
     file". The module then uses the default of the key. The mail and the audit name the removed key.
6. The module writes the configuration. It writes the target and the proofs of a new rule as the
   page gives them. The module adds no other key whose value is its default. It writes no empty
   value: a field that the user empties removes its key, so the module uses the default. A rule that the page
   removed loses its keys. The module removes only a key that the page shows: a key that the module
   does not know stays.
7. The module waits at most 5 seconds until it has read the new configuration, then it answers.

A save ends every elevation, also the elevation of the user who saves. The page says so. If the
account of the user cannot open the page without the elevation, the user must elevate again.

The file `karaf/etc/org.jahia.community.sudo.cfg` stays the source of truth. A save goes through the
ConfigurationAdmin of OSGi, and Felix FileInstall writes the file. The file keeps its first line and
its comments. The page reads the configuration again each time it loads.

If no file of `karaf/etc` holds the configuration, Karaf alone keeps a change from the page. Karaf
can lose this change when the module is installed again. The page and the command `sudo:status` show
a warning in this case.

The page asks for a confirmation before the user leaves it with unsaved changes.

In a cluster, the revision is the same on every node. A save on one node is visible on the other
nodes, because Jahia replicates the configuration. The replication rewrites the file of each node.
A save ends every elevation on every node. See [Cluster](#cluster).

## Permission adminSudo

The permission `adminSudo` opens the settings page and the GraphQL fields `sudo.settings` and
`sudo.saveSettings`. The file `src/main/import/permissions.xml` declares it at the top level, and
the module attaches it to no role. Whoever saves the settings can add a rule for themselves, so
this permission is as strong as root.

These users have the permission:

- The root account.
- The members of the server group `administrators`. Jahia grants them every permission, so they are
  already equal to root.
- A user whose role holds the permission. An operator adds it to a role.

A user with only the role `server-administrator` does not have the permission. A request that an
elevation runs as root has it too.

To open the page in the interface, a user also needs the permission `administrationAccess`. Jahia
opens its administration only to the members of the group `privileged`. The server checks the
permission `adminSudo` again at each read and each save.

Anyone who can edit the roles, or the group `administrators`, can get this permission. Treat these
rights as root.

Jahia imports `permissions.xml` once for each version of a module. Change the version of the module
when this file changes.

## Notification of a change

The key `notification.configChange` is `true` by default. When a change of the configuration is
effective, the module sends one plain-text mail. It uses the mail service of Jahia:

- The recipient is the administrator address of the mail settings of Jahia, and the sender is the
  sender address of the same settings. From Jahia 8.2.4, the mail-service module applies its own
  addresses.
- The mail service of Jahia must be switched on.

The module sends a mail in each of these cases:

- A user saves a change on the settings page.
- Someone changes the file. The module cannot know who, so the mail says that the author is unknown.
  In a cluster, the mail says that the change comes from the file of this node or of another node.
- The module starts, and the configuration differs from the last settings that the module saw. The
  change happened while the module was not running.

The module keeps the last settings that it saw in `karaf/data/jahia-sudo/last-settings.properties`.
Each node keeps its own file. The first start after the installation sends no mail and writes no line
`SETTINGS_CHANGED`.

On a first installation, Jahia can start the module before it installs the file that the module
ships. A module may start with none of its keys and with no snapshot of an earlier run. The module
counts three cases as no snapshot: the file `last-settings.properties` is missing, the file cannot be
read, and Karaf names no data folder. An unreadable file writes `SETTINGS_SNAPSHOT_FAILED`.

With no data folder, the module keeps no snapshot, so each start is such a start. The first file that
holds a key of the module is then the start of the module, and not a change. If the module starts with
none of its keys but with a readable snapshot, the first file is a change, and the module reports it.
Each later change is reported, also the removal of the file and the next file after it. A save of the
settings page that comes first is a save, and the next file is a change.

A change that does not alter a key that the module reads sends no mail.

The mail has a fixed subject: `Jahia: the configuration of the Sudo module changed`. The body holds
these facts:

- The name of the server, and the node of the cluster when a cluster is on.
- The time in UTC, and the origin: the settings page with the name of the user, or the file.
- Each changed key, with its old value and its new value. The mail shows an empty value as
  `(empty)`, and a key that is not in the file as `(not set)`.
- For a list, the entries that the change added and the entries that it removed, 50 at most for each.
- A mark `[cut: N more characters]` on a value that is longer than 2000 characters, and a mark
  `[and N more entries]` on a list that is longer than 50 entries.
- A statement that the change ended every elevation.

The mail replaces each line break, control character and format character of a value with a space.
A value therefore cannot add a line, change the direction of the text, or hide a part of a name.

Changes that come close together share one mail. The module waits 3 seconds after the first change.
When a change turns the notifications off, the module still sends one last mail, and the mail says
so. After that, the module sends no mail.

A failure never blocks a save. If the mail service is off, or a mail cannot leave, the module writes
a warning in the audit log. The command `sudo:status` and the settings page show the state of the
mail. The next change tries again.

The mail is a notification, not a control. It does not stop a change. A person with access to the
server can also switch off the mail service of Jahia, so a missing mail proves nothing.

In a cluster, only the processing node sends the mail. See
[Mail about a change in a cluster](#mail-about-a-change-in-a-cluster).

## Cluster

The module works in a Jahia cluster. It reads from the settings of Jahia whether a cluster is on. On
a single server, the module sends no message to other nodes and writes no line about it.

### Requirements of a cluster

- Jahia replicates the configuration between the nodes. The module relies on it: each node reads its
  own copy of the settings.
- Sticky sessions are the recommended practice. They send the requests of a session to the same node.
- The module `distributed-sessions` replicates the HTTP session. Jahia advises it for production.
  A request of the same session can then reach another node, at a failover at least.
- A new user must reach the JCR of a node before a request names this user on that node. Jahia
  copies a new user to the other nodes in a few seconds. In the test stack, this took 2.5 to 3.7
  seconds. A request that is too early can sign the user out for 600 seconds. See
  [A new user on another node](#a-new-user-on-another-node).
- A new role or a new grant of a role reaches the other nodes after a delay. In the test stack, the
  other node gave the permission `adminSudo` 4 to 8 seconds after the grant. Until then, the settings
  API answers `Access denied` on that node. The audit writes `SETTINGS_READ_REFUSED` for a read, and
  `SETTINGS_SAVE_REFUSED` with the reason `FORBIDDEN` for a save. This delay comes from the Jahia core.
- The clocks of the nodes must be synchronized. An elevation ends at a time that each node compares
  with its own clock. A node ends an elevation that another node granted more than 60 seconds in the
  future of its own clock. The audit line `ENDED` names the difference. A node that is behind by
  less than 60 seconds still extends an elevation by its difference.

### A session on another node

The module `distributed-sessions` 5.0.1 saves a session before the response leaves the node. The
other node reads the session, and an elevation in it, at the next request. The tests measured no
delay.

The module changes the identifier of the session when an elevation starts. The old identifier ends
at once on every node. A request that still sends the old cookie, for example a request in
parallel, runs as guest. The next requests send the new cookie. An end of an elevation keeps the
identifier.

### A new user on another node

This behaviour comes from the Jahia core: it is the same with the module stopped. Jahia keeps the
path of each user in a cache, and it copies each new entry to the other nodes. The copies leave
about once a second.

A node that looks up a user that its JCR does not hold yet caches "no such user" for 600 seconds.
Suppose that a user is created on node A, and that node B looks this user up within about a second.
The two cache entries then cross:

- Node B gets the entry of node A. It knows the user once its JCR holds the user.
- Node A gets the entry "no such user" of node B, and keeps it for 600 seconds.

Until then, node A does not know the user. A session of this user is guest on node A, and the user
cannot sign in there. The session itself stays in the shared store. A call to
`JahiaUserManagerService.clearNonExistingUsersCache()` on node A ends this state, and the session
works again.

A load balancer with sticky sessions sends the requests of one session to one node. Sticky sessions
do not cover every case: another client or a failover can still name the new user on another node.
A flow that creates a user and uses the user at once must keep its requests on the node that created
the user. Such a flow can also wait until the other nodes find the user in their JCR.

### An elevation follows its session

An elevation carries two stamps: the revision of the settings that granted it, and the revocation
epoch that the granting node knew. A node honours the elevation when both conditions are true:

- The revision of the elevation equals the revision of the settings of the node.
- The epoch of the elevation is not older than the epoch of the node.

The nodes keep the highest epoch that they hear of, so a node never compares an elevation with the
clock of another node. Two values depend on the clocks: the expiry time, and the minimum age of a `totp` proof. The module
compares the date of enrollment that the MFA modules wrote with the clock of the node that checks the
proof. See [Age of an authenticator](#age-of-an-authenticator).

### An elevation that ends alone

The module `distributed-sessions` writes each changed attribute of a session, and the last write of an
attribute wins. A request can read the session before the user ends the elevation on another node,
and write the session after it. The module therefore does not trust the absence of the elevation in
the session.

Each elevation has its own random identifier of 128 bits. When the module ends one elevation before
its expiry, the node remembers this identifier and tells the other nodes. This covers these ends:

- The user calls `sudo.drop`.
- The real user does not match the rule any more, or the real user or the target account is locked or
  gone.
- Another user signs in to the HTTP session, or root signs in.
- The elevation was granted more than 60 seconds in the future of the clock of the node.

Each node refuses a remembered elevation until its expiry, plus 60 seconds. If a later write of the
session brings the elevation back, the node removes it again, and writes the audit line
`ENDED_ELEVATION_REFUSED` once. A request that read the session before the end gets the same
refusal. An elevation that expired or that a revocation ended needs no list:
its expiry, its epoch and its revision refuse it again.

A node remembers 4096 such elevations at most. When the list is full, the node does not forget an
elevation. It moves its epoch instead, which ends every elevation on every node. It then writes the
audit line `ENDED_LIST_FULL`, and the other nodes write `ELEVATIONS_ENDED` with the reason
`list_full`.

A node that missed the message learns the end later. A node sends its 20 newest ended elevations with
its epoch at its start. It does the same as the answer to a node that asks for its epoch. Every 30 seconds, a
node sends its whole list in turn, 160 ended elevations at a time. A node keeps its list in its file
of revocation state, so a restart of the node keeps it.

### Budget of grants

Each ended elevation comes from one grant. A user who may elevate could fill the list alone, with a
loop that elevates and ends again and again. A full list ends every elevation of every user. So
each real user has a budget of grants:

- A user gets 10 grants at most in a window. The window is the duration of an elevation plus 120
  seconds, 1020 seconds with the default duration of 900 seconds.
- An administrator who elevates, ends and elevates again a few times in a few minutes never meets
  the budget.
- The 11th elevation in the window gets the error `ELEVATION_LIMIT`, and the audit line
  `REFUSED reason=ELEVATION_LIMIT`. The module checks no proof for it, and counts no attempt.
- A proof that fails, or an HTTP session that ends during the grant, gives its grant back.
- In a cluster, each node tells the other nodes each grant, with the message `granted`. Each node
  counts the grants of every node, so a user who goes from node to node meets the same budget.
- Each node checks the budget alone, before the message of a grant arrives on the other nodes. A
  user who holds sessions on several nodes at the same instant can therefore get 10 grants on each
  node. A message that the cluster loses has the same effect. The bound is 10 grants for each node
  in a window.
- The file of revocation state keeps the grants, so a restart does not give the budget back.
- A node counts the grants of 4096 users at most. When the table is full, the user whose last grant
  is the oldest leaves the table first. A node counts 100 messages `granted` of the other nodes in a
  second at most. It ignores the others, and writes the audit line
  `CLUSTER_MESSAGE_IGNORED reason=GRANTED_OVER_BUDGET`.
- The message and the file name a user by the SHA-256 digest of the JCR path, so a path of any
  length fits. The file also keeps the path of a user that this node granted, with `_` for each control
  or format character. The first 200 characters are kept, and a longer path ends with the marker `(+N)`.
A format character outside the basic plane has two units of text and becomes one `_`. The text
before the marker can then hold fewer than 200 characters. The file can hold such a label with a
marker, and the module reads it back.

The command `sudo:revoke-all` gives every user the budget back on the node of the command. Each other
node does the same when the revocation moves its epoch. A node that learns the new epoch another way
first keeps its budgets until the end of their window. Such a node missed the message, or got the
epoch that a node sends every 30 seconds before it. The elevations end on that node too.

An administrator who gets `ELEVATION_LIMIT` waits for the end of the window, or runs
`sudo:revoke-all`, which also ends every elevation. A change of the settings keeps the budgets, and
so do a full list and the epoch that a node sends every 30 seconds:

- A user with the permission `adminSudo` changes the settings on a web page. The command
  `sudo:revoke-all` needs the shell of Karaf, so the power to give a budget back stays there.
- A full list that gave the budgets back would let the users who filled it fill it again at once.

An ended elevation stays in the list until its expiry plus 60 seconds. The clocks of the nodes can
differ by up to 60 seconds more. So the list holds 10 ended elevations of one user for each node at
most. A full list of 4096 elevations therefore needs at least 4096 / (10 × N) users, with N nodes.
Rounded up, this is 410 users on a single server and 205 users with 2 nodes. Each of them needs a
rule and a valid proof.

The direct login of root has no budget: the budget counts elevations only.

When the list is full all the same, the module still ends every elevation instead of forgetting an
end. The audit line `ENDED_LIST_FULL` then names the 3 users with the most recent grants, as
`largest-grants=[<path>:<count>, ...]`. A user that only other nodes granted shows as
`sha256:<first 16 characters of the digest>`. The list writes each item whole. An item that does not
fit in 200 characters is not cut: the list ends with `(+N more)` for the items that it leaves out.

### End of every elevation in a cluster

The command `sudo:revoke-all` ends every elevation of the node, and it tells the other nodes. It also
gives every user the budget of grants back on the node of the command. Another node does the same when
the revocation moves its epoch. See [Budget of grants](#budget-of-grants).

Each change of the settings reaches every node too: Jahia replicates the configuration, and the node that
read the change also sends its epoch. Each node also sends its epoch every 30 seconds. A node that
missed a message therefore learns the revocation within 30 seconds once it hears the others again. A
node that is stopped learns it when it starts: it asks the other nodes for their epoch. Each node
answers a given node once in 10 seconds at most, and 10 nodes in a second at most.

Each node that gets the revocation answers with a small acknowledgement. The command waits 3 seconds
at most for the nodes that this node heard in the last 90 seconds. Jahia does not give the number of
nodes of the cluster, so the command lists the nodes that it knows. It prints:

- On a single server: `Every elevation is ended.`
- In a cluster, when the message left: `Every elevation is ended on this node.` The command then
  names the nodes that acknowledged within 3 seconds. It names the nodes heard in the last 90 seconds
  that did not. A last sentence covers a node that the message did not reach. That node ends its
  elevations within 30 seconds once it hears the other nodes again, or when it starts.
- The command fails with an error when the other nodes could not be told. It ended the elevations of
  this node only, and it asks you to run the command on each node.
- The command also fails with an error when this node could not keep the revocation in its data
  directory. See [Restart of the module](#restart-of-the-module).

A node ends its elevations when it gets the epoch of another node, and it writes one of these audit
lines:

- `REVOKED_ALL via=cluster node=<node>` when an operator ran the command on that node.
- `ELEVATIONS_ENDED via=cluster node=<node> reason=<reason>`. The reason `settings` is for a change of
  the settings. The reason `sync` is for the epoch that a node sends at its start and every 30
  seconds. The reason `list_full` is for a full list of ended elevations.

An epoch that the node already knows writes no line. The node writes 10 such lines a minute at most.
The next line after a pause adds `silenced=<number>`, the number of lines that it did not write.

### A node that cannot hear the others

A node of a cluster honours an elevation only while it can hear the revocations of the other nodes.
It grants and honours no elevation in these cases:

- From its start until another node answered its question. A node alone in its cluster starts after
  35 seconds. This wait is longer than the timer of the other nodes, so a node that misses the
  answers still hears an epoch before it starts.
- When the topic service of the cluster is missing 60 seconds after the start, or goes away.
- When the node cannot listen to the topic.
- When a message cannot leave. The node fails closed at once: it honours no elevation and asks the
  other nodes again every 5 seconds. If the messages still fail after 15 seconds, the node is
  unavailable.
- When `cluster.node.serverId` cannot name the node in a message.

The elevation stays in the session meanwhile: the other nodes honour it, and so does this node once it
hears them again. An elevation that this node refuses gets the error `CLUSTER_UNAVAILABLE`. The node
tries again every 5 seconds.

The audit has one line when this state starts, `CLUSTER_UNAVAILABLE`, and one when it ends,
`CLUSTER_AVAILABLE`. The command `sudo:status` and the settings page show a warning while it lasts.

While the node cannot hear the others, it grants no elevation. What it does with the direct login of
root depends on the configuration. The audit line `CLUSTER_UNAVAILABLE`, the command `sudo:status`
and the warning of the settings page name the case:

| Configuration | Direct login of root on this node | Name in the audit |
| -- | -- | -- |
| `rootLogin = allow` | Allowed, as always. | `root-login=allowed` |
| `rootLogin = deny` with the key `rootLogin.allowedIps` | Deny is kept: root signs in from the allowed addresses only. | `root-login=deny-kept` |
| `rootLogin = deny` with no key `rootLogin.allowedIps` | Deny is ignored: root can sign in directly from any address. | `root-login=open-while-unavailable` |

With deny and no key `rootLogin.allowedIps`, root is reached through an elevation only. Without the exception,
a node that grants no elevation would lock root out. With allowed addresses, root can still sign in
from them, so deny stays. At the start, the node keeps `deny` while it waits, at most 60 seconds.

The key decides, not the addresses that the module can use. A key with an empty value, or with
addresses that the module refuses, keeps deny too. Such a key is an error to correct. A node that
cannot hear the others does not read it as a wish to open the login of root.

A user, even a user who may elevate, cannot make a node unavailable. The listener of the topic
service is the main signal, and no request of a user changes it.

The topic service of Jahia publishes each message on a topic of Hazelcast. In the clustering of
Jahia 8.2, which uses Hazelcast 3.12, a send gives an error when the Hazelcast instance of the node
is stopped. Under load, Hazelcast drops a message that its queue of events or the network cannot
take. It writes a warning in its own log, and the module gets no error. The timer of the nodes
repairs a dropped message within 30 seconds.

The node is unavailable only after a failure of 15 seconds. Only then does it open the login of
root, with deny and no key `rootLogin.allowedIps`. During these 15 seconds, the node already honours
no elevation.

A node knows that it cannot hear the others only in the cases above. In a partition of the network,
each side can still have a working topic: each node then honours what its own state allows. A
revocation that happened while a node was cut off reaches that node at the first message that it
hears after the link returns. The module does not ask Hazelcast for the number of members, because
in a partition each side sees only its own members.


The first start of a new node ends every elevation of the cluster. The new node has no saved state,
so its epoch is the time of its start. It tells this epoch to the others, which end every elevation
granted before. Add a node when the loss of the elevations does no harm. A node that starts with an
emptied data directory does the same.

### Failed proofs

A wrong proof on one node counts on every node. The node tells the others the JCR path of the user,
and each node adds one failure to the count of this user. The audit line is
`PROOF_FAILURE_COUNTED via=cluster node=<node> path=<path>`. Each failure counts, but the node
writes 10 such lines a minute at most. The next line after a pause adds `silenced=<number>`.

- The count of a node stops at `elevation.maxAttempts`, and it uses the window of that node.
- A node where the module is switched off counts nothing.
- A valid proof is never told to the other nodes. It clears the count on the node that checked it.
- The count only refuses elevations. It never locks an account, and it never blocks root, because
  root cannot elevate.
- A node tracks at most 10000 users. Past this number, a failure of another node adds no new user.
- A failure for a user counts on the node that checked the proof only in two cases. The JCR path of
  the user is longer than 512 characters, or it holds a format character. The message would not pass
  the limits of a message.

### Mail about a change in a cluster

Only the processing node sends the mail about a change. A browsing node never sends it. Each node
writes its own audit line for the change.

- A save from the page is announced to the other nodes with its author. The node of the save audits
  `SETTINGS_CHANGED via=page`. The other nodes audit `via=cluster` with the author and the node. The
  mail names the author as that node announced.
- A change with no announcement waits 2 seconds for one. The announcement and the replicated change
  can arrive in either order. After the wait, the module treats the change as a change of the file, with an
  unknown author. The file is the one of this node or of another node. At most 16 changes wait.
- When the processing node is down at the time of a change, it reports the change at its next start,
  with the origin `offline`.

The mail shows the net difference between the settings before and after the changes of its wait. A
change that someone undid within the wait is not in the mail. The audit log of each node has a line
for every change.

### Messages between the nodes

The nodes talk on the cluster topic of Jahia, named `org.jahia.community.sudo`. The topic exists only
when the clustering of Jahia is installed and on. A message is one line of text that starts with
`sudo1`, so a node of another version of the module can read it. A node ignores the messages that it
sent itself. There are seven kinds:

| Kind | Fields | What the other nodes may do with it |
| -- | -- | -- |
| `epoch` | `epoch`, `reason` (`revoke`, `settings` or `sync`) | The node ends every elevation granted before this epoch. Each node sends one every 30 seconds. |
| `sync` | none | The node answers with the newest elevations that it ended alone, and then with its own epoch. A node that starts sends it. |
| `ack` | `epoch` | Nothing. The node that revoked counts the nodes that ended their elevations. A node answers a `revoke` with it. |
| `failure` | `user`: the JCR path of the real user | The node counts one failed proof for this user. |
| `saved` | `user`: the name of the user, and `revision` | The node names this user as the author of the change that has this revision. |
| `ended` | `elevations`: from 1 to 20 items `<identifier>:<expiry>:<epoch>`, separated by commas | The node refuses these elevations until they expire. A node sends it when it ends one elevation, and with each epoch that it sends. |
| `granted` | `user`: the SHA-256 digest of the JCR path of the real user | The node counts one grant in the budget of this user. See [Budget of grants](#budget-of-grants). |

No message can grant, extend or unlock anything. A message can end elevations, count a failed proof,
count a grant, name the author of a change or acknowledge a revocation, and nothing else. An epoch
with the reason `revoke` also gives the budgets of grants back, on a node whose epoch it moves. A
message never changes the
settings.

A message is input, so the module validates it before any component reads it:

- A message is text of 2048 characters at most, with the kind and the node, and with exactly the
  fields of its kind. A field cannot repeat. A node never cuts a message that would be longer: it
  does not send it. A failed proof then counts on its node only. A save is then not announced, and
  the other nodes report it as a change of the file.
- A node identifier holds 100 characters at most, from letters, digits and `. _ : @ -`.
- An epoch is a positive whole number. A node refuses an epoch that is more than 24 hours ahead of
  its own clock.
- A revision, and the digest of a path, is 64 hexadecimal characters in lower case.
- An identifier of an elevation is 32 hexadecimal characters in lower case. An expiry is a positive
  whole number, and an epoch is a whole number. A list names an elevation once.
- A path holds 512 characters at most and starts with `/`. A name holds 255 characters at most and is
  not blank. Neither holds a control character, a format character or a Unicode separator of lines
  or paragraphs.
- The module keeps its tables bounded. It tracks 64 nodes that ask for an epoch and 64 nodes that it
  heard. At most 16 changes wait for an announcement. It remembers 4096 ended elevations, each one
  for the longest duration of an elevation at most. It counts the grants of 4096 users, 10 grants
  each at most.
- What the messages of other nodes cost a node is bounded too. In a minute, a node writes 10 audit
  lines at most for each kind of line. In a second, it writes the file of revocation state once, and
  sends 10 answers and 5 acknowledgements at most. A write that waits happens at most 5 seconds later.

The module ignores a message that is not valid. It writes the audit line
`CLUSTER_MESSAGE_IGNORED reason=<code> count=<number>` once a minute at most, and the number counts the
messages that it ignored meanwhile. When the number is more than 1, the line adds
`reasons=<code>:<number>,...`, the count of each code. It names 16 codes at most, and counts the
others as `OTHER`. The codes are `NOT_TEXT`, `TOO_LONG`, `NOT_A_SUDO_MESSAGE`,
`UNKNOWN_KIND`, `BAD_FIELD`, `BAD_ENCODING`, `DUPLICATE_FIELD` and `EPOCH_IN_THE_FUTURE`.

Other audit lines come from the cluster:

- `CLUSTER_SEND_FAILED kind=<kind> reason=<class>`: a message could not leave. The other nodes do not
  learn the fact. The node then stops granting and honouring elevations until a message leaves
  again. If the messages still fail after 15 seconds, the node writes `CLUSTER_UNAVAILABLE`.
- `CLUSTER_UNAVAILABLE reason=<reason> root-login=<case>`: the node cannot hear the others, and
  suspends every elevation. The reason is `NO_TOPIC_SERVICE`, `SEND_FAILED`, `INVALID_NODE_ID` when
  `cluster.node.serverId` cannot name the node, or the class of the error. The case is `allowed`,
  `deny-kept` or `open-while-unavailable`. See
  [A node that cannot hear the others](#a-node-that-cannot-hear-the-others).
- `CLUSTER_AVAILABLE`: the node hears the others again, and honours elevations again.
- `REVOCATION_STATE_FAILED operation=<read|write> reason=<reason>`: the module could not read or write
  its file of revocation state. See [Restart of the module](#restart-of-the-module).

A hostile member of the cluster can send false messages. A false message can end every elevation, and
a false revocation gives the budgets back on each node whose epoch it moves. A false message can also
make the module refuse the elevations of a user for one window. It can put a false author on a
change in the audit log and in the mail. No message can grant an elevation. A hostile member gains no
power from this: it can already change the replicated configuration, which also ends every elevation
and can add a rule.

A false `ended` message cannot end one chosen elevation, because the identifier of each elevation is
random. Many false `ended` messages fill the list, and a full list ends every elevation.

## GraphQL API

The API is under the field `sudo` of the query type and of the mutation type. The navigation entry
and the settings page use this API.

Jahia gives its GraphQL API to privileged users only, unless a module opens a field. The module
opens the field `sudo` for a request that comes from a page of the same Jahia server. Jahia reads
the origin of a request in the header `Origin`, or in the header `Referer`. A browser sends these
headers. A script must send the header `Origin` with the URL of the Jahia server, or Jahia answers
`Permission denied`.

The file `org.jahia.bundles.api.authorization-jahia-sudo.yml` holds this rule, under the name
`jahia-sudo`. It only lets the request reach the module, for the elevation types and for the settings types.
The module then applies its own checks to each request. Jahia installs the file again at each start of the module, so a change in the copy of
the server is lost.

Read the elevation of the current session:

```graphql
query {
  sudo {
    status { elevated realUser targetUser expiresAt remainingSeconds }
  }
}
```

Start an elevation. Send the proof in a GraphQL variable, because a server can record the text of a
query in a log:

```graphql
mutation Elevate($value: String!) {
  sudo {
    elevate(value: $value, proof: "password", target: "root") {
      success
      error
      status { elevated targetUser expiresAt remainingSeconds }
    }
  }
}
```

The arguments `proof` and `target` are optional. Their defaults are `password` and `root`.

End the elevation:

```graphql
mutation {
  sudo {
    drop { success }
  }
}
```

When `success` is `false`, the field `error` holds one of these values:

| Error | Meaning |
| -- | -- |
| `DISABLED` | The module is switched off. A caller who is not signed in does not get this error: see the next line. |
| `NOT_SESSION_AUTHENTICATED` | The request is anonymous, or it did not sign in through an HTTP session. This is the first test, so a caller who is not signed in gets this error whether the module is switched on or off. |
| `ALREADY_ROOT` | The real user is the root account. |
| `NOT_ALLOWED` | No rule lets this user act as this target account with this type of proof. |
| `PROOF_UNAVAILABLE` | The server cannot check this type of proof, for example `totp` without the MFA modules. |
| `PROOF_FAILED` | The proof is wrong, or the module does not accept it, for example an authenticator that is too recent. A verifier that fails, or that cannot load a class, also gives this error. |
| `THROTTLED` | The user tried too many proofs in the window. |
| `TARGET_UNAVAILABLE` | The target account does not exist or is locked. |
| `CLUSTER_UNAVAILABLE` | This node of a cluster cannot hear the other nodes, so it grants no elevation. See [A node that cannot hear the others](#a-node-that-cannot-hear-the-others). |
| `ELEVATION_LIMIT` | The user started too many elevations in a short time. The user waits for the end of the window. An administrator can run `sudo:revoke-all`, which ends every elevation. It gives the budgets back on the node of the command, and on each node whose epoch the revocation moves. See [Budget of grants](#budget-of-grants). |

The module looks for a rule before it checks a proof. A user that no rule names always gets
`NOT_ALLOWED`, and the module never checks a proof for such a user. Such a user also does not learn
which types of proof the server can check.

### Targets

List the accounts that the signed-in user may act as:

```graphql
query {
  sudo {
    targets { name durationSeconds proofs { type available } }
  }
}
```

Each target has a name and a duration in seconds. It also has the types of proof that the rules
accept for it. The field `available` is `true` when the server can check that
type now. The answer lists the targets in the order of the rules. It leaves out a target that
`sudo.elevate` refuses whatever the proof: a missing account, a locked account, or the user itself.

The answer is about the user of the HTTP session, so it stays the same during an elevation. The
list is empty in each of these cases:

- No rule names the user.
- The user is root.
- The request did not sign in through an HTTP session, or it is anonymous.
- The module is switched off.
- The account of the user is locked or deleted.

The field `sudo.targets` checks no proof, counts no attempt and writes no audit line.

### Settings

The query `sudo.settings` and the mutation `sudo.saveSettings` need the permission
[`adminSudo`](#permission-adminsudo). Without it, each answers the error `Access denied`. The error
is the same in each case, and it holds no setting, no rule and no warning.

```graphql
query {
  sudo {
    settings {
      revision fileBacked notificationStatus canSendNotifications
      enabled durationSeconds maxAttempts attemptWindowSeconds factorMinAgeSeconds
      rules { id users groups target proofs }
      rootLogin allowedIps clientIpHeader clientIpPosition trustContainerAddress
      notifyOnConfigChange
      warnings { field code message }
    }
  }
}
```

The fields of `settings` are the keys of the [configuration](#configuration). The field `rules`
also lists a rule that the module skips. The field `fileBacked` is `false` when no file of
`karaf/etc` holds the configuration. The field `notificationStatus` is `READY`,
`MAIL_NOT_CONFIGURED` or `LAST_SEND_FAILED`.

The mutation `sudo.saveSettings` takes the fields of `settings`, except the read-only fields
`revision`, `warnings` and `fileBacked`. It takes the revision that the caller read too. The fields
`enabled`, `rootLogin`, `trustContainerAddress` and `notifyOnConfigChange` are required. A field that
the request omits keeps the value of the configuration.

A removal is always explicit: a field with `null` or an empty value removes its key, so the module
uses its default. A rule that is not in a given list `rules` is removed. The settings page sends
every field.

```graphql
mutation Save($settings: SudoSettingsForm!, $revision: String!) {
  sudo {
    saveSettings(settings: $settings, revision: $revision, confirmRootLoginDeny: false, confirmNoRule: false,
        confirmClientAddress: false) {
      success status revision applied
      fieldErrors { field code message }
      confirmations
      warnings { field code message }
    }
  }
}
```

The field `status` holds one of these values:

| Status | Meaning |
| -- | -- |
| `SAVED` | The configuration holds the new values. |
| `UNCHANGED` | The form holds the values of the configuration. The module wrote nothing. |
| `INVALID` | A value would be ignored or replaced by the module. The module wrote nothing. See `fieldErrors`. |
| `CONFIRMATION_REQUIRED` | A risky change needs a confirmation. The module wrote nothing. See `confirmations`. |
| `CONFLICT` | The configuration changed after the caller read it. The module wrote nothing. |
| `FAILED` | The module could not write the configuration. |

The field `success` is `true` for `SAVED` and `UNCHANGED`. The field `applied` is `true` when the
module read the new configuration before the answer. The field `confirmations` holds
`ROOT_LOGIN_DENY`, `NO_RULE` or `CLIENT_ADDRESS`. The arguments `confirmRootLoginDeny`,
`confirmNoRule` and `confirmClientAddress` confirm them.

The module checks the permission before it reads the arguments. A caller without the permission
gets `Access denied` for any arguments, and the audit line `SETTINGS_SAVE_REFUSED reason=FORBIDDEN`.
For a caller with the permission, a list with a `null` item or with more than 1000 items is refused.
The save ends with the status `INVALID` and the code `INVALID_INPUT`. This covers `removeKeys`, `rules`,
`allowedIps`, and the users, groups and proofs of a rule.

The field `warnings` of a save holds what the module tells about a value that it keeps. The code
`DENY_IGNORED` is one of them: the module keeps `rootLogin = deny`, and ignores it while no rule has
root as its target.

Each entry of `fieldErrors` names a field and a code. For a rule, the field is
`rules.<index>.<attribute>`. These codes exist:

| Code | Meaning |
| -- | -- |
| `INVALID_BOOLEAN` | The value must be `true` or `false`. |
| `OUT_OF_RANGE` | The number is not a number, or it is outside its range. |
| `INVALID_RULE_KEY` | The key of a rule is not `users`, `groups`, `target` or `proofs`. |
| `INVALID_RULE_ID` | The identifier of a rule holds characters that are not allowed, or it is too long. |
| `DUPLICATE_RULE_ID` | Two rules have the same identifier. |
| `INVALID_USER` | A user of a rule holds characters that are not allowed, or the list of users is empty. |
| `INVALID_GROUP` | A group of a rule is not written `name` or `name:siteKey`, or the list of groups is empty. |
| `EVERYONE_GROUP` | A group of a rule holds every user, so the module ignores it. |
| `NO_PRINCIPAL` | A rule names no valid user and no valid group. |
| `INVALID_TARGET` | The target of a rule is not a user name, or it is empty. |
| `INVALID_PROOF` | A proof of a rule holds characters that are not allowed, or the list of proofs is empty. |
| `NO_PROOF` | A rule accepts no valid proof. |
| `INVALID_MODE` | The mode of the root login is neither `allow` nor `deny`. |
| `INVALID_HEADER` | The name of the header of the address is not the name of a header. |
| `UNREADABLE_HEADER` | The module cannot read this header (`Forwarded`). |
| `POSITION_IGNORED` | A place is given while no header is named. |
| `INVALID_POSITION` | The place is not `first`, `last` or a number in range. |
| `TRUST_IGNORED` | A named header makes `rootLogin.trustContainerAddress` useless. |
| `HEADER_READ_BY_CONTAINER` | The named header is the one that Tomcat reads and rewrites. |
| `INVALID_ADDRESS` | An allowed address is not an address nor a CIDR block, or the list of addresses is empty. |
| `ADDRESS_TOO_WIDE` | An allowed block matches every address of its family. |
| `PLACEHOLDER` | The value holds `${`. |
| `FILE_PLACEHOLDER` | The file writes this key with a placeholder, and the form changes it. |
| `VALUE_TOO_LONG` | The value holds more than 2000 characters. |
| `INVALID_INPUT` | A list holds a `null` item, or more than 1000 items. The field names the list, for example `rules.0.users`. |

The page checks a number in the browser too. It then shows the code `NOT_A_NUMBER`, which the
server never sends.

## Karaf commands

| Command | Effect |
| -- | -- |
| `sudo:status` | The command shows the settings, the rules, the state of the mail and the configuration warnings of the node. In a cluster, it also says whether the node hears the other nodes. While it cannot hear them, the command names the case of the direct login of root, such as `root-login=deny-kept`. The line `Direct login of root` then shows the login that applies on this node. |
| `sudo:revoke-all` | The command ends every elevation, on every node of a cluster, and names the nodes that acknowledged it. It gives every user the budget of grants back on the node of the command, and on each node whose epoch the revocation moves. |

Both commands need the role `admin` of the Karaf console.

In a cluster, the command `sudo:revoke-all` tells the other nodes. It prints what it could do: see
[End of every elevation in a cluster](#end-of-every-elevation-in-a-cluster). It fails with an error
when the other nodes could not be told, or when the node could not keep the revocation. If the other
nodes could not be told, run the command on each node.

The command `sudo:status` shows the state of the mail about a change on the line
`Mail about a change of the configuration`. The line says `on` or `off`. It adds a warning in two cases. The mail service of Jahia is not set up, or the last
mail could not be sent. If no file of `karaf/etc` holds the configuration, the command also shows a warning.

## Audit log

The module writes its audit events with the logger `org.jahia.community.sudo.audit`. Send this
logger to a file of its own in `log4j2.xml` to keep the events apart from the server log.

| Event | Level | When the module writes it |
| -- | -- | -- |
| `GRANTED` | INFO | An elevation starts. The event names the real user, the target account, the rule and the type of proof. |
| `REFUSED` | WARN | The module refuses an elevation. The event gives the reason. The module always writes the refusal of a signed-in user. It writes 10 refusals a minute at most for requests with no signed-in user (`user=-`). The next line after a pause adds `silenced=<number>`, the number of lines that it did not write. |
| `REQUEST` | INFO | A request runs as the target account. The event names the real user, the method, the URI and the mapped path. `uri` is the raw URI of the request. `mapped-path` is the path that the container maps the request on: the servlet path, then the path info if there is one. A long `uri` that starts with padding is cut, so read `mapped-path` too. The key `path` always means the JCR path of a user. |
| `ACCESS_CHECK` | INFO | The access check of the system tools runs as the target account. The event names the real user, the target account, the method, the `uri` and the `mapped-path`, as `REQUEST` does. |
| `ENDED` | INFO | An elevation ends before the user asks for it. The event gives the reason, such as an elevation granted more than 60 seconds in the future of the clock of the node. |
| `DROPPED` | INFO | The user ends the elevation. |
| `REVOKED_ALL` | WARN | An operator runs `sudo:revoke-all`. In a cluster, the node of the command writes `via=command`, `node`, `acknowledged` and `silent`. The other nodes write `via=cluster` and `node`. The event adds `kept=false` when the node could not keep the revocation. |
| `ELEVATIONS_ENDED` | INFO | A node ends its elevations because another node sent a newer epoch. The reason is a change of the settings, or the epoch that a node sends at its start and every 30 seconds. The reason `list_full` is for a full list of ended elevations. The event gives `via=cluster`, `node` and `reason`. |
| `ELEVATION_ENDED` | INFO | A node learns from another node that elevations ended one by one. The event gives `via=cluster`, `node` and `count`. 10 lines a minute at most; then `silenced` gives the number of lines left out. |
| `ENDED_ELEVATION_REFUSED` | INFO | A request carried an elevation that the module ended before. The request read the HTTP session before the end, or a write of the session brought the elevation back. The module refuses the elevation and removes it again. The event names the real user and the target account, once for each elevation on each node. A page that sends requests in parallel during a drop causes this line. |
| `ENDED_LIST_FULL` | WARN | The list of the ended elevations is full. The node ends every elevation instead of forgetting one. The event adds `largest-grants`, the 3 users with the most recent grants and their counts, as a list: `[<path>:<count>, ...]`. A user that does not fit whole is counted in `(+N more)`. |
| `PROOF_FAILURE_COUNTED` | INFO | A node counts a failed proof that another node told. The event gives `via=cluster`, `node` and the `path` of the user. 10 lines a minute at most; then `silenced` gives the number of lines left out. |
| `ROOT_LOGIN_REFUSED` | WARN | The module refuses root, because the direct login of root is denied. The event shows the address that the module compared, the address that Tomcat gives, the method, the `uri` and the `mapped-path`. The module writes this event for each refused request, with no bound, and before any authentication. See [Limits](#limits). |
| `GRANT_NOT_STORABLE` | WARN | The proof was valid, but the elevation cannot be written in the HTTP session, because a path holds `\|`, the separator of the record. The event names the user and its `path`, and the target account and its `target-path`. The path that cannot be stored can be the one of the target. A `REFUSED reason=NOT_ALLOWED` line follows it, and such a user cannot elevate. |
| `ENDED_NOT_ANNOUNCED` | WARN | A node of a cluster ended one elevation, and the message that tells the other nodes did not leave. The event names the path of the user in `path` and the path of the target account in `target`. A node of a cluster writes it for each end that did not leave, also when the node has no connection to the cluster topic. A single server writes nothing. The other nodes can honour the elevation until they hear its end. See [An elevation that ends alone](#an-elevation-that-ends-alone). |
| `WEBSOCKET_NOT_ELEVATED` | INFO | An elevated session opens a WebSocket. The event names the real user, the target account, the method, the `uri`, the `mapped-path` and the address. |
| `SESSION_INVALIDATED` | ERROR | The module ends an HTTP session that holds the target account of its own elevation. |
| `SETTINGS_CHANGED` | INFO | The configuration changed. The event gives `via`, `user` and the names of the changed keys. |
| `SETTINGS_SAVE_REFUSED` | WARN, or INFO for `CONFIRMATION_REQUIRED` | The settings API refuses a save. The event gives `reason`, `user` and `ip`. |
| `SETTINGS_READ_REFUSED` | WARN | The settings API refuses a read, because the user has no permission `adminSudo`. |
| `NOTIFICATION_SENT` | INFO | The module sent the mail about a change. The event names the changed keys. |
| `NOTIFICATION_NOT_SENT` | WARN | The module did not send the mail about a change. The event gives the `reason` and the keys. |
| `SETTINGS_SNAPSHOT_FAILED` | WARN | The module could not read or write the file of the last settings. The event gives the `operation` and the class of the error. |
| `CONFIG_FILE_UNREADABLE` | WARN | The module could not read the configuration file again to find its placeholders. The event gives the `file` and the `reason`. The module still refuses each empty value. |
| `REVOCATION_STATE_FAILED` | WARN | The module could not read or write the file of its revocation state. The event gives the `operation` and the `reason`. A failed write adds `next-start`. |
| `CLUSTER_MESSAGE_IGNORED` | WARN | The module ignored a message of another node. The event gives the `reason` and the `count`, once a minute at most. When the count is more than 1, it adds `reasons`, the count of each reason. |
| `CLUSTER_SEND_FAILED` | WARN | A message could not leave for the other nodes. The event gives the `kind` and the `reason`. The node honours no elevation until a message leaves again. |
| `CLUSTER_UNAVAILABLE` | WARN | The node cannot hear the other nodes, and suspends every elevation. The event gives the `reason` and `root-login`: `allowed`, `deny-kept` or `open-while-unavailable`. |
| `CLUSTER_AVAILABLE` | INFO | The node hears the other nodes again, and honours elevations again. |

The event `ROOT_LOGIN_REFUSED` has a field `via`. It shows which check refused root:

| Value | Meaning |
| -- | -- |
| `form` | The valve refused a login form that names root. |
| `basic` | The valve refused a Basic header that names root. |
| `session` | The valve refused an HTTP session that holds root. |
| `valve` | The valve refused root that another valve signed in. |
| `filter` | The servlet filter refused a request that the core resolved as root, before any elevation. |
| `request` | The servlet filter ended an HTTP session that held root at the end of a request. |

The event `SETTINGS_CHANGED` has a field `via`:

| Value | Meaning |
| -- | -- |
| `page` | A user saved the change on the settings page. The event names this user. |
| `cluster` | A user saved the change on the settings page of another node. The event names this user and the `node`. |
| `file` | The change did not come from the settings page. It is most often an edit of the file, and its author is unknown. In a cluster, the event adds `file="this node or another node of the cluster"`. |
| `offline` | The module found the change when it started. The change happened while the module was not running. In a cluster, the event adds the same `file` text as `file`. |

The event `SETTINGS_SAVE_REFUSED` has one of these values in `reason`:

| Value | Meaning |
| -- | -- |
| `FORBIDDEN` | The user has no permission `adminSudo`. |
| `CONFLICT` | The configuration changed after the page read it. |
| `INVALID` | A value would be ignored or replaced, or the arguments hold a `null` item or a list that is too long. The event names the fields, never their values. |
| `CONFIRMATION_REQUIRED` | A risky change was not confirmed. The event names the confirmations. |
| `FAILED` | The module could not write the configuration. |

The event `NOTIFICATION_NOT_SENT` has one of these values in `reason`:

| Value | Meaning |
| -- | -- |
| `MAIL_NOT_CONFIGURED` | The mail service of Jahia is off. |
| `SEND_FAILED` | The mail did not leave. |
| `STOPPED` | The module stopped while a mail waited. |

The audit log names the changed keys, never their values. The mail holds the values. A list of names
that does not fit in one value ends with `(+N more)`, so the log never cuts a list without saying so.

### Form of a value

Each event is a line of fields, `name=value`, that a person or a tool can split. A client can choose
some values, such as the target account of an elevation or an address. The module writes each value so
that a client cannot add a field to a line. A quoted value is one value, and a bare value holds only
plain characters.

- The module replaces each control, format and separator character with `_`.
- A value is bare when it is not empty and it is not the text `-`. Each character of a bare value is
  printable ASCII (U+0021 to U+007E), and none is `=`, `"`, `\`, `(` or `)`. A letter that looks blank,
  such as U+3164, is not ASCII, and neither is a lookalike of `=`, such as U+FF1D. The module quotes both.
- Any other value is written between double quotes. A `\` and a `"` inside it each get a backslash.
  A target `root proof=totp` is written `target="root proof=totp"`: one value, not two fields. A
  name with a non-ASCII character is quoted too: `user="élodie"`.
- The empty text is written `""`. A missing value is written `-`, and the text `-` is written
  `"-"`, so the two cannot be mixed.
- A value that is longer than 200 characters is cut. The marker `(+N)` follows it, with no space,
  and N is the number of characters left out. A quoted value has the marker after the closing quote:
  `uri="/a b/c"(+35)`. A bare value holds no `(` and no `)`, so a value cannot fake the marker. The log
  never cuts a value without saying so.
- A list is written `[a, b]`. An item follows the same rules, and an item that holds `,`, `[` or `]` is
  quoted too. A list that does not fit ends with `(+N more)`. The line does not quote the list again.

During an elevated request, each line of the server log can also show the real user. The module
sets the logging context key `sudo` to a value such as `alice as root`. Add `%X{sudo}` to the
pattern of an appender to print it.

The JCR records the target account as the author of a change made during an elevation. Use the
`REQUEST` events to find the real user.

## Security events for a SIEM

The module also posts its main security events on the OSGi event bus of Jahia. The module
[Security Event Log](https://github.com/Jahia/security-event-log) writes them to its JSON log, which
a SIEM can read. There is nothing to configure, and Security Event Log is optional. When it is not
installed, the event bus drops the events. The [audit log](#audit-log) does not change, and it stays
the complete trail.

The topic of an event is `org/jahia/community/security/audit/` and the event type. The category is
`sudo`.

| Event type | Outcome | When the module posts it |
| -- | -- | -- |
| `SUDO_ELEVATION_STARTED` | `success` | A user starts to act as the target account. The event has the fields `rule`, `proofType` and `durationSeconds`. |
| `SUDO_ELEVATION_REFUSED` | `failure` for a wrong proof, else `denied` | The module refuses an elevation. The `reason` is the error code of the API, such as `PROOF_FAILED` or `NOT_ALLOWED`. |
| `SUDO_ELEVATION_ENDED` | `success` | An elevation ends. The `reason` tells why: the user ended it, it expired, or it was revoked, for example. |
| `SUDO_ELEVATIONS_REVOKED` | `success` or `failure` | An operator runs `sudo:revoke-all`. The event has the fields `reach`, `kept` and `silentNodes`. The outcome is `failure` when a node could still honour an elevation. |
| `SUDO_SESSION_INVALIDATED` | `success` | The module ends an HTTP session that holds the target account of its own elevation. |
| `SUDO_SETTINGS_CHANGED` | `success` | A user saves the settings page. The fields `changedSettings` and `removedSettings` give the names of the keys, never their values. A key that is not set any more is in both fields. |
| `SUDO_SETTINGS_REFUSED` | `denied` | A user with no permission `adminSudo` asks for the settings. The field `operation` is `READ` or `SAVE`. |
| `ROOT_LOGIN_REFUSED` | `denied` | The module refuses the direct login of root. The event has the fields `via`, `method`, `path` and `remoteAddress`. |

The field `actor` is the real user, and `target` is the account that the user acts as. The fields
`actorPath` and `targetPath` give their JCR paths. The field `sourceIp` is the address of the client.
For `ROOT_LOGIN_REFUSED`, it is the address that the module compared with the allow-list. When the
module does not know that address, `sourceIp` is the address that Tomcat gives. The field
`remoteAddress` always gives the address of Tomcat.

An event never holds a proof. When the type of the proof does not exist, `proofType` is `unknown`. A
refusal with no signed-in user gives neither the target nor the type of the proof, because the caller
can type any text there.

These events have limits:

- The module finds an expired or revoked elevation at the next request of its session. With no later
  request, there is no `SUDO_ELEVATION_ENDED` event. The time of `SUDO_ELEVATION_STARTED` plus
  `durationSeconds` is the latest end of an elevation. Such an end has no `sourceIp`.
- A sign-out ends the elevation with the session, and it posts no `SUDO_ELEVATION_ENDED` event. A second
  elevation in the same session replaces the first one, and only the second one has an end.
- In a cluster, two nodes can each post the end of the same elevation.
- A change of the settings ends every elevation. It does not post `SUDO_ELEVATIONS_REVOKED`.
- The module does not post an event for each elevated request. Use the `REQUEST` lines of the audit
  log for that.
- A change of the configuration file posts no event here. Security Event Log records the changes of
  the OSGi configuration itself.
- `sudo:revoke-all` posts no `actor`, because the command does not know the Jahia user.
- A client can repeat a refusal at will, so each node limits the events of a minute:
  - 10 `SUDO_ELEVATION_REFUSED` events for each user and each reason. All the requests with no signed-in
    user share one limit.
  - 10 `SUDO_SETTINGS_REFUSED` events for each user and each operation.
  - 10 `ROOT_LOGIN_REFUSED` events for each address, and 100 for all the addresses.
- The next event of the same kind after a pause has the field `silencedEvents`. It is the number of events
  that the node left out. The audit log still has a line for each refusal of a signed-in user.

## Direct login of the root account

By default, the root account can sign in directly. The value `rootLogin = deny` refuses root however
a request signs in:

- the login form,
- a Basic `Authorization` header,
- a token, a cookie or single sign-on,
- an HTTP session that root opened before the change.

The root account stays the default target account of an elevation, so the users that a rule names
still reach root. Programs that sign in as root stop when `rootLogin` is `deny`. Give such a program
an account of its own, or add its address to `rootLogin.allowedIps`.

The servlet filter applies the same rules to a request that the core already resolved as root, before
it applies any elevation. While root is refused, such a request gets the status 403 and does not
run. The module audits it as `ROOT_LOGIN_REFUSED` with `via=filter`. This check does not depend on
the place of the valve in the pipeline. When the valve ends a session of root on a URL that the
access check of the system tools guards, the answer is a redirect. The target of the redirect is
`<context>/cms/login`.

The module refuses a login form or a Basic header that names root before Jahia checks the password.
The answer is the same as the answer for a wrong password. This needs `SudoAuthValve` in front of the
valve that checks the password. Another module can ask for the first place of the pipeline too, and
the MFA modules do. See [Limits](#limits). The module reads a Basic header with the
decoder of the Jahia core, so the module and Jahia read the same user name.

When the module reads the name, it ignores the case of the letters and the spaces around the name.
The name of a user can differ from the name of root by its case only. While `rootLogin` is `deny`,
such a user cannot sign in with the login form or with a Basic header.

### Protection against a locked root account

The module ignores `rootLogin = deny`, and writes a warning in the log, in each of these cases:

- The module is switched off.
- No rule has root as its target account.
- A node of a cluster cannot hear the other nodes, and the configuration has no key
  `rootLogin.allowedIps`. The audit line `CLUSTER_UNAVAILABLE` then names
  `root-login=open-while-unavailable`. When the key is there, the node keeps deny, and the line
  names `root-login=deny-kept`. This is true also for an empty value, or for addresses that the
  module refuses. Correct such a value, because root then signs in from no address. See
  [A node that cannot hear the others](#a-node-that-cannot-hear-the-others).

The module cannot know whether a group of a rule has members, or whether those members can give a
proof. Check that one user can start an elevation to root before you set `rootLogin = deny`.

To get the direct login of root back, set `rootLogin = allow` in the configuration file on the
server. The change applies at once. An operator can also stop the module.

### Allowed addresses

`rootLogin.allowedIps` holds IPv4 addresses, IPv6 addresses and CIDR blocks, separated by commas, for
example `127.0.0.1, ::1, 10.20.0.0/16`. The module never resolves a host name.

### Address of a client

By default, the module compares the address of the network peer with the allowed addresses. Behind
a reverse proxy, the network peer is the proxy. The proxy writes the address of the client in a
header of the request. `rootLogin.clientIpHeader` names this header, for example `X-Real-IP`.

A client can write any header in its own request, so only a part that your proxy wrote is safe.
`rootLogin.clientIpPosition` gives the place of the address in the header:

- Use `last` when one proxy adds the address that it saw at the end of the header.
- Use a number N when N proxies each add an address. The address of the client is then the address
  N from the end. The number `1` and the word `last` give the same place.
- Use `first` only when the proxy replaces the header that the client sent.
- A header such as `X-Real-IP` holds one address, so each place gives this address.

The module reads each line of the header, in the order of the request, and it removes a port from
an address. If the header has fewer addresses than the place needs, the module allows no address.
The module does not read the `Forwarded` header of RFC 7239, which has another format.

When `rootLogin.clientIpHeader` names a header, this header is the only source of the address:

- A request without the header has no known address, and the module refuses root for this request.
  The network peer of such a request can be the proxy itself.
- Each machine that reaches the port of Jahia directly can write the header itself. Let only your
  proxies and the machines that you trust reach this port.
- A script that calls Jahia directly as root must send the header, for example
  `X-Real-IP: 127.0.0.1`.

If the module cannot read `rootLogin.clientIpHeader` or `rootLogin.clientIpPosition`, the module
allows no address until an operator fixes the value. The module writes a warning in the log, and
the Karaf command `sudo:status` shows this warning.

### Tomcat and the X-Forwarded-For header

The Docker image of Jahia starts Tomcat with a `RemoteIpValve`. The valve acts before a module, on
each request whose network peer has a private address or the loopback address. If such a request
has an `X-Forwarded-For` header, the valve replaces the address of the network peer with an address
from the header. The valve then removes from the header the addresses that it used. A machine with
a private address can therefore make the valve accept a forged address.

The valve marks each of these requests in the same way, with or without the header. The valve
keeps no copy of the address of the network peer. The module therefore cannot know whether the
address of a marked request is still the address of the network peer. For a marked request, the
module does the following:

- The module knows no address and allows none, unless `rootLogin.trustContainerAddress` is `true`.
- The module does not read `X-Forwarded-For` itself, because the header then holds only what the
  valve did not trust.
- The module still reads another header that `rootLogin.clientIpHeader` names.

With the default settings on this image, an allowed address therefore works only for a network
peer that has a public address. The module refuses root from a private address and from the server
itself. The audit event then shows `address=-`.

Two configurations work with the valve:

1. Let the proxy write the address of the client in a header of its own, and name this header in
   `rootLogin.clientIpHeader`. The proxy must replace a value that the client sent. The line for
   HAProxy is `http-request set-header X-Real-IP %[src]`, and the line for nginx is
   `proxy_set_header X-Real-IP $remote_addr;`. This configuration is the safer one.
2. Set `rootLogin.trustContainerAddress = true`. The module then accepts the address that the valve
   gives.

Set `rootLogin.trustContainerAddress = true` only in one of these two cases:

- The attribute `internalProxies` of the valve holds the addresses of your proxies only.
- Only your proxies can reach the port of Tomcat, and each proxy replaces the `X-Forwarded-For`
  header that the client sent.

In each other case, a machine with a private address can choose the address that the module sees.

`rootLogin.trustContainerAddress` applies when no header is named, and when the named header is
the header that the valve reads. When `rootLogin.clientIpHeader` names another header, the module
ignores `rootLogin.trustContainerAddress` and writes a warning.

The valve reads `X-Forwarded-For` unless its attribute `remoteIpHeader` names another header. The
module asks Tomcat which header each `RemoteIpValve` reads, and the rules of this section apply to
that header. If `rootLogin.clientIpHeader` names a header that the valve reads, the module writes a
warning. If Tomcat does not answer, the rules apply to `X-Forwarded-For`.

The Karaf command `sudo:status` shows where the module reads the address.

## Build

`mvn clean install` builds the Java code and the front end:

- Maven must run on Java 17 or later, because the `frontend-maven-plugin` needs it. The bytecode of
  the module stays at Java 11.
- The build downloads Node and Yarn, and the Yarn packages. It needs network access.
- The plugin runs `yarn install --frozen-lockfile`, `yarn lint`, `yarn test` and
  `yarn build:production`. Webpack builds the front end with Module Federation, and writes it to
  `src/main/resources/javascript/apps`. Git ignores this folder.
- `-DskipTests` skips the Java tests and the front-end tests.
- The production build writes no source map: the jar holds no file `.map`. The development build
  writes them.
- Vitest writes its coverage report to `target/coverage/lcov.info`, and JaCoCo writes
  `target/site/jacoco/jacoco.xml`. The properties `sonar.*` of `pom.xml` give both reports and the
  source folders to SonarQube.

The front end is in `src/javascript`:

| Folder | Content |
| -- | -- |
| `SudoNav` | The entry of the navigation bar and its dialogs. |
| `SudoSettings` | The settings page. |
| `testing` | Mocks and data for the front-end tests. |

The file `src/javascript/JahiaSudo.register.jsx` registers the entry as `nav-root-profile:2`, and
the page as `administration-server-usersAndRoles:80`. The tests find the elements through the
attribute `data-sel-role`. Each name starts with `jahia-sudo`, for example `jahia-sudo-nav-item`
and `jahia-sudo-settings-save`.

## Tests

The module has three sets of tests, and the end-to-end tests have a stack for one server and a stack for
a cluster.

The unit tests of Java and the unit tests of the front end run with the build of the module:
`mvn clean install`. After a first build, the command `yarn test` runs the tests of the front end
alone. The build installs Node and Yarn in the folder `node/`, so put `node` and
`node/yarn/dist/bin` in your `PATH` to call `yarn` yourself.

The end-to-end tests are in the folder `tests/`. They start a Jahia server in Docker, install the
module and call it as a browser does. They need Docker, a Jahia licence and the jar of the module
in `target/`.

```bash
mvn clean install
cd tests
bash ci.build.sh      # builds the image of the Cypress container, with the jar inside
bash ci.startup.sh    # starts a new Jahia, installs the module, runs the specs
bash ci.postrun.sh    # copies the reports and the log of Jahia into tests/results
source ./set-env.sh && docker compose down --volumes
```

Run `ci.build.sh` again after each change of the module or of a file in `tests/`. Each run of
`ci.startup.sh` replaces the Jahia container of the run before. The exit status of `ci.startup.sh`
is 0 only if every spec passed.

| Spec | What the spec checks |
|---|---|
| `01-deployment.cy.ts` | The module starts on Jahia, reads its configuration and adds its GraphQL fields. Jahia opens these fields to a page of the same server only. |
| `02-elevation.cy.ts` | A user elevates with a password, and the elevation ends. The rules, the targets and the limit of attempts apply. |
| `03-root-login.cy.ts` | The module refuses the direct login of root by address. The module reads the address of a client from the header that the operator named. |
| `04-locked-out.cy.ts` | Root cannot sign in from any address, and a user gets the access back through an elevation. The module does not trust an address that Tomcat read in `X-Forwarded-For`. The module asks Tomcat which header its valve reads. |
| `05-system-tools.cy.ts` | The system tools follow the elevation on every request: during an elevation, after a drop, and for a session of root that is refused. |
| `06-websocket.cy.ts` | The GraphQL WebSocket that opens during an elevation holds the real user, not the target account. |
| `07-navigation-entry.cy.ts` | The entry of the navigation bar shows only to a user that a rule names. The user starts an elevation, sees it and ends it. A wrong proof keeps the dialog open. |
| `08-settings-page.cy.ts` | The settings page shows the settings in use. A save writes the file of `karaf/etc`, applies the change, sends the mail and writes the audit line. The page adds and removes a rule. |
| `09-settings-permission.cy.ts` | The permission `adminSudo` opens the page and the API. A server administrator without it, a visitor and a user with no role get a refusal, and the module audits it. A member of the group `administrators` has access. |
| `10-settings-validation.cy.ts` | The page and the API refuse an invalid value or a placeholder, with the name of the field. The page asks to confirm `deny`. An empty target in the file skips its rule, and a save removes the key of an empty field. |
| `11-settings-conflict.cy.ts` | A save with an old revision is refused, from the page and from the API. |
| `12-settings-mail.cy.ts` | The mail names a change of the file with no author. It names the entries that a list gained or lost. The last mail comes when the notifications are turned off. |
| `13-elevation-budget.cy.ts` | A few elevations of an administrator pass. A loop of elevations and ends of one user meets the budget: `ELEVATION_LIMIT` and its audit line. The elevation of another user stays valid. |
| `14-settings-input.cy.ts` | A user without the permission gets `Access denied` for a `null` item or a list too long, and a user with it gets `INVALID_INPUT`. A field that a save omits keeps its value. Under deny with addresses, a change of the header or of its place needs `CLIENT_ADDRESS`. So do the removal of an empty header and a place typed over an empty one. The page asks in a dialog that holds the focus and names the address that the save compares. An allowed address that the module refuses is an error of its field. |
| `15-disabled-no-session.cy.ts` | A caller with no session gets `NOT_SESSION_AUTHENTICATED` on a disabled module, as on an enabled one. A signed-in user gets `DISABLED`. |

Each spec acts as a user who is not a privileged user, and as a visitor, not only as root.

The spec `06-websocket.cy.ts` uses the Groovy fixture
`tests/cypress/fixtures/groovy/webSocketUsers.groovy`. The script reads on the server which user
each socket holds, through an internal field of Tomcat 9.

The file `tests/set-env.sh` holds the settings of the test stack and their default values. To
change a value, export the variable before you run the scripts, or write it in a file `tests/.env`.
The file `tests/.env.example` is a template for this file. Git and the Docker build ignore
`tests/.env`, so a licence in this file stays on your machine.

Without a file `tests/.env`, the Jahia image is `jahia/jahia-ee:8.2.3.0`. A copy of the template
selects the image `ghcr.io/jahia/jahia-ee-dev:8-SNAPSHOT`, which needs an access to the registry of
Jahia. The suite passed on both images.

`ci.startup.sh` reads the licence from the variable `JAHIA_LICENSE`, in base64 on one line. The
command `base64 --wrap=0 license.xml` gives this value. If the variable is empty, the script reads
the file `/tmp/license.xml`.

Jahia answers on `http://localhost:8080`, on this machine only, and the variable `JAHIA_PORT`
changes the port. The stack also starts Mailpit, a mail server that receives each mail of
Jahia. The mail settings of Jahia point to it, and nothing leaves the stack. The stack uses the password `root1234` for root, so do not use the stack for
another purpose than the tests.

These variables of `tests/set-env.sh` control Mailpit:

| Variable | Default | Meaning |
| -- | -- | -- |
| `MAILPIT_IMAGE` | `axllent/mailpit:v1.27` | The Docker image of Mailpit. |
| `MAILPIT_UI_PORT` | `18025` | The port of this machine for the web interface and the API of Mailpit. |
| `MAILPIT_SMTP_PORT` | `11025` | The port of this machine for the SMTP port of Mailpit. |
| `CYPRESS_MAILPIT_URL` | `http://localhost:18025` | Where the specs read the mails when Cypress runs on this machine. In Docker, the Compose file sets it to the Mailpit container. |

To run a second stack beside the first, give it its own Compose project and its own ports. Without
its own project, `ci.startup.sh` replaces the containers of the first stack:

```bash
cd tests
export COMPOSE_PROJECT_NAME=jahia-sudo-second JAHIA_PORT=8081 MAILPIT_UI_PORT=18026 MAILPIT_SMTP_PORT=11026
bash ci.startup.sh
```

Use the same variables for `ci.postrun.sh` and for the command `docker compose down --volumes`.

The image of the tests copies only the files that its `Dockerfile` names. When a new file in `tests/`
must reach the image, add it to the `COPY` lines of the `Dockerfile`.

The test stack differs from a real server in one point. The file
`tests/assets/org.jahia.bundles.api.authorization-sudo-e2e.yml` lets each request read the name of
its user. A spec uses this name to check which user Jahia sees for a request. Never install this
file on another server.

If every spec fails with the error `Field 'sudo' in type 'Query' is undefined`, the GraphQL schema
broke during the provisioning, before the module was installed. Jahia 8.2.3.0 has a known startup
race that causes this. Run the stack again on a fresh stack: the suite then passes.

The end-to-end tests of one server do not cover these cases. The section
[Tests in a cluster](#tests-in-a-cluster) tells what the cluster stack covers:

- the `totp` proof,
- a reverse proxy in front of Jahia. The specs write the header of the proxy themselves,
- Jahia 8.2.3.1 to 8.2.3.7,
- a screen reader.

### Tests in a cluster

A second stack starts a Jahia cluster of two nodes in Docker. It runs beside the single-node stack, but
run one stack at a time: two Jahia nodes are heavy. The stack holds these parts:

- a MariaDB database, which the nodes share, with the binary store in it,
- a processing node (`jahia`) and a browsing node (`jahia-browsing`), each with its own `/var/jahia`,
- Mailpit, which receives the mail of both nodes,
- the Cypress container,
- the module `distributed-sessions`, version 5.0.1, which the provisioning manifest installs. It
  replicates the HTTP sessions, so one session cookie works on both nodes.

The specs send each request to the node that they choose, with the same session cookie. No load
balancer sits in front of the nodes. The specs create their users on the processing node. The helper
`createAccounts` then waits until each node finds every user in its own JCR. It never looks a user
up through the cache of Jahia, see [A new user on another node](#a-new-user-on-another-node).
After this wait, the specs expect both nodes to see a new session at once.

The files are `docker-compose.cluster.yml`, `set-env.cluster.sh`,
`ci.startup.cluster.sh`, `env.run.cluster.sh` and `provisioning-manifest-cluster.yml` in `tests/`, and
the specs are in `tests/cypress/cluster/`.

Run the suite like this. The licence and the image come from the same variables as for one node:

```bash
mvn clean install
cd tests
bash ci.build.sh
bash ci.startup.cluster.sh
source ./set-env.cluster.sh && docker compose down --volumes
```

The command `bash ci.startup.cluster.sh notests` starts the cluster and installs the module only.
Each run starts from a new cluster. The exit status is 0 only if every phase passed. The script runs
these phases, each one in a new Cypress container:

| Phase | What the script does |
| -- | -- |
| `setup` | The container waits for both nodes and runs the manifest on each one. It installs the module on the processing node, then waits until the nodes share the sessions. |
| `live` | The specs `live-*` run with both nodes up. |
| `restart-before` | The spec `restart-before` saves values from the page. |
| `restart-browsing` | The script restarts the browsing node, and the spec `restart-check` runs. |
| `restart-processing` | The script restarts the processing node, and the spec `restart-check` runs again. |
| `down-before` | The script stops the processing node, and the spec `down-before` runs against the browsing node. |
| `down-after` | The script starts the processing node again, and the spec `down-after` runs. |

The reports of each phase go to `tests/results/cluster/<date and time>/<phase>`. These variables of
`tests/set-env.cluster.sh` have a default, and a variable that the shell already holds keeps its value:

| Variable | Default | Meaning |
| -- | -- | -- |
| `CLUSTER_PROJECT_NAME` | `jahia-sudo-cluster` | The Compose project of the cluster. |
| `CLUSTER_MANIFEST` | `provisioning-manifest-cluster.yml` | The provisioning manifest of the cluster. |
| `MARIADB_IMAGE` | `mariadb:10-focal` | The Docker image of the database. |
| `CLUSTER_DB_PASSWORD` | `jahia` | The password of the database user. |
| `CLUSTER_DB_ROOT_PASSWORD` | `root1234` | The root password of the database. |
| `CLUSTER_PROCESSING_ID` | `sudo-processing` | The `cluster.node.serverId` of the processing node. |
| `CLUSTER_BROWSING_ID` | `sudo-browsing` | The `cluster.node.serverId` of the browsing node. |
| `CLUSTER_NODE_HEAP` | `3g` | The maximum heap of each node. |
| `CLUSTER_PROCESSING_PORT` | `8092` | The port of this machine for the processing node. |
| `CLUSTER_BROWSING_PORT` | `8093` | The port of this machine for the browsing node. |
| `CLUSTER_MAILPIT_UI_PORT` | `18027` | The port of this machine for the web interface of Mailpit. |
| `CLUSTER_MAILPIT_SMTP_PORT` | `11027` | The port of this machine for the SMTP port of Mailpit. |
| `CLUSTER_PATIENCE_SECONDS` | `600` | How long a script waits for a node to answer after a start or a restart. |

The values for the database are fixtures of a throwaway stack. Never use them elsewhere.

| Spec | What the spec checks |
|---|---|
| `live-01-elevation.cy.ts` | An elevation that one node granted works on the other node, and a drop on the other node ends it. The elevation ends on both nodes at its expiry. The command `sudo:revoke-all` on one node ends the elevation on the other node. Wrong proofs on both nodes count together toward the limit. |
| `live-03-cluster-link.cy.ts` | A node that loses the topic of the cluster honours and grants no elevation. The node honours the elevations again once it links again. A node that missed a revocation ends the elevation within the timer of the other node, and `sudo:revoke-all` names that node as silent. A Groovy script of the tests cuts the link: the module ships no hook for it. |
| `live-02-settings.cy.ts` | A save on the browsing node reaches both nodes and their files, and sends one mail with its author. An edit of the file on the processing node reaches the other node, and sends one mail with no author. |
| `live-05-budget-and-deny.cy.ts` | A user who elevates on one node and then on the other meets one budget of grants, and `sudo:revoke-all` gives it back on both nodes. A node cut off from the topic keeps deny with its allowed addresses: root from outside is refused, and the audit names `root-login=deny-kept`. |
| `restart-before.cy.ts` | A save from the page of the browsing node reaches the settings and the file of both nodes. |
| `restart-check.cy.ts` | After the restart of a node, the settings and the file keep the saved values, and both nodes give the same revision. |
| `down-before.cy.ts` | With the processing node stopped, a save on the browsing node is audited, and no mail leaves. |
| `down-after.cy.ts` | The processing node reads the change at its start, and sends one mail. |

The cluster suite does not cover these cases:

- a cluster of more than two nodes,
- a real load balancer and sticky sessions: the specs choose the node of each request,
- a network partition. The specs cut the link of one node to the topic with a script instead,
- clocks that are not synchronized. Only the unit tests cover them,
- the survival of an elevation across a restart of a node. Only the unit tests cover it,
- the first start of a new node, and a node with an emptied data directory,
- the `totp` proof.

## Limits

- In a cluster, another node honours an elevation only if it holds the same revision of the settings.
  Its epoch must not be newer. Jahia must replicate the configuration, and the clocks must be
  synchronized for the expiry. Use sticky sessions and the module `distributed-sessions`.
- In a Jahia cluster, a new user can be unknown for 600 seconds on the node that created it. This
  happens if another node looks the user up within about a second of the creation. A session of
  this user is then guest on that node, with or without this module. See
  [A new user on another node](#a-new-user-on-another-node).
- A grant gives the session a new identifier. A request that still sends the old cookie, such as a
  request in parallel with the grant, runs as guest.
- The count of attempts is in the memory of each node. A restart of the node clears it. In a cluster,
  a wrong proof on one node counts on every node, but a valid proof clears the count on one node only.
- If `sudo:revoke-all` fails because the other nodes could not be told, it ended the elevations of one
  node only. Run it on each node.
- A node of a cluster that knows that it cannot hear the other nodes grants and honours no
  elevation. With `rootLogin = deny` and no key `rootLogin.allowedIps`, such a node ignores deny
  meanwhile. A
  node that starts honours no elevation until another node answered it, or for 35 seconds when the
  node is alone.
- A node knows that it cannot hear the others in three cases. The topic service is gone, the node
  cannot listen, or its messages fail for 15 seconds. In a partition of the network, each side can
  still have a working topic. A revocation that happened while a node was cut off reaches that node
  at the first message that it hears after the link returns. Until then, the node honours what its
  own state allows.
- A user has a budget of 10 grants on each node in the duration of an elevation plus 120 seconds.
  The nodes share their grants. A user who holds sessions on several nodes at the same instant can
  still get 10 grants on each node. A message `granted` that the cluster loses has the same effect.
  See [Budget of grants](#budget-of-grants).
- A crash of a node can lose the ends and the grants of its last second from its file. In a cluster,
  the other nodes still hold them. See [Restart of the module](#restart-of-the-module).
- The first start of a new node, or of a node whose Karaf data directory is empty, ends every
  elevation of the cluster. A node that cannot read its state file does the same at its start.
- If the module cannot write its file of revocation state, it removes the old file, so a restart ends
  every elevation. If the module cannot remove the file either, a restart can honour an elevation
  that a revocation ended, until another node tells the revocation again. The audit line
  `REVOCATION_STATE_FAILED` and the error of `sudo:revoke-all` warn about this case.
- The provisioning API and the JCR commands API refuse a request that signed in through an HTTP
  session. An elevation does not apply to these two APIs.
- The entry of the navigation bar reloads the page at the start, at the end and at the expiry of an
  elevation. A user loses what they did not save. During an elevation, the header of the page can
  still show the real user, because Jahia builds it from the HTTP session.
- The reload at the expiry comes from a timer in the browser. If the timer does not run, the page
  stays as it was until the user reloads it, and it can then still look elevated. The server ends
  the elevation on time in any case, because it checks the time at each request.
- A save of the settings ends every elevation, also the elevation of the user who saves. If the
  elevation gave the user the access to the page, the user must elevate again.
- A save of the settings takes a lock on the node where it runs. It compares the revision with the
  configuration that this node reads. In a cluster, two users can save on two nodes at the same time,
  and both saves can pass. A node can also accept a save of a page that was read before the node
  received a change of another node. The later write wins, and the page did not show the change that
  the write overwrites. The audit log shows both changes.
- A failed save on one node of a cluster leaves its author announced on the other nodes for 60
  seconds. A change of the file with the same revision, made in this time, would show this author
  instead of an unknown author. The node that failed forgets the announcement at once. A message that
  tells the other nodes would change the format of the cluster messages, so the module does not send it.
- A message `saved` can be ignored in a cluster whose nodes run JVMs of different versions. The module
  checks the text of a message with the Unicode data of the JVM of the node that receives it. A
  character that a newer JVM classes as a format character can pass on an older JVM. A message that
  holds it is then not valid on the newer node, which reports the change as a change of the file.
- A failure of a proof counts on one node only for some users. Their JCR path is longer than 512
  characters, or it holds a format character. See [Failed proofs](#failed-proofs).
- A user whose JCR path holds `|` cannot elevate: the record of an elevation uses `|` as its
  separator. The module refuses the elevation after the proof and writes `GRANT_NOT_STORABLE`.
- A rule that names a group trusts whoever manages the group. A site administrator manages the groups
  of a site, and the module writes no audit line when a membership changes. See [Rules](#rules).
- The refusal of the login of root before Jahia checks the password needs `SudoAuthValve` in front
  of the valve that checks the password. The valve asks for the first place of the pipeline, and
  another module can ask for the same place: the MFA modules do. This module does not set the order
  of two valves at the same place. If another valve runs first, the module refuses root after the
  pipeline, when the password was already checked. The check of the servlet filter does not depend on
  this order.
- The settings page edits the file through the ConfigurationAdmin of OSGi. If no file of `karaf/etc`
  holds the configuration, Karaf alone keeps the change, and it can lose the change when the module
  is installed again.
- The page cannot change a key that the file writes with a placeholder `${...}`. Change it in the
  file.
- The mail about a change is a notification, not a control. A failed mail never blocks a change. A
  person who can edit the file, or who can switch off the mail service of Jahia, can avoid the mail.
- The module sends its mail through the mail service of Jahia. If this service is off, the module
  sends no mail, and it writes a warning in the audit log.
- The module notices a change that it did not see, such as an edit made while the module was off, at
  its next start only. It needs its file of the last settings in `karaf/data/jahia-sudo` for this.
  If Karaf names no data folder, the module cannot tell about such a change.
- The module audits each refused sign-in of root as `ROOT_LOGIN_REFUSED`, with no bound and before the
  authentication. This is by design: each refused sign-in of root is a record. The volume of the log
  follows the number of such requests. The rate limit for them belongs to the reverse proxy.
- In a cluster, only the processing node sends the mail. A change with no announcement counts as a
  change of the file of this node or of another node, with an unknown author. If the processing node
  is down, it reports the change at its next start.
- A member of the cluster that sends false messages can end every elevation. It can make the module
  refuse the elevations of a user for one window, and name a false author for a change. It cannot
  grant an elevation. Such a member can already change the replicated configuration.
- A node refuses an elevation that ended alone only if the node knows the end. The message reaches
  the other nodes within milliseconds. A write of the session before the message arrives can bring
  the elevation back on a node for these milliseconds. The next request on a node that knows the end
  removes the elevation.
- A node that was stopped or cut off gets the 20 newest ended elevations at once. It gets the older
  ones with the timer of the other nodes, 160 every 30 seconds. Until then, a write of the session
  can bring back one of these older elevations, and this node honours the elevation.
- The module `distributed-sessions` saves the sessions of a node in a file when the node stops. The
  module restores the sessions at the next start of a cluster with no session. A node refuses a
  restored elevation that the node ended alone, because its file of revocation state keeps the list.
  A node that never knew the end honours the elevation until another node tells the end.
- A cluster can hold nodes of two versions of the module. A node of the earlier version does not read
  an elevation of the later version, and ends the elevation. Such a node also ignores the `ended`
  messages.
- The cluster suite runs two nodes, with no load balancer. It does not cover a partition, unsynchronized
  clocks, or the survival of an elevation across a restart of a node. See
  [Tests in a cluster](#tests-in-a-cluster).
- The permission `adminSudo` is as strong as root. Anyone who can edit the roles or the group
  `administrators` can get it.
- The accessibility of the interface was checked with automated tests and with measurements. It was
  not checked with a screen reader.
- During an elevation, a script that runs in a page of the Jahia server acts as the target account.
  A session of root has the same risk. Such a script can also read the state of an elevation and
  end the elevation. Keep an elevation short, and call `sudo.drop` when the work is done.
- `rootLogin = deny` covers HTTP requests. It does not cover the Karaf SSH console.
- Code that runs inside a request can sign a user in without the authentication pipeline, for
  example a login mutation of another module. When `rootLogin` is `deny` and such code signs root in,
  the module ends the HTTP session at the end of the request. The remaining part of that one request
  already ran as root, and the answer of the login shows that the password is correct.
- The end of an elevation stops later requests only. What the user created during the elevation
  stays. Examples are an account, a role, a token, and a scheduled job that runs later as the
  target account. Use the `REQUEST` events of the audit log to review an elevation.
- A scheduled or background job that starts during an elevation keeps the target account as its
  user.
- A workflow that starts during an elevation records the target account. A publication that a
  reviewer approves later runs as the target account.
- A request that starts during an elevation runs to its end as the target account, even if the
  elevation ends meanwhile. Examples are a long import, a publication and a script.
- The credentials of the target account that a user sets during an elevation stay valid after it.
  Examples are a changed password, a personal API token and a linked single sign-on identity.
- The JCR names the target account in its attribution: `jcr:createdBy`, `jcr:lastModifiedBy`, the
  history and the locks. Only the audit log of the module links these to the real user.
- A WebSocket is never elevated. A GraphQL subscription that opens during an elevation shows the
  view of the real user.
- A module servlet that upgrades a connection by itself, or keeps a request open, is outside the
  WebSocket rule.
- A user who holds the Jahia permission `setUsersPassword` can set a password without the current
  password. Such a user can set the password of a user that a rule names, sign in as that user,
  and then start an elevation. For a user who holds this permission, the `password` proof also
  proves no more than the HTTP session. This permission therefore gives access to each target
  account of each rule. By default, only the root account holds it.
- A site can offer a way to set a new password without the current password, for example a link
  that Jahia sends by email. A person who holds the HTTP session of a user can sometimes use this
  way. The `password` proof then proves no more than the HTTP session for this user.
- When Jahia refuses the access to the system tools during an elevation, the target account stays
  on the server thread after the request. Jahia does the same with the real user when there is no
  elevation. While the module is switched on, the module clears this identity before each access
  check of the system tools. A later access check therefore cannot use the identity of an earlier
  request. The session filter of Jahia clears the identity for every other request.

## Security properties

- A proof is always about the real user. The password of the target account is never used.
- A rule that names a group gives its target account to whoever manages that group. The module
  writes no audit line when a membership changes. See [Rules](#rules).
- The module looks for a rule before it checks a proof.
- The module never stores the target account in the HTTP session. If other code stores it there, the
  module ends the HTTP session.
- The module changes the identifier of the HTTP session when an elevation starts.
- An elevation carries the revision of the settings that granted it, and the revocation epoch that
  the granting node knew. A node honours it only when the revision equals its own and the epoch is
  not older than its own. A new configuration and the command `sudo:revoke-all` move the epoch of
  every node forward, so every earlier elevation ends.
- State that the module cannot read ends every elevation. A restart keeps the elevations that are
  still valid, unless the settings changed.
- A message of another node never grants, extends or unlocks anything. It is input: the module
  validates it, bounds it and writes a line in the audit log when it ignores it. What the messages
  cost a node, in audit lines, writes and answers, is bounded.
- A node of a cluster that knows that it cannot hear the revocations of the other nodes grants and
  honours no elevation. A node knows this in three cases: the topic service is gone, the node cannot
  listen, or its messages fail for 15 seconds. A revocation that happened while a node was cut off
  reaches that node at the first message that the node hears after the link returns. Until then,
  the node honours what its own state allows.
- A node that cannot hear the others never locks root out. With deny and no key
  `rootLogin.allowedIps`, the node opens the direct login of root, and the audit says so. With the
  key, the node keeps deny.
- No user, and no small group of users, can end the elevations of other users by filling the list of
  ended elevations. A user gets 10 grants at most on each node in the window of the budget, also
  across a restart. Only a revocation gives the budgets back: the command `sudo:revoke-all`, or the message of
  another node that revokes. See
  [Budget of grants](#budget-of-grants).
- A request never waits for a write of the file of revocation state.
- Only the processing node sends the mail about a change. A single server is its own processing node.
- The module writes no state in the JCR. It keeps two small files in `karaf/data/jahia-sudo`.
- The module checks the rule again at each request of an elevation.
- A request that brings its own credentials, such as a token or a Basic header, is never elevated.
- A request that asks to upgrade to a WebSocket is never elevated, so a socket never holds the
  target account.
- Two servlet filters protect the identity of each request. `SudoFilter` switches the identity and
  restores it. `SudoShiroSessionFilter` keeps the login of the access check of the system tools out
  of the HTTP session, so this login never outlives an elevation.
- The module applies the rules of the root login in the valve and in the servlet filter. The check
  of the filter does not depend on the place of the valve. The check of the valve before the password
  does: see [Limits](#limits).
- The audit log never holds a proof. The module removes control characters, format characters and
  Unicode separators of lines and paragraphs from each value that it writes in the audit log.
- A proof must show more than the HTTP session shows. The module refuses an authenticator that the
  user enrolled during the current HTTP session, or too recently.
- The settings API checks the permission `adminSudo` before it reads the configuration and before it
  reads the arguments of a save. A refusal reveals nothing: the answer is `Access denied`, with no
  setting, no rule and no warning, whatever the arguments.
- A value that the module cannot use never gives more access. This includes an empty value and a
  value with a placeholder `${`. An empty target or an empty list of proofs skips the rule, so the
  rule never gives root or the `password` proof by mistake.
- The settings page and the file use the same validation. The page refuses what the module would
  ignore or replace.
- A save needs the revision that the page read, so on one node it never overwrites a change that the
  page did not show. In a cluster, two saves on two nodes at the same time can both pass: see
  [Limits](#limits). A field that a save omits keeps its value. A risky change needs a confirmation.
- The audit log and the mail never cut a value or a list without saying so. The audit log names the
  keys that changed, and never holds a value or a proof.
