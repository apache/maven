<!--
Licensed to the Apache Software Foundation (ASF) under one
or more contributor license agreements.  See the NOTICE file
distributed with this work for additional information
regarding copyright ownership.  The ASF licenses this file
to you under the Apache License, Version 2.0 (the
"License"); you may not use this file except in compliance
with the License.  You may obtain a copy of the License at

  http://www.apache.org/licenses/LICENSE-2.0

Unless required by applicable law or agreed to in writing,
software distributed under the License is distributed on an
"AS IS" BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY
KIND, either express or implied.  See the License for the
specific language governing permissions and limitations
under the License.
-->

# Apache Maven threat model

**Status: proposal for Maven PMC review, not ratified.** It replaces the v0 draft of 2026-07-04.

## Start here

**Is my finding a vulnerability in Maven?** Answer these in order and stop at the first match. §13 has the full test.

| # | If your finding … | Then |
| --- | --- | --- |
| 1 | is in code owned by Plexus, Sisu, MojoHaus, a repository manager or the JDK | report it to that project (§3). Report it here too only if a Maven release ships that code and row 4, 5, 7 or 8 applies through Maven. |
| 2 | reproduces on none of: the latest Maven 3.9.x release, the latest 3.10.x release, the current Maven 4 release candidate; or is in code that is in no release | it is not handled as a vulnerability (§1). |
| 3 | needs the victim to switch off a protection (§5a), or to pass a command-line option that asks for the reported effect | it is not a vulnerability. |
| 4 | is a shared-library method that does not quote, escape or confine what its documentation says it does | **report it privately** (P11). |
| 5 | is Maven writing a credential into an artifact, a deployed file, a default-level log or a file other accounts can read, when nobody asked it to | **report it privately** (P7). |
| 6 | needs the attacker to control the command line, the environment, the user's home directory, the project directory, or a plugin or extension the build runs | it is not a vulnerability: those inputs are trusted (§4), and Maven runs project and plugin code as you (N1). This includes pull requests from strangers built in CI (N2). |
| 7 | starts from a file Maven only reads, resolves, unpacks or copies (a dependency's POM, repository metadata, an archive), or from the network, and makes Maven run code, write outside the destination directory, read a local file it was not asked to read, give away a credential, or skip a check that is on | **report it privately** (P1 to P6, P9). |
| 8 | is another account on the same computer reading your secrets, driving your `mvnd` daemon or running code in your Maven process, without having been given access | **report it privately** (§13 T9). |
| 9 | is high memory or CPU use, a missing signature check, or anything else listed in §9 or §11a | it is not a vulnerability; open a public issue if you want it improved. |

**Where to report.** Send vulnerabilities to `security@apache.org`. Do not use public issues, pull requests or the
users and dev mailing lists. The process is at <https://www.apache.org/security/>.

## §1 Header

- **Project:** Apache Maven: core, Resolver, Wrapper, the daemon (`mvnd`), the build cache extension, and the
  plugins and shared libraries in `apache/maven-*` repositories.
- **Date and author:** 2026-12-31. Proposed by a Maven PMC member from an independent review of code,
  documentation and past CVEs. The mailing lists `security@apache.org` and `private@maven.apache.org` were not read.
- **Commits read:** `apache/maven` `master` 0f78a423, `maven-4.0.x` 1ff96369, `maven-3.10.x` f6b037cd,
  `maven-3.9.x` 407bbb74; `apache/maven-resolver` `master` a3c1e2b1, `maven-resolver-1.9.x` ff47b5c1;
  `maven-wrapper` 0b636df5; `maven-mvnd` e54dd0c9; `maven-build-cache-extension` afc07beb.
- **Supported lines.** The Maven team maintains the last version of the last two series of GA releases, now 3.10.x
  and 3.9.x; older versions get no bug or security fixes. *(documented [history])* `maven-3.9.x` is reserved for
  security fixes and migration compatibility. *(documented [agents])* Maven 4 has no GA release (latest: 4.0.0-rc-7);
  reports against the current release candidate are handled like reports against a supported line. *(inferred, Q2)*

  | Maven line | Latest release | Resolver | Branch |
  | --- | --- | --- | --- |
  | 3.9.x | 3.9.16 | 1.9.27 | `maven-3.9.x` |
  | 3.10.x | 3.10.3 | 2.0.27 | `maven-3.10.x` |
  | 4.0.x (pre-GA) | 4.0.0-rc-7 | 2.0.23 | `maven-4.0.x` |
  | 4.2 (development) | none | 2.0.27 | `master` |

- **Version binding:** a report against release *N* is triaged against this file as it stood when *N* was released.
  Code that is in no release is not triaged as a vulnerability (T2). Some properties were first implemented in a
  particular release; whether each is owed to every supported line is Q2.
- **Provenance tags.** *(documented)*: stated in Maven's documentation, linked. *(precedent)*: the project published
  an advisory or CVE for this. *(observed)*: what the code does at the commits above, or what a released version
  did in a local run; this shows behavior, not a promise. *(maintainer)*: confirmed by the PMC; none yet.
  *(inferred, Qn)*: reasoning that the PMC has not confirmed; question *n* in §14 must settle it.
- **Confidence:** tags in this file, legend excluded: 30 documented, 11 precedent, 20 observed, 0 maintainer, 29 inferred.

**What Maven is.** Maven builds software from a project description (`pom.xml`). It downloads the plugins,
extensions and dependencies the project names from remote repositories into a local repository, then runs the
plugins, which compile, test, package and publish the project. Maven is started by a developer or a CI job as
`mvn`, through the project's `mvnw` script, or through the `mvnd` daemon.

## §2 Scope and intended use

**Intended use.** Building a project whose `pom.xml`, code, dependencies and repositories the user trusts.
*(documented [security])*

**Deployment settings.** The same behavior is harmless in one setting and a vulnerability in another, so each
statement in §8 and §9 names the settings it assumes.

| Id | Setting | Who controls the project directory | What changes |
| --- | --- | --- | --- |
| S1 | Developer machine, own or trusted project | the user | Baseline: §8 holds. |
| S2 | CI building the team's own code | the team | As S1. Every plugin and test can read the job's secrets (N8). |
| S3 | CI building pull requests from strangers, or a developer building a stranger's project | **the attacker** | Maven gives no protection against the project (N1, N2). §8 still holds against third parties. |
| S4 | Local repository, build cache or daemon shared between users, jobs or branches | each sharer | Every writer is trusted like the build itself (N7, N11, N12). |
| S5 | Repository manager or mirror between the build and the internet | the user | The manager is a configured repository: code it serves runs (N1), files it serves are not authenticated (N3), P3 to P6 still apply to it. |

**Components.** Plugins are grouped by what they do, not listed one by one; the examples are not a census.

| Family | Examples | Acts outside the JVM | In this model |
| --- | --- | --- | --- |
| Core and its tools | `apache/maven`: `mvn`, `mvnenc`, `mvnsh`, `mvnup`; `mvnval` on `master` only | reads project and home, runs plugins | yes |
| Resolver and transports | `maven-resolver`, `maven-resolver-ant-tasks`, `maven-wagon` | HTTP(S), local repository | yes |
| Wrapper | `maven-wrapper` (`mvnw`, `maven-wrapper.jar`) | downloads and runs a Maven distribution | yes |
| Daemon | `maven-mvnd`: `master` on Maven 4, `mvnd-1.1.x` on Maven 3.10 | long-lived process, local socket | yes |
| Build cache | `maven-build-cache-extension` (built against Maven 3.9) | local and remote cache | yes |
| Plugins that unpack or repackage archives | dependency, assembly, war, ear, shade, javadoc, plugin-tools | writes files named by archive entries | yes |
| Plugins that start processes | surefire, compiler, javadoc, invoker, release, scm, gpg, jarsigner | child processes | yes |
| Plugins that write or delete outside `target/` | install, clean, release, scm-publish | local repository, source tree, SCM | yes |
| Plugins that upload | deploy, site, scm-publish, release | remote repository or site, with credentials | yes |
| Plugins that copy or filter files | resources, war, assembly, remote-resources | file contents with `${…}` replaced | yes |
| Generators and reports | archetype, site and the Doxia stack, report plugins | generated projects and HTML | yes |
| Shared libraries | maven-shared-utils, maven-filtering, maven-archiver, maven-invoker | depends on the caller | yes, by documented contract (P11) |

On plugin and shared-library repositories `master` is built against Maven 3.9 and a `<repository>-4.x` branch
holds the Maven 4 version. *(observed [split])* A finding is triaged against the branch a release was cut from.

## §3 Out of scope (explicit non-goals)

**Owned by someone else.** A flaw here is reported to the owner. It is also a Maven vulnerability only under §13 T1.

| Code | Owner and reporting channel |
| --- | --- |
| `org.codehaus.plexus:*` (plexus-utils, plexus-archiver, plexus-xml, plexus-interpolation, …) | Plexus: private advisory on the repository *(documented [plexus])* |
| `org.eclipse.sisu:*` | Eclipse Foundation security process *(documented [sisu])* |
| `org.codehaus.mojo:*` (exec, versions, build-helper, …) | MojoHaus: private advisory on the repository *(documented [mojohaus])* |
| Other third-party plugins, extensions and libraries | their authors |
| Repository managers, Maven Central, CI services, IDEs, the JDK, the operating system | their vendors |

**Not goals of Maven.**
- Building untrusted code safely. Isolation is the user's job. *(documented [security])*
- The security of what a build produces, including sites and applications it generates. *(inferred, Q9)*
- Parent POMs, `maven-site`, skins, `maven-studies`, `maven-integration-testing`, and the CI configuration of the
  Maven repositories: no runtime surface in a user's build, or not a released product. *(inferred, Q9)*
- Test code and integration-test fixtures inside Maven repositories. *(inferred, Q9)*

## §4 Trust boundaries and data flow

Every input belongs to one class at a time. The class, not the file type, decides the triage outcome.

| Class | Inputs | Trust |
| --- | --- | --- |
| **A. Invocation** | command line, environment (`MAVEN_OPTS`, `MAVEN_ARGS`), Maven installation, user home (`~/.m2/settings.xml`, `settings-security.xml`, `toolchains.xml`, `extensions.xml`, `~/.m2/ext`, `~/.mavenrc`) | Trusted. Whoever controls these controls the build. *(inferred, Q3)* |
| **B. Project directory** | `pom.xml`, parent and module POMs on disk, `.mvn/` (`jvm.config`, `maven.config`, `extensions.xml`, and on Maven 4 `settings.xml` and `maven-*.properties`), `mvnw` and `.mvn/wrapper/`, sources, tests | Trusted as code. Maven runs it. *(documented [security])* |
| **C. Executed artifacts** | plugins, extensions and their dependencies; any artifact the build puts on a class path and runs (tests, annotation processors) | Trusted as code. *(documented [security])* |
| **D. Data artifacts** | dependency POMs and `maven-metadata.xml` read during resolution, checksum files, archives a plugin unpacks or repackages, files it copies or filters, cache entries it restores | **Not trusted to act.** Maven must only read them. *(precedent [zip], inferred Q1)* |
| **E. Network** | anyone on the path to a repository, and any server Maven contacts, including redirect targets and repositories named in dependency POMs | **Not trusted.** *(precedent [cve-2013], [cve-2021])* |
| **F. Local shared state** | local repository, build cache, `mvnd` daemon and registry, temporary files, `~/.m2/wrapper` | Trusted to the extent of its writers. Private to one account by default. *(inferred, Q4)* |

A dependency JAR is class D while Maven resolves, unpacks or copies it, and class C once the build runs it. The
distribution that `mvnw` downloads is class E until a configured checksum has been verified (P9), and class A
once installed.

**Terms.** *Maven-owned code*: code released from an `apache/maven` or `apache/maven-*` repository. *Destination*:
the directory an operation is configured to write to (the output directory of an unpack, the project directory
for a cache restore, the local repository for a download, the installation directory for the Wrapper). *Secret*:
a password, token or key from settings, `settings-security.xml` or the environment. *Option*: a command-line
option or `-D` user property, not a plugin parameter set in a POM. *The attacker*: the party the report says
gains something; if the report names none, T6, T7 and T9 do not match.

Maven reads class A and B files before it has checked anything: `.mvn/jvm.config` supplies JVM options to the
launcher *(observed [jvmcfg])*, `.mvn/maven.config` supplies command-line options and `.mvn/extensions.xml` loads
extensions *(observed [cli39])*, and Maven 4 also reads `.mvn/settings.xml`, `.mvn/maven-user.properties` and
`~/.m2/ext/*.jar` *(observed [sysprops], [m2conf])*. No goal is safe to run in an untrusted project directory;
`mvn --version` and `mvn validate` are not exceptions.

**Reachability test.** A static-analysis or AI finding is a candidate only if the flawed code is reached with a
class D or E value, breaks a documented library contract (P11), or leaks a secret with no attacker (P7). A sink
that only ever receives class A, B or C values is not a finding.

## §5 Assumptions about the environment

- Maven runs with the full rights of the account that starts it; it has no reduced-privilege mode. *(inferred, Q3)*
- The account's home directory, the Maven installation and the project directory are writable only by parties
  the user trusts. *(inferred, Q4)*
- TLS trust comes from the JDK trust store. The Wrapper also uses the operating system's store. *(documented [wrapper])*
- During a build Maven reads the environment and settings, opens connections to every repository that the
  settings, the project and its dependencies' POMs name, writes the local repository and `target/`, and starts
  child processes. *(inferred, Q3)*
- The local repository is used by one account. Concurrent builds by that account are supported through
  Resolver's locking; this is for correctness, not for isolation between users. *(inferred, Q4)*

## §5a Build-time and configuration variants

| Setting | Default | Less safe value and its effect | Triage |
| --- | --- | --- | --- |
| External `http://` repositories | blocked by a mirror in `conf/settings.xml`, on all four lines *(observed [blocker])* | removing the mirror, or a custom settings file without it, lets a network attacker replace artifacts | T3 |
| TLS certificate and host name checks | on *(observed [tls])* | `aether.transport.https.securityMode=insecure` (`aether.connector.https.securityMode` on Resolver 1.9) | T3 |
| Checksum mismatch | Maven 3.9.16 and 3.10.3: warning, build continues. Maven 4.0.0-rc-7: build fails. *(observed [chk-run])* | `-c`, or `checksumPolicy` `warn` or `ignore` | N4, Q5 |
| Repositories declared in dependency POMs | followed *(documented [cve-2021])* | n/a; `-itr` turns it off *(observed [itr])* | N5 |
| Settings credentials for a repository that only a dependency POM declares | not applied *(observed [auth], Resolver `master`)* | `aether.remoteRepositoryManager.authToDescriptorRepositories=true` | T3 |
| Trusted checksums, remote repository filtering | off *(documented [expected], [rrf])* | n/a; opt-in protections | P5 when on |
| Wrapper distribution checksum | not set *(documented [wrapper])* | n/a; opt-in protection | P9 when set |
| `mvnd` socket | loopback TCP plus a 16-byte token *(observed [mvnd])* | n/a | P8 |
| Build cache remote save | off *(documented [cache-remote])* | `maven.build.cache.remote.save.enabled=true` makes this build a cache writer | N12 |
| Maven 4 consumer POM flattening | off; the deployed POM keeps `<build>` and `<properties>` *(documented [wn4])* | n/a | N14 |

## §6 Assumptions about inputs

| Input | Class | Can an attacker control it? | Notes |
| --- | --- | --- | --- |
| Command line, `MAVEN_OPTS`, `MAVEN_ARGS`, system properties | A | no | In S3 the project supplies some through `.mvn/`; then they are class B. |
| `settings.xml`, `settings-security.xml`, `toolchains.xml`, user and installation `extensions.xml` | A | no | Hold credentials. |
| `pom.xml`, `.mvn/*`, sources, tests, wrapper files | B | only in S3 | Then N2 applies. |
| Plugin, extension and executed dependency JARs | C | whoever publishes or serves them | Not authenticated (N3). |
| Dependency POMs, `maven-metadata.xml`, checksum files | D | whoever publishes or serves them | Parsed with DTDs and external entities disabled. *(observed [xml])* |
| Archive entries: names, link targets, sizes | D | whoever built the archive | P3. |
| File contents that a plugin filters or copies | D | whoever supplies the file | Filtering interpolates `${…}` from the build; it must not run code. *(inferred, Q1)* |
| HTTP responses, redirects, TLS handshakes | E | network or server | P1, P2, P6. |
| Remote build cache entries | D and E | every cache writer | P3 for paths; contents are N12. |
| Local repository contents | F | every writer | Not re-verified (N7). |

Maven does not bound the size of POMs, metadata, dependency graphs, archives or responses in general (N10).

## §7 Adversary model

**In scope.**
- **On-path network attacker** between the build and any repository or download server. *(precedent [cve-2013], [cve-2012], [cve-2021])*
- **Publisher or server of a data artifact** (class D): the author of a dependency, or a repository that serves a
  crafted POM, metadata file or archive. In scope for what Maven-owned code does while reading, unpacking or
  copying it. *(precedent [zip]; inferred, Q1)*
- **Server at a URL Maven was sent to** by a redirect or by a dependency POM: in scope for credential handling
  and for weakening configured checks. *(inferred, Q1)*
- **Another account on the same computer** that has not been given access to the user's files. *(inferred, Q4)*

**Out of scope.**
- Anyone who controls class A input, or already runs as the user's account.
- The author of the project being built, and the author or server of anything the build executes (classes B and
  C). *(documented [security])* Their code can do anything the user can.
- An account that was given write access to a shared local repository, build cache or daemon (S4), for what
  the contents it writes make other builds do. P3 still limits where a restored cache entry is written.
- A malicious Maven committer or release manager, and compromise of ASF infrastructure. *(inferred, Q9)*

## §8 Security properties the project provides

A break of any property below is a vulnerability: report it privately. Each holds in S1 to S5 for the in-scope
adversaries of §7, in the default configuration, unless it says otherwise.

- **P1. TLS is verified.** Over HTTPS, Maven, Resolver, Wagon and the Wrapper check the server certificate chain
  and host name. *Break:* a connection succeeds with a certificate that is invalid for the host.
  *(precedent [cve-2013], [cve-2012]; observed [tls])*
- **P2. External plain-HTTP repositories are not used.** Maven 3.8.1 and later refuse `http://` repositories on
  other hosts unless the user removes the block. *Break:* artifacts are fetched over HTTP from another host.
  *(documented [security]; precedent [cve-2021]; observed [blocker])*
- **P3. Unpacking and restoring stay inside the destination.** When Maven-owned code unpacks an archive or
  restores a cache entry, it writes only below the destination directory, whatever the entry names or links say.
  *Break:* a file is created, changed or deleted outside it. *(precedent [zip], [cve-2018], [cve-2023]; observed
  [wrap-zip], [cache-restore])*
- **P4. Reading is not running.** Parsing or resolving a class D file (a POM that is not the project's own or its
  parent, repository metadata, a checksum file) runs no code or command from it and fetches no external XML
  entity. *Break:* code execution, or a local file read or disclosed, caused by a file Maven only parsed.
  Downloading from a repository that such a POM declares is N5, not a break.
  *(observed [xml]; inferred, Q1)*
- **P5. Remote input cannot weaken the user's repository configuration.** A mirror, a `blocked` flag, a checksum
  policy of `fail`, trusted checksums and repository filters apply to every repository they cover, including
  repositories that dependency POMs declare. *Break:* a download that the configuration should have routed,
  refused or failed goes through. *(precedent [cve-2021]; observed [auth]; inferred, Q1)*
- **P6. Credentials go only where they were configured to go.** A `<server>` entry is used for the repository or
  mirror with that id that the user's settings or project declares, and not for a repository that only a
  dependency POM declares. *Break:* a credential reaches another host. *(documented [settings]; observed [auth]
  on Resolver `master`; inferred, Q1 and Q2)*
- **P7. Maven does not publish the user's secrets.** Core and Maven-owned plugins do not copy settings,
  credentials or environment secrets into artifacts, deployed files, default-level log output, or files that
  other accounts can read, unless the project or command line asks for it. *(precedent [cve-2024]; inferred, Q6)*
- **P8. Only the owner drives the daemon.** `mvnd` listens on the loopback interface, accepts a build only from a
  client that presents the token stored in the daemon registry, and creates the registry readable by its owner
  only. *Break:* another account or a remote host starts or observes a build. *(observed [mvnd]; inferred, Q4)*
- **P9. A configured Wrapper checksum is enforced.** If `distributionSha256Sum`, `distributionSha512Sum` or
  `wrapperSha256Sum` is set, a download that does not match is not installed or run. *(documented [wrapper])*
- **P10. `mvnval --mode raw` only reads.** It reaches no repository and loads no extension or plugin from the
  POM it validates; JVM options in `.mvn/jvm.config` still apply. It holds from the first release that contains
  `mvnval`; today the tool is on `master` only, so T2 applies. *(inferred, Q8)*
- **P11. Shared libraries keep their documented contracts.** A method whose Javadoc or site page says
  it quotes a command argument, escapes a value or confines a path does so for every argument value, whoever
  supplies it. *Break:* an argument
  value changes the command, the document structure or the target path. *(precedent [cve-2022]; inferred, Q7)*

## §9 Security properties the project does *not* provide

- **N1. No sandbox.** Plugins, extensions, tests and everything else the project names run with the user's full
  rights. A report that a plugin, extension, test or build script "executes arbitrary code" is not a
  vulnerability. *(documented [security])*
- **N2. No safe way to build or inspect an untrusted project.** In S3 the project's author can read every secret
  the build can reach, change the local repository and build cache, and run any program. No Maven goal or option
  prevents this. The user must isolate such builds and keep secrets and shared state out of them.
  *(documented [security])*
- **N3. No proof of who published an artifact.** Maven does not verify signatures. Checksums fetched from the
  same repository detect corruption only. *(documented [checksums])*
- **N4. On Maven 3 a checksum mismatch does not stop the build by default.** Maven 3.9 and 3.10 log a warning and
  use the file; `-C` makes it fail. Maven 4 fails by default. *(observed [chk-run]; inferred, Q5)*
- **N5. Maven downloads from repositories that dependency POMs declare.** Over HTTPS this is intended. To prevent
  it, use `-itr` or a mirror that covers all repositories. *(documented [cve-2021], [repo-mgmt])*
- **N6. No defense against dependency confusion or look-alike names.** With several repositories the first one
  that has the artifact wins; repository filtering is opt-in. *(documented [rrf])*
- **N7. The local repository is trusted.** Files already in it are used without verification unless trusted
  checksums are enabled. Sharing it (S4) trusts every writer. *(documented [expected]; inferred, Q4)*
- **N8. Secrets in the environment and in settings are available to all build code.** Maven 3 password
  "encryption" is obfuscation; anyone who can read the files can recover the passwords. *(documented [enc])*
- **N9. Debug output is not safe to share.** Output of `-X` can contain property values, environment values and
  plugin parameters, including secrets. *(inferred, Q6)*
- **N10. No limits on resource use.** Large or deeply nested POMs, metadata, dependency graphs, archives and slow
  or endless responses can exhaust memory, disk or time. *(inferred, Q9)*
- **N11. The daemon does not separate builds.** Builds in one `mvnd` daemon share a JVM and can affect each
  other. *(inferred, Q4)*
- **N12. Build cache contents are as trustworthy as the least trusted writer.** A build that can write to a
  cache can supply outputs to every build that reads it. *(inferred, Q4)*
- **N13. The Wrapper trusts its properties file.** Without a configured checksum `mvnw` runs whatever
  `distributionUrl` serves. The properties file is class B. *(documented [wrapper])*
- **N14. The deployed POM is not the source POM.** Maven 4 deploys a generated consumer POM. This is not
  tampering, and it is not a way to keep build details private: by default it keeps `<build>` and
  `<properties>`. *(documented [wn4])*

**False friends.** A checksum is not a signature (N3). Maven 3 password encryption is not encryption (N8).
`mvn validate`, `mvn help:effective-pom` and `mvn --version` are not safe previews of an untrusted project (§4).
The `_remote.repositories` tracking files in the local repository are not an integrity check (N7).

## §10 Downstream responsibilities

- **Everyone:** keep the HTTP block and TLS checks on; keep `settings.xml` and `settings-security.xml` readable
  only by you; do not publish `-X` output without reading it.
- **S2:** give each job only the credentials it needs; every plugin and test can read them.
- **S3:** run the build in a disposable container or VM with no credentials, no deploy rights, and a local
  repository and build cache that no trusted build reads afterward.
- **S4:** share a local repository or cache only between builds that trust each other; let only trusted builds
  write to a remote cache.
- **S5:** route everything through the manager with a mirror of `*` (or `external:*`); enable trusted checksums
  or signature checks there or in the build if you need to know who published an artifact.
- **Wrapper:** set the distribution checksum when you commit `mvnw`, and review changes to `.mvn/wrapper/`.

## §11 Known misuse patterns

- **Running any Maven command in a project you have not reviewed.** It runs the project's code (N1, N2). Use a
  container or VM. IDE import does the same.
- **Building pull requests from forks with the main build's credentials or caches.** The pull request can read
  the credentials and poison the caches (N2, N12).
- **Treating a checksum match as proof of origin.** It only shows the file was not damaged (N3).
- **Passing untrusted text into a build as a property or file path** in a CI script. Maven treats command-line
  input as trusted (class A).
- **Using a plugin goal that unpacks or runs something on an artifact you would not otherwise run.** Unpacking
  is confined (P3); running it is not (N1).

## §11a Known non-findings (recurring false positives)

- "A plugin, extension, test or `.mvn` file executes code or starts a process." N1.
- "Maven downloads and runs code from the internet." N1, N3.
- "A path, command or URL taken from the POM, the command line or settings reaches a file or process API." Class
  A or B input; not a finding unless P11 applies.
- "MD5 or SHA-1 is used." They are transport checksums, not security controls. *(documented [checksums])*
- "`settings.xml` contains a password" or "the Maven 3 master password uses a fixed key." N8. *(documented [enc])*
- "An XML parser is created without hardening flags" where the parser is the Plexus pull parser, or the factory
  disables DTDs. *(observed [xml])*
- "`http://` URL in source" for XML namespaces, license headers and the `http://0.0.0.0/` blocker mirror.
- "A dependency of the Maven build has a CVE" where it is test-scoped, used only by the build of Maven itself,
  or not reached with class D or E input in the shipped artifact. Public dependency update, not a vulnerability.
- "The deployed POM differs from `pom.xml`." N14.
- "Checksum policy defaults to warn." N4.

## §12 Conditions that would change this model

- A new input that Maven reads from the project directory or user home, or a new tool in the distribution.
- A change of a §5a default, or a Resolver change that adds or removes a §8 property.
- Signature verification or trusted checksums becoming default.
- A Maven 4 GA release, or a line reaching end of life (§1 table).
- Maven offering a mode intended for untrusted projects (would add a property next to P10).
- A report that reaches `MODEL-GAP` in §13.

## §13 Triage dispositions

Apply the tests in order; the first that matches gives the disposition. Cite the test and the §8 or §9 item.

| Test | Question | Disposition |
| --- | --- | --- |
| T1 | Is the flaw outside what Maven owns (§3)? | In a §3 "Not goals" item → `OUT-OF-MODEL: unsupported-component`. An already published CVE in a dependency → `KNOWN-NON-FINDING` (§11a), unless a Maven release ships the flawed version and it is reached with class D or E input; then continue. Otherwise, code owned by another project → `REDIRECT` to the owner; if a Maven release ships or requires the flawed version and T4, T5, T8 or T9 would match through Maven-owned code, also continue. The fix on the Maven side is an upgrade and, where users must act, an advisory. *(precedent [zip], [cve-2012])* |
| T2 | Does it fail to reproduce on the latest release of every supported line (§1: 3.9.x, 3.10.x, the current Maven 4 release candidate), or exist only in code that is in no release? | `OUT-OF-MODEL: unsupported-version`. A flaw in unreleased code is fixed in public before the release. |
| T3 | Does it need the victim's own configuration (command line, environment, settings, or a project the victim wrote) to set a §5a row whose Triage cell says T3 to its less safe value, or to pass an option whose documented purpose is the reported effect? | `OUT-OF-MODEL: non-default-config` |
| T4 | Does a shared-library method break its documented quoting, escaping or confinement contract (P11)? | `VALID` |
| T5 | Does Maven-owned code put a secret where P7 says it must not, with no attacker input? | `VALID` |
| T6 | Must the attacker control class A input, or act as the user's account before Maven starts? | `OUT-OF-MODEL: trusted-input` |
| T7 | Must the attacker control class B or C input (the project, or something the build executes)? | `BY-DESIGN: property-disclaimed`, in every setting; cite N1 or N2, or the more specific §9 item. Exception: a property that explicitly covers project input (P10) → `VALID`. |
| T8 | Starting from class D or E input, does Maven-owned code (a) run code or a command taken from a file it was only meant to read, unpack or copy, (b) write, overwrite or delete outside the operation's destination, (c) send a secret to a host it was not configured for, or (d) break P1, P2, P4, P5, P6, P8 or P9 in any other way? | `VALID` |
| T9 | Is the attacker another account on the same computer, or another user of shared state (local repository, build cache, daemon)? | Without having been given access to the user's files, the daemon token or the shared state: can it read the user's secrets through files Maven creates, start or observe a build (P8), or run code in the user's Maven or `mvnd` process → `VALID` *(inferred, Q4)*. With write access to shared state (S4) → `BY-DESIGN: property-disclaimed` (N7, N11, N12). |
| T10 | Is the effect only memory, CPU, disk or time? | `BY-DESIGN: property-disclaimed` (N10) |
| T11 | Does it match a §9 item or a §11a entry? | A §9 item → `BY-DESIGN: property-disclaimed`; only a §11a entry → `KNOWN-NON-FINDING` |
| T12 | None of the above. | `MODEL-GAP`: do not decide ad hoc; revise this file (§12). |

`VALID` is handled privately and gets an advisory. Every other disposition means "not a vulnerability in Maven";
when two of them fit, use the earliest test and cite the most specific §9 or §11a item. `VALID-HARDENING` is an
annotation, not a test outcome: the project may add it to any non-`VALID` disposition when it chooses to improve
the behavior anyway; that work is done in public and gets no CVE. Until Q2
is answered, a break of a §8 property on any supported line is handled privately, whichever release first
implemented the property.

## §14 Open questions for the maintainers

Each has a proposed answer.

- **Q1.** Is "Maven-owned code must not let a file it only reads, unpacks or copies run code, write outside the
  destination, obtain credentials or weaken configured checks" a security property even when a configured
  repository served the file? *Proposed: yes; it matches every advisory the project has published.* (§4, P3 to P6, T8)
- **Q2.** Which lines get security fixes: is 4.0.x covered before GA, and is a property first implemented on a
  newer line owed to every supported line? *Proposed: 3.9.x, 3.10.x and the current 4.x release candidate; decide
  the backport question per property, in private.* (§1, P6, §13)
- **Q3.** Are the command line, environment, installation and user home fully trusted? *Proposed: yes.* (§4, §5)
- **Q4.** Does Maven promise anything against another account on the same computer? *Proposed: yes, for files and
  sockets Maven creates; no, for state the user shares.* (§5, P8, N7, N11, N12, T9)
- **Q5.** Is warn-and-continue on a checksum mismatch the supported default on 3.9 and 3.10? *Proposed: yes, by
  design on Maven 3; Maven 4's default is the fix.* (§5a, N4)
- **Q6.** Are logs at the default level free of credentials, and is `-X` output exempt? *Proposed: yes to both.* (P7, N9)
- **Q7.** Which shared libraries have contracts the project stands behind for callers outside Maven? *Proposed:
  every released `org.apache.maven.shared` artifact that is not retired.* (P11)
- **Q8.** Does the PMC stand behind `mvnval --mode raw` as safe on an untrusted POM? *Proposed: yes.* (P10)
- **Q9.** Are the non-goals in §3, the absence of resource limits, and the exclusion of committers and
  infrastructure correct? *Proposed: yes.* (§3, §7, N10)

## §15 Machine-readable companion

None yet. Once the PMC ratifies this file, generate `threat-model.yaml` from §4 (classes), §5a, §8, §9, §11a
and §13. This file stays canonical.

[security]: https://maven.apache.org/security.html
[history]: https://maven.apache.org/docs/history.html
[agents]: https://github.com/apache/maven/blob/0f78a423cac1d0b2740f2d9a2b41cbc7e1321a63/AGENTS.md?plain=1#L23
[settings]: https://maven.apache.org/settings.html#Servers
[enc]: https://maven.apache.org/guides/mini/guide-encryption.html
[wn4]: https://maven.apache.org/whatsnewinmaven4.html#consumer-pom
[repo-mgmt]: https://maven.apache.org/repository-management.html
[checksums]: https://maven.apache.org/resolver/about-checksums.html
[expected]: https://maven.apache.org/resolver/expected-checksums.html
[rrf]: https://maven.apache.org/resolver/remote-repository-filtering.html
[wrapper]: https://github.com/apache/maven-wrapper/blob/0b636df5326a254f897c6e487ad3fa8dce1a177c/src/site/markdown/index.md?plain=1#L252-L326
[cache-remote]: https://github.com/apache/maven-build-cache-extension/blob/afc07beb7addf2e699f0c165d5be8f6e14aef29d/src/site/markdown/remote-cache.md?plain=1#L93-L97
[plexus]: https://github.com/codehaus-plexus/.github/blob/master/SECURITY.md
[sisu]: https://github.com/eclipse-sisu/sisu-project/blob/main/SECURITY.md
[mojohaus]: https://github.com/mojohaus/.github/blob/master/SECURITY.md
[zip]: https://maven.apache.org/security-plexus-archiver.html
[cve-2012]: https://www.cve.org/CVERecord?id=CVE-2012-6153
[cve-2013]: https://www.cve.org/CVERecord?id=CVE-2013-0253
[cve-2018]: https://www.cve.org/CVERecord?id=CVE-2018-1002200
[cve-2021]: https://www.cve.org/CVERecord?id=CVE-2021-26291
[cve-2022]: https://www.cve.org/CVERecord?id=CVE-2022-29599
[cve-2023]: https://www.cve.org/CVERecord?id=CVE-2023-37460
[cve-2024]: https://www.cve.org/CVERecord?id=CVE-2024-47197
[jvmcfg]: https://github.com/apache/maven/blob/407bbb745a9bc11088e410cccd415c8fd2d7eb2f/apache-maven/src/bin/mvn#L214
[cli39]: https://github.com/apache/maven/blob/407bbb745a9bc11088e410cccd415c8fd2d7eb2f/maven-embedder/src/main/java/org/apache/maven/cli/MavenCli.java#L159-L161
[sysprops]: https://github.com/apache/maven/blob/0f78a423cac1d0b2740f2d9a2b41cbc7e1321a63/apache-maven/src/assembly/maven/conf/maven-system.properties#L29-L62
[m2conf]: https://github.com/apache/maven/blob/0f78a423cac1d0b2740f2d9a2b41cbc7e1321a63/apache-maven/src/assembly/maven/bin/m2.conf#L30
[blocker]: https://github.com/apache/maven/blob/407bbb745a9bc11088e410cccd415c8fd2d7eb2f/apache-maven/src/conf/settings.xml#L160-L166
[tls]: https://github.com/apache/maven-resolver/blob/a3c1e2b19db624e2a9725a46cde243d072b63b3b/maven-resolver-api/src/main/java/org/eclipse/aether/ConfigurationProperties.java#L585-L611
[auth]: https://github.com/apache/maven-resolver/blob/a3c1e2b19db624e2a9725a46cde243d072b63b3b/maven-resolver-impl/src/main/java/org/eclipse/aether/internal/impl/DefaultRemoteRepositoryManager.java#L63-L82
[itr]: https://github.com/apache/maven/blob/407bbb745a9bc11088e410cccd415c8fd2d7eb2f/maven-embedder/src/main/java/org/apache/maven/cli/CLIManager.java#L269
[xml]: https://github.com/apache/maven/blob/0f78a423cac1d0b2740f2d9a2b41cbc7e1321a63/src/mdo/reader-stax.vm#L156-L160
[chk-run]: https://github.com/apache/maven/blob/0f78a423cac1d0b2740f2d9a2b41cbc7e1321a63/impl/maven-impl/src/main/java/org/apache/maven/impl/DefaultRepositoryFactory.java#L89
[mvnd]: https://github.com/apache/maven-mvnd/blob/e54dd0c9d88b6e65839e70916858bc85e24777d1/daemon/src/main/java/org/mvndaemon/mvnd/daemon/Server.java#L313-L315
[wrap-zip]: https://github.com/apache/maven-wrapper/blob/0b636df5326a254f897c6e487ad3fa8dce1a177c/maven-wrapper/src/main/java/org/apache/maven/wrapper/DistributionInstaller.java#L576-L582
[cache-restore]: https://github.com/apache/maven-build-cache-extension/blob/afc07beb7addf2e699f0c165d5be8f6e14aef29d/src/main/java/org/apache/maven/buildcache/CacheControllerImpl.java#L403-L404
[split]: https://github.com/apache/maven-compiler-plugin/tree/maven-compiler-plugin-4.x
