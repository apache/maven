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

# AGENTS.md for maven

[CONTRIBUTING.md](CONTRIBUTING.md) covers the build, formatting and pull requests. In short: one concern per pull request, a bug fix carries a test that fails without it, and ask on the issue or the [dev list](https://maven.apache.org/mailing-lists.html) before changing public API or user-visible behaviour. This file adds only what is easy to miss here.

- Run the full check once, before you open the pull request; it takes tens of minutes. The core integration tests fail against a local repository that other builds have used, and they need artifacts that only `install` provides:

  ```shell
  mvn -P run-its clean install -Dmaven.repo.local=<new empty directory>
  ```
- While you work, test one module: `mvn verify -pl impl/maven-core -am -Dtest=ClassName -Dsurefire.failIfNoSpecifiedTests=false`.
- New core integration tests go to `its/core-it-suite` and are named `MavenITgh<N>...` after the GitHub issue. The many `MavenITmng<N>...` tests date from the Jira tracker.
- `api/` is the public Maven 4 API, so a change there is an API change.
- A change to dependency resolution order or to the dependency graph needs a discussion first: it changes every user's build.
- `@since` names the release the change first ships in, not the version it was copied from.
- `master` takes features and fixes; ask for a backport to `maven-4.0.x` in the pull request. `maven-3.10.x` is the main Maven 3 line. `maven-3.9.x` takes only security fixes and compatibility fixes that ease moving to 3.10 and 4.x.

## Security

Report a vulnerability privately, as [SECURITY.md](SECURITY.md) describes. If you scan this repository, read that file and the threat model it links before you report an issue.
