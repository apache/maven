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
package org.apache.maven.repository;

/**
 *
 *
 *
 * @deprecated Part of maven-compat, which is planned for removal in a future Maven 4 release
 *             (<a href="https://github.com/apache/maven/issues/8177">apache/maven#8177</a>).
 */
@Deprecated(forRemoval = true)
public class MavenArtifactMetadata {
    public static final String DEFAULT_TYPE = "jar";

    String groupId;
    String artifactId;
    String version;
    String classifier;
    String type;
    String scope;

    transient Object datum;

    @Deprecated(forRemoval = true)
    public String getGroupId() {
        return groupId;
    }

    @Deprecated(forRemoval = true)
    public void setGroupId(String groupId) {
        this.groupId = groupId;
    }

    @Deprecated(forRemoval = true)
    public String getArtifactId() {
        return artifactId;
    }

    @Deprecated(forRemoval = true)
    public void setArtifactId(String artifactId) {
        this.artifactId = artifactId;
    }

    @Deprecated(forRemoval = true)
    public String getVersion() {
        return version;
    }

    @Deprecated(forRemoval = true)
    public void setVersion(String version) {
        this.version = version;
    }

    @Deprecated(forRemoval = true)
    public String getClassifier() {
        return classifier;
    }

    @Deprecated(forRemoval = true)
    public void setClassifier(String classifier) {
        this.classifier = classifier;
    }

    @Deprecated(forRemoval = true)
    public String getType() {
        return type;
    }

    @Deprecated(forRemoval = true)
    public void setType(String type) {
        this.type = type;
    }

    @Deprecated(forRemoval = true)
    public Object getDatum() {
        return datum;
    }

    @Deprecated(forRemoval = true)
    public void setDatum(Object datum) {
        this.datum = datum;
    }

    @Deprecated(forRemoval = true)
    public String getScope() {
        return scope;
    }

    @Deprecated(forRemoval = true)
    public void setScope(String scope) {
        this.scope = scope;
    }

    @Override
    @Deprecated(forRemoval = true)
    public String toString() {
        return getGroupId() + ":" + getArtifactId() + ":" + getVersion() + ":"
                + (getClassifier() == null ? "" : getClassifier()) + ":"
                + (getType() == null ? DEFAULT_TYPE : getType());
    }
}
