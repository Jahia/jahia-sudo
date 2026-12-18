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

Build the module with Java 11:

```bash
JAVA_HOME=/path/to/jdk-11 mvn clean install
```

## Status

The version is `1.0.0-SNAPSHOT`. The module has unit tests, and end-to-end tests that run on one
Jahia server in Docker. The module protects the GraphQL API, the system tools and the WebSockets of
Jahia. The end-to-end tests passed on Jahia 8.2.3.0 and on Jahia 8.2.4.0-SNAPSHOT.
See [Tests](#tests). The SonarQube analysis of the module passes the Quality Gate, with no open
finding. Do not install the module on a production server before these steps are done:

- a test in a cluster,
- a test behind a reverse proxy,
- for the `totp` proof, a release of the MFA modules that provides the service `MfaStepUpVerifier`,
- a test of the `totp` proof on a Jahia server,
- a security audit,
- a release version.

The module is a community module, so it has no Jahia module signature.

## Requirements

- Jahia 8.2.3.0 or later.
- The module `graphql-dxm-provider`.
- For the `totp` proof only: the MFA modules `mfa-factors-extensions` and `mfa-factors-totp`, in a
  version that provides the service `MfaStepUpVerifier`.

## Terms

- **Elevation**: the time during which the requests of an HTTP session run as another account.
- **Real user**: the user that signed in.
- **Target account**: the account that the real user acts as during an elevation.
- **Proof**: what the real user gives to prove their identity again.
- **Rule**: one entry of the configuration that names who may act as which target account.

## How an elevation works

1. A user signs in to Jahia as usual.
2. The user calls the GraphQL mutation `sudo.elevate` and gives a proof.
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
- An operator changes the configuration of the module.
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

The configuration file is `karaf/etc/org.jahia.community.sudo.cfg`. Jahia applies a change of this
file at once, with no restart, and the change ends every elevation.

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

A value that the module cannot use never gives more access. A number that is out of range becomes
its default, and a rule that is not valid is left out. The module writes one warning in the log for
each such value, and the Karaf command `sudo:status` shows the same warnings.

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

## GraphQL API

The API is under the field `sudo` of the query type and of the mutation type. The module has no user
interface.

Jahia gives its GraphQL API to privileged users only, unless a module opens a field. The module
opens the field `sudo` for a request that comes from a page of the same Jahia server. Jahia reads
the origin of a request in the header `Origin`, or in the header `Referer`. A browser sends these
headers. A script must send the header `Origin` with the URL of the Jahia server, or Jahia answers
`Permission denied`.

The file `org.jahia.bundles.api.authorization-jahia-sudo.yml` holds this rule, under the name
`jahia-sudo`. It only lets the request reach the module. The module then applies its own checks to
each request. Jahia installs the file again at each start of the module, so a change in the copy of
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

## Karaf commands

| Command | Effect |
| -- | -- |
| `sudo:status` | The command shows the settings, the rules and the configuration warnings of the node. |
| `sudo:revoke-all` | The command ends every elevation that the node granted. |

Both commands need the role `admin` of the Karaf console.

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

The event `ROOT_LOGIN_REFUSED` has a field `via`. It shows which check refused root:

| Value | Meaning |
| -- | -- |
| `form` | The valve refused a login form that names root. |
| `basic` | The valve refused a Basic header that names root. |
| `session` | The valve refused an HTTP session that holds root. |
| `valve` | The valve refused root that another valve signed in. |
| `filter` | The servlet filter refused a request that the core resolved as root, before any elevation. |
| `request` | The servlet filter ended an HTTP session that held root at the end of a request. |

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

## Tests

The module has two sets of tests.

The unit tests run with the build of the module: `mvn clean install`.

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

The suite has six specs and 42 tests. Each spec acts as a user who is not a privileged user, and as
a visitor, not only as root.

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
changes the port. The stack uses the password `root1234` for root, so do not use the stack for
another purpose than the tests.

The test stack differs from a real server in one point. The file
`tests/assets/org.jahia.bundles.api.authorization-sudo-e2e.yml` lets each request read the name of
its user. A spec uses this name to check which user Jahia sees for a request. Never install this
file on another server.

If every spec fails with the error `Field 'sudo' in type 'Query' is undefined`, the GraphQL schema
broke during the provisioning, before the module was installed. Jahia 8.2.3.0 has a known startup
race that causes this. Run the stack again on a fresh stack: the suite then passes.

The end-to-end tests do not cover these cases:

- the `totp` proof,
- a cluster,
- a reverse proxy in front of Jahia. The specs write the header of the proxy themselves.

## Limits

- An elevation is valid on the cluster node that granted it. Another node does not accept it.
- The count of attempts is in the memory of each node. A restart of the node clears it.
- `sudo:revoke-all` acts on one node. A change of the configuration file ends the elevations of a
  node as soon as the node gets the change.
- The provisioning API and the JCR commands API refuse a request that signed in through an HTTP
  session. An elevation does not apply to these two APIs.
- The module has no user interface.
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
- The audit log never holds a proof. The module removes control characters and Unicode line
  separators from each value that it writes in the audit log.
- A proof must show more than the HTTP session shows. The module refuses an authenticator that the
  user enrolled during the current HTTP session, or too recently.
