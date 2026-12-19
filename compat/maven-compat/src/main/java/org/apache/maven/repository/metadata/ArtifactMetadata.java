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
package org.apache.maven.repository.metadata;

import java.util.Collection;

import org.apache.maven.artifact.Artifact;
import org.apache.maven.artifact.ArtifactScopeEnum;

/**
 * Artifact Metadata that is resolved independent of Artifact itself.
 *
 * @deprecated Part of maven-compat, which is planned for removal in a future Maven 4 release
 *             (<a href="https://github.com/apache/maven/issues/8177">apache/maven#8177</a>).
 */
@Deprecated(forRemoval = true)
public class ArtifactMetadata {
    /**
     * standard glorified artifact coordinates
     */
    protected String groupId;

    protected String artifactId;
    protected String version;
    protected String type;
    protected ArtifactScopeEnum artifactScope;
    protected String classifier;

    /**
     * explanation: why this MD was chosen over its siblings
     * in the resulting structure (classpath for now)
     */
    protected String why;

    /** dependencies of the artifact behind this metadata */
    protected Collection<ArtifactMetadata> dependencies;

    /** metadata URI */
    protected String uri;

    /** is metadata found anywhere */
    protected boolean resolved = false;

    /** does the actual artifact for this metadata exists */
    protected boolean artifactExists = false;
    /** artifact URI */
    protected String artifactUri;

    /** error message  */
    private String error;

    // ------------------------------------------------------------------
    /**
     *
     */
    public ArtifactMetadata(String name) {
        if (name == null) {
            return;
        }
        int ind1 = name.indexOf(':');
        int ind2 = name.lastIndexOf(':');

        if (ind1 == -1 || ind2 == -1) {
            return;
        }

        this.groupId = name.substring(0, ind1);
        if (ind1 == ind2) {
            this.artifactId = name.substring(ind1 + 1);
        } else {
            this.artifactId = name.substring(ind1 + 1, ind2);
            this.version = name.substring(ind2 + 1);
        }
    }

    public ArtifactMetadata(String groupId, String name, String version) {
        this(groupId, name, version, null);
    }

    public ArtifactMetadata(String groupId, String name, String version, String type) {
        this(groupId, name, version, type, null);
    }

    public ArtifactMetadata(String groupId, String name, String version, String type, ArtifactScopeEnum artifactScope) {
        this(groupId, name, version, type, artifactScope, null);
    }

    public ArtifactMetadata(
            String groupId,
            String name,
            String version,
            String type,
            ArtifactScopeEnum artifactScope,
            String classifier) {
        this(groupId, name, version, type, artifactScope, classifier, null);
    }

    public ArtifactMetadata(
            String groupId,
            String name,
            String version,
            String type,
            ArtifactScopeEnum artifactScope,
            String classifier,
            String artifactUri) {
        this(groupId, name, version, type, artifactScope, classifier, artifactUri, null, true, null);
    }

    @SuppressWarnings("checkstyle:parameternumber")
    public ArtifactMetadata(
            String groupId,
            String name,
            String version,
            String type,
            ArtifactScopeEnum artifactScope,
            String classifier,
            String artifactUri,
            String why,
            boolean resolved,
            String error) {
        this.groupId = groupId;
        this.artifactId = name;
        this.version = version;
        this.type = type;
        this.artifactScope = artifactScope;
        this.classifier = classifier;
        this.artifactUri = artifactUri;
        this.why = why;
        this.resolved = resolved;
        this.error = error;
    }

    @SuppressWarnings("checkstyle:parameternumber")
    public ArtifactMetadata(
            String groupId,
            String name,
            String version,
            String type,
            String scopeString,
            String classifier,
            String artifactUri,
            String why,
            boolean resolved,
            String error) {
        this(
                groupId,
                name,
                version,
                type,
                scopeString == null ? ArtifactScopeEnum.DEFAULT_SCOPE : ArtifactScopeEnum.valueOf(scopeString),
                classifier,
                artifactUri,
                why,
                resolved,
                error);
    }

    public ArtifactMetadata(Artifact af) {}

    @Override
    @Deprecated(forRemoval = true)
    public String toString() {
        return groupId + ":" + artifactId + ":" + version;
    }

    @Deprecated(forRemoval = true)
    public String toDomainString() {
        return groupId + ":" + artifactId;
    }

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
    public void setArtifactId(String name) {
        this.artifactId = name;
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
    public String getType() {
        return type;
    }

    @Deprecated(forRemoval = true)
    public String getCheckedType() {
        return type == null ? "jar" : type;
    }

    @Deprecated(forRemoval = true)
    public void setType(String type) {
        this.type = type;
    }

    @Deprecated(forRemoval = true)
    public ArtifactScopeEnum getArtifactScope() {
        return artifactScope == null ? ArtifactScopeEnum.DEFAULT_SCOPE : artifactScope;
    }

    @Deprecated(forRemoval = true)
    public void setArtifactScope(ArtifactScopeEnum artifactScope) {
        this.artifactScope = artifactScope;
    }

    @Deprecated(forRemoval = true)
    public void setScope(String scope) {
        this.artifactScope = scope == null ? ArtifactScopeEnum.DEFAULT_SCOPE : ArtifactScopeEnum.valueOf(scope);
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
    public boolean isResolved() {
        return resolved;
    }

    @Deprecated(forRemoval = true)
    public void setResolved(boolean resolved) {
        this.resolved = resolved;
    }

    @Deprecated(forRemoval = true)
    public String getUri() {
        return uri;
    }

    @Deprecated(forRemoval = true)
    public void setUri(String uri) {
        this.uri = uri;
    }

    @Deprecated(forRemoval = true)
    public String getScope() {
        return getArtifactScope().getScope();
    }

    @Deprecated(forRemoval = true)
    public ArtifactScopeEnum getScopeAsEnum() {
        return artifactScope == null ? ArtifactScopeEnum.DEFAULT_SCOPE : artifactScope;
    }

    @Deprecated(forRemoval = true)
    public boolean isArtifactExists() {
        return artifactExists;
    }

    @Deprecated(forRemoval = true)
    public void setArtifactExists(boolean artifactExists) {
        this.artifactExists = artifactExists;
    }

    @Deprecated(forRemoval = true)
    public Collection<ArtifactMetadata> getDependencies() {
        return dependencies;
    }

    @Deprecated(forRemoval = true)
    public void setDependencies(Collection<ArtifactMetadata> dependencies) {
        this.dependencies = dependencies;
    }

    @Deprecated(forRemoval = true)
    public String getArtifactUri() {
        return artifactUri;
    }

    @Deprecated(forRemoval = true)
    public void setArtifactUri(String artifactUri) {
        this.artifactUri = artifactUri;
    }

    @Deprecated(forRemoval = true)
    public String getWhy() {
        return why;
    }

    @Deprecated(forRemoval = true)
    public void setWhy(String why) {
        this.why = why;
    }

    @Deprecated(forRemoval = true)
    public String getError() {
        return error;
    }

    @Deprecated(forRemoval = true)
    public void setError(String error) {
        this.error = error;
    }

    @Deprecated(forRemoval = true)
    public boolean isError() {
        return error != null;
    }

    @Deprecated(forRemoval = true)
    public String getDependencyConflictId() {
        return groupId + ":" + artifactId;
    }
}
