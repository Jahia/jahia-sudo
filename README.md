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

The version is `1.0.0-SNAPSHOT`. The module has unit tests, front-end tests, and end-to-end tests
that run on one Jahia server in Docker.

The module has an entry in the navigation bar, a settings page in the server administration, and a
mail about each change of the configuration. It protects the GraphQL API, the system tools and the
WebSockets of Jahia. The end-to-end tests passed on Jahia 8.2.3.0 and on Jahia 8.2.4.0-SNAPSHOT.
See [Tests](#tests).

The SonarQube analysis of the module passes the Quality Gate, with no open issue. It reports one
security hotspot, on the constant that holds the name of the proof type `password`. The hotspot was
reviewed: the value is the name of a type of proof, not a secret. Do not install the module on a
production server before these steps are done:

- a test in a cluster,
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
- For the `totp` proof only: the MFA modules `mfa-factors-extensions` and `mfa-factors-totp`, in a
  version that provides the service `MfaStepUpVerifier`.
- For the mail about a change: the mail settings of Jahia, with the mail service switched on.
- To build the module: a JDK 17 or later, and network access. See [Build](#build).

## Terms

- **Elevation**: the time during which the requests of an HTTP session run as another account.
- **Real user**: the user that signed in.
- **Target account**: the account that the real user acts as during an elevation.
- **Proof**: what the real user gives to prove their identity again.
- **Rule**: one entry of the configuration that names who may act as which target account.
- **Revision**: a hash of the values that the module reads. The settings page sends it back with a
  save, so that a save never overwrites a change that the page did not show.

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
- The module restarts.
- The real user does not match the rule any more, for example after a removal from a group.
- The account of the real user or the target account is locked or deleted.

The module writes nothing in the JCR for an elevation. The elevation is one attribute of the HTTP
session, and the HTTP session always holds the real user. A servlet filter, `SudoFilter`, changes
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

A value that the module cannot use never gives more access. A number that is out of range becomes
its default, and a rule that is not valid is left out. The module writes one warning in the log for
each such value, and the Karaf command `sudo:status` and the settings page show the same warnings.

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
- An empty `enabled` switches the module off, an empty number takes its default, an empty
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

A user name, a group name and a target account cannot hold `|` or a control character. They cannot
hold a format character or a Unicode separator of lines or paragraphs either. Format characters include the characters
that change the direction of the text, and the characters of zero width. Such a name is refused as a
name that holds characters that are not allowed.

A key that the file writes with a placeholder that resolves to a value is used. A save of the
settings page keeps such a key as it is, and the page cannot change it. Change it in the file.

The module counts each proof that it checks. After `elevation.maxAttempts` attempts, the module
refuses each elevation of this user until the window ends. A valid proof clears the count. The
module never locks an account.

### Rules

Without a rule, nobody can start an elevation.

- `<id>` is a name that you choose. It holds letters, digits, `-` and `_`.
- In `users`, a name such as `alice` means the global user of that name. A JCR path such as
  `/sites/acme/users/bob` means the user at that path.
- In `groups`, `sudoers` means a global group, and `editors:acme` means the group `editors` of the
  site `acme`.
- The module ignores the groups `guest`, `users` and `site-users`, because these groups hold every
  user.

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
the warnings of the module. The buttons "Save the settings" and "Undo my changes" are in the header
of the page. The Enter key in a field saves too. The fields are frozen while a save runs.

A save works in this order:

1. The module checks the permission `adminSudo`.
2. The module compares the revision that the page read with the revision of the configuration now. If
   they differ, the save ends with the status `CONFLICT`, and nothing is written. The page then
   offers to load the settings again.
3. The module checks the values with the code that reads the file. The page therefore refuses each
   value that the module would ignore or replace. A value may hold 2000 characters at most.
4. The module asks for a confirmation of a risky change. The page shows a dialog for each one:
   - `rootLogin = deny`, when the configuration does not deny root yet.
   - No rule, when the configuration holds a rule now.
5. The module writes the configuration. It writes no key whose value is its default, unless the file
   already holds the key. It writes no empty value: a field that the page leaves empty removes its
   key from the file, so the module uses the default. A rule that the page removed loses its keys. A
   key that the module does not know stays.
6. The module waits at most 5 seconds until it has read the new configuration, then it answers.

A save ends every elevation, also the elevation of the user who saves. The page says so. If the
account of the user cannot open the page without the elevation, the user must elevate again.

The file `karaf/etc/org.jahia.community.sudo.cfg` stays the source of truth. A save goes through the
ConfigurationAdmin of OSGi, and Felix FileInstall writes the file. The file keeps its first line and
its comments. The page reads the configuration again each time it loads.

If no file of `karaf/etc` holds the configuration, Karaf alone keeps a change from the page. Karaf
can lose this change when the module is installed again. The page and the command `sudo:status` show
a warning in this case.

The page asks for a confirmation before the user leaves it with unsaved changes.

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
- The module starts, and the configuration differs from the last settings that the module saw. The
  change happened while the module was not running.

The module keeps the last settings that it saw in `karaf/data/jahia-sudo/last-settings.properties`.
The first start after the installation sends no mail.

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

In a cluster, each node may send its own mail, and may record the change as coming from the file.
This behaviour is not verified on a cluster.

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
| `DISABLED` | The module is switched off. |
| `NOT_SESSION_AUTHENTICATED` | The request is anonymous, or it did not sign in through an HTTP session. |
| `ALREADY_ROOT` | The real user is the root account. |
| `NOT_ALLOWED` | No rule lets this user act as this target account with this type of proof. |
| `PROOF_UNAVAILABLE` | The server cannot check this type of proof, for example `totp` without the MFA modules. |
| `PROOF_FAILED` | The proof is wrong, or the module does not accept it, for example an authenticator that is too recent. |
| `THROTTLED` | The user tried too many proofs in the window. |
| `TARGET_UNAVAILABLE` | The target account does not exist or is locked. |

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

The mutation `sudo.saveSettings` takes the whole form: every field of `settings`, except the three
read-only fields `revision`, `warnings` and `fileBacked`. It takes the revision that the caller read
too. A rule that is not in the list is removed.

```graphql
mutation Save($settings: SudoSettingsForm!, $revision: String!) {
  sudo {
    saveSettings(settings: $settings, revision: $revision, confirmRootLoginDeny: false, confirmNoRule: false) {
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
module read the new configuration before the answer. The field `confirmations` holds `ROOT_LOGIN_DENY`
or `NO_RULE`. The arguments `confirmRootLoginDeny` and `confirmNoRule` confirm them.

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

The page checks a number in the browser too. It then shows the code `NOT_A_NUMBER`, which the
server never sends.

## Karaf commands

| Command | Effect |
| -- | -- |
| `sudo:status` | The command shows the settings, the rules, the state of the mail and the configuration warnings of the node. |
| `sudo:revoke-all` | The command ends every elevation that the node granted. |

Both commands need the role `admin` of the Karaf console.

The command `sudo:status` shows the state of the mail about a change on the line
`Mail about a change of the configuration`. The line says `on` or `off`. It adds a warning in two cases. The mail service of Jahia is not set up, or the last
mail could not be sent. If no file of `karaf/etc` holds the configuration, the command also shows a warning.

## Audit log

The module writes its audit events with the logger `org.jahia.community.sudo.audit`. Send this
logger to a file of its own in `log4j2.xml` to keep the events apart from the server log.

| Event | Level | When the module writes it |
| -- | -- | -- |
| `GRANTED` | INFO | An elevation starts. The event names the real user, the target account, the rule and the type of proof. |
| `REFUSED` | WARN | The module refuses an elevation. The event gives the reason. |
| `REQUEST` | INFO | A request runs as the target account. The event names the real user, the method and the URI. |
| `ACCESS_CHECK` | INFO | The access check of the system tools runs as the target account. |
| `ENDED` | INFO | An elevation ends before the user asks for it. The event gives the reason. |
| `DROPPED` | INFO | The user ends the elevation. |
| `REVOKED_ALL` | WARN | An operator runs `sudo:revoke-all`. |
| `ROOT_LOGIN_REFUSED` | WARN | The module refuses root, because the direct login of root is denied. The event shows the address that the module compared, and the address that Tomcat gives. |
| `WEBSOCKET_NOT_ELEVATED` | INFO | An elevated session opens a WebSocket. The event names the real user, the target account, the method, the URI and the address. |
| `SESSION_INVALIDATED` | ERROR | The module ends an HTTP session that holds the target account of its own elevation. |
| `SETTINGS_CHANGED` | INFO | The configuration changed. The event gives `via`, `user` and the names of the changed keys. |
| `SETTINGS_SAVE_REFUSED` | WARN, or INFO for `CONFIRMATION_REQUIRED` | The settings API refuses a save. The event gives `reason`, `user` and `ip`. |
| `SETTINGS_READ_REFUSED` | WARN | The settings API refuses a read, because the user has no permission `adminSudo`. |
| `NOTIFICATION_SENT` | INFO | The module sent the mail about a change. The event names the changed keys. |
| `NOTIFICATION_NOT_SENT` | WARN | The module did not send the mail about a change. The event gives the `reason` and the keys. |
| `SETTINGS_SNAPSHOT_FAILED` | WARN | The module could not read or write the file of the last settings. The event gives the `operation` and the class of the error. |
| `CONFIG_FILE_UNREADABLE` | WARN | The module could not read the configuration file again to find its placeholders. The event gives the `file` and the `reason`. The module still refuses each empty value. |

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
| `file` | The change did not come from the settings page. It is most often an edit of the file, and its author is unknown. |
| `offline` | The module found the change when it started. The change happened while the module was not running. |

The event `SETTINGS_SAVE_REFUSED` has one of these values in `reason`:

| Value | Meaning |
| -- | -- |
| `FORBIDDEN` | The user has no permission `adminSudo`. |
| `CONFLICT` | The configuration changed after the page read it. |
| `INVALID` | A value would be ignored or replaced. The event names the fields, never their values. |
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

During an elevated request, each line of the server log can also show the real user. The module
sets the logging context key `sudo` to a value such as `alice as root`. Add `%X{sudo}` to the
pattern of an appender to print it.

The JCR records the target account as the author of a change made during an elevation. Use the
`REQUEST` events to find the real user.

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
The answer is the same as the answer for a wrong password. The module reads a Basic header with the
decoder of the Jahia core, so the module and Jahia read the same user name.

When the module reads the name, it ignores the case of the letters and the spaces around the name.
The name of a user can differ from the name of root by its case only. While `rootLogin` is `deny`,
such a user cannot sign in with the login form or with a Basic header.

### Protection against a locked root account

The module ignores `rootLogin = deny`, and writes a warning in the log, in each of these cases:

- The module is switched off.
- No rule has root as its target account.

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

The module has three sets of tests.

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

The end-to-end tests do not cover these cases:

- the `totp` proof,
- a cluster, also for the mail about a change,
- a reverse proxy in front of Jahia. The specs write the header of the proxy themselves,
- Jahia 8.2.3.1 to 8.2.3.7,
- a screen reader.

## Limits

- An elevation is valid on the cluster node that granted it. Another node does not accept it.
- The count of attempts is in the memory of each node. A restart of the node clears it.
- `sudo:revoke-all` acts on one node. A change of the configuration file ends the elevations of a
  node as soon as the node gets the change.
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
- In a cluster, each node can send its own mail and record the same change as a change of the file.
  This is not verified on a cluster.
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
- The module looks for a rule before it checks a proof.
- The module never stores the target account in the HTTP session. If other code stores it there, the
  module ends the HTTP session.
- The module changes the identifier of the HTTP session when an elevation starts.
- An elevation carries a random value of the node that granted it. A new configuration, the command
  `sudo:revoke-all` and a restart change this value, and every earlier elevation ends.
- The module checks the rule again at each request of an elevation.
- A request that brings its own credentials, such as a token or a Basic header, is never elevated.
- A request that asks to upgrade to a WebSocket is never elevated, so a socket never holds the
  target account.
- Two servlet filters protect the identity of each request. `SudoFilter` switches the identity and
  restores it. `SudoShiroSessionFilter` keeps the login of the access check of the system tools out
  of the HTTP session, so this login never outlives an elevation.
- The module applies the rules of the root login in the valve and in the servlet filter. The check
  of the filter does not depend on the place of the valve.
- The audit log never holds a proof. The module removes control characters, format characters and
  Unicode separators of lines and paragraphs from each value that it writes in the audit log.
- A proof must show more than the HTTP session shows. The module refuses an authenticator that the
  user enrolled during the current HTTP session, or too recently.
- The settings API checks the permission `adminSudo` before it reads the configuration. A refusal
  reveals nothing: the answer is `Access denied`, with no setting, no rule and no warning.
- A value that the module cannot use never gives more access. This includes an empty value and a
  value with a placeholder `${`. An empty target or an empty list of proofs skips the rule, so the
  rule never gives root or the `password` proof by mistake.
- The settings page and the file use the same validation. The page refuses what the module would
  ignore or replace.
- A save needs the revision that the page read, so it never overwrites a change that the page did not
  show. A risky change needs a confirmation.
- The audit log and the mail never cut a value or a list without saying so. The audit log names the
  keys that changed, and never holds a value or a proof.
