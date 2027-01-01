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

# Security Policy

## Supported versions

| Line | Security fixes |
| --- | --- |
| 3.10.x | yes, latest release |
| 3.9.x | yes, latest release |
| 4.x release candidates | yes, current release candidate |
| 3.8.x and older | no |

Reports are checked against the latest release of each supported line.

## Reporting a vulnerability

Report suspected vulnerabilities privately to `security@apache.org`, following the
[Apache Software Foundation security process](https://www.apache.org/security/). Do not open public GitHub
issues or pull requests, and do not use the users or dev mailing lists, for security reports.

## What is and is not a vulnerability

Maven runs the build that the project describes. Plugins, extensions, tests and everything else the project
names run with your full rights, so "a plugin executed code" or "a pull request read the CI secrets" is not a
vulnerability in Maven. If you build code you do not trust, isolation is up to you.

Maven does treat these as vulnerabilities: a file that Maven only reads, unpacks or copies (a dependency's POM,
repository metadata, an archive) making Maven run code, write outside the destination or give away a
credential; a failure to verify TLS; Maven copying your credentials into an artifact or a log on its own.

The first table of [THREAT_MODEL.md](./THREAT_MODEL.md) is a nine-question test for your finding. Code from
Plexus (`org.codehaus.plexus`), Sisu (`org.eclipse.sisu`) and MojoHaus (`org.codehaus.mojo`) is reported to those
projects; the threat model lists their channels.
