<!---
 Licensed to the Apache Software Foundation (ASF) under one or more
 contributor license agreements.  See the NOTICE file distributed with
 this work for additional information regarding copyright ownership.
 The ASF licenses this file to You under the Apache License, Version 2.0
 (the "License"); you may not use this file except in compliance with
 the License.  You may obtain a copy of the License at

      http://www.apache.org/licenses/LICENSE-2.0

 Unless required by applicable law or agreed to in writing, software
 distributed under the License is distributed on an "AS IS" BASIS,
 WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 See the License for the specific language governing permissions and
 limitations under the License.
-->

# AGENTS.md for maven 3.9.x

[CONTRIBUTING.md](CONTRIBUTING.md) covers the build, formatting and pull requests. In short: one concern per pull request, a bug fix carries a test that fails without it, and ask on the issue or the [dev list](https://maven.apache.org/mailing-lists.html) before changing public API or user-visible behaviour. This file adds only what is easy to miss here.

- This line takes only security fixes and compatibility fixes that ease moving to 3.10 and 4.x. A fix that a newer line also needs lands on `master` or `maven-3.10.x` first; say which pull request yours backports. A compatibility fix that only 3.9 needs targets this branch directly.
- The core integration tests are not in this repository, and there is no `run-its` profile here. Check out the `maven-3.9.x` branch of [maven-integration-testing](https://github.com/apache/maven-integration-testing) next to this repository, then run what CI runs:

  ```shell
  mvn verify -DdistributionFileName=apache-maven
  mvn -f ../maven-integration-testing/pom.xml install -P run-its,embedded -DmavenDistro="$PWD/apache-maven/target/apache-maven-bin.zip"
  ```
- While you work, test one module: `mvn verify -pl maven-core -am -Dtest=ClassName -Dsurefire.failIfNoSpecifiedTests=false`.
- This is Maven 3.9 core with Resolver 1.9. Do not bring in Maven 3.10 or Resolver 2.x code.
- Plugins, extensions and IDEs call internal classes of this line, so keep public and protected signatures.

## Security

Report a vulnerability privately, as [SECURITY.md](https://github.com/apache/maven/blob/master/SECURITY.md) describes. If you scan this repository, read that file and the threat model it links before you report an issue.
