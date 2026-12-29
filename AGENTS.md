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

# Maven core

- Discuss public API (`api/`), user-visible behavior and dependency graph or resolution order changes first on the issue or [dev list](https://maven.apache.org/mailing-lists.html).
- Target `master`. Request applicable `maven-4.0.x` backports in the PR. Maven 3 development targets `maven-3.10.x`. Reserve `maven-3.9.x` for security fixes and migration compatibility.
- Use the first shipping release for `@since`. Name new tests under `its/core-it-suite` after the issue (`MavenITgh<N>...`).
- Iterate with `mvn verify -pl impl/maven-core -am -Dtest=ClassName -Dsurefire.failIfNoSpecifiedTests=false`.
- Before opening the PR run `mvn -P run-its clean install -Dmaven.repo.local=<new empty directory>` once. ITs need installed artifacts and a fresh repository. Report JDK and IT results.

Follow [CONTRIBUTING.md](CONTRIBUTING.md). Keep one concern per PR and show failing then passing regression tests.

## Security

Report vulnerabilities privately via [SECURITY.md](SECURITY.md). Before reporting scan findings, read it and the linked threat model.

## Regression checks

For reactor failures, include the selected projects, their dependency edges and the expected
build order. Check a full build and the failing selection.
