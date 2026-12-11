/*
 * Licensed to the Apache Software Foundation (ASF) under one
 * or more contributor license agreements.  See the NOTICE file
 * distributed with this work for additional information
 * regarding copyright ownership.  The ASF licenses this file
 * to you under the Apache License, Version 2.0 (the
 * "License"); you may not use this file except in compliance
 * with the License.  You may obtain a copy of the License at
 *
 *   http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing,
 * software distributed under the License is distributed on an
 * "AS IS" BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY
 * KIND, either express or implied.  See the License for the
 * specific language governing permissions and limitations
 * under the License.
 */
package org.apache.maven.project.inheritance;

import org.apache.maven.model.Build;
import org.apache.maven.model.Model;

/**
 * @deprecated Part of maven-compat, which is planned for removal in a future Maven 4 release
 *             (<a href="https://github.com/apache/maven/issues/8177">apache/maven#8177</a>).
 */
@Deprecated(forRemoval = true)
public interface ModelInheritanceAssembler {
    String ROLE = ModelInheritanceAssembler.class.getName();

    @Deprecated(forRemoval = true)
    void assembleModelInheritance(Model child, Model parent, String childPathAdjustment);

    @Deprecated(forRemoval = true)
    void assembleModelInheritance(Model child, Model parent);

    @Deprecated(forRemoval = true)
    void assembleBuildInheritance(Build childBuild, Build parentBuild, boolean handleAsInheritance);

    @Deprecated(forRemoval = true)
    void copyModel(Model dest, Model source);
}
