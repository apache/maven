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

# Maven 3.9.x

- Accept only security fixes and changes easing migration to 3.10 or 4.x. Link the original fix on `master` or `maven-3.10.x` unless specific to 3.9.
- Discuss API and user-visible changes first on the issue or [dev list](https://maven.apache.org/mailing-lists.html). Preserve public and protected signatures even on internal classes used by plugins, extensions and IDEs. Stay on Maven 3.9 and Resolver 1.9.
- Iterate with `mvn verify -pl maven-core -am -Dtest=ClassName -Dsurefire.failIfNoSpecifiedTests=false`.
- Core has no local `run-its` profile here. Check out [maven-integration-testing](https://github.com/apache/maven-integration-testing) alongside core on `maven-3.9.x`. Report both revisions and the tested distribution.

```shell
mvn verify -DdistributionFileName=apache-maven
mvn -f ../maven-integration-testing/pom.xml install -P run-its,embedded -DmavenDistro="$PWD/apache-maven/target/apache-maven-bin.zip"
```

Follow [CONTRIBUTING.md](CONTRIBUTING.md). Keep one concern per PR and show failing then passing regression tests.

## Security

Report vulnerabilities privately via [SECURITY.md](https://github.com/apache/maven/blob/master/SECURITY.md). Before reporting scan findings, read it and the linked threat model.
